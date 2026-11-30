package com.digma.edgedeck;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Phase 4 Benchmark Lab core engine (pure Java, zero Android dependencies).
 * Aggregates timed hardware sampling runs (Stock vs Edge Deck) and computes honest
 * A/B deltas (temperature, power draw, CPU/GPU frequency stability, latency, and frame times).
 */
public final class BenchmarkLab {

    public static final class BenchSample {
        public int offsetSec;
        public int batTempDeciC;
        public int apTempDeciC;
        public double powerWatts;
        public int c0Mhz;
        public int c6Mhz;
        public int gpuMhz;
        public int cpuPct;
        public int gpuBusy;
        public Integer rssiDbm;
        public Double pingMs;
        public Double jitterMs;
        public Double lossPct;
        public Integer p50Ms;
        public Integer p95Ms;
        public Double jankyPct;
    }

    public static final class BenchRun {
        public String id = "";
        public String name = "";
        public String profileId = "custom";
        public String perfMode = "eco";
        public boolean wifiLl;
        public String targetPkg = "";
        public int durationSec;
        public long tsEpoch;
        public int samplesCount;
        public double avgBatTempC;
        public double maxBatTempC;
        public double maxApTempC;
        public double avgPowerW;
        public int avgC0Mhz;
        public int avgC6Mhz;
        public int avgGpuMhz;
        public double c6StabilityPct;   // min(c6) / avg(c6) * 100 — honest droop measure
        public double gpuStabilityPct;  // min(gpu) / avg(gpu) * 100
        public double avgCpuPct;
        public double avgGpuBusy;
        public Double avgPingMs;
        public Double avgJitterMs;
        public Double avgLossPct;
        public Double gfxP50Ms;
        public Double gfxP95Ms;
        public Double jankyPct;
    }

    public static final class AbMetricDelta {
        public final String label;
        public final String valA;
        public final String valB;
        public final String delta;

        public AbMetricDelta(String label, String valA, String valB, String delta) {
            this.label = label;
            this.valA = valA;
            this.valB = valB;
            this.delta = delta;
        }
    }

    private BenchmarkLab() {}

    public static BenchRun summarize(String id, String name, String profileId, String perfMode,
                                     boolean wifiLl, String targetPkg, int durationSec,
                                     long tsEpoch, List<BenchSample> samples) {
        BenchRun run = new BenchRun();
        run.id = id != null ? id : ("bench_" + tsEpoch);
        run.name = (name != null && !name.trim().isEmpty()) ? name.trim() : ("Замер " + profileId);
        run.profileId = profileId != null ? profileId : "custom";
        run.perfMode = perfMode != null ? perfMode : "eco";
        run.wifiLl = wifiLl;
        run.targetPkg = targetPkg != null ? targetPkg : "";
        run.durationSec = durationSec;
        run.tsEpoch = tsEpoch;

        if (samples == null || samples.isEmpty()) return run;
        run.samplesCount = samples.size();

        double sumBat = 0, maxBat = -999, maxAp = -999, sumPwr = 0;
        long sumC0 = 0, sumC6 = 0, sumGpu = 0, sumCpu = 0, sumGpuBusy = 0;
        int minC6 = Integer.MAX_VALUE, minGpu = Integer.MAX_VALUE;
        double sumPing = 0, sumJit = 0, sumLoss = 0;
        int pingN = 0, jitN = 0, lossN = 0;
        Integer lastP50 = null, lastP95 = null;
        Double lastJank = null;

        for (BenchSample s : samples) {
            double bc = s.batTempDeciC / 10.0;
            double ac = s.apTempDeciC / 10.0;
            sumBat += bc;
            if (bc > maxBat) maxBat = bc;
            if (ac > maxAp) maxAp = ac;
            sumPwr += s.powerWatts;
            sumC0 += s.c0Mhz;
            sumC6 += s.c6Mhz;
            sumGpu += s.gpuMhz;
            if (s.c6Mhz > 0 && s.c6Mhz < minC6) minC6 = s.c6Mhz;
            if (s.gpuMhz > 0 && s.gpuMhz < minGpu) minGpu = s.gpuMhz;
            sumCpu += s.cpuPct;
            sumGpuBusy += s.gpuBusy;
            if (s.pingMs != null) { sumPing += s.pingMs; pingN++; }
            if (s.jitterMs != null) { sumJit += s.jitterMs; jitN++; }
            if (s.lossPct != null) { sumLoss += s.lossPct; lossN++; }
            if (s.p50Ms != null) lastP50 = s.p50Ms;
            if (s.p95Ms != null) lastP95 = s.p95Ms;
            if (s.jankyPct != null) lastJank = s.jankyPct;
        }

        int n = samples.size();
        run.avgBatTempC = sumBat / n;
        run.maxBatTempC = maxBat;
        run.maxApTempC = maxAp;
        run.avgPowerW = sumPwr / n;
        run.avgC0Mhz = (int) Math.round(sumC0 / (double) n);
        run.avgC6Mhz = (int) Math.round(sumC6 / (double) n);
        run.avgGpuMhz = (int) Math.round(sumGpu / (double) n);
        run.c6StabilityPct = (run.avgC6Mhz > 0 && minC6 != Integer.MAX_VALUE)
                ? Math.min(100.0, (minC6 * 100.0) / run.avgC6Mhz) : 0.0;
        run.gpuStabilityPct = (run.avgGpuMhz > 0 && minGpu != Integer.MAX_VALUE)
                ? Math.min(100.0, (minGpu * 100.0) / run.avgGpuMhz) : 0.0;
        run.avgCpuPct = sumCpu / (double) n;
        run.avgGpuBusy = sumGpuBusy / (double) n;
        if (pingN > 0) run.avgPingMs = sumPing / pingN;
        if (jitN > 0) run.avgJitterMs = sumJit / jitN;
        if (lossN > 0) run.avgLossPct = sumLoss / lossN;
        if (lastP50 != null) run.gfxP50Ms = lastP50.doubleValue();
        if (lastP95 != null) run.gfxP95Ms = lastP95.doubleValue();
        run.jankyPct = lastJank;
        return run;
    }

    public static List<AbMetricDelta> abCompare(BenchRun a, BenchRun b) {
        List<AbMetricDelta> rows = new ArrayList<>();
        if (a == null || b == null) return rows;

        rows.add(new AbMetricDelta("Макс. AP темп.",
                fmt(a.maxApTempC, " °C"), fmt(b.maxApTempC, " °C"),
                fmtSigned(b.maxApTempC - a.maxApTempC, " °C")));
        rows.add(new AbMetricDelta("Ср. батарея темп.",
                fmt(a.avgBatTempC, " °C"), fmt(b.avgBatTempC, " °C"),
                fmtSigned(b.avgBatTempC - a.avgBatTempC, " °C")));
        rows.add(new AbMetricDelta("Ср. мощность",
                fmt(a.avgPowerW, " Вт"), fmt(b.avgPowerW, " Вт"),
                fmtSigned(b.avgPowerW - a.avgPowerW, " Вт")));
        rows.add(new AbMetricDelta("A75 частота / стаб.",
                a.avgC6Mhz + " МГц (" + Math.round(a.c6StabilityPct) + "%)",
                b.avgC6Mhz + " МГц (" + Math.round(b.c6StabilityPct) + "%)",
                fmtSigned(b.c6StabilityPct - a.c6StabilityPct, "% стаб.")));
        rows.add(new AbMetricDelta("GPU частота / стаб.",
                a.avgGpuMhz + " МГц (" + Math.round(a.gpuStabilityPct) + "%)",
                b.avgGpuMhz + " МГц (" + Math.round(b.gpuStabilityPct) + "%)",
                fmtSigned(b.gpuStabilityPct - a.gpuStabilityPct, "% стаб.")));
        rows.add(new AbMetricDelta("Ping (ср.)",
                a.avgPingMs != null ? fmt(a.avgPingMs, " мс") : "N/A",
                b.avgPingMs != null ? fmt(b.avgPingMs, " мс") : "N/A",
                (a.avgPingMs != null && b.avgPingMs != null) ? fmtSigned(b.avgPingMs - a.avgPingMs, " мс") : "N/A"));
        rows.add(new AbMetricDelta("Jitter",
                a.avgJitterMs != null ? fmt(a.avgJitterMs, " мс") : "N/A",
                b.avgJitterMs != null ? fmt(b.avgJitterMs, " мс") : "N/A",
                (a.avgJitterMs != null && b.avgJitterMs != null) ? fmtSigned(b.avgJitterMs - a.avgJitterMs, " мс") : "N/A"));
        rows.add(new AbMetricDelta("Frame P50 / P95",
                (a.gfxP50Ms != null && a.gfxP95Ms != null) ? (Math.round(a.gfxP50Ms) + "/" + Math.round(a.gfxP95Ms) + " мс") : "N/A",
                (b.gfxP50Ms != null && b.gfxP95Ms != null) ? (Math.round(b.gfxP50Ms) + "/" + Math.round(b.gfxP95Ms) + " мс") : "N/A",
                (a.gfxP95Ms != null && b.gfxP95Ms != null) ? fmtSigned(b.gfxP95Ms - a.gfxP95Ms, " мс P95") : "N/A"));
        return rows;
    }

    public static String runToJson(BenchRun r) {
        return "{"
                + "\"id\":" + SafetyManager.jsonQuote(r.id)
                + ",\"name\":" + SafetyManager.jsonQuote(r.name)
                + ",\"profileId\":" + SafetyManager.jsonQuote(r.profileId)
                + ",\"perfMode\":" + SafetyManager.jsonQuote(r.perfMode)
                + ",\"wifiLl\":" + r.wifiLl
                + ",\"targetPkg\":" + SafetyManager.jsonQuote(r.targetPkg)
                + ",\"durationSec\":" + r.durationSec
                + ",\"tsEpoch\":" + r.tsEpoch
                + ",\"samplesCount\":" + r.samplesCount
                + ",\"avgBatTempC\":" + fmtNum(r.avgBatTempC)
                + ",\"maxBatTempC\":" + fmtNum(r.maxBatTempC)
                + ",\"maxApTempC\":" + fmtNum(r.maxApTempC)
                + ",\"avgPowerW\":" + fmtNum(r.avgPowerW)
                + ",\"avgC0Mhz\":" + r.avgC0Mhz
                + ",\"avgC6Mhz\":" + r.avgC6Mhz
                + ",\"avgGpuMhz\":" + r.avgGpuMhz
                + ",\"c6StabilityPct\":" + fmtNum(r.c6StabilityPct)
                + ",\"gpuStabilityPct\":" + fmtNum(r.gpuStabilityPct)
                + ",\"avgCpuPct\":" + fmtNum(r.avgCpuPct)
                + ",\"avgGpuBusy\":" + fmtNum(r.avgGpuBusy)
                + ",\"avgPingMs\":" + (r.avgPingMs != null ? fmtNum(r.avgPingMs) : "null")
                + ",\"avgJitterMs\":" + (r.avgJitterMs != null ? fmtNum(r.avgJitterMs) : "null")
                + ",\"avgLossPct\":" + (r.avgLossPct != null ? fmtNum(r.avgLossPct) : "null")
                + ",\"gfxP50Ms\":" + (r.gfxP50Ms != null ? fmtNum(r.gfxP50Ms) : "null")
                + ",\"gfxP95Ms\":" + (r.gfxP95Ms != null ? fmtNum(r.gfxP95Ms) : "null")
                + ",\"jankyPct\":" + (r.jankyPct != null ? fmtNum(r.jankyPct) : "null")
                + "}";
    }

    public static String runsToJson(List<BenchRun> list) {
        StringBuilder sb = new StringBuilder("[");
        if (list != null) {
            for (int i = 0; i < list.size(); i++) {
                if (i > 0) sb.append(',');
                sb.append(runToJson(list.get(i)));
            }
        }
        sb.append(']');
        return sb.toString();
    }

    @SuppressWarnings("unchecked")
    public static List<BenchRun> runsFromJson(String json) {
        List<BenchRun> out = new ArrayList<>();
        if (json == null || json.trim().isEmpty()) return out;
        List<Object> arr = MiniJson.parseArray(json);
        for (Object item : arr) {
            if (item instanceof Map) {
                Map<String, Object> m = (Map<String, Object>) item;
                BenchRun r = new BenchRun();
                r.id = MiniJson.str(m, "id", "");
                r.name = MiniJson.str(m, "name", "Run");
                r.profileId = MiniJson.str(m, "profileId", "custom");
                r.perfMode = MiniJson.str(m, "perfMode", "eco");
                r.wifiLl = MiniJson.bool(m, "wifiLl", false);
                r.targetPkg = MiniJson.str(m, "targetPkg", "");
                r.durationSec = MiniJson.num(m, "durationSec", 15);
                r.tsEpoch = MiniJson.num(m, "tsEpoch", 0);
                r.samplesCount = MiniJson.num(m, "samplesCount", 0);
                r.avgBatTempC = dval(m, "avgBatTempC", 0);
                r.maxBatTempC = dval(m, "maxBatTempC", 0);
                r.maxApTempC = dval(m, "maxApTempC", 0);
                r.avgPowerW = dval(m, "avgPowerW", 0);
                r.avgC0Mhz = MiniJson.num(m, "avgC0Mhz", 0);
                r.avgC6Mhz = MiniJson.num(m, "avgC6Mhz", 0);
                r.avgGpuMhz = MiniJson.num(m, "avgGpuMhz", 0);
                r.c6StabilityPct = dval(m, "c6StabilityPct", 0);
                r.gpuStabilityPct = dval(m, "gpuStabilityPct", 0);
                r.avgCpuPct = dval(m, "avgCpuPct", 0);
                r.avgGpuBusy = dval(m, "avgGpuBusy", 0);
                r.avgPingMs = optD(m, "avgPingMs");
                r.avgJitterMs = optD(m, "avgJitterMs");
                r.avgLossPct = optD(m, "avgLossPct");
                r.gfxP50Ms = optD(m, "gfxP50Ms");
                r.gfxP95Ms = optD(m, "gfxP95Ms");
                r.jankyPct = optD(m, "jankyPct");
                out.add(r);
            }
        }
        return out;
    }

    public static String abRowsToJson(List<AbMetricDelta> rows) {
        StringBuilder sb = new StringBuilder("[");
        if (rows != null) {
            for (int i = 0; i < rows.size(); i++) {
                if (i > 0) sb.append(',');
                AbMetricDelta d = rows.get(i);
                sb.append("{\"label\":").append(SafetyManager.jsonQuote(d.label))
                  .append(",\"valA\":").append(SafetyManager.jsonQuote(d.valA))
                  .append(",\"valB\":").append(SafetyManager.jsonQuote(d.valB))
                  .append(",\"delta\":").append(SafetyManager.jsonQuote(d.delta)).append('}');
            }
        }
        sb.append(']');
        return sb.toString();
    }

    private static double dval(Map<String, Object> m, String k, double def) {
        Double v = optD(m, k);
        return v != null ? v : def;
    }

    private static Double optD(Map<String, Object> m, String k) {
        Object v = m.get(k);
        if (v == null) return null;
        if (v instanceof Number) return ((Number) v).doubleValue();
        try {
            String s = String.valueOf(v).trim();
            if (s.isEmpty() || "null".equals(s)) return null;
            return Double.parseDouble(s);
        } catch (Exception ignored) {
            return null;
        }
    }

    private static String fmt(double v, String unit) {
        return String.format(Locale.US, "%.1f%s", v, unit);
    }

    private static String fmtSigned(double v, String unit) {
        return String.format(Locale.US, "%+.1f%s", v, unit);
    }

    private static String fmtNum(double v) {
        return String.format(Locale.US, "%.2f", v);
    }
}
