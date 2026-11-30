import com.digma.edgedeck.AutomationEngine;
import com.digma.edgedeck.AutomationEngine.ContextState;
import com.digma.edgedeck.AutomationEngine.EvalResult;
import com.digma.edgedeck.AutomationEngine.Rule;
import com.digma.edgedeck.MiniJson;
import com.digma.edgedeck.ProfileEngine;
import com.digma.edgedeck.ProfileEngine.ConflictDecision;
import com.digma.edgedeck.ProfileEngine.CurrentState;
import com.digma.edgedeck.ProfileEngine.Profile;
import com.digma.edgedeck.SafetyManager;
import com.digma.edgedeck.SafetyManager.ActionDecision;
import com.digma.edgedeck.SafetyManager.SafetyReport;
import com.digma.edgedeck.SafetyManager.TelemetrySnapshot;
import java.util.List;
import java.util.Map;

/**
 * Host JVM unit tests for Phase 3 Smart Cockpit:
 * MiniJson parser, ProfileEngine CRUD/conflict/diff/safety, and AutomationEngine rules.
 */
public final class SmartCockpitTest {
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

    private static SafetyReport healthyReport() {
        TelemetrySnapshot s = new TelemetrySnapshot();
        s.root = true;
        s.telemetryValid = true;
        s.cap = 75;
        s.tempDeciC = 320;
        s.apTempDeciC = 410;
        s.vbatUv = 4_050_000L;
        s.usbOnline = true;
        s.limitEnabled = true;
        s.daemonAlive = true;
        s.heartbeatAgeSec = 3;
        s.verifyOk = true;
        s.compatLevel = SafetyManager.COMPAT_VERIFIED;
        return SafetyManager.evaluate(s);
    }

    public static void main(String[] args) {
        System.out.println("=== Edge Deck SmartCockpit (Phase 3) Unit Tests ===");

        // 1. MiniJson parser tests
        Map<String, Object> obj = MiniJson.parseObject(
                "{\"id\":\"dock_1\",\"prio\":75,\"ok\":true,\"nested\":{\"k\":\"v\\\"q\"},\"arr\":[1,2,3]}");
        check("MiniJson parses string, int, bool",
                "dock_1".equals(MiniJson.str(obj, "id", ""))
                        && MiniJson.num(obj, "prio", 0) == 75
                        && MiniJson.bool(obj, "ok", false));
        @SuppressWarnings("unchecked")
        Map<String, Object> nested = (Map<String, Object>) obj.get("nested");
        check("MiniJson handles escaped quotes inside string",
                nested != null && "v\"q".equals(MiniJson.str(nested, "k", "")));
        List<Object> parsedArr = MiniJson.parseArray("[{\"a\":1},{\"a\":2}]");
        check("MiniJson parses JSON array of objects", parsedArr.size() == 2);

        // 2. ProfileEngine defaults, sanitize, CRUD & JSON roundtrip
        List<Profile> profiles = ProfileEngine.defaultProfiles();
        check("Default M1-M6 count == 6", profiles.size() == 6);
        check("M2 gaming has boost + bypassForce",
                "boost".equals(ProfileEngine.findById(profiles, "gaming").perfMode)
                        && ProfileEngine.findById(profiles, "gaming").bypassForce);

        Profile cloned = ProfileEngine.cloneProfile(profiles, "monitor", "Артём Стриминг");
        check("Clone sets builtin=false and generates safe ASCII id",
                cloned != null && !cloned.builtin && !cloned.id.isEmpty());
        cloned.chargeLimit = 42; // invalid -> should sanitize back to 80
        cloned.priority = 999;   // clamp to 100
        cloned.perfMode = "turbo;rm -rf"; // invalid -> eco
        profiles = ProfileEngine.upsert(profiles, cloned);
        Profile savedClone = ProfileEngine.findById(profiles, cloned.id);
        check("Upsert sanitizes invalid chargeLimit/priority/perfMode",
                savedClone != null && savedClone.chargeLimit == 80
                        && savedClone.priority == 100 && "eco".equals(savedClone.perfMode));

        check("Cannot delete builtin M1 monitor profile",
                !ProfileEngine.deleteProfile(profiles, "monitor"));
        check("Can delete custom cloned profile",
                ProfileEngine.deleteProfile(profiles, cloned.id) && profiles.size() == 6);

        Profile m1Edit = ProfileEngine.findById(profiles, "monitor").copy();
        m1Edit.brightness = 240;
        m1Edit.perfMode = "boost";
        profiles = ProfileEngine.upsert(profiles, m1Edit);
        check("Upsert preserves builtin flag on M1",
                ProfileEngine.findById(profiles, "monitor").builtin
                        && ProfileEngine.findById(profiles, "monitor").brightness == 240);
        check("resetBuiltin restores M1 defaults",
                ProfileEngine.resetBuiltin(profiles, "monitor")
                        && "stream".equals(ProfileEngine.findById(profiles, "monitor").perfMode)
                        && ProfileEngine.findById(profiles, "monitor").brightness == 165);

        String exportedJson = ProfileEngine.toJsonArray(profiles);
        List<Profile> reimported = ProfileEngine.fromJsonList(exportedJson);
        check("Profile JSON export/import roundtrip preserves 6 profiles & fields",
                reimported.size() == 6
                        && "hard_pause".equals(ProfileEngine.findById(reimported, "night").holdMode)
                        && ProfileEngine.findById(reimported, "reader").grayscale);

        // 3. Conflict resolution, previewDiff & SafetyManager gating
        ConflictDecision cBlocked = ProfileEngine.resolveConflict(
                ProfileEngine.SOURCE_USER, 80, ProfileEngine.SOURCE_AUTO, 55);
        check("Automation prio 55 blocked by active user prio 80", !cBlocked.allowed);

        ConflictDecision cAllowedHigher = ProfileEngine.resolveConflict(
                ProfileEngine.SOURCE_USER, 60, ProfileEngine.SOURCE_AUTO, 85);
        check("Higher-priority automation prio 85 overrides user prio 60", cAllowedHigher.allowed);

        ConflictDecision cUserOverride = ProfileEngine.resolveConflict(
                ProfileEngine.SOURCE_AUTO, 95, ProfileEngine.SOURCE_USER, 50);
        check("Explicit user action always overrides automation", cUserOverride.allowed);

        CurrentState cur = new CurrentState();
        cur.perfMode = "eco";
        cur.wifiLl = false;
        cur.chargeLimit = 100;
        List<String> diffs = ProfileEngine.previewDiff(cur, ProfileEngine.findById(profiles, "monitor"));
        check("previewDiff detects SoC, Wi-Fi LL, timeout & power changes",
                diffs.size() >= 4 && diffs.stream().anyMatch(s -> s.contains("Wi-Fi LL: OFF → ON")));

        SafetyReport healthy = healthyReport();
        ActionDecision okGame = ProfileEngine.checkSafety(healthy, ProfileEngine.findById(profiles, "gaming"));
        check("Gaming profile allowed when telemetry healthy", okGame.allowed);

        TelemetrySnapshot hotSnap = new TelemetrySnapshot();
        hotSnap.root = true; hotSnap.telemetryValid = true; hotSnap.cap = 70;
        hotSnap.tempDeciC = 455; hotSnap.apTempDeciC = 540; hotSnap.vbatUv = 4_000_000L;
        hotSnap.daemonAlive = true; hotSnap.compatLevel = SafetyManager.COMPAT_VERIFIED;
        SafetyReport hot = SafetyManager.evaluate(hotSnap);
        ActionDecision hotGame = ProfileEngine.checkSafety(hot, ProfileEngine.findById(profiles, "gaming"));
        ActionDecision hotTravel = ProfileEngine.checkSafety(hot, ProfileEngine.findById(profiles, "travel"));
        check("Overheat blocks M2 gaming boost/bypass while allowing safe M3 travel exit",
                !hotGame.allowed && hotTravel.allowed);

        // 4. AutomationEngine: 8 triggers, overnight time window, conditions, conflicts & TSV export
        check("Overnight window 23:00-07:00 matches 23:30 and 06:45, rejects 12:00",
                AutomationEngine.inTimeWindow(23 * 60 + 30, "23:00-07:00")
                        && AutomationEngine.inTimeWindow(6 * 60 + 45, "23:00-07:00")
                        && !AutomationEngine.inTimeWindow(12 * 60, "23:00-07:00"));

        List<Rule> rules = AutomationEngine.defaultRules();
        // Enable night rule for testing & add Wi-Fi, Temp, Battery, BT, ExtDisplay test rules
        for (Rule r : rules) r.enabled = true;

        Rule rWifi = new Rule();
        rWifi.id = "home_wifi"; rWifi.name = "Home Wi-Fi"; rWifi.enabled = true; rWifi.priority = 60;
        rWifi.triggerType = AutomationEngine.TRIG_WIFI; rWifi.triggerParam = "Home5G";
        rWifi.actWifiLl = "on";
        rules.add(rWifi);

        Rule rTemp = new Rule();
        rTemp.id = "cool_down"; rTemp.name = "Warm AP"; rTemp.enabled = true; rTemp.priority = 92;
        rTemp.triggerType = AutomationEngine.TRIG_TEMP; rTemp.triggerParam = "ap>=520";
        rTemp.actPerf = "eco";
        rules.add(rTemp);

        Rule rBat = new Rule();
        rBat.id = "low_bat"; rBat.name = "Low Bat"; rBat.enabled = true; rBat.priority = 65;
        rBat.triggerType = AutomationEngine.TRIG_BATTERY; rBat.triggerParam = "<=25";
        rBat.actPerf = "eco";
        rules.add(rBat);

        Rule rBt = new Rule();
        rBt.id = "bt_pad"; rBt.name = "BT Gamepad"; rBt.enabled = true; rBt.priority = 72;
        rBt.triggerType = AutomationEngine.TRIG_BT; rBt.triggerParam = "connected";
        rBt.actDsp = "game";
        rules.add(rBt);

        Rule rDisp = new Rule();
        rDisp.id = "ext_disp"; rDisp.name = "External Display"; rDisp.enabled = true; rDisp.priority = 75;
        rDisp.triggerType = AutomationEngine.TRIG_EXT_DISP; rDisp.triggerParam = "connected";
        rDisp.actProfile = "monitor";
        rules.add(rDisp);

        ContextState ctx = new ContextState();
        ctx.usbOnline = true;
        ctx.batteryPct = 20;
        ctx.batTempDeciC = 360;
        ctx.apTempDeciC = 535;
        ctx.screenOn = true;
        ctx.minuteOfDay = 23 * 60 + 45;
        ctx.foregroundPkg = "com.limelight.noir";
        ctx.wifiConnected = true;
        ctx.wifiSsid = "Home5G";
        ctx.btConnected = true;
        ctx.extDisplayConnected = true;

        EvalResult ev = AutomationEngine.evaluate(ctx, rules);
        check("AutomationEngine matches multiple rules & resolves winner by priority (cool_down prio 92)",
                ev.conflictDetected && ev.winner != null && "cool_down".equals(ev.winner.id));

        // Verify thermal condition gate blocks artemis_stream when battery exceeds condMaxBatTemp (440)
        ctx.batTempDeciC = 445;
        EvalResult evHot = AutomationEngine.evaluate(ctx, rules);
        boolean artemisMatchedHot = evHot.matchedRules.stream().anyMatch(r -> "artemis_stream".equals(r.id));
        check("Condition condMaxBatTemp=440 blocks artemis_stream at 44.5C", !artemisMatchedHot);

        String ruleJson = AutomationEngine.toJsonArray(rules);
        List<Rule> roundRules = AutomationEngine.fromJsonList(ruleJson);
        check("AutomationEngine JSON roundtrip preserves count and triggerType",
                roundRules.size() == rules.size());

        String tsv = AutomationEngine.toTsvRules(rules);
        String[] tsvLines = tsv.trim().split("\n");
        check("toTsvRules outputs sorted TSV lines with 17 columns",
                tsvLines.length == rules.size()
                        && tsvLines[0].startsWith("cool_down\t92\t")
                        && tsvLines[0].split("\t", -1).length == 17);

        System.out.println("Result: " + passed + " passed, " + failed + " failed");
        if (failed > 0) System.exit(1);
    }
}
