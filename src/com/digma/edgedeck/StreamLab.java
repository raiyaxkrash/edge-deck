package com.digma.edgedeck;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Phase 4 Stream Lab core engine (pure Java, zero Android dependencies).
 * Analyses Wi-Fi link telemetry, latency/jitter/loss, MediaCodec decoder stats,
 * gfxinfo frame timing, transparent stability scoring, and Stock vs Low-Latency comparisons.
 */
public final class StreamLab {

    public static final class ProbeSample {
        public long tsEpoch;
        public String targetIp = "";
        public String ssid = "";
        public int wifiStd;         // 0=unknown, 4=802.11n, 5=ac, 6=ax
        public Integer rssiDbm;     // null -> N/A
        public int freqMhz;
        public int channel;
        public String band = "N/A";
        public Integer linkMbps;    // null -> N/A
        public Integer txMaxMbps;   // null -> N/A
        public Integer rxMbps;      // null -> N/A
        public long txPackets;
        public long txRetried;
        public long txLost;
        public int wifiTempDeciC;
        public boolean wifiLl;
        public String modeTag = ""; // "stock" | "ll" | ""
        public Double pingMinMs;    // null -> N/A
        public Double pingAvgMs;    // null -> N/A
        public Double pingMaxMs;    // null -> N/A
        public Double jitterMs;     // null -> N/A
        public Double lossPct;      // null -> N/A
        public boolean duraspeedOn;
    }

    public static final class CodecStat {
        public String codec = "";
        public String mime = "";
        public int width;
        public int height;
        public double latAvgMs;
        public double latMinMs;
        public double latMaxMs;
        public long frames;
        public boolean lowLatencyOn;
        public int durationSec;
    }

    public static final class GfxStat {
        public String pkg = "";
        public int totalFrames;
        public int jankyFrames;
        public double jankyPct;
        public Integer p50Ms;
        public Integer p90Ms;
        public Integer p95Ms;
        public Integer p99Ms;
        public int missedVsync;
    }

    public static final class DiagnosticIssue {
        public final String severity; // OK, WARN, CRIT
        public final String code;
        public final String title;
        public final String detail;

        public DiagnosticIssue(String severity, String code, String title, String detail) {
            this.severity = severity;
            this.code = code;
            this.title = title;
            this.detail = detail;
        }
    }

    public static final class ScoreReport {
        public final int score; // 0..100 or -1 when Wi-Fi is disconnected / unavailable
        public final String grade;
        public final List<String> breakdown = new ArrayList<>();
        public final List<DiagnosticIssue> issues = new ArrayList<>();

        public ScoreReport(int score, String grade) {
            this.score = score;
            this.grade = grade;
        }
    }

    public static final class ModeCompare {
        public int stockCount;
        public int llCount;
        public Double stockAvgPing;
        public Double llAvgPing;
        public Double stockAvgJitter;
        public Double llAvgJitter;
        public Double stockAvgLoss;
        public Double llAvgLoss;
        public Double stockAvgScore;
        public Double llAvgScore;
    }

    private StreamLab() {}

    public static void resolveBandAndChannel(ProbeSample s) {
        if (s == null || s.freqMhz <= 0) {
            if (s != null) { s.channel = 0; s.band = "N/A"; }
            return;
        }
        int f = s.freqMhz;
        if (f == 2484) {
            s.channel = 14;
            s.band = "2.4 GHz";
        } else if (f >= 2412 && f <= 2472) {
            s.channel = (f - 2407) / 5;
            s.band = "2.4 GHz";
        } else if (f >= 5180 && f <= 5885) {
            s.channel = (f - 5000) / 5;
            s.band = "5 GHz";
        } else if (f >= 5955 && f <= 7115) {
            s.channel = (f - 5950) / 5;
            s.band = "6 GHz";
        } else {
            s.channel = 0;
            s.band = f + " MHz";
        }
    }

    public static ScoreReport evaluateStability(ProbeSample s) {
        if (s == null) {
            ScoreReport pending = new ScoreReport(-1, "N/A");
            pending.breakdown.add("Нажмите «Диагностика» или откройте вкладку Стрим для снятия замера");
            return pending;
        }
        if (s.rssiDbm == null || s.freqMhz <= 0) {
            ScoreReport na = new ScoreReport(-1, "N/A");
            na.breakdown.add("Wi-Fi соединение не активно или телеметрия недоступна");
            na.issues.add(new DiagnosticIssue("CRIT", "WIFI_DOWN", "Нет Wi-Fi линка",
                    "Подключите планшет к точке доступа для анализа стриминга."));
            return na;
        }

        int score = 100;
        List<String> notes = new ArrayList<>();
        List<DiagnosticIssue> issues = new ArrayList<>();

        // 1. Band check (2.4 GHz has high interference for Artemis/Moonlight)
        if ("2.4 GHz".equals(s.band)) {
            score -= 22;
            notes.add("-22 · диапазон 2.4 GHz (канал " + s.channel + ")");
            issues.add(new DiagnosticIssue("WARN", "BAND_24G", "Используется диапазон 2.4 GHz",
                    "Переключите роутер/планшет на 5 GHz (канал 36–165) для снижения jitter и интерференции."));
        } else {
            notes.add("0 · диапазон " + s.band + (s.channel > 0 ? (" (кан. " + s.channel + ")") : ""));
        }

        // 2. RSSI penalty
        int rssi = s.rssiDbm;
        if (rssi < -75) {
            score -= 25;
            notes.add("-25 · слабый RSSI " + rssi + " dBm");
            issues.add(new DiagnosticIssue("CRIT", "RSSI_CRIT", "Слабый сигнал Wi-Fi (" + rssi + " dBm)",
                    "Порог стабильного стрима обычно >= -65 dBm. Приблизьтесь к роутеру 5 GHz."));
        } else if (rssi < -65) {
            score -= 10;
            notes.add("-10 · средний RSSI " + rssi + " dBm");
            issues.add(new DiagnosticIssue("WARN", "RSSI_WARN", "Умеренный сигнал Wi-Fi (" + rssi + " dBm)",
                    "Возможны просадки MCS при увеличении битрейта > 60 Mbps."));
        } else {
            notes.add("0 · сильный RSSI " + rssi + " dBm");
        }

        // 3. Ping latency
        if (s.pingAvgMs != null) {
            double p = s.pingAvgMs;
            if (p > 25.0) {
                score -= 20;
                notes.add(String.format(Locale.US, "-20 · высокий ping %.1f ms", p));
                issues.add(new DiagnosticIssue("CRIT", "PING_HIGH", "Высокая задержка сети",
                        String.format(Locale.US, "Средний RTT %.1f ms превышает норму локальной сети (< 10 ms).", p)));
            } else if (p > 10.0) {
                score -= 8;
                notes.add(String.format(Locale.US, "-8 · повышенный ping %.1f ms", p));
            } else {
                notes.add(String.format(Locale.US, "0 · отличный ping %.1f ms", p));
            }
        } else {
            notes.add("0 · ping N/A (шлюз/хост не пинговался)");
        }

        // 4. Jitter (mdev)
        if (s.jitterMs != null) {
            double j = s.jitterMs;
            if (j > 8.0) {
                score -= 22;
                notes.add(String.format(Locale.US, "-22 · высокий jitter %.1f ms", j));
                issues.add(new DiagnosticIssue("CRIT", "JITTER_HIGH", "Высокий сетевой jitter",
                        String.format(Locale.US, "Разброс RTT %.1f ms вызывает микрофризы кадра в Artemis/Moonlight.", j)));
            } else if (j > 3.0) {
                score -= 8;
                notes.add(String.format(Locale.US, "-8 · умеренный jitter %.1f ms", j));
            } else {
                notes.add(String.format(Locale.US, "0 · ровный jitter %.1f ms", j));
            }
        }

        // 5. Packet loss
        if (s.lossPct != null && s.lossPct > 0.0) {
            int pen = s.lossPct >= 2.0 ? 30 : 12;
            score -= pen;
            notes.add(String.format(Locale.US, "-%d · потеря пакетов %.1f%%", pen, s.lossPct));
            issues.add(new DiagnosticIssue(pen >= 30 ? "CRIT" : "WARN", "PKT_LOSS", "Потери пакетов при ping",
                    String.format(Locale.US, "Потеря %.1f%% пакетов приведёт к артефактам H.265/FEC.", s.lossPct)));
        }

        // 6. Link speed headroom & Wi-Fi Low-Latency
        if (s.linkMbps != null && s.linkMbps < 150) {
            score -= 10;
            notes.add("-10 · низкая PHY скорость " + s.linkMbps + " Mbps");
            issues.add(new DiagnosticIssue("WARN", "LINK_LOW", "Низкая скорость Wi-Fi линка (" + s.linkMbps + " Mbps)",
                    "При битрейте 50+ Mbps возможен затор очереди TX."));
        }
        if (!s.wifiLl) {
            score -= 5;
            notes.add("-5 · Wi-Fi Low-Latency отключён (активно энергосбережение CAM/PSM)");
            issues.add(new DiagnosticIssue("WARN", "NO_WIFI_LL", "Wi-Fi Low-Latency выключен",
                    "Включите режим Low-Latency в Edge Deck для снижения периодических пиков RTT."));
        }
        if (s.wifiTempDeciC >= 520) {
            score -= 8;
            notes.add(String.format(Locale.US, "-8 · нагрев Wi-Fi RF %.1f°C", s.wifiTempDeciC / 10.0));
            issues.add(new DiagnosticIssue("WARN", "WIFI_HOT", "Повышенная температура Wi-Fi модуля",
                    String.format(Locale.US, "Датчик Wi-Fi RF: %.1f °C.", s.wifiTempDeciC / 10.0)));
        }
        if (s.duraspeedOn) {
            score -= 5;
            notes.add("-5 · включён системный MediaTek DuraSpeed");
            issues.add(new DiagnosticIssue("WARN", "DURASPEED", "Активен MediaTek DuraSpeed",
                    "DuraSpeed может ограничивать фоновые потоки Edge Deck и стриминг-сервисов."));
        }

        if (score < 0) score = 0;
        if (score > 100) score = 100;

        String grade;
        if (score >= 88) grade = "Отлично";
        else if (score >= 70) grade = "Хорошо";
        else if (score >= 50) grade = "Нестабильно";
        else grade = "Плохо";

        if (issues.isEmpty()) {
            issues.add(new DiagnosticIssue("OK", "LINK_HEALTHY", "Сетевой тракт чист",
                    "Потерь, перегрева RF и узких мест Wi-Fi не обнаружено."));
        }

        ScoreReport rep = new ScoreReport(score, grade);
        rep.breakdown.addAll(notes);
        rep.issues.addAll(issues);
        return rep;
    }

    public static ModeCompare compareStockVsLowLatency(List<ProbeSample> sessions) {
        ModeCompare mc = new ModeCompare();
        if (sessions == null || sessions.isEmpty()) return mc;
        double sPing = 0, lPing = 0, sJit = 0, lJit = 0, sLoss = 0, lLoss = 0, sScore = 0, lScore = 0;
        int sPingN = 0, lPingN = 0, sJitN = 0, lJitN = 0, sLossN = 0, lLossN = 0;
        for (ProbeSample p : sessions) {
            ScoreReport sc = evaluateStability(p);
            if ("ll".equals(p.modeTag) || (p.modeTag.isEmpty() && p.wifiLl)) {
                mc.llCount++;
                if (sc.score >= 0) lScore += sc.score;
                if (p.pingAvgMs != null) { lPing += p.pingAvgMs; lPingN++; }
                if (p.jitterMs != null) { lJit += p.jitterMs; lJitN++; }
                if (p.lossPct != null) { lLoss += p.lossPct; lLossN++; }
            } else {
                mc.stockCount++;
                if (sc.score >= 0) sScore += sc.score;
                if (p.pingAvgMs != null) { sPing += p.pingAvgMs; sPingN++; }
                if (p.jitterMs != null) { sJit += p.jitterMs; sJitN++; }
                if (p.lossPct != null) { sLoss += p.lossPct; sLossN++; }
            }
        }
        if (sPingN > 0) mc.stockAvgPing = sPing / sPingN;
        if (lPingN > 0) mc.llAvgPing = lPing / lPingN;
        if (sJitN > 0) mc.stockAvgJitter = sJit / sJitN;
        if (lJitN > 0) mc.llAvgJitter = lJit / lJitN;
        if (sLossN > 0) mc.stockAvgLoss = sLoss / sLossN;
        if (lLossN > 0) mc.llAvgLoss = lLoss / lLossN;
        if (mc.stockCount > 0) mc.stockAvgScore = sScore / mc.stockCount;
        if (mc.llCount > 0) mc.llAvgScore = lScore / mc.llCount;
        return mc;
    }

    public static ProbeSample fromJsonMap(Map<String, Object> m) {
        if (m == null) return null;
        ProbeSample s = new ProbeSample();
        s.tsEpoch = MiniJson.num(m, "ts", 0);
        s.targetIp = MiniJson.str(m, "targetIp", "");
        s.ssid = MiniJson.str(m, "ssid", "");
        s.wifiStd = MiniJson.num(m, "wifiStd", 0);
        int rssi = MiniJson.num(m, "rssi", -999);
        s.rssiDbm = (rssi > -150 && rssi < 0) ? rssi : null;
        s.freqMhz = MiniJson.num(m, "freqMhz", 0);
        int link = MiniJson.num(m, "linkMbps", 0);
        s.linkMbps = link > 0 ? link : null;
        int txm = MiniJson.num(m, "txMaxMbps", 0);
        s.txMaxMbps = txm > 0 ? txm : null;
        int rxm = MiniJson.num(m, "rxMbps", 0);
        s.rxMbps = rxm > 0 ? rxm : null;
        s.txPackets = MiniJson.num(m, "txPackets", 0);
        s.txRetried = MiniJson.num(m, "txRetried", 0);
        s.txLost = MiniJson.num(m, "txLost", 0);
        s.wifiTempDeciC = MiniJson.num(m, "wifiTempDeciC", 0);
        s.wifiLl = MiniJson.bool(m, "wifiLl", false);
        s.modeTag = MiniJson.str(m, "modeTag", s.wifiLl ? "ll" : "stock");
        s.duraspeedOn = MiniJson.bool(m, "duraspeedOn", false);
        s.pingMinMs = optDouble(m, "pingMinMs");
        s.pingAvgMs = optDouble(m, "pingAvgMs");
        s.pingMaxMs = optDouble(m, "pingMaxMs");
        s.jitterMs = optDouble(m, "jitterMs");
        s.lossPct = optDouble(m, "lossPct");
        resolveBandAndChannel(s);
        return s;
    }

    public static String sessionToJson(ProbeSample s) {
        ScoreReport r = evaluateStability(s);
        return "{"
                + "\"ts\":" + s.tsEpoch
                + ",\"targetIp\":" + SafetyManager.jsonQuote(s.targetIp)
                + ",\"ssid\":" + SafetyManager.jsonQuote(s.ssid)
                + ",\"wifiStd\":" + s.wifiStd
                + ",\"rssi\":" + (s.rssiDbm != null ? s.rssiDbm : -999)
                + ",\"freqMhz\":" + s.freqMhz
                + ",\"channel\":" + s.channel
                + ",\"band\":" + SafetyManager.jsonQuote(s.band)
                + ",\"linkMbps\":" + (s.linkMbps != null ? s.linkMbps : 0)
                + ",\"txMaxMbps\":" + (s.txMaxMbps != null ? s.txMaxMbps : 0)
                + ",\"rxMbps\":" + (s.rxMbps != null ? s.rxMbps : 0)
                + ",\"txPackets\":" + s.txPackets
                + ",\"txRetried\":" + s.txRetried
                + ",\"txLost\":" + s.txLost
                + ",\"wifiTempDeciC\":" + s.wifiTempDeciC
                + ",\"wifiLl\":" + s.wifiLl
                + ",\"modeTag\":" + SafetyManager.jsonQuote(s.modeTag)
                + ",\"duraspeedOn\":" + s.duraspeedOn
                + ",\"pingMinMs\":" + (s.pingMinMs != null ? fmtD(s.pingMinMs) : "null")
                + ",\"pingAvgMs\":" + (s.pingAvgMs != null ? fmtD(s.pingAvgMs) : "null")
                + ",\"pingMaxMs\":" + (s.pingMaxMs != null ? fmtD(s.pingMaxMs) : "null")
                + ",\"jitterMs\":" + (s.jitterMs != null ? fmtD(s.jitterMs) : "null")
                + ",\"lossPct\":" + (s.lossPct != null ? fmtD(s.lossPct) : "null")
                + ",\"score\":" + r.score
                + ",\"grade\":" + SafetyManager.jsonQuote(r.grade)
                + "}";
    }

    @SuppressWarnings("unchecked")
    public static List<ProbeSample> sessionsFromJson(String json) {
        List<ProbeSample> out = new ArrayList<>();
        if (json == null || json.trim().isEmpty()) return out;
        List<Object> arr = MiniJson.parseArray(json);
        for (Object item : arr) {
            if (item instanceof Map) {
                ProbeSample ps = fromJsonMap((Map<String, Object>) item);
                if (ps != null) out.add(ps);
            }
        }
        return out;
    }

    public static String sessionsToJson(List<ProbeSample> list) {
        StringBuilder sb = new StringBuilder("[");
        if (list != null) {
            for (int i = 0; i < list.size(); i++) {
                if (i > 0) sb.append(',');
                sb.append(sessionToJson(list.get(i)));
            }
        }
        sb.append(']');
        return sb.toString();
    }

    public static String buildUiBundleJson(ProbeSample cur, List<CodecStat> codecs, GfxStat gfx, List<ProbeSample> history) {
        ScoreReport rep = evaluateStability(cur);
        ModeCompare cmp = compareStockVsLowLatency(history);

        StringBuilder sb = new StringBuilder("{");
        sb.append("\"probe\":").append(cur != null ? sessionToJson(cur) : "null");
        sb.append(",\"score\":").append(rep.score);
        sb.append(",\"grade\":").append(SafetyManager.jsonQuote(rep.grade));
        sb.append(",\"breakdown\":[");
        for (int i = 0; i < rep.breakdown.size(); i++) {
            if (i > 0) sb.append(',');
            sb.append(SafetyManager.jsonQuote(rep.breakdown.get(i)));
        }
        sb.append("],\"issues\":[");
        for (int i = 0; i < rep.issues.size(); i++) {
            if (i > 0) sb.append(',');
            DiagnosticIssue di = rep.issues.get(i);
            sb.append("{\"severity\":").append(SafetyManager.jsonQuote(di.severity))
              .append(",\"code\":").append(SafetyManager.jsonQuote(di.code))
              .append(",\"title\":").append(SafetyManager.jsonQuote(di.title))
              .append(",\"detail\":").append(SafetyManager.jsonQuote(di.detail)).append('}');
        }
        sb.append("],\"codecs\":[");
        if (codecs != null) {
            for (int i = 0; i < codecs.size(); i++) {
                if (i > 0) sb.append(',');
                CodecStat c = codecs.get(i);
                sb.append("{\"codec\":").append(SafetyManager.jsonQuote(c.codec))
                  .append(",\"mime\":").append(SafetyManager.jsonQuote(c.mime))
                  .append(",\"width\":").append(c.width)
                  .append(",\"height\":").append(c.height)
                  .append(",\"latAvgMs\":").append(fmtD(c.latAvgMs))
                  .append(",\"latMinMs\":").append(fmtD(c.latMinMs))
                  .append(",\"latMaxMs\":").append(fmtD(c.latMaxMs))
                  .append(",\"frames\":").append(c.frames)
                  .append(",\"lowLatencyOn\":").append(c.lowLatencyOn)
                  .append(",\"durationSec\":").append(c.durationSec).append('}');
            }
        }
        sb.append("],\"gfx\":");
        if (gfx != null && gfx.totalFrames > 0) {
            sb.append("{\"pkg\":").append(SafetyManager.jsonQuote(gfx.pkg))
              .append(",\"totalFrames\":").append(gfx.totalFrames)
              .append(",\"jankyFrames\":").append(gfx.jankyFrames)
              .append(",\"jankyPct\":").append(fmtD(gfx.jankyPct))
              .append(",\"p50Ms\":").append(gfx.p50Ms != null ? gfx.p50Ms : "null")
              .append(",\"p90Ms\":").append(gfx.p90Ms != null ? gfx.p90Ms : "null")
              .append(",\"p95Ms\":").append(gfx.p95Ms != null ? gfx.p95Ms : "null")
              .append(",\"p99Ms\":").append(gfx.p99Ms != null ? gfx.p99Ms : "null")
              .append(",\"missedVsync\":").append(gfx.missedVsync).append('}');
        } else {
            sb.append("null");
        }
        sb.append(",\"compare\":{")
          .append("\"stockCount\":").append(cmp.stockCount)
          .append(",\"llCount\":").append(cmp.llCount)
          .append(",\"stockAvgPing\":").append(cmp.stockAvgPing != null ? fmtD(cmp.stockAvgPing) : "null")
          .append(",\"llAvgPing\":").append(cmp.llAvgPing != null ? fmtD(cmp.llAvgPing) : "null")
          .append(",\"stockAvgJitter\":").append(cmp.stockAvgJitter != null ? fmtD(cmp.stockAvgJitter) : "null")
          .append(",\"llAvgJitter\":").append(cmp.llAvgJitter != null ? fmtD(cmp.llAvgJitter) : "null")
          .append(",\"stockAvgLoss\":").append(cmp.stockAvgLoss != null ? fmtD(cmp.stockAvgLoss) : "null")
          .append(",\"llAvgLoss\":").append(cmp.llAvgLoss != null ? fmtD(cmp.llAvgLoss) : "null")
          .append(",\"stockAvgScore\":").append(cmp.stockAvgScore != null ? fmtD(cmp.stockAvgScore) : "null")
          .append(",\"llAvgScore\":").append(cmp.llAvgScore != null ? fmtD(cmp.llAvgScore) : "null")
          .append("},\"sessions\":").append(sessionsToJson(history)).append('}');
        return sb.toString();
    }

    private static Double optDouble(Map<String, Object> m, String key) {
        Object v = m.get(key);
        if (v == null) return null;
        if (v instanceof Number) return ((Number) v).doubleValue();
        try {
            String s = String.valueOf(v).trim();
            if (s.isEmpty() || "null".equals(s) || "na".equalsIgnoreCase(s)) return null;
            return Double.parseDouble(s);
        } catch (Exception ignored) {
            return null;
        }
    }

    private static String fmtD(double d) {
        return String.format(Locale.US, "%.2f", d);
    }
}
