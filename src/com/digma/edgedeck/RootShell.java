package com.digma.edgedeck;

import java.io.BufferedReader;
import java.io.BufferedWriter;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;

public final class RootShell {
    public static final class Result {
        public final int exitCode;
        public final String stdout;
        public final String stderr;

        public Result(int exitCode, String stdout, String stderr) {
            this.exitCode = exitCode;
            this.stdout = stdout;
            this.stderr = stderr;
        }

        public boolean ok() {
            return exitCode == 0;
        }
    }

    private static final Object LOCK = new Object();
    private static final AtomicLong SEQ = new AtomicLong(1);
    private static Process persistentProc;
    private static BufferedWriter persistentIn;
    private static BufferedReader persistentOut;

    private RootShell() {}

    private static void closeSession() {
        try { if (persistentIn != null) persistentIn.close(); } catch (Exception ignored) {}
        try { if (persistentOut != null) persistentOut.close(); } catch (Exception ignored) {}
        try { if (persistentProc != null) persistentProc.destroyForcibly(); } catch (Exception ignored) {}
        persistentIn = null;
        persistentOut = null;
        persistentProc = null;
    }

    private static boolean ensureSession() {
        if (persistentProc != null && persistentProc.isAlive() && persistentIn != null && persistentOut != null) {
            return true;
        }
        closeSession();
        try {
            ProcessBuilder pb = new ProcessBuilder("su");
            pb.redirectErrorStream(false);
            persistentProc = pb.start();
            persistentIn = new BufferedWriter(new OutputStreamWriter(persistentProc.getOutputStream(), StandardCharsets.UTF_8));
            persistentOut = new BufferedReader(new InputStreamReader(persistentProc.getInputStream(), StandardCharsets.UTF_8));
            // Quick sanity handshake
            String marker = "__ED_READY_" + SEQ.getAndIncrement() + "__";
            persistentIn.write("echo " + marker + "\n");
            persistentIn.flush();
            String line;
            while ((line = persistentOut.readLine()) != null) {
                if (line.contains(marker)) return true;
            }
            closeSession();
            return false;
        } catch (Exception e) {
            closeSession();
            return false;
        }
    }

    public static Result exec(String cmd, int timeoutSeconds) {
        synchronized (LOCK) {
            if (ensureSession()) {
                try {
                    long id = SEQ.getAndIncrement();
                    String endMarker = "__ED_END_" + id + "__:";
                    persistentIn.write(cmd + "\n");
                    persistentIn.write("echo \"" + endMarker + "$?\"\n");
                    persistentIn.flush();

                    StringBuilder out = new StringBuilder();
                    String line;
                    while ((line = persistentOut.readLine()) != null) {
                        int idx = line.indexOf(endMarker);
                        if (idx >= 0) {
                            if (idx > 0) {
                                if (out.length() > 0) out.append('\n');
                                out.append(line, 0, idx);
                            }
                            int code = 0;
                            try {
                                code = Integer.parseInt(line.substring(idx + endMarker.length()).trim());
                            } catch (Exception ignored) {}
                            return new Result(code, out.toString().trim(), "");
                        }
                        if (out.length() > 0) out.append('\n');
                        out.append(line);
                    }
                    // Stream ended unexpectedly
                    closeSession();
                } catch (Exception e) {
                    closeSession();
                }
            }
            // One-shot fallback if persistent shell failed (e.g. Magisk denied or restarted)
            return execOneShot(cmd, timeoutSeconds);
        }
    }

    private static Result execOneShot(String cmd, int timeoutSeconds) {
        Process process = null;
        try {
            process = new ProcessBuilder("su", "-c", cmd).start();
            StringBuilder out = new StringBuilder();
            StringBuilder err = new StringBuilder();

            final Process p = process;
            Thread errReader = new Thread(() -> {
                try (BufferedReader br = new BufferedReader(
                        new InputStreamReader(p.getErrorStream(), StandardCharsets.UTF_8))) {
                    String line;
                    while ((line = br.readLine()) != null) {
                        if (err.length() > 0) err.append('\n');
                        err.append(line);
                    }
                } catch (Exception ignored) {}
            });
            errReader.start();

            try (BufferedReader br = new BufferedReader(
                    new InputStreamReader(p.getInputStream(), StandardCharsets.UTF_8))) {
                String line;
                while ((line = br.readLine()) != null) {
                    if (out.length() > 0) out.append('\n');
                    out.append(line);
                }
            }

            boolean finished = process.waitFor(timeoutSeconds, TimeUnit.SECONDS);
            errReader.join(1000);
            if (!finished) {
                process.destroyForcibly();
                return new Result(-1, out.toString(), "Command timed out");
            }
            return new Result(process.exitValue(), out.toString().trim(), err.toString().trim());
        } catch (Exception e) {
            if (process != null) {
                try { process.destroyForcibly(); } catch (Exception ignored) {}
            }
            return new Result(-2, "", e.getMessage() != null ? e.getMessage() : "su failed");
        }
    }
}
