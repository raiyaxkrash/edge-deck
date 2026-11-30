package com.digma.edgedeck;

import java.io.BufferedReader;
import java.io.BufferedWriter;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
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
    private static final ExecutorService IO_READER = Executors.newCachedThreadPool(r -> {
        Thread t = new Thread(r, "RootShellReader");
        t.setDaemon(true);
        return t;
    });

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

    private static boolean ensureSession(int handshakeTimeoutSec) {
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
            final String marker = "__ED_READY_" + SEQ.getAndIncrement() + "__";
            persistentIn.write("echo " + marker + "\n");
            persistentIn.flush();

            final BufferedReader reader = persistentOut;
            Future<Boolean> f = IO_READER.submit(() -> {
                String line;
                while ((line = reader.readLine()) != null) {
                    if (line.contains(marker)) return true;
                }
                return false;
            });
            boolean ok = f.get(Math.max(2, handshakeTimeoutSec), TimeUnit.SECONDS);
            if (!ok) {
                closeSession();
            }
            return ok;
        } catch (Exception e) {
            closeSession();
            return false;
        }
    }

    public static Result exec(String cmd, int timeoutSeconds) {
        if (cmd == null) return new Result(-3, "", "Null command");
        // Reject raw newlines to avoid unintended multi-command injection in persistent su stream
        String safeCmd = cmd.replace('\r', ' ').replace('\n', ' ').trim();
        if (safeCmd.isEmpty()) return new Result(-3, "", "Empty command");
        final int waitSec = Math.max(1, timeoutSeconds);

        synchronized (LOCK) {
            if (ensureSession(Math.min(5, waitSec))) {
                try {
                    long id = SEQ.getAndIncrement();
                    final String endMarker = "__ED_END_" + id + "__:";
                    persistentIn.write(safeCmd + "\n");
                    persistentIn.write("echo \"" + endMarker + "$?\"\n");
                    persistentIn.flush();

                    final BufferedReader reader = persistentOut;
                    Callable<Result> readTask = () -> {
                        StringBuilder out = new StringBuilder();
                        String line;
                        while ((line = reader.readLine()) != null) {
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
                        return null;
                    };

                    Future<Result> future = IO_READER.submit(readTask);
                    Result res = future.get(waitSec, TimeUnit.SECONDS);
                    if (res != null) {
                        return res;
                    }
                    closeSession();
                } catch (TimeoutException te) {
                    closeSession();
                    return new Result(-1, "", "Command timed out after " + waitSec + "s");
                } catch (Exception e) {
                    closeSession();
                }
            }
            return execOneShot(safeCmd, waitSec);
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
