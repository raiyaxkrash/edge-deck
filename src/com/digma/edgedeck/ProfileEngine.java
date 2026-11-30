package com.digma.edgedeck;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * Phase 3 Smart Cockpit Profile Engine (pure Java, zero Android dependencies).
 * Manages M1-M6 & custom profiles, cloning, JSON import/export, priority conflict resolution,
 * change preview diffs, and safety-validated atomic application commands.
 */
public final class ProfileEngine {
    public static final String SOURCE_SAFETY = "safety";
    public static final String SOURCE_USER = "user";
    public static final String SOURCE_AUTO = "auto";

    public static final class Profile {
        public String id;
        public String name;
        public String code;
        public String desc;
        public boolean builtin;
        public int priority = 50;
        public String perfMode = "eco";     // eco, stream, boost
        public boolean wifiLl = false;
        public boolean stayOn = false;
        public int timeoutMs = 60000;       // 60000, 300000, 1800000
        public boolean autoBright = false;
        public int brightness = 165;        // 1..255
        public boolean nightLight = false;
        public int nightTemp = 2850;        // 2000..4500
        public boolean grayscale = false;
        public int dpi = 280;               // 240, 280
        public int chargeLimit = 80;        // 70, 75, 80, 85, 90, 100
        public String chargeSpeed = "gentle"; // gentle, fast
        public String holdMode = "power_path"; // power_path, hard_pause
        public boolean bypassForce = false;
        public String audioProfile = "off"; // off, voice, game, cinema, custom

        public Profile copy() {
            Profile p = new Profile();
            p.id = id; p.name = name; p.code = code; p.desc = desc;
            p.builtin = builtin; p.priority = priority; p.perfMode = perfMode;
            p.wifiLl = wifiLl; p.stayOn = stayOn; p.timeoutMs = timeoutMs;
            p.autoBright = autoBright; p.brightness = brightness;
            p.nightLight = nightLight; p.nightTemp = nightTemp;
            p.grayscale = grayscale; p.dpi = dpi;
            p.chargeLimit = chargeLimit; p.chargeSpeed = chargeSpeed;
            p.holdMode = holdMode; p.bypassForce = bypassForce;
            p.audioProfile = audioProfile;
            return p;
        }
    }

    public static final class ConflictDecision {
        public final boolean allowed;
        public final String reason;

        public ConflictDecision(boolean allowed, String reason) {
            this.allowed = allowed;
            this.reason = reason != null ? reason : "";
        }
    }

    public static final class CurrentState {
        public String preset = "";
        public String perfMode = "eco";
        public boolean wifiLl;
        public boolean stayOn;
        public int timeoutMs = 60000;
        public boolean autoBright;
        public int brightness = 128;
        public boolean nightLight;
        public int nightTemp = 2850;
        public boolean grayscale;
        public int dpi = 280;
        public int chargeLimit = 100;
        public String chargeSpeed = "fast";
        public String holdMode = "power_path";
        public boolean bypassForce;
        public String audioProfile = "off";
    }

    private ProfileEngine() {}

    public static List<Profile> defaultProfiles() {
        List<Profile> list = new ArrayList<>();

        Profile m1 = new Profile();
        m1.id = "monitor"; m1.name = "Второй экран"; m1.code = "M1";
        m1.desc = "30 мин · 65% · Wi-Fi LL · 80% от кабеля";
        m1.builtin = true; m1.priority = 60; m1.perfMode = "stream"; m1.wifiLl = true;
        m1.stayOn = true; m1.timeoutMs = 1800000; m1.autoBright = false; m1.brightness = 165;
        m1.nightLight = false; m1.nightTemp = 2850; m1.grayscale = false; m1.dpi = 280;
        m1.chargeLimit = 80; m1.chargeSpeed = "gentle"; m1.holdMode = "power_path";
        m1.bypassForce = false; m1.audioProfile = "off";
        list.add(m1);

        Profile m2 = new Profile();
        m2.id = "gaming"; m2.name = "Игры от розетки"; m2.code = "M2";
        m2.desc = "Boost CPU/GPU · DND · Bypass >=25%";
        m2.builtin = true; m2.priority = 70; m2.perfMode = "boost"; m2.wifiLl = true;
        m2.stayOn = true; m2.timeoutMs = 1800000; m2.autoBright = false; m2.brightness = 195;
        m2.nightLight = false; m2.nightTemp = 2850; m2.grayscale = false; m2.dpi = 280;
        m2.chargeLimit = 80; m2.chargeSpeed = "gentle"; m2.holdMode = "power_path";
        m2.bypassForce = true; m2.audioProfile = "game";
        list.add(m2);

        Profile m3 = new Profile();
        m3.id = "travel"; m3.name = "В дорогу"; m3.code = "M3";
        m3.desc = "100% PD · автояркость · сток";
        m3.builtin = true; m3.priority = 50; m3.perfMode = "eco"; m3.wifiLl = false;
        m3.stayOn = false; m3.timeoutMs = 60000; m3.autoBright = true; m3.brightness = 128;
        m3.nightLight = false; m3.nightTemp = 2850; m3.grayscale = false; m3.dpi = 280;
        m3.chargeLimit = 100; m3.chargeSpeed = "fast"; m3.holdMode = "power_path";
        m3.bypassForce = false; m3.audioProfile = "off";
        list.add(m3);

        Profile m4 = new Profile();
        m4.id = "media"; m4.name = "YouTube / Видео"; m4.code = "M4";
        m4.desc = "5 мин · тёплый · голос +";
        m4.builtin = true; m4.priority = 55; m4.perfMode = "stream"; m4.wifiLl = false;
        m4.stayOn = false; m4.timeoutMs = 300000; m4.autoBright = false; m4.brightness = 145;
        m4.nightLight = true; m4.nightTemp = 3100; m4.grayscale = false; m4.dpi = 280;
        m4.chargeLimit = 80; m4.chargeSpeed = "gentle"; m4.holdMode = "power_path";
        m4.bypassForce = false; m4.audioProfile = "voice";
        list.add(m4);

        Profile m5 = new Profile();
        m5.id = "night"; m5.name = "Ночь у розетки"; m5.code = "M5";
        m5.desc = "Мин. свет · пауза 0 1";
        m5.builtin = true; m5.priority = 65; m5.perfMode = "eco"; m5.wifiLl = false;
        m5.stayOn = false; m5.timeoutMs = 60000; m5.autoBright = false; m5.brightness = 50;
        m5.nightLight = true; m5.nightTemp = 2600; m5.grayscale = false; m5.dpi = 280;
        m5.chargeLimit = 80; m5.chargeSpeed = "gentle"; m5.holdMode = "hard_pause";
        m5.bypassForce = false; m5.audioProfile = "off";
        list.add(m5);

        Profile m6 = new Profile();
        m6.id = "reader"; m6.name = "Читалка"; m6.code = "M6";
        m6.desc = "ЧБ · 2600K · Эко SoC";
        m6.builtin = true; m6.priority = 55; m6.perfMode = "eco"; m6.wifiLl = false;
        m6.stayOn = false; m6.timeoutMs = 300000; m6.autoBright = false; m6.brightness = 75;
        m6.nightLight = true; m6.nightTemp = 2600; m6.grayscale = true; m6.dpi = 280;
        m6.chargeLimit = 80; m6.chargeSpeed = "gentle"; m6.holdMode = "power_path";
        m6.bypassForce = false; m6.audioProfile = "off";
        list.add(m6);

        return list;
    }

    public static Profile sanitize(Profile raw) {
        if (raw == null) return null;
        Profile p = raw.copy();
        p.id = sanitizeId(p.id);
        if (p.id.isEmpty()) p.id = "custom_" + Math.abs((p.name != null ? p.name : "p").hashCode() % 10000);
        p.name = cleanText(p.name, p.id, 32);
        p.code = cleanText(p.code, p.builtin ? p.id.substring(0, Math.min(2, p.id.length())).toUpperCase() : "USR", 6);
        p.desc = cleanText(p.desc, "Пользовательский профиль", 72);
        p.priority = Math.max(1, Math.min(100, p.priority));
        String pm = SafetyManager.sanitizePerfMode(p.perfMode);
        p.perfMode = pm.isEmpty() ? "eco" : pm;
        p.timeoutMs = SafetyManager.isValidScreenTimeout(p.timeoutMs) ? p.timeoutMs : 60000;
        p.brightness = SafetyManager.clampBrightness(p.brightness);
        p.nightTemp = SafetyManager.clampNightTemp(p.nightTemp);
        p.dpi = SafetyManager.isValidDpi(p.dpi) ? p.dpi : 280;
        p.chargeLimit = SafetyManager.isValidChargeLimit(p.chargeLimit) ? p.chargeLimit : 80;
        p.chargeSpeed = "fast".equals(p.chargeSpeed) ? "fast" : "gentle";
        p.holdMode = "hard_pause".equals(p.holdMode) ? "hard_pause" : "power_path";
        String ap = SafetyManager.sanitizeAudioProfile(p.audioProfile);
        p.audioProfile = ap.isEmpty() ? "off" : ap;
        return p;
    }

    public static Profile findById(List<Profile> list, String id) {
        if (list == null || id == null) return null;
        for (Profile p : list) {
            if (id.equals(p.id)) return p;
        }
        return null;
    }

    public static List<Profile> upsert(List<Profile> existing, Profile raw) {
        List<Profile> out = existing != null ? new ArrayList<>(existing) : defaultProfiles();
        Profile clean = sanitize(raw);
        if (clean == null) return out;
        for (int i = 0; i < out.size(); i++) {
            if (out.get(i).id.equals(clean.id)) {
                clean.builtin = out.get(i).builtin;
                out.set(i, clean);
                return out;
            }
        }
        clean.builtin = false;
        out.add(clean);
        return out;
    }

    public static Profile cloneProfile(List<Profile> existing, String sourceId, String newName) {
        Profile src = findById(existing, sourceId);
        if (src == null) return null;
        Profile cl = src.copy();
        cl.builtin = false;
        String baseSlug = sanitizeId(newName);
        if (baseSlug.isEmpty()) baseSlug = src.id + "_copy";
        String candidate = baseSlug;
        int n = 2;
        while (findById(existing, candidate) != null) {
            candidate = baseSlug + "_" + n++;
        }
        cl.id = candidate;
        cl.name = cleanText(newName, src.name + " (копия)", 32);
        cl.code = "C" + Math.max(1, (existing != null ? existing.size() - 5 : 1));
        return sanitize(cl);
    }

    public static boolean deleteProfile(List<Profile> list, String id) {
        if (list == null || id == null) return false;
        for (int i = 0; i < list.size(); i++) {
            if (id.equals(list.get(i).id)) {
                if (list.get(i).builtin) return false;
                list.remove(i);
                return true;
            }
        }
        return false;
    }

    public static boolean resetBuiltin(List<Profile> list, String id) {
        if (list == null || id == null) return false;
        Profile def = findById(defaultProfiles(), id);
        if (def == null) return false;
        for (int i = 0; i < list.size(); i++) {
            if (id.equals(list.get(i).id)) {
                list.set(i, def);
                return true;
            }
        }
        return false;
    }

    public static ConflictDecision resolveConflict(String activeSource, int activePrio, String incomingSource, int incomingPrio) {
        if (SOURCE_SAFETY.equals(incomingSource)) {
            return new ConflictDecision(true, "");
        }
        if (SOURCE_USER.equals(incomingSource)) {
            return new ConflictDecision(true, "");
        }
        // Incoming is automation: respect higher-priority manual/active locks
        if (SOURCE_USER.equals(activeSource) && incomingPrio < activePrio) {
            return new ConflictDecision(false, "Активный профиль пользователя имеет более высокий приоритет (" + activePrio + " > " + incomingPrio + ")");
        }
        if (SOURCE_AUTO.equals(activeSource) && incomingPrio < activePrio) {
            return new ConflictDecision(false, "Конфликт правил: текущий приоритет выше (" + activePrio + " > " + incomingPrio + ")");
        }
        return new ConflictDecision(true, "");
    }

    public static List<String> previewDiff(CurrentState cur, Profile target) {
        List<String> diffs = new ArrayList<>();
        if (cur == null || target == null) return diffs;
        if (!target.perfMode.equals(cur.perfMode)) {
            diffs.add("SoC: " + cur.perfMode + " → " + target.perfMode);
        }
        if (target.wifiLl != cur.wifiLl) {
            diffs.add("Wi-Fi LL: " + (cur.wifiLl ? "ON" : "OFF") + " → " + (target.wifiLl ? "ON" : "OFF"));
        }
        if (target.timeoutMs != cur.timeoutMs) {
            diffs.add("Таймаут: " + (cur.timeoutMs / 60000) + " мин → " + (target.timeoutMs / 60000) + " мин");
        }
        if (target.autoBright != cur.autoBright || (!target.autoBright && Math.abs(target.brightness - cur.brightness) >= 4)) {
            String from = cur.autoBright ? "Авто" : (Math.round(cur.brightness * 100.0 / 255.0) + "%");
            String to = target.autoBright ? "Авто" : (Math.round(target.brightness * 100.0 / 255.0) + "%");
            diffs.add("Яркость: " + from + " → " + to);
        }
        if (target.nightLight != cur.nightLight || (target.nightLight && target.nightTemp != cur.nightTemp)) {
            diffs.add("Ночной свет: " + (cur.nightLight ? cur.nightTemp + "K" : "Выкл")
                    + " → " + (target.nightLight ? target.nightTemp + "K" : "Выкл"));
        }
        if (target.grayscale != cur.grayscale) {
            diffs.add("ЧБ: " + (cur.grayscale ? "ON" : "OFF") + " → " + (target.grayscale ? "ON" : "OFF"));
        }
        if (target.dpi != cur.dpi) {
            diffs.add("DPI: " + cur.dpi + " → " + target.dpi);
        }
        if (target.bypassForce != cur.bypassForce || target.chargeLimit != cur.chargeLimit
                || !target.holdMode.equals(cur.holdMode) || !target.chargeSpeed.equals(cur.chargeSpeed)) {
            String fromPwr = cur.bypassForce ? "Bypass>=25%" : (cur.chargeLimit == 100 ? "100%" : (cur.chargeLimit + "% " + cur.holdMode));
            String toPwr = target.bypassForce ? "Bypass>=25%" : (target.chargeLimit == 100 ? "100%" : (target.chargeLimit + "% " + target.holdMode));
            diffs.add("Питание: " + fromPwr + " (" + cur.chargeSpeed + ") → " + toPwr + " (" + target.chargeSpeed + ")");
        }
        if (!target.audioProfile.equals(cur.audioProfile)) {
            diffs.add("Звук DSP: " + cur.audioProfile + " → " + target.audioProfile);
        }
        if (diffs.isEmpty()) {
            diffs.add("Все параметры уже соответствуют профилю");
        }
        return diffs;
    }

    public static SafetyManager.ActionDecision checkSafety(SafetyManager.SafetyReport report, Profile p) {
        if (p == null) return new SafetyManager.ActionDecision(false, "Профиль не найден");
        // Travel-equivalent (eco + 100% + no boost + no bypass) is always allowed as safe fallback
        boolean isSafeExit = "eco".equals(p.perfMode) && p.chargeLimit == 100 && !p.bypassForce;
        if (isSafeExit) return new SafetyManager.ActionDecision(true, "");

        if (report == null || report.safeFallback) {
            return new SafetyManager.ActionDecision(false, "Безопасный режим: недостоверные датчики или несовместимый HAL");
        }
        if ("boost".equals(p.perfMode) && (report.thermalOverride || report.thermalThrottled)) {
            return new SafetyManager.ActionDecision(false, "Термозащита: Boost заблокирован при нагреве (AP >= 52°C / BAT >= 42°C)");
        }
        if (p.bypassForce && report.thermalOverride) {
            return new SafetyManager.ActionDecision(false, "Термозащита: батарея >= 45°C");
        }
        return new SafetyManager.ActionDecision(true, "");
    }

    public static String toJsonArray(List<Profile> list) {
        StringBuilder sb = new StringBuilder();
        sb.append('[');
        if (list != null) {
            for (int i = 0; i < list.size(); i++) {
                if (i > 0) sb.append(',');
                sb.append(toJson(list.get(i)));
            }
        }
        sb.append(']');
        return sb.toString();
    }

    public static String toJson(Profile p) {
        return "{"
                + "\"id\":" + SafetyManager.jsonQuote(p.id)
                + ",\"name\":" + SafetyManager.jsonQuote(p.name)
                + ",\"code\":" + SafetyManager.jsonQuote(p.code)
                + ",\"desc\":" + SafetyManager.jsonQuote(p.desc)
                + ",\"builtin\":" + (p.builtin ? "true" : "false")
                + ",\"priority\":" + p.priority
                + ",\"perfMode\":" + SafetyManager.jsonQuote(p.perfMode)
                + ",\"wifiLl\":" + p.wifiLl
                + ",\"stayOn\":" + p.stayOn
                + ",\"timeoutMs\":" + p.timeoutMs
                + ",\"autoBright\":" + p.autoBright
                + ",\"brightness\":" + p.brightness
                + ",\"nightLight\":" + p.nightLight
                + ",\"nightTemp\":" + p.nightTemp
                + ",\"grayscale\":" + p.grayscale
                + ",\"dpi\":" + p.dpi
                + ",\"chargeLimit\":" + p.chargeLimit
                + ",\"chargeSpeed\":" + SafetyManager.jsonQuote(p.chargeSpeed)
                + ",\"holdMode\":" + SafetyManager.jsonQuote(p.holdMode)
                + ",\"bypassForce\":" + p.bypassForce
                + ",\"audioProfile\":" + SafetyManager.jsonQuote(p.audioProfile)
                + "}";
    }

    @SuppressWarnings("unchecked")
    public static List<Profile> fromJsonList(String json) {
        List<Object> arr = MiniJson.parseArray(json);
        List<Profile> out = new ArrayList<>();
        for (Object item : arr) {
            if (item instanceof Map) {
                Profile p = profileFromMap((Map<String, Object>) item);
                if (p != null) out.add(p);
            }
        }
        return out;
    }

    public static Profile fromJsonObject(String json) {
        return profileFromMap(MiniJson.parseObject(json));
    }

    private static Profile profileFromMap(Map<String, Object> m) {
        if (m == null) return null;
        Profile p = new Profile();
        p.id = MiniJson.str(m, "id", "");
        p.name = MiniJson.str(m, "name", "Профиль");
        p.code = MiniJson.str(m, "code", "USR");
        p.desc = MiniJson.str(m, "desc", "");
        p.builtin = MiniJson.bool(m, "builtin", false);
        p.priority = MiniJson.num(m, "priority", 50);
        p.perfMode = MiniJson.str(m, "perfMode", "eco");
        p.wifiLl = MiniJson.bool(m, "wifiLl", false);
        p.stayOn = MiniJson.bool(m, "stayOn", false);
        p.timeoutMs = MiniJson.num(m, "timeoutMs", 60000);
        p.autoBright = MiniJson.bool(m, "autoBright", false);
        p.brightness = MiniJson.num(m, "brightness", 165);
        p.nightLight = MiniJson.bool(m, "nightLight", false);
        p.nightTemp = MiniJson.num(m, "nightTemp", 2850);
        p.grayscale = MiniJson.bool(m, "grayscale", false);
        p.dpi = MiniJson.num(m, "dpi", 280);
        p.chargeLimit = MiniJson.num(m, "chargeLimit", 80);
        p.chargeSpeed = MiniJson.str(m, "chargeSpeed", "gentle");
        p.holdMode = MiniJson.str(m, "holdMode", "power_path");
        p.bypassForce = MiniJson.bool(m, "bypassForce", false);
        p.audioProfile = MiniJson.str(m, "audioProfile", "off");
        return sanitize(p);
    }

    private static String sanitizeId(String s) {
        if (s == null) return "";
        return s.trim().toLowerCase().replaceAll("[^a-z0-9_-]", "_").replaceAll("^_+|_+$", "");
    }

    private static String cleanText(String s, String def, int maxLen) {
        String t = (s == null ? "" : s).replaceAll("[\\r\\n\\t|]", " ").trim();
        if (t.isEmpty()) t = def;
        return t.length() > maxLen ? t.substring(0, maxLen) : t;
    }
}
