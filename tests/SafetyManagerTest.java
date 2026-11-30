import com.digma.edgedeck.SafetyManager;
import com.digma.edgedeck.SafetyManager.ActionDecision;
import com.digma.edgedeck.SafetyManager.SafetyReport;
import com.digma.edgedeck.SafetyManager.TelemetrySnapshot;

/**
 * Host JVM unit test suite for SafetyManager & Mock HAL failure scenarios.
 * Zero external test framework dependencies.
 */
public final class SafetyManagerTest {
    private static int passed = 0;
    private static int failed = 0;

    private interface MockHal {
        boolean writeAndVerify(String node, String val);
    }

    private static void check(String name, boolean cond) {
        if (cond) {
            passed++;
            System.out.println("  [PASS] " + name);
        } else {
            failed++;
            System.err.println("  [FAIL] " + name);
        }
    }

    private static TelemetrySnapshot healthySnapshot() {
        TelemetrySnapshot s = new TelemetrySnapshot();
        s.root = true;
        s.telemetryValid = true;
        s.cap = 80;
        s.tempDeciC = 290;
        s.apTempDeciC = 340;
        s.vbatUv = 4_082_000L;
        s.usbOnline = true;
        s.limitEnabled = true;
        s.bypassForce = false;
        s.daemonAlive = true;
        s.heartbeatAgeSec = 5;
        s.verifyOk = true;
        s.compatLevel = SafetyManager.COMPAT_VERIFIED;
        s.conflictsCsv = "";
        return s;
    }

    public static void main(String[] args) {
        System.out.println("=== Edge Deck SafetyManager Unit Tests ===");

        // 1. Healthy baseline evaluation
        SafetyReport okRep = SafetyManager.evaluate(healthySnapshot());
        check("Healthy telemetry -> level OK", "OK".equals(okRep.level));
        check("Healthy telemetry -> safeFallback=false", !okRep.safeFallback);
        check("Healthy telemetry -> allows gaming preset", SafetyManager.canApplyPreset(okRep, "gaming").allowed);
        check("Healthy telemetry -> allows 80% limit", SafetyManager.canSetChargeLimit(okRep, 80).allowed);
        check("Healthy telemetry -> allows boost", SafetyManager.canSetPerfMode(okRep, "boost").allowed);

        // 2. Sensor failure / impossible values -> SAFE_FALLBACK
        TelemetrySnapshot badTemp = healthySnapshot();
        badTemp.tempDeciC = -9999;
        SafetyReport badTempRep = SafetyManager.evaluate(badTemp);
        check("Invalid temp -> CRITICAL & safeFallback", "CRITICAL".equals(badTempRep.level) && badTempRep.safeFallback);
        check("Invalid temp -> blocks gaming preset", !SafetyManager.canApplyPreset(badTempRep, "gaming").allowed);
        check("Invalid temp -> blocks 80% limit", !SafetyManager.canSetChargeLimit(badTempRep, 80).allowed);
        check("Invalid temp -> blocks power_path hold", !SafetyManager.canSetHoldMode(badTempRep, "power_path").allowed);
        check("Invalid temp -> allows travel rollback", SafetyManager.canApplyPreset(badTempRep, "travel").allowed);
        check("Invalid temp -> allows 100% limit restore", SafetyManager.canSetChargeLimit(badTempRep, 100).allowed);
        check("Invalid temp -> allows eco perf restore", SafetyManager.canSetPerfMode(badTempRep, "eco").allowed);

        TelemetrySnapshot badVbat = healthySnapshot();
        badVbat.vbatUv = 0L;
        check("Zero vbatUv -> sensors not sane", !SafetyManager.areSensorsPhysicallySane(badVbat));

        TelemetrySnapshot badCap = healthySnapshot();
        badCap.cap = 140;
        check("Out-of-range cap=140 -> safeFallback", SafetyManager.evaluate(badCap).safeFallback);

        // 3. No root -> CRITICAL safeFallback
        SafetyReport noRootRep = SafetyManager.evaluate(null);
        check("Null snapshot -> CRITICAL safeFallback", "CRITICAL".equals(noRootRep.level) && noRootRep.safeFallback);

        // 4. Thermal priority (>= 45 C hard override, >= 42 C / 52 C AP warn)
        TelemetrySnapshot hotBat = healthySnapshot();
        hotBat.tempDeciC = 450;
        SafetyReport hotRep = SafetyManager.evaluate(hotBat);
        check("Battery 45.0C -> thermalOverride & CRITICAL", hotRep.thermalOverride && "CRITICAL".equals(hotRep.level));
        check("Battery 45.0C -> blocks gaming preset", !SafetyManager.canApplyPreset(hotRep, "gaming").allowed);
        check("Battery 45.0C -> blocks boost perf", !SafetyManager.canSetPerfMode(hotRep, "boost").allowed);
        check("Battery 45.0C -> allows stream perf", SafetyManager.canSetPerfMode(hotRep, "stream").allowed);

        TelemetrySnapshot hotAp = healthySnapshot();
        hotAp.apTempDeciC = 530;
        SafetyReport apRep = SafetyManager.evaluate(hotAp);
        check("AP 53.0C -> thermalThrottled & WARN", apRep.thermalThrottled && "WARN".equals(apRep.level));
        check("AP 53.0C -> blocks boost", !SafetyManager.canSetPerfMode(apRep, "boost").allowed);

        // 5. Watchdog stale & conflicts & verify failure
        TelemetrySnapshot staleDaemon = healthySnapshot();
        staleDaemon.heartbeatAgeSec = 90;
        SafetyReport staleRep = SafetyManager.evaluate(staleDaemon);
        check("Heartbeat 90s while limit active -> watchdogStale & WARN", staleRep.watchdogStale && "WARN".equals(staleRep.level));

        TelemetrySnapshot conflicted = healthySnapshot();
        conflicted.conflictsCsv = "mod:acc,duraspeed:1";
        SafetyReport confRep = SafetyManager.evaluate(conflicted);
        check("Conflicts present -> WARN & reason contains CONFLICTS_DETECTED",
                "WARN".equals(confRep.level) && confRep.reason.contains("CONFLICTS_DETECTED"));

        // 6. Compatibility gating
        TelemetrySnapshot partial = healthySnapshot();
        partial.compatLevel = SafetyManager.COMPAT_PARTIAL;
        SafetyReport partialRep = SafetyManager.evaluate(partial);
        check("PARTIAL_COMPAT -> blocks MTK charge limit", !SafetyManager.canSetChargeLimit(partialRep, 80).allowed);

        TelemetrySnapshot unsupported = healthySnapshot();
        unsupported.compatLevel = SafetyManager.COMPAT_UNSUPPORTED;
        SafetyReport unsupRep = SafetyManager.evaluate(unsupported);
        check("UNSUPPORTED_READONLY -> safeFallback=true", unsupRep.safeFallback);

        // 7. Mock HAL read-after-write verification simulation
        MockHal failingHal = (node, val) -> !"current_cmd".equals(node);
        boolean writeOk = failingHal.writeAndVerify("current_cmd", "0 1");
        TelemetrySnapshot vFailSnap = healthySnapshot();
        vFailSnap.verifyOk = writeOk;
        vFailSnap.verifyErr = writeOk ? "" : "current_cmd: want=0 1, got=0 0";
        SafetyReport vFailRep = SafetyManager.evaluate(vFailSnap);
        check("Mock HAL write mismatch -> WARN & WRITE_VERIFY_FAILED",
                !vFailRep.verifyOk && "WARN".equals(vFailRep.level) && vFailRep.reason.contains("WRITE_VERIFY_FAILED"));

        // 8. Input sanitizers & security guards
        check("pingHost allows IPv4", "192.168.31.1".equals(SafetyManager.sanitizePingHost("192.168.31.1")));
        check("pingHost blocks leading dash flag injection", "".equals(SafetyManager.sanitizePingHost("-f")));
        check("pingHost blocks shell metacharacters", "".equals(SafetyManager.sanitizePingHost("1.1.1.1;rm -rf /")));
        check("pingHost blocks traversal dots", "".equals(SafetyManager.sanitizePingHost("a..b")));
        check("WebUrl allows index.html", SafetyManager.isAllowedWebUrl("file:///android_asset/index.html"));
        check("WebUrl blocks arbitrary external HTTPS", !SafetyManager.isAllowedWebUrl("https://evil.example/phish"));
        check("WebUrl blocks arbitrary local file", !SafetyManager.isAllowedWebUrl("file:///data/local/tmp/x.html"));
        check("jsonQuote escapes quotes and backslash", "\"a\\\"b\\\\c\"".equals(SafetyManager.jsonQuote("a\"b\\c")));
        check("Preset sanitizer rejects unknown", "".equals(SafetyManager.sanitizePreset("monitor; reboot")));
        check("Brightness clamped [1..255]", SafetyManager.clampBrightness(-5) == 1 && SafetyManager.clampBrightness(999) == 255);
        check("NightTemp clamped [2000..4500]", SafetyManager.clampNightTemp(500) == 2000 && SafetyManager.clampNightTemp(9000) == 4500);

        System.out.println("=== SUMMARY: passed=" + passed + " failed=" + failed + " ===");
        if (failed > 0) System.exit(1);
    }
}
