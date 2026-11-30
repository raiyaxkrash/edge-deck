package com.digma.edgedeck.link;

import com.digma.edgedeck.MiniJson;
import com.digma.edgedeck.SafetyManager;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;

/**
 * EDGE LINK v5.1.0 protocol handler (pure Java, zero Android dependencies).
 * Enforces strict command allowlist, constant-time pairing token verification,
 * body size bounds, and structured HTTP/1.1 JSON responses without arbitrary shell execution.
 */
public final class EdgeLinkProtocol {
    public static final String API_VERSION = "5.1.0";
    public static final int DEFAULT_HTTP_PORT = 8765;
    public static final int DEFAULT_DISCOVERY_PORT = 8766;
    public static final int MAX_BODY_BYTES = 4096;
    public static final String DISCOVER_MAGIC = "EDGE_DISCOVER_V1";

    public static final class HttpRequest {
        public String method = "";
        public String path = "";
        public String query = "";
        public final Map<String, String> headers = new LinkedHashMap<>();
        public String body = "";
    }

    public static final class HttpResponse {
        public final int status;
        public final String reason;
        public final String jsonBody;

        public HttpResponse(int status, String reason, String jsonBody) {
            this.status = status;
            this.reason = reason;
            this.jsonBody = jsonBody != null ? jsonBody : "{}";
        }

        public byte[] toWireBytes() {
            byte[] bodyBytes = jsonBody.getBytes(StandardCharsets.UTF_8);
            String hdr = "HTTP/1.1 " + status + " " + reason + "\r\n"
                    + "Content-Type: application/json; charset=utf-8\r\n"
                    + "Content-Length: " + bodyBytes.length + "\r\n"
                    + "Cache-Control: no-store\r\n"
                    + "Connection: close\r\n\r\n";
            byte[] hdrBytes = hdr.getBytes(StandardCharsets.US_ASCII);
            byte[] out = new byte[hdrBytes.length + bodyBytes.length];
            System.arraycopy(hdrBytes, 0, out, 0, hdrBytes.length);
            System.arraycopy(bodyBytes, 0, out, hdrBytes.length, bodyBytes.length);
            return out;
        }
    }

    public interface Handler {
        String getHealthJson();
        String getStatusJson();
        String getLoadJson();
        String getRecorderJson(int windowSec);
        String getProfilesJson();
        String applyProfile(String id);
        String setDock(boolean enable, String role, boolean autoUsb);
        String runStreamProbe(String targetIp);
        String launchApp(String target);
        String getDiagnosticsJson();
    }

    private EdgeLinkProtocol() {}

    public static String generatePairingToken() {
        byte[] buf = new byte[16];
        new SecureRandom().nextBytes(buf);
        StringBuilder sb = new StringBuilder(32);
        for (byte b : buf) {
            sb.append(String.format(Locale.US, "%02x", b & 0xFF));
        }
        return sb.toString();
    }

    public static boolean verifyToken(String expected, String provided) {
        if (expected == null || expected.length() < 16 || provided == null) return false;
        return MessageDigest.isEqual(
                expected.getBytes(StandardCharsets.UTF_8),
                provided.trim().getBytes(StandardCharsets.UTF_8));
    }

    public static HttpRequest parseRequestLineAndHeaders(String rawHead, String body) {
        HttpRequest req = new HttpRequest();
        req.body = body != null ? body : "";
        if (rawHead == null || rawHead.trim().isEmpty()) return req;
        String[] lines = rawHead.split("\r?\n");
        if (lines.length == 0) return req;

        String[] parts = lines[0].trim().split("\\s+");
        if (parts.length >= 2) {
            req.method = parts[0].toUpperCase(Locale.US);
            String full = parts[1];
            int q = full.indexOf('?');
            if (q >= 0) {
                req.path = full.substring(0, q);
                req.query = full.substring(q + 1);
            } else {
                req.path = full;
            }
        }
        for (int i = 1; i < lines.length; i++) {
            int col = lines[i].indexOf(':');
            if (col > 0) {
                String k = lines[i].substring(0, col).trim().toLowerCase(Locale.US);
                String v = lines[i].substring(col + 1).trim();
                req.headers.put(k, v);
            }
        }
        return req;
    }

    public static int queryInt(String query, String key, int def) {
        if (query == null || query.isEmpty()) return def;
        for (String pair : query.split("&")) {
            int eq = pair.indexOf('=');
            if (eq > 0 && key.equals(pair.substring(0, eq))) {
                try { return Integer.parseInt(pair.substring(eq + 1)); } catch (Exception ignored) {}
            }
        }
        return def;
    }

    public static HttpResponse route(HttpRequest req, String expectedToken, Handler h) {
        if (req == null || req.method.isEmpty() || req.path.isEmpty() || h == null) {
            return new HttpResponse(400, "Bad Request", "{\"error\":\"INVALID_REQUEST\"}");
        }
        if (req.path.contains("..") || req.path.contains("\\")) {
            return new HttpResponse(400, "Bad Request", "{\"error\":\"INVALID_PATH\"}");
        }

        // Public lightweight health check (no sensitive control or token disclosure)
        if ("GET".equals(req.method) && "/api/v1/health".equals(req.path)) {
            return new HttpResponse(200, "OK", h.getHealthJson());
        }

        // All other endpoints require pairing token via X-Edge-Token or Bearer header
        String provided = req.headers.get("x-edge-token");
        if ((provided == null || provided.isEmpty()) && req.headers.containsKey("authorization")) {
            String auth = req.headers.get("authorization");
            if (auth != null && auth.toLowerCase(Locale.US).startsWith("bearer ")) {
                provided = auth.substring(7).trim();
            }
        }
        if (!verifyToken(expectedToken, provided)) {
            return new HttpResponse(401, "Unauthorized", "{\"error\":\"UNAUTHORIZED\"}");
        }

        try {
            if ("GET".equals(req.method)) {
                switch (req.path) {
                    case "/api/v1/status":
                        return new HttpResponse(200, "OK", h.getStatusJson());
                    case "/api/v1/load":
                        return new HttpResponse(200, "OK", h.getLoadJson());
                    case "/api/v1/recorder": {
                        int win = Math.max(300, Math.min(604800, queryInt(req.query, "window", 3600)));
                        return new HttpResponse(200, "OK", h.getRecorderJson(win));
                    }
                    case "/api/v1/profiles":
                        return new HttpResponse(200, "OK", h.getProfilesJson());
                    case "/api/v1/diagnostics":
                        return new HttpResponse(200, "OK", h.getDiagnosticsJson());
                    default:
                        return new HttpResponse(404, "Not Found", "{\"error\":\"UNKNOWN_ENDPOINT\"}");
                }
            }

            if ("POST".equals(req.method)) {
                Map<String, Object> body = req.body.trim().isEmpty()
                        ? new LinkedHashMap<>()
                        : MiniJson.parseObject(req.body);
                switch (req.path) {
                    case "/api/v1/profile": {
                        String id = MiniJson.str(body, "id", "").replaceAll("[^a-zA-Z0-9_-]", "");
                        if (id.isEmpty()) return new HttpResponse(400, "Bad Request", "{\"error\":\"MISSING_PROFILE_ID\"}");
                        return new HttpResponse(200, "OK", h.applyProfile(id));
                    }
                    case "/api/v1/dock": {
                        boolean en = MiniJson.bool(body, "enable", false);
                        String role = MiniJson.str(body, "role", "monitor");
                        if (!"gaming".equals(role) && !"dashboard".equals(role)) role = "monitor";
                        boolean autoU = MiniJson.bool(body, "autoOnUsb", false);
                        return new HttpResponse(200, "OK", h.setDock(en, role, autoU));
                    }
                    case "/api/v1/stream-probe": {
                        String rawIp = MiniJson.str(body, "targetIp", "");
                        String cleanIp = SafetyManager.sanitizePingHost(rawIp);
                        if (!rawIp.trim().isEmpty() && cleanIp.isEmpty()) {
                            return new HttpResponse(400, "Bad Request", "{\"error\":\"INVALID_HOST\"}");
                        }
                        return new HttpResponse(200, "OK", h.runStreamProbe(cleanIp));
                    }
                    case "/api/v1/launch": {
                        String target = MiniJson.str(body, "target", "");
                        if (!"artemis".equals(target) && !"youtube".equals(target)) {
                            return new HttpResponse(403, "Forbidden", "{\"error\":\"LAUNCH_NOT_ALLOWLISTED\"}");
                        }
                        return new HttpResponse(200, "OK", h.launchApp(target));
                    }
                    default:
                        return new HttpResponse(404, "Not Found", "{\"error\":\"UNKNOWN_ENDPOINT\"}");
                }
            }

            return new HttpResponse(405, "Method Not Allowed", "{\"error\":\"METHOD_NOT_ALLOWED\"}");
        } catch (IllegalArgumentException badJson) {
            return new HttpResponse(400, "Bad Request", "{\"error\":\"INVALID_JSON\"}");
        } catch (Throwable err) {
            return new HttpResponse(500, "Internal Server Error", "{\"error\":\"INTERNAL_ERROR\"}");
        }
    }

    public static String buildDiscoveryPacketJson(String model, String deviceIp, int httpPort) {
        return "{"
                + "\"service\":\"edge-link\""
                + ",\"version\":" + SafetyManager.jsonQuote(API_VERSION)
                + ",\"model\":" + SafetyManager.jsonQuote(model)
                + ",\"ip\":" + SafetyManager.jsonQuote(deviceIp)
                + ",\"port\":" + httpPort
                + ",\"pairingRequired\":true"
                + "}";
    }
}
