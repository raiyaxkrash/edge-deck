package com.digma.edgedeck;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;

/**
 * Phase 3 Automation Engine: TRIGGER -> CONDITIONS -> ACTIONS (pure Java, zero Android deps).
 */
public final class AutomationEngine {
    public static final String TRIG_POWER = "POWER";                 // plug | unplug
    public static final String TRIG_APP = "APP_LAUNCH";              // packageName
    public static final String TRIG_WIFI = "WIFI_SSID";              // ssid or connected/disconnected
    public static final String TRIG_TEMP = "TEMP";                   // bat>=420 | ap>=520 | bat<=350
    public static final String TRIG_BATTERY = "BATTERY_PCT";         // <=25 | >=80
    public static final String TRIG_TIME = "TIME_OF_DAY";            // HH:MM-HH:MM
    public static final String TRIG_BT = "BLUETOOTH";                // connected | disconnected
    public static final String TRIG_EXT_DISP = "EXTERNAL_DISPLAY";   // connected | disconnected

    public static final class Rule {
        public String id = "";
        public String name = "";
        public boolean enabled = true;
        public int priority = 50; // 1..100

        // TRIGGER
        public String triggerType = TRIG_POWER;
        public String triggerParam = "plug";

        // CONDITIONS
        public String condUsb = "any";       // any | plugged | unplugged
        public int condBatMin = 0;
        public int condBatMax = 100;
        public int condMaxBatTemp = 450;     // block above this tenth-C
        public String condScreen = "any";    // any | on | off
        public String condTime = "";         // optional HH:MM-HH:MM

        // ACTIONS
        public String actProfile = "";       // profileId or ""
        public String actPerf = "";          // eco|stream|boost or ""
        public String actWifiLl = "";        // on|off or ""
        public String actDsp = "";           // off|voice|game|cinema|custom or ""
        public int actChargeLimit = -1;      // -1 or 70..100
        public String actLaunchPkg = "";     // optional safe pkg
        public String actNotify = "";        // optional message
    }

    public static final class ContextState {
        public boolean usbOnline;
        public int batteryPct = 50;
        public int batTempDeciC = 300;
        public int apTempDeciC = 350;
        public boolean screenOn = true;
        public int minuteOfDay = 720; // 0..1439
        public String foregroundPkg = "";
        public String wifiSsid = "";
        public boolean wifiConnected;
        public boolean btConnected;
        public boolean extDisplayConnected;
    }

    public static final class EvalResult {
        public final List<Rule> matchedRules = new ArrayList<>();
        public Rule winner;
        public boolean conflictDetected;
        public String summary = "";
    }

    private AutomationEngine() {}

    public static List<Rule> defaultRules() {
        List<Rule> list = new ArrayList<>();

        Rule r1 = new Rule();
        r1.id = "artemis_stream";
        r1.name = "Artemis → Wi-Fi LL + Stream";
        r1.enabled = true;
        r1.priority = 70;
        r1.triggerType = TRIG_APP;
        r1.triggerParam = "com.limelight.noir";
        r1.condScreen = "on";
        r1.condMaxBatTemp = 440;
        r1.actPerf = "stream";
        r1.actWifiLl = "on";
        list.add(r1);

        Rule r2 = new Rule();
        r2.id = "night_schedule";
        r2.name = "Ночь 23:00–07:00 → Профиль M5";
        r2.enabled = false;
        r2.priority = 55;
        r2.triggerType = TRIG_TIME;
        r2.triggerParam = "23:00-07:00";
        r2.condUsb = "plugged";
        r2.actProfile = "night";
        r2.actNotify = "Включён ночной профиль M5 (пауза 80%)";
        list.add(r2);

        Rule r3 = new Rule();
        r3.id = "dock_ext_display";
        r3.name = "Внешний дисплей → Монитор M1";
        r3.enabled = false;
        r3.priority = 65;
        r3.triggerType = TRIG_EXT_DISP;
        r3.triggerParam = "connected";
        r3.actProfile = "monitor";
        list.add(r3);

        return list;
    }

    public static Rule sanitize(Rule raw) {
        if (raw == null) return null;
        Rule r = new Rule();
        r.id = cleanId(raw.id);
        if (r.id.isEmpty()) r.id = "rule_" + Math.abs((raw.name != null ? raw.name : "r").hashCode() % 10000);
        r.name = cleanText(raw.name, r.id, 48);
        r.enabled = raw.enabled;
        r.priority = Math.max(1, Math.min(100, raw.priority));
        r.triggerType = normalizeTriggerType(raw.triggerType);
        r.triggerParam = cleanText(raw.triggerParam, "", 64);
        r.condUsb = ("plugged".equals(raw.condUsb) || "unplugged".equals(raw.condUsb)) ? raw.condUsb : "any";
        r.condBatMin = Math.max(0, Math.min(100, raw.condBatMin));
        r.condBatMax = Math.max(r.condBatMin, Math.min(100, raw.condBatMax));
        r.condMaxBatTemp = Math.max(350, Math.min(450, raw.condMaxBatTemp));
        r.condScreen = ("on".equals(raw.condScreen) || "off".equals(raw.condScreen)) ? raw.condScreen : "any";
        r.condTime = cleanText(raw.condTime, "", 16);
        r.actProfile = cleanId(raw.actProfile);
        r.actPerf = SafetyManager.sanitizePerfMode(raw.actPerf);
        r.actWifiLl = ("on".equals(raw.actWifiLl) || "off".equals(raw.actWifiLl)) ? raw.actWifiLl : "";
        r.actDsp = SafetyManager.sanitizeAudioProfile(raw.actDsp);
        r.actChargeLimit = SafetyManager.isValidChargeLimit(raw.actChargeLimit) ? raw.actChargeLimit : -1;
        r.actLaunchPkg = cleanPkg(raw.actLaunchPkg);
        r.actNotify = cleanText(raw.actNotify, "", 96);
        return r;
    }

    public static EvalResult evaluate(ContextState ctx, List<Rule> rules) {
        EvalResult res = new EvalResult();
        if (ctx == null || rules == null) return res;

        for (Rule r : rules) {
            if (!r.enabled) continue;
            if (matchesTrigger(ctx, r) && matchesConditions(ctx, r)) {
                res.matchedRules.add(r);
            }
        }
        Collections.sort(res.matchedRules, (a, b) -> Integer.compare(b.priority, a.priority));
        if (!res.matchedRules.isEmpty()) {
            res.winner = res.matchedRules.get(0);
            res.conflictDetected = res.matchedRules.size() > 1;
            res.summary = "Сработало: " + res.winner.name + " (prio=" + res.winner.priority + ")"
                    + (res.conflictDetected ? " · подавлено правил: " + (res.matchedRules.size() - 1) : "");
        } else {
            res.summary = "Ни одно правило не подходит под текущее состояние";
        }
        return res;
    }

    public static boolean matchesTrigger(ContextState ctx, Rule r) {
        String tp = r.triggerParam != null ? r.triggerParam.trim() : "";
        switch (r.triggerType) {
            case TRIG_POWER:
                return "unplug".equals(tp) ? !ctx.usbOnline : ctx.usbOnline;
            case TRIG_APP:
                return !tp.isEmpty() && tp.equals(ctx.foregroundPkg);
            case TRIG_WIFI:
                if ("disconnected".equals(tp)) return !ctx.wifiConnected;
                if ("connected".equals(tp) || tp.isEmpty()) return ctx.wifiConnected;
                return ctx.wifiConnected && tp.equals(ctx.wifiSsid);
            case TRIG_TEMP:
                return evalTempExpr(ctx, tp);
            case TRIG_BATTERY:
                return evalCmpExpr(ctx.batteryPct, tp);
            case TRIG_TIME:
                return inTimeWindow(ctx.minuteOfDay, tp);
            case TRIG_BT:
                return "disconnected".equals(tp) ? !ctx.btConnected : ctx.btConnected;
            case TRIG_EXT_DISP:
                return "disconnected".equals(tp) ? !ctx.extDisplayConnected : ctx.extDisplayConnected;
            default:
                return false;
        }
    }

    public static boolean matchesConditions(ContextState ctx, Rule r) {
        if ("plugged".equals(r.condUsb) && !ctx.usbOnline) return false;
        if ("unplugged".equals(r.condUsb) && ctx.usbOnline) return false;
        if (ctx.batteryPct < r.condBatMin || ctx.batteryPct > r.condBatMax) return false;
        if (ctx.batTempDeciC > r.condMaxBatTemp) return false;
        if ("on".equals(r.condScreen) && !ctx.screenOn) return false;
        if ("off".equals(r.condScreen) && ctx.screenOn) return false;
        if (r.condTime != null && !r.condTime.isEmpty() && !inTimeWindow(ctx.minuteOfDay, r.condTime)) return false;
        return true;
    }

    public static boolean inTimeWindow(int minuteOfDay, String window) {
        if (window == null || !window.contains("-")) return false;
        String[] parts = window.trim().split("-", 2);
        int s = parseHm(parts[0]);
        int e = parseHm(parts[1]);
        if (s < 0 || e < 0) return false;
        if (s <= e) {
            return minuteOfDay >= s && minuteOfDay <= e;
        }
        // Overnight window e.g. 23:00-07:00
        return minuteOfDay >= s || minuteOfDay <= e;
    }

    private static boolean evalTempExpr(ContextState ctx, String expr) {
        if (expr.isEmpty()) return false;
        int val = ctx.batTempDeciC;
        String cmp = expr;
        if (expr.startsWith("ap")) {
            val = ctx.apTempDeciC;
            cmp = expr.substring(2);
        } else if (expr.startsWith("bat")) {
            val = ctx.batTempDeciC;
            cmp = expr.substring(3);
        }
        return evalCmpExpr(val, cmp);
    }

    private static boolean evalCmpExpr(int actual, String cmp) {
        if (cmp.startsWith(">=")) return actual >= parseInt(cmp.substring(2), Integer.MAX_VALUE);
        if (cmp.startsWith("<=")) return actual <= parseInt(cmp.substring(2), Integer.MIN_VALUE);
        if (cmp.startsWith(">"))  return actual > parseInt(cmp.substring(1), Integer.MAX_VALUE);
        if (cmp.startsWith("<"))  return actual < parseInt(cmp.substring(1), Integer.MIN_VALUE);
        return actual == parseInt(cmp, Integer.MIN_VALUE);
    }

    /**
     * Compiles enabled rules to flat tab-delimited lines for zero-JVM-overhead daemon evaluation.
     */
    public static String toTsvRules(List<Rule> rules) {
        StringBuilder sb = new StringBuilder();
        if (rules == null) return "";
        List<Rule> sorted = new ArrayList<>();
        for (Rule r : rules) if (r.enabled) sorted.add(r);
        Collections.sort(sorted, (a, b) -> Integer.compare(b.priority, a.priority));
        for (Rule r : sorted) {
            sb.append(r.id).append('\t')
              .append(r.priority).append('\t')
              .append(r.triggerType).append('\t')
              .append(r.triggerParam).append('\t')
              .append(r.condUsb).append('\t')
              .append(r.condBatMin).append('\t')
              .append(r.condBatMax).append('\t')
              .append(r.condMaxBatTemp).append('\t')
              .append(r.condScreen).append('\t')
              .append(r.condTime).append('\t')
              .append(r.actProfile).append('\t')
              .append(r.actPerf).append('\t')
              .append(r.actWifiLl).append('\t')
              .append(r.actDsp).append('\t')
              .append(r.actChargeLimit).append('\t')
              .append(r.actLaunchPkg).append('\t')
              .append(r.actNotify).append('\n');
        }
        return sb.toString();
    }

    public static String toJsonArray(List<Rule> list) {
        StringBuilder sb = new StringBuilder("[");
        if (list != null) {
            for (int i = 0; i < list.size(); i++) {
                if (i > 0) sb.append(',');
                sb.append(toJson(list.get(i)));
            }
        }
        sb.append(']');
        return sb.toString();
    }

    public static String toJson(Rule r) {
        return "{"
                + "\"id\":" + SafetyManager.jsonQuote(r.id)
                + ",\"name\":" + SafetyManager.jsonQuote(r.name)
                + ",\"enabled\":" + r.enabled
                + ",\"priority\":" + r.priority
                + ",\"triggerType\":" + SafetyManager.jsonQuote(r.triggerType)
                + ",\"triggerParam\":" + SafetyManager.jsonQuote(r.triggerParam)
                + ",\"condUsb\":" + SafetyManager.jsonQuote(r.condUsb)
                + ",\"condBatMin\":" + r.condBatMin
                + ",\"condBatMax\":" + r.condBatMax
                + ",\"condMaxBatTemp\":" + r.condMaxBatTemp
                + ",\"condScreen\":" + SafetyManager.jsonQuote(r.condScreen)
                + ",\"condTime\":" + SafetyManager.jsonQuote(r.condTime)
                + ",\"actProfile\":" + SafetyManager.jsonQuote(r.actProfile)
                + ",\"actPerf\":" + SafetyManager.jsonQuote(r.actPerf)
                + ",\"actWifiLl\":" + SafetyManager.jsonQuote(r.actWifiLl)
                + ",\"actDsp\":" + SafetyManager.jsonQuote(r.actDsp)
                + ",\"actChargeLimit\":" + r.actChargeLimit
                + ",\"actLaunchPkg\":" + SafetyManager.jsonQuote(r.actLaunchPkg)
                + ",\"actNotify\":" + SafetyManager.jsonQuote(r.actNotify)
                + "}";
    }

    @SuppressWarnings("unchecked")
    public static List<Rule> fromJsonList(String json) {
        List<Object> arr = MiniJson.parseArray(json);
        List<Rule> out = new ArrayList<>();
        for (Object item : arr) {
            if (item instanceof Map) {
                Rule r = ruleFromMap((Map<String, Object>) item);
                if (r != null) out.add(r);
            }
        }
        return out;
    }

    public static Rule fromJsonObject(String json) {
        return ruleFromMap(MiniJson.parseObject(json));
    }

    private static Rule ruleFromMap(Map<String, Object> m) {
        if (m == null) return null;
        Rule r = new Rule();
        r.id = MiniJson.str(m, "id", "");
        r.name = MiniJson.str(m, "name", "Правило");
        r.enabled = MiniJson.bool(m, "enabled", true);
        r.priority = MiniJson.num(m, "priority", 50);
        r.triggerType = MiniJson.str(m, "triggerType", TRIG_POWER);
        r.triggerParam = MiniJson.str(m, "triggerParam", "plug");
        r.condUsb = MiniJson.str(m, "condUsb", "any");
        r.condBatMin = MiniJson.num(m, "condBatMin", 0);
        r.condBatMax = MiniJson.num(m, "condBatMax", 100);
        r.condMaxBatTemp = MiniJson.num(m, "condMaxBatTemp", 450);
        r.condScreen = MiniJson.str(m, "condScreen", "any");
        r.condTime = MiniJson.str(m, "condTime", "");
        r.actProfile = MiniJson.str(m, "actProfile", "");
        r.actPerf = MiniJson.str(m, "actPerf", "");
        r.actWifiLl = MiniJson.str(m, "actWifiLl", "");
        r.actDsp = MiniJson.str(m, "actDsp", "");
        r.actChargeLimit = MiniJson.num(m, "actChargeLimit", -1);
        r.actLaunchPkg = MiniJson.str(m, "actLaunchPkg", "");
        r.actNotify = MiniJson.str(m, "actNotify", "");
        return sanitize(r);
    }

    private static String normalizeTriggerType(String t) {
        if (t == null) return TRIG_POWER;
        switch (t) {
            case TRIG_POWER: case TRIG_APP: case TRIG_WIFI: case TRIG_TEMP:
            case TRIG_BATTERY: case TRIG_TIME: case TRIG_BT: case TRIG_EXT_DISP:
                return t;
            default:
                return TRIG_POWER;
        }
    }

    private static int parseHm(String hm) {
        try {
            String[] p = hm.trim().split(":");
            int h = Integer.parseInt(p[0]);
            int m = Integer.parseInt(p[1]);
            if (h < 0 || h > 23 || m < 0 || m > 59) return -1;
            return h * 60 + m;
        } catch (Exception e) {
            return -1;
        }
    }

    private static int parseInt(String s, int def) {
        try { return Integer.parseInt(s.trim()); } catch (Exception e) { return def; }
    }

    private static String cleanId(String s) {
        if (s == null) return "";
        return s.trim().toLowerCase().replaceAll("[^a-z0-9_-]", "_").replaceAll("^_+|_+$", "");
    }

    private static String cleanPkg(String s) {
        if (s == null) return "";
        String c = s.trim().replaceAll("[^a-zA-Z0-9._]", "");
        return c.contains(".") ? c : "";
    }

    private static String cleanText(String s, String def, int maxLen) {
        String t = (s == null ? "" : s).replaceAll("[\\r\\n\\t|]", " ").trim();
        if (t.isEmpty()) t = def;
        return t.length() > maxLen ? t.substring(0, maxLen) : t;
    }
}
