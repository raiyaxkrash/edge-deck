package com.digma.edgedeck;

/**
 * Centralized Phase 1 Safety Manager (zero Android dependencies for host JVM testing).
 * Enforces sensor sanity checks, safe fallback on telemetry failure, thermal priority,
 * compatibility gating, conflict reporting, and strict input sanitization.
 */
public final class SafetyManager {
    public static final int MIN_VALID_CAP = 0;
    public static final int MAX_VALID_CAP = 100;
    public static final int MIN_VALID_TEMP_DECI_C = -100;  // -10.0 C
    public static final int MAX_VALID_TEMP_DECI_C = 850;   //  85.0 C
    public static final int THERMAL_WARN_BAT_DECI_C = 420; //  42.0 C
    public static final int THERMAL_HARD_PAUSE_BAT_DECI_C = 450; // 45.0 C
    public static final int THERMAL_WARN_AP_DECI_C = 520;  //  52.0 C
    public static final long MIN_VALID_VBAT_UV = 2_500_000L;
    public static final long MAX_VALID_VBAT_UV = 4_700_000L;
    public static final int DAEMON_STALE_AGE_SEC = 45;

    public static final String COMPAT_VERIFIED = "SUPPORTED_VERIFIED";
    public static final String COMPAT_PARTIAL = "PARTIAL_COMPAT";
    public static final String COMPAT_UNSUPPORTED = "UNSUPPORTED_READONLY";

    public static final class TelemetrySnapshot {
        public boolean root;
        public boolean telemetryValid = true;
        public int cap;
        public int tempDeciC;
        public int apTempDeciC;
        public long vbatUv;
        public boolean usbOnline;
        public boolean limitEnabled;
        public boolean bypassForce;
        public boolean daemonAlive;
        public int heartbeatAgeSec;
        public boolean verifyOk = true;
        public String verifyErr = "";
        public String compatLevel = COMPAT_VERIFIED;
        public String conflictsCsv = "";
        public boolean duraspeedOn;
        public boolean baselineCaptured = true;
        public String deviceModel = "";
        public String firmwareId = "";
    }

    public static final class SafetyReport {
        public final String level; // OK, WARN, CRITICAL
        public final boolean safeFallback;
        public final boolean telemetryValid;
        public final boolean thermalOverride;
        public final boolean thermalThrottled;
        public final boolean watchdogStale;
        public final boolean verifyOk;
        public final String verifyErr;
        public final String compatLevel;
        public final String conflictsCsv;
        public final String reason;

        public SafetyReport(String level, boolean safeFallback, boolean telemetryValid,
                            boolean thermalOverride, boolean thermalThrottled,
                            boolean watchdogStale, boolean verifyOk, String verifyErr,
                            String compatLevel, String conflictsCsv, String reason) {
            this.level = level;
            this.safeFallback = safeFallback;
            this.telemetryValid = telemetryValid;
            this.thermalOverride = thermalOverride;
            this.thermalThrottled = thermalThrottled;
            this.watchdogStale = watchdogStale;
            this.verifyOk = verifyOk;
            this.verifyErr = verifyErr != null ? verifyErr : "";
            this.compatLevel = compatLevel != null ? compatLevel : COMPAT_PARTIAL;
            this.conflictsCsv = conflictsCsv != null ? conflictsCsv : "";
            this.reason = reason != null ? reason : "";
        }

        public String toJson() {
            return "{"
                    + "\"level\":" + jsonQuote(level)
                    + ",\"safe_fallback\":" + (safeFallback ? "1" : "0")
                    + ",\"telemetry_valid\":" + (telemetryValid ? "1" : "0")
                    + ",\"thermal_override\":" + (thermalOverride ? "1" : "0")
                    + ",\"thermal_throttled\":" + (thermalThrottled ? "1" : "0")
                    + ",\"watchdog_stale\":" + (watchdogStale ? "1" : "0")
                    + ",\"verify_ok\":" + (verifyOk ? "1" : "0")
                    + ",\"verify_err\":" + jsonQuote(verifyErr)
                    + ",\"compat_level\":" + jsonQuote(compatLevel)
                    + ",\"conflicts\":" + jsonQuote(conflictsCsv)
                    + ",\"reason\":" + jsonQuote(reason)
                    + "}";
        }
    }

    public static final class ActionDecision {
        public final boolean allowed;
        public final String reason;

        public ActionDecision(boolean allowed, String reason) {
            this.allowed = allowed;
            this.reason = reason != null ? reason : "";
        }
    }

    private SafetyManager() {}

    public static boolean areSensorsPhysicallySane(TelemetrySnapshot s) {
        if (s == null || !s.telemetryValid) return false;
        if (s.cap < MIN_VALID_CAP || s.cap > MAX_VALID_CAP) return false;
        if (s.tempDeciC < MIN_VALID_TEMP_DECI_C || s.tempDeciC > MAX_VALID_TEMP_DECI_C) return false;
        if (s.vbatUv < MIN_VALID_VBAT_UV || s.vbatUv > MAX_VALID_VBAT_UV) return false;
        if (s.apTempDeciC < -100 || s.apTempDeciC > 1250) return false;
        return true;
    }

    public static SafetyReport evaluate(TelemetrySnapshot s) {
        if (s == null || !s.root) {
            return new SafetyReport("CRITICAL", true, false, false, false, true,
                    false, "", COMPAT_UNSUPPORTED, "", "NO_ROOT");
        }

        boolean sane = areSensorsPhysicallySane(s);
        String compat = normalizeCompat(s.compatLevel);
        boolean unsupported = COMPAT_UNSUPPORTED.equals(compat);
        boolean thermalOverride = sane && s.tempDeciC >= THERMAL_HARD_PAUSE_BAT_DECI_C;
        boolean thermalThrottled = sane && (s.tempDeciC >= THERMAL_WARN_BAT_DECI_C || s.apTempDeciC >= THERMAL_WARN_AP_DECI_C);
        boolean needsDaemon = s.limitEnabled || s.bypassForce;
        boolean watchdogStale = needsDaemon && (!s.daemonAlive || s.heartbeatAgeSec > DAEMON_STALE_AGE_SEC);

        boolean safeFallback = !sane || unsupported;
        StringBuilder reasons = new StringBuilder();
        if (!sane) appendReason(reasons, "SENSOR_INVALID");
        if (unsupported) appendReason(reasons, "FW_UNSUPPORTED");
        if (thermalOverride) appendReason(reasons, "THERMAL_HARD_PAUSE");
        else if (thermalThrottled) appendReason(reasons, "THERMAL_STEP_DOWN");
        if (watchdogStale) appendReason(reasons, "DAEMON_WATCHDOG_STALE");
        if (!s.verifyOk) appendReason(reasons, "WRITE_VERIFY_FAILED");
        if (s.conflictsCsv != null && !s.conflictsCsv.trim().isEmpty()) appendReason(reasons, "CONFLICTS_DETECTED");

        String level = "OK";
        if (safeFallback || thermalOverride) {
            level = "CRITICAL";
        } else if (thermalThrottled || watchdogStale || !s.verifyOk
                || (s.conflictsCsv != null && !s.conflictsCsv.trim().isEmpty())
                || COMPAT_PARTIAL.equals(compat)) {
            level = "WARN";
        }

        return new SafetyReport(
                level,
                safeFallback,
                sane,
                thermalOverride,
                thermalThrottled,
                watchdogStale,
                s.verifyOk,
                s.verifyErr,
                compat,
                s.conflictsCsv,
                reasons.toString()
        );
    }

    public static ActionDecision canApplyPreset(SafetyReport r, String preset) {
        String safe = sanitizePreset(preset);
        if (safe.isEmpty()) return new ActionDecision(false, "Неизвестный пресет");
        // Always allow returning to stock-like travel mode
        if ("travel".equals(safe)) return new ActionDecision(true, "");
        if (r == null || r.safeFallback) {
            return new ActionDecision(false, "Безопасный режим: недостоверная телеметрия или несовместимый HAL");
        }
        if ("gaming".equals(safe) && r.thermalOverride) {
            return new ActionDecision(false, "Термозащита: батарея >= 45 °C, игровой boost заблокирован");
        }
        return new ActionDecision(true, "");
    }

    public static ActionDecision canSetChargeLimit(SafetyReport r, int pct) {
        if (!isValidChargeLimit(pct)) return new ActionDecision(false, "Недопустимый лимит заряда");
        // Turning limit off (100%) restores stock behavior and is always allowed
        if (pct == 100) return new ActionDecision(true, "");
        if (r == null || r.safeFallback) {
            return new ActionDecision(false, "Безопасный режим: лимит заряда заблокирован при сбое датчиков");
        }
        if (COMPAT_PARTIAL.equals(r.compatLevel) || COMPAT_UNSUPPORTED.equals(r.compatLevel)) {
            return new ActionDecision(false, "Аппаратное управление зарядом недоступно на этой прошивке");
        }
        return new ActionDecision(true, "");
    }

    public static ActionDecision canSetChargeSpeed(SafetyReport r, String speed) {
        if (!"fast".equals(speed) && !"gentle".equals(speed)) {
            return new ActionDecision(false, "Неизвестный режим тока");
        }
        if (r == null || r.safeFallback || COMPAT_UNSUPPORTED.equals(r.compatLevel)) {
            return new ActionDecision(false, "Безопасный режим: управление током заблокировано");
        }
        return new ActionDecision(true, "");
    }

    public static ActionDecision canSetHoldMode(SafetyReport r, String mode) {
        if (!"power_path".equals(mode) && !"hard_pause".equals(mode)) {
            return new ActionDecision(false, "Неизвестный режим удержания");
        }
        if (r == null || r.safeFallback) {
            return new ActionDecision(false, "Безопасный режим: удержание заряда заблокировано при ошибке датчиков");
        }
        return new ActionDecision(true, "");
    }

    public static ActionDecision canSetPerfMode(SafetyReport r, String mode) {
        String safe = sanitizePerfMode(mode);
        if (safe.isEmpty()) return new ActionDecision(false, "Неизвестный профиль SoC");
        if ("eco".equals(safe)) return new ActionDecision(true, "");
        if (r == null || r.safeFallback) {
            return new ActionDecision(false, "Безопасный режим: изменение частот заблокировано");
        }
        if ("boost".equals(safe) && (r.thermalOverride || r.thermalThrottled)) {
            return new ActionDecision(false, "Термозащита: перегрев (AP >= 52 °C или батарея >= 42 °C), Boost запрещён");
        }
        return new ActionDecision(true, "");
    }

    public static String normalizeCompat(String compat) {
        if (COMPAT_VERIFIED.equals(compat)) return COMPAT_VERIFIED;
        if (COMPAT_PARTIAL.equals(compat)) return COMPAT_PARTIAL;
        if (COMPAT_UNSUPPORTED.equals(compat)) return COMPAT_UNSUPPORTED;
        return COMPAT_PARTIAL;
    }

    public static String sanitizePreset(String preset) {
        if (preset == null) return "";
        switch (preset) {
            case "monitor":
            case "gaming":
            case "travel":
            case "media":
            case "night":
            case "reader":
                return preset;
            default:
                return "";
        }
    }

    public static String sanitizePerfMode(String mode) {
        if (mode == null) return "";
        switch (mode) {
            case "eco":
            case "stream":
            case "boost":
                return mode;
            default:
                return "";
        }
    }

    public static String sanitizeAudioProfile(String profile) {
        if (profile == null) return "";
        switch (profile) {
            case "off":
            case "voice":
            case "game":
            case "cinema":
            case "custom":
                return profile;
            default:
                return "";
        }
    }

    public static boolean isValidChargeLimit(int pct) {
        return pct == 70 || pct == 75 || pct == 80 || pct == 85 || pct == 90 || pct == 100;
    }

    public static boolean isValidDpi(int dpi) {
        return dpi == 240 || dpi == 280;
    }

    public static boolean isValidScreenTimeout(int ms) {
        return ms == 60000 || ms == 300000 || ms == 1800000;
    }

    public static int clampBrightness(int val) {
        return Math.max(1, Math.min(255, val));
    }

    public static int clampNightTemp(int kelvin) {
        return Math.max(2000, Math.min(4500, kelvin));
    }

    public static int clampExtraDim(int level) {
        return Math.max(10, Math.min(90, level));
    }

    /**
     * Prevents flag injection (e.g. "-f" / "-i") and invalid characters before passing host to ping.
     */
    public static String sanitizePingHost(String raw) {
        if (raw == null) return "";
        String trimmed = raw.trim();
        if (trimmed.isEmpty() || trimmed.length() > 64) return "";
        if (trimmed.startsWith("-")) return "";
        String clean = trimmed.replaceAll("[^a-zA-Z0-9._:-]", "");
        if (!clean.equals(trimmed)) return "";
        if (clean.contains("..")) return "";
        return clean;
    }

    public static boolean isAllowedTab(String tab) {
        return "deck".equals(tab) || "power".equals(tab) || "load".equals(tab)
                || "audio".equals(tab) || "recorder".equals(tab) || "stream".equals(tab);
    }

    public static boolean isAllowedTheme(String theme) {
        return "dark".equals(theme) || "light".equals(theme);
    }

    public static boolean isAllowedWebUrl(String url) {
        if (url == null) return false;
        return url.equals("file:///android_asset/index.html")
                || url.startsWith("file:///android_asset/index.html#")
                || url.startsWith("file:///android_asset/index.html?")
                || url.equals("about:blank");
    }

    private static void appendReason(StringBuilder sb, String item) {
        if (sb.length() > 0) sb.append(',');
        sb.append(item);
    }

    public static String jsonQuote(String s) {
        if (s == null) return "\"\"";
        StringBuilder sb = new StringBuilder(s.length() + 4);
        sb.append('"');
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            switch (c) {
                case '"': sb.append("\\\""); break;
                case '\\': sb.append("\\\\"); break;
                case '\b': sb.append("\\b"); break;
                case '\f': sb.append("\\f"); break;
                case '\n': sb.append("\\n"); break;
                case '\r': sb.append("\\r"); break;
                case '\t': sb.append("\\t"); break;
                default:
                    if (c < 0x20) {
                        sb.append(String.format("\\u%04x", (int) c));
                    } else {
                        sb.append(c);
                    }
            }
        }
        sb.append('"');
        return sb.toString();
    }
}
