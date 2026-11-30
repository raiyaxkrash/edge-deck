import com.digma.edgedeck.link.EdgeLinkProtocol;
import com.digma.edgedeck.link.EdgeLinkProtocol.Handler;
import com.digma.edgedeck.link.EdgeLinkProtocol.HttpRequest;
import com.digma.edgedeck.link.EdgeLinkProtocol.HttpResponse;

/**
 * Host JVM unit tests for Phase 6 EDGE LINK local API router, pairing token security,
 * strict command allowlist, and discovery payload.
 */
public final class EdgeLinkProtocolTest {
    private static int passed = 0;
    private static int failed = 0;

    private static void check(String name, boolean cond) {
        if (cond) {
            passed++;
            System.out.println("  [PASS] " + name);
        } else {
            failed++;
            System.err.println("  [FAIL] " + name);
        }
    }

    public static void main(String[] args) {
        System.out.println("=== Edge Deck EDGE LINK (Phase 6) Unit Tests ===");

        String tok = EdgeLinkProtocol.generatePairingToken();
        check("Pairing token is 32 hex chars", tok.length() == 32 && tok.matches("[0-9a-f]{32}"));
        check("verifyToken matches constant-time and rejects short/wrong",
                EdgeLinkProtocol.verifyToken(tok, tok)
                        && !EdgeLinkProtocol.verifyToken(tok, "wrong")
                        && !EdgeLinkProtocol.verifyToken("short", "short"));

        final StringBuilder lastAction = new StringBuilder();
        Handler mockHandler = new Handler() {
            @Override public String getHealthJson() { return "{\"service\":\"edge-link\",\"version\":\"5.1.0\"}"; }
            @Override public String getStatusJson() { return "{\"cap\":80,\"preset\":\"monitor\"}"; }
            @Override public String getLoadJson() { return "{\"cpu_act\":10}"; }
            @Override public String getRecorderJson(int win) { return "{\"window\":" + win + "}"; }
            @Override public String getProfilesJson() { return "[{\"id\":\"monitor\"}]"; }
            @Override public String applyProfile(String id) { lastAction.append("profile:" + id); return "{\"ok\":true}"; }
            @Override public String setDock(boolean en, String role, boolean auto) { lastAction.append("dock:" + en + ":" + role); return "{\"ok\":true}"; }
            @Override public String runStreamProbe(String ip) { lastAction.append("probe:" + ip); return "{\"score\":95}"; }
            @Override public String launchApp(String t) { lastAction.append("launch:" + t); return "{\"ok\":true}"; }
            @Override public String getDiagnosticsJson() { return "{\"status\":{}}"; }
        };

        // 1. Public health allowed without token
        HttpRequest healthReq = EdgeLinkProtocol.parseRequestLineAndHeaders("GET /api/v1/health HTTP/1.1\r\nHost: x", "");
        HttpResponse healthResp = EdgeLinkProtocol.route(healthReq, tok, mockHandler);
        check("GET /api/v1/health returns 200 without token", healthResp.status == 200 && healthResp.jsonBody.contains("5.1.0"));

        // 2. Protected routes reject missing / invalid token
        HttpRequest noAuth = EdgeLinkProtocol.parseRequestLineAndHeaders("GET /api/v1/status HTTP/1.1", "");
        check("GET /api/v1/status without token returns 401", EdgeLinkProtocol.route(noAuth, tok, mockHandler).status == 401);

        HttpRequest badAuth = EdgeLinkProtocol.parseRequestLineAndHeaders("GET /api/v1/status HTTP/1.1\r\nX-Edge-Token: 0000", "");
        check("GET /api/v1/status with bad token returns 401", EdgeLinkProtocol.route(badAuth, tok, mockHandler).status == 401);

        // 3. Valid X-Edge-Token and Bearer auth
        HttpRequest okStatus = EdgeLinkProtocol.parseRequestLineAndHeaders(
                "GET /api/v1/status HTTP/1.1\r\nX-Edge-Token: " + tok, "");
        check("GET /api/v1/status with X-Edge-Token returns 200",
                EdgeLinkProtocol.route(okStatus, tok, mockHandler).status == 200);

        HttpRequest okRec = EdgeLinkProtocol.parseRequestLineAndHeaders(
                "GET /api/v1/recorder?window=7200 HTTP/1.1\r\nAuthorization: Bearer " + tok, "");
        HttpResponse recResp = EdgeLinkProtocol.route(okRec, tok, mockHandler);
        check("Bearer auth & recorder query window parsed cleanly",
                recResp.status == 200 && recResp.jsonBody.contains("7200"));

        // 4. Strict allowlist enforcement
        HttpRequest execTry = EdgeLinkProtocol.parseRequestLineAndHeaders(
                "POST /api/v1/su HTTP/1.1\r\nX-Edge-Token: " + tok, "{\"cmd\":\"id\"}");
        check("Unknown /su endpoint rejected with 404",
                EdgeLinkProtocol.route(execTry, tok, mockHandler).status == 404);

        HttpRequest badLaunch = EdgeLinkProtocol.parseRequestLineAndHeaders(
                "POST /api/v1/launch HTTP/1.1\r\nX-Edge-Token: " + tok, "{\"target\":\"com.android.settings\"}");
        check("Non-allowlisted launch target rejected with 403",
                EdgeLinkProtocol.route(badLaunch, tok, mockHandler).status == 403);

        HttpRequest badHost = EdgeLinkProtocol.parseRequestLineAndHeaders(
                "POST /api/v1/stream-probe HTTP/1.1\r\nX-Edge-Token: " + tok, "{\"targetIp\":\"1.1.1.1;rm -rf\"}");
        check("Injected host in stream-probe rejected with 400",
                EdgeLinkProtocol.route(badHost, tok, mockHandler).status == 400);

        HttpRequest okProf = EdgeLinkProtocol.parseRequestLineAndHeaders(
                "POST /api/v1/profile HTTP/1.1\r\nX-Edge-Token: " + tok, "{\"id\":\"monitor\"}");
        check("POST /api/v1/profile invokes handler with sanitized id",
                EdgeLinkProtocol.route(okProf, tok, mockHandler).status == 200 && lastAction.toString().contains("profile:monitor"));

        HttpRequest trav = EdgeLinkProtocol.parseRequestLineAndHeaders(
                "GET /api/v1/../etc/passwd HTTP/1.1\r\nX-Edge-Token: " + tok, "");
        check("Path traversal rejected with 400",
                EdgeLinkProtocol.route(trav, tok, mockHandler).status == 400);

        String disc = EdgeLinkProtocol.buildDiscoveryPacketJson("Edge TA2D1M01", "192.168.31.34", 8765);
        check("Discovery packet contains model/ip/port and never leaks token",
                disc.contains("Edge TA2D1M01") && disc.contains("8765") && !disc.contains(tok));

        System.out.println("Result: " + passed + " passed, " + failed + " failed");
        if (failed > 0) System.exit(1);
    }
}
