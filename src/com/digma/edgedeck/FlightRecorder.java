package com.digma.edgedeck;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;

/**
 * Phase 2 Flight Recorder & Battery Lab engine (pure Java, zero Android dependencies).
 * Parses ring-buffer telemetry CSVs, computes windowed min/avg/max stats, downsamples charts,
 * detects hardware/network/daemon anomalies, segments & compares sessions, and exports CSV/JSON.
 */
public final class FlightRecorder {
    public static final int DEFAULT_MAX_POINTS = 120;
    public static final long SESSION_GAP_SEC = 180L;

    public static final class Sample {
        public long tsSec;
        public int cpuPct;
        public int a55Pct;
        public int a75Pct;
        public int[] cores = new int[8];
        public int c0Mhz;
        public int c6Mhz;
        public int gpuBusy;
        public int gpuMhz;
        public int tCpuDeci;
        public int tPmicDeci;
        public int tBatDeci;
        public int tApDeci;
        public int tWifiDeci;
        public int ramUsedMb;
        public int ramTotMb;
        public int zramOrigMb;
        public int zramCompMb;
        public int cap;
        public long ibatUa;
        public long vbatUv;
        public int vbusMv;
        public boolean usbOnline;
        public boolean holdActive;
        public boolean hwPaused;
        public Integer wifiRssi;   // null => N/A
        public Double pingMs;      // null => N/A
        public Double jitterMs;    // null => N/A
        public Integer lossPct;    // null => N/A
        public String preset = "";
        public String perfMode = "";
        public String flags = "";

        public double powerWatts() {
            return (vbatUv / 1_000_000.0) * (ibatUa / 1_000_000.0);
        }

        public double tempBatC() {
            return tBatDeci / 10.0;
        }

        public double tempApC() {
            return tApDeci / 10.0;
        }

        public double tempCpuC() {
            return tCpuDeci / 10.0;
        }
    }

    public static final class Anomaly {
        public long tsSec;
        public String kind;
        public String severity; // WARN, CRITICAL
        public String message;

        public Anomaly(long tsSec, String kind, String severity, String message) {
            this.tsSec = tsSec;
            this.kind = kind != null ? kind : "UNKNOWN";
            this.severity = severity != null ? severity : "WARN";
            this.message = message != null ? message : "";
        }
    }

    public static final class MetricStats {
        public double min;
        public double avg;
        public double max;
        public int count;

        public boolean hasData() {
            return count > 0;
        }
    }

    public static final class Session {
        public int index;
        public long startSec;
        public long endSec;
        public String preset;
        public int sampleCount;
        public double avgCpu;
        public double maxCpu;
        public double avgGpu;
        public double avgBatTemp;
        public double maxBatTemp;
        public double avgApTemp;
        public double avgPowerW;
        public double holdSharePct;
        public int anomalyCount;
    }

    public static final class BatteryHwInfo {
        public String health = "N/A";
        public String status = "N/A";
        public String technology = "N/A";
        public Integer cycleCount;       // null => N/A
        public Integer chargeFullMah;    // null => N/A
        public Integer chargeDesignMah;  // null => N/A
        public Integer chargeCounterMah; // null => N/A

        public Double wearHealthPct() {
            if (chargeFullMah == null || chargeDesignMah == null || chargeDesignMah <= 0) return null;
            double ratio = (double) chargeFullMah / (double) chargeDesignMah;
            // Guard against broken kernel DT values (e.g., 294000 vs 2940000 uAh)
            if (ratio < 0.30 || ratio > 1.25) return null;
            return Math.min(100.0, ratio * 100.0);
        }
    }

    public static final class BatteryLabStats {
        public long durationSec;
        public double holdMinutes;
        public double chargeMinutes;
        public double dischargeMinutes;
        public double holdSharePct;
        public double avgPowerW;
        public double peakChargeW;
        public double peakDischargeW;
        public double equivCycles;
        public double minutesOver40C;
        public MetricStats batTemp = new MetricStats();
    }

    public static final class WindowResult {
        public long nowSec;
        public long windowSec;
        public int rawCount;
        public List<Sample> chartSamples = new ArrayList<>();
        public List<Anomaly> anomalies = new ArrayList<>();
        public List<Session> sessions = new ArrayList<>();
        public MetricStats cpuStats = new MetricStats();
        public MetricStats gpuStats = new MetricStats();
        public MetricStats batTempStats = new MetricStats();
        public MetricStats apTempStats = new MetricStats();
        public MetricStats powerStats = new MetricStats();
        public MetricStats capStats = new MetricStats();
        public MetricStats pingStats = new MetricStats();
        public BatteryLabStats batteryLab = new BatteryLabStats();
        public BatteryHwInfo batteryHw = new BatteryHwInfo();
    }

    private FlightRecorder() {}

    public static List<Sample> parseCsvRecords(String rawCsv) {
        List<Sample> out = new ArrayList<>();
        if (rawCsv == null || rawCsv.trim().isEmpty()) return out;
        String[] lines = rawCsv.split("\\r?\\n");
        for (String line : lines) {
            String trimmed = line.trim();
            if (trimmed.isEmpty() || trimmed.startsWith("#")) continue;
            String[] cols = trimmed.split(",", -1);
            if (cols.length < 28) continue;
            try {
                Sample s = new Sample();
                s.tsSec = Long.parseLong(cols[0].trim());
                if (s.tsSec <= 0) continue;
                s.cpuPct = clampInt(parseIntSafe(cols[1], 0), 0, 100);
                s.a55Pct = clampInt(parseIntSafe(cols[2], 0), 0, 100);
                s.a75Pct = clampInt(parseIntSafe(cols[3], 0), 0, 100);
                String[] coreParts = cols[4].split("/");
                for (int i = 0; i < 8; i++) {
                    s.cores[i] = i < coreParts.length ? clampInt(parseIntSafe(coreParts[i], 0), 0, 100) : 0;
                }
                s.c0Mhz = Math.max(0, parseIntSafe(cols[5], 0));
                s.c6Mhz = Math.max(0, parseIntSafe(cols[6], 0));
                s.gpuBusy = clampInt(parseIntSafe(cols[7], 0), 0, 100);
                s.gpuMhz = Math.max(0, parseIntSafe(cols[8], 0));
                s.tCpuDeci = parseIntSafe(cols[9], 0);
                s.tPmicDeci = parseIntSafe(cols[10], 0);
                s.tBatDeci = parseIntSafe(cols[11], 0);
                s.tApDeci = parseIntSafe(cols[12], 0);
                s.tWifiDeci = parseIntSafe(cols[13], 0);
                s.ramUsedMb = Math.max(0, parseIntSafe(cols[14], 0));
                s.ramTotMb = Math.max(0, parseIntSafe(cols[15], 0));
                s.zramOrigMb = Math.max(0, parseIntSafe(cols[16], 0));
                s.zramCompMb = Math.max(0, parseIntSafe(cols[17], 0));
                s.cap = clampInt(parseIntSafe(cols[18], 0), 0, 100);
                s.ibatUa = parseLongSafe(cols[19], 0L);
                s.vbatUv = parseLongSafe(cols[20], 0L);
                s.vbusMv = parseIntSafe(cols[21], 0);
                s.usbOnline = "1".equals(cols[22].trim());
                s.holdActive = "1".equals(cols[23].trim());
                s.hwPaused = "1".equals(cols[24].trim());
                s.wifiRssi = parseNullableInt(cols[25], -999);
                s.pingMs = parseNullableDouble(cols[26], -1.0);
                s.jitterMs = parseNullableDouble(cols[27], -1.0);
                s.lossPct = cols.length > 28 ? parseNullableInt(cols[28], -1) : null;
                s.preset = cols.length > 29 ? cols[29].trim() : "";
                s.perfMode = cols.length > 30 ? cols[30].trim() : "";
                s.flags = cols.length > 31 ? cols[31].trim() : "";
                out.add(s);
            } catch (Exception ignored) {
                // Skip malformed CSV line cleanly
            }
        }
        Collections.sort(out, (a, b) -> Long.compare(a.tsSec, b.tsSec));
        return out;
    }

    public static List<Anomaly> parseAnomalies(String rawLog) {
        List<Anomaly> out = new ArrayList<>();
        if (rawLog == null || rawLog.trim().isEmpty()) return out;
        String[] lines = rawLog.split("\\r?\\n");
        for (String line : lines) {
            String t = line.trim();
            if (t.isEmpty()) continue;
            String[] parts = t.split("\\|", 4);
            if (parts.length < 4) continue;
            try {
                long ts = Long.parseLong(parts[0].trim());
                out.add(new Anomaly(ts, parts[1].trim(), parts[2].trim(), parts[3].trim()));
            } catch (Exception ignored) {}
        }
        return out;
    }

    public static BatteryHwInfo parseBatteryHwInfo(String rawKv) {
        BatteryHwInfo info = new BatteryHwInfo();
        if (rawKv == null) return info;
        for (String line : rawKv.split("\\r?\\n")) {
            int eq = line.indexOf('=');
            if (eq <= 0) continue;
            String k = line.substring(0, eq).trim();
            String v = line.substring(eq + 1).trim();
            if (v.isEmpty() || "null".equalsIgnoreCase(v)) continue;
            switch (k) {
                case "health": info.health = v; break;
                case "status": info.status = v; break;
                case "technology": info.technology = v; break;
                case "cycle_count":
                    int cc = parseIntSafe(v, -1);
                    if (cc >= 0) info.cycleCount = cc;
                    break;
                case "charge_full":
                    long cf = parseLongSafe(v, -1L);
                    if (cf > 0) info.chargeFullMah = (int) (cf / 1000L);
                    break;
                case "charge_full_design":
                    long cd = parseLongSafe(v, -1L);
                    if (cd > 0) info.chargeDesignMah = (int) (cd / 1000L);
                    break;
                case "charge_counter":
                    long ccnt = parseLongSafe(v, -1L);
                    if (ccnt > 0) info.chargeCounterMah = (int) (ccnt / 1000L);
                    break;
            }
        }
        return info;
    }

    public static List<Anomaly> detectSampleAnomalies(List<Sample> samples) {
        List<Anomaly> out = new ArrayList<>();
        int usbDrainStreak = 0;
        long lastThrottleTs = -9999;
        long lastOverheatTs = -9999;
        long lastDrainTs = -9999;

        for (Sample s : samples) {
            // Overheat
            if (s.tBatDeci >= 450 || s.tApDeci >= 600 || s.tCpuDeci >= 750) {
                if (s.tsSec - lastOverheatTs >= 60) {
                    out.add(new Anomaly(s.tsSec, "OVERHEAT", "CRITICAL",
                            String.format(Locale.US, "Перегрев: BAT %.1f°C · AP %.1f°C · CPU %.1f°C",
                                    s.tempBatC(), s.tempApC(), s.tempCpuC())));
                    lastOverheatTs = s.tsSec;
                }
            }
            // Thermal throttling
            if (s.flags.contains("THERM_STEP") || (s.a75Pct >= 55 && s.c6Mhz > 0 && s.c6Mhz < 1500)) {
                if (s.tsSec - lastThrottleTs >= 60) {
                    out.add(new Anomaly(s.tsSec, "THERMAL_THROTTLE", "WARN",
                            String.format(Locale.US, "Троттлинг: A75 %d%% @ %d МГц (AP %.1f°C)",
                                    s.a75Pct, s.c6Mhz, s.tempApC())));
                    lastThrottleTs = s.tsSec;
                }
            }
            // Unexpected battery drain while plugged in & not in intentional hard pause
            if (s.usbOnline && !s.hwPaused && s.ibatUa < -200_000L) {
                usbDrainStreak++;
                if (usbDrainStreak >= 2 && s.tsSec - lastDrainTs >= 120) {
                    out.add(new Anomaly(s.tsSec, "USB_UNEXPECTED_DRAIN", "WARN",
                            String.format(Locale.US, "Разряд %.2f А при подключённом USB-C", s.ibatUa / 1_000_000.0)));
                    lastDrainTs = s.tsSec;
                }
            } else {
                usbDrainStreak = 0;
            }
            // Ping spike
            if (s.pingMs != null && s.lossPct != null && (s.lossPct > 0 || s.pingMs > 45.0 || (s.jitterMs != null && s.jitterMs > 15.0))) {
                out.add(new Anomaly(s.tsSec, "PING_SPIKE", "WARN",
                        String.format(Locale.US, "Сеть: %.1f мс (±%.1f), потери %d%%",
                                s.pingMs, s.jitterMs != null ? s.jitterMs : 0.0, s.lossPct)));
            }
        }
        return out;
    }

    public static WindowResult queryWindow(List<Sample> allSamples, List<Anomaly> loggedAnomalies,
                                           BatteryHwInfo hwInfo, long nowSec, long windowSec, int maxPoints) {
        WindowResult res = new WindowResult();
        res.nowSec = nowSec;
        res.windowSec = windowSec;
        res.batteryHw = hwInfo != null ? hwInfo : new BatteryHwInfo();
        long minTs = nowSec - Math.max(60L, windowSec);

        List<Sample> filtered = new ArrayList<>();
        for (Sample s : allSamples) {
            if (s.tsSec >= minTs && s.tsSec <= nowSec + 60) {
                filtered.add(s);
            }
        }
        res.rawCount = filtered.size();

        for (Sample s : filtered) {
            addStat(res.cpuStats, s.cpuPct);
            addStat(res.gpuStats, s.gpuBusy);
            if (s.tBatDeci > -100 && s.tBatDeci < 900) addStat(res.batTempStats, s.tempBatC());
            if (s.tApDeci > -100 && s.tApDeci < 1200) addStat(res.apTempStats, s.tempApC());
            addStat(res.powerStats, s.powerWatts());
            addStat(res.capStats, s.cap);
            if (s.pingMs != null) addStat(res.pingStats, s.pingMs);
        }

        res.chartSamples = downsample(filtered, Math.max(20, maxPoints));

        // Merge logged anomalies with sample-derived anomalies (deduplicated roughly by kind+minute)
        List<Anomaly> mergedAnom = new ArrayList<>();
        if (loggedAnomalies != null) {
            for (Anomaly a : loggedAnomalies) {
                if (a.tsSec >= minTs && a.tsSec <= nowSec + 60) {
                    mergedAnom.add(a);
                }
            }
        }
        for (Anomaly da : detectSampleAnomalies(filtered)) {
            boolean dup = false;
            for (Anomaly ex : mergedAnom) {
                if (ex.kind.equals(da.kind) && Math.abs(ex.tsSec - da.tsSec) < 60) {
                    dup = true;
                    break;
                }
            }
            if (!dup) mergedAnom.add(da);
        }
        Collections.sort(mergedAnom, (a, b) -> Long.compare(b.tsSec, a.tsSec));
        res.anomalies = mergedAnom;

        res.sessions = detectSessions(filtered, mergedAnom);
        res.batteryLab = computeBatteryLab(filtered);
        return res;
    }

    public static List<Sample> downsample(List<Sample> list, int maxPoints) {
        if (list.size() <= maxPoints || maxPoints <= 2) return new ArrayList<>(list);
        List<Sample> out = new ArrayList<>(maxPoints);
        double step = (double) (list.size() - 1) / (double) (maxPoints - 1);
        for (int i = 0; i < maxPoints; i++) {
            int idx = (int) Math.round(i * step);
            if (idx >= list.size()) idx = list.size() - 1;
            out.add(list.get(idx));
        }
        return out;
    }

    public static List<Session> detectSessions(List<Sample> samples, List<Anomaly> anomalies) {
        List<Session> sessions = new ArrayList<>();
        if (samples.isEmpty()) return sessions;

        List<List<Sample>> groups = new ArrayList<>();
        List<Sample> cur = new ArrayList<>();
        cur.add(samples.get(0));
        for (int i = 1; i < samples.size(); i++) {
            Sample prev = samples.get(i - 1);
            Sample next = samples.get(i);
            boolean gap = (next.tsSec - prev.tsSec) > SESSION_GAP_SEC;
            boolean presetChanged = !prev.preset.equals(next.preset) && !next.preset.isEmpty();
            if (gap || presetChanged) {
                groups.add(cur);
                cur = new ArrayList<>();
            }
            cur.add(next);
        }
        groups.add(cur);

        int idx = 1;
        for (List<Sample> g : groups) {
            if (g.size() < 2) continue;
            Session s = new Session();
            s.index = idx++;
            s.startSec = g.get(0).tsSec;
            s.endSec = g.get(g.size() - 1).tsSec;
            s.preset = g.get(g.size() - 1).preset.isEmpty() ? "custom" : g.get(g.size() - 1).preset;
            s.sampleCount = g.size();
            double sumCpu = 0, maxCpu = 0, sumGpu = 0, sumBat = 0, maxBat = -999, sumAp = 0, sumPwr = 0;
            int holdCnt = 0;
            for (Sample x : g) {
                sumCpu += x.cpuPct;
                if (x.cpuPct > maxCpu) maxCpu = x.cpuPct;
                sumGpu += x.gpuBusy;
                sumBat += x.tempBatC();
                if (x.tempBatC() > maxBat) maxBat = x.tempBatC();
                sumAp += x.tempApC();
                sumPwr += x.powerWatts();
                if (x.usbOnline && (x.holdActive || x.hwPaused)) holdCnt++;
            }
            s.avgCpu = sumCpu / g.size();
            s.maxCpu = maxCpu;
            s.avgGpu = sumGpu / g.size();
            s.avgBatTemp = sumBat / g.size();
            s.maxBatTemp = maxBat;
            s.avgApTemp = sumAp / g.size();
            s.avgPowerW = sumPwr / g.size();
            s.holdSharePct = (holdCnt * 100.0) / g.size();
            if (anomalies != null) {
                for (Anomaly a : anomalies) {
                    if (a.tsSec >= s.startSec && a.tsSec <= s.endSec) s.anomalyCount++;
                }
            }
            sessions.add(s);
        }
        return sessions;
    }

    public static BatteryLabStats computeBatteryLab(List<Sample> samples) {
        BatteryLabStats b = new BatteryLabStats();
        if (samples.isEmpty()) return b;
        b.durationSec = Math.max(0L, samples.get(samples.size() - 1).tsSec - samples.get(0).tsSec);

        double sumPower = 0;
        double chargedPct = 0;
        int prevCap = samples.get(0).cap;
        for (int i = 0; i < samples.size(); i++) {
            Sample s = samples.get(i);
            long dtSec = (i == 0) ? 10L : Math.min(120L, Math.max(1L, s.tsSec - samples.get(i - 1).tsSec));
            double dtMin = dtSec / 60.0;
            if (s.usbOnline && (s.holdActive || s.hwPaused)) {
                b.holdMinutes += dtMin;
            } else if (s.usbOnline) {
                b.chargeMinutes += dtMin;
            } else {
                b.dischargeMinutes += dtMin;
            }
            double w = s.powerWatts();
            sumPower += w;
            if (w > b.peakChargeW) b.peakChargeW = w;
            if (w < b.peakDischargeW) b.peakDischargeW = w;

            addStat(b.batTemp, s.tempBatC());
            if (s.tBatDeci >= 400) b.minutesOver40C += dtMin;

            if (s.cap > prevCap) {
                chargedPct += (s.cap - prevCap);
            }
            prevCap = s.cap;
        }
        double totalMin = b.holdMinutes + b.chargeMinutes + b.dischargeMinutes;
        b.holdSharePct = totalMin > 0 ? (b.holdMinutes * 100.0 / totalMin) : 0.0;
        b.avgPowerW = sumPower / samples.size();
        b.equivCycles = chargedPct / 100.0;
        return b;
    }

    public static String toCsvExport(List<Sample> samples) {
        StringBuilder sb = new StringBuilder();
        sb.append("ts_epoch,cpu_pct,a55_pct,a75_pct,cores_pct,c0_mhz,c6_mhz,gpu_pct,gpu_mhz,t_cpu_c,t_pmic_c,t_bat_c,t_ap_c,t_wifi_c,ram_used_mb,ram_tot_mb,zram_orig_mb,zram_comp_mb,cap_pct,ibat_a,vbat_v,power_w,vbus_mv,usb_online,hold_active,hw_paused,wifi_rssi,ping_ms,jitter_ms,loss_pct,preset,perf_mode\n");
        for (Sample s : samples) {
            StringBuilder cStr = new StringBuilder();
            for (int i = 0; i < 8; i++) {
                if (i > 0) cStr.append('/');
                cStr.append(s.cores[i]);
            }
            sb.append(s.tsSec).append(',')
              .append(s.cpuPct).append(',')
              .append(s.a55Pct).append(',')
              .append(s.a75Pct).append(',')
              .append(cStr).append(',')
              .append(s.c0Mhz).append(',')
              .append(s.c6Mhz).append(',')
              .append(s.gpuBusy).append(',')
              .append(s.gpuMhz).append(',')
              .append(fmt1(s.tempCpuC())).append(',')
              .append(fmt1(s.tPmicDeci / 10.0)).append(',')
              .append(fmt1(s.tempBatC())).append(',')
              .append(fmt1(s.tempApC())).append(',')
              .append(fmt1(s.tWifiDeci / 10.0)).append(',')
              .append(s.ramUsedMb).append(',')
              .append(s.ramTotMb).append(',')
              .append(s.zramOrigMb).append(',')
              .append(s.zramCompMb).append(',')
              .append(s.cap).append(',')
              .append(fmt2(s.ibatUa / 1_000_000.0)).append(',')
              .append(fmt2(s.vbatUv / 1_000_000.0)).append(',')
              .append(fmt2(s.powerWatts())).append(',')
              .append(s.vbusMv).append(',')
              .append(s.usbOnline ? 1 : 0).append(',')
              .append(s.holdActive ? 1 : 0).append(',')
              .append(s.hwPaused ? 1 : 0).append(',')
              .append(s.wifiRssi != null ? s.wifiRssi : "N/A").append(',')
              .append(s.pingMs != null ? fmt1(s.pingMs) : "N/A").append(',')
              .append(s.jitterMs != null ? fmt1(s.jitterMs) : "N/A").append(',')
              .append(s.lossPct != null ? s.lossPct : "N/A").append(',')
              .append(s.preset).append(',')
              .append(s.perfMode).append('\n');
        }
        return sb.toString();
    }

    public static String toJsonResponse(WindowResult r) {
        StringBuilder sb = new StringBuilder(4096);
        sb.append('{');
        sb.append("\"now_sec\":").append(r.nowSec)
          .append(",\"window_sec\":").append(r.windowSec)
          .append(",\"raw_count\":").append(r.rawCount)
          .append(",\"stats\":{")
          .append("\"cpu\":").append(statJson(r.cpuStats, 1)).append(',')
          .append("\"gpu\":").append(statJson(r.gpuStats, 1)).append(',')
          .append("\"t_bat\":").append(statJson(r.batTempStats, 1)).append(',')
          .append("\"t_ap\":").append(statJson(r.apTempStats, 1)).append(',')
          .append("\"power\":").append(statJson(r.powerStats, 2)).append(',')
          .append("\"cap\":").append(statJson(r.capStats, 0)).append(',')
          .append("\"ping\":").append(statJson(r.pingStats, 1))
          .append('}');

        sb.append(",\"battery_hw\":{")
          .append("\"health\":").append(SafetyManager.jsonQuote(r.batteryHw.health))
          .append(",\"status\":").append(SafetyManager.jsonQuote(r.batteryHw.status))
          .append(",\"technology\":").append(SafetyManager.jsonQuote(r.batteryHw.technology))
          .append(",\"cycle_count\":").append(r.batteryHw.cycleCount != null ? r.batteryHw.cycleCount : "null")
          .append(",\"charge_full_mah\":").append(r.batteryHw.chargeFullMah != null ? r.batteryHw.chargeFullMah : "null")
          .append(",\"charge_design_mah\":").append(r.batteryHw.chargeDesignMah != null ? r.batteryHw.chargeDesignMah : "null")
          .append(",\"charge_counter_mah\":").append(r.batteryHw.chargeCounterMah != null ? r.batteryHw.chargeCounterMah : "null");
        Double wear = r.batteryHw.wearHealthPct();
        sb.append(",\"wear_health_pct\":").append(wear != null ? fmt1(wear) : "null").append('}');

        sb.append(",\"battery_lab\":{")
          .append("\"duration_sec\":").append(r.batteryLab.durationSec)
          .append(",\"hold_min\":").append(fmt1(r.batteryLab.holdMinutes))
          .append(",\"charge_min\":").append(fmt1(r.batteryLab.chargeMinutes))
          .append(",\"discharge_min\":").append(fmt1(r.batteryLab.dischargeMinutes))
          .append(",\"hold_share_pct\":").append(fmt1(r.batteryLab.holdSharePct))
          .append(",\"avg_power_w\":").append(fmt2(r.batteryLab.avgPowerW))
          .append(",\"peak_charge_w\":").append(fmt2(r.batteryLab.peakChargeW))
          .append(",\"peak_discharge_w\":").append(fmt2(r.batteryLab.peakDischargeW))
          .append(",\"equiv_cycles\":").append(fmt2(r.batteryLab.equivCycles))
          .append(",\"min_over_40c\":").append(fmt1(r.batteryLab.minutesOver40C))
          .append('}');

        sb.append(",\"samples\":[");
        for (int i = 0; i < r.chartSamples.size(); i++) {
            if (i > 0) sb.append(',');
            Sample s = r.chartSamples.get(i);
            sb.append('{')
              .append("\"ts\":").append(s.tsSec)
              .append(",\"cpu\":").append(s.cpuPct)
              .append(",\"a55\":").append(s.a55Pct)
              .append(",\"a75\":").append(s.a75Pct)
              .append(",\"c0_mhz\":").append(s.c0Mhz)
              .append(",\"c6_mhz\":").append(s.c6Mhz)
              .append(",\"gpu\":").append(s.gpuBusy)
              .append(",\"gpu_mhz\":").append(s.gpuMhz)
              .append(",\"t_bat\":").append(fmt1(s.tempBatC()))
              .append(",\"t_ap\":").append(fmt1(s.tempApC()))
              .append(",\"t_cpu\":").append(fmt1(s.tempCpuC()))
              .append(",\"ram_used\":").append(s.ramUsedMb)
              .append(",\"zram_orig\":").append(s.zramOrigMb)
              .append(",\"cap\":").append(s.cap)
              .append(",\"pwr\":").append(fmt2(s.powerWatts()))
              .append(",\"ibat\":").append(fmt2(s.ibatUa / 1_000_000.0))
              .append(",\"vbat\":").append(fmt2(s.vbatUv / 1_000_000.0))
              .append(",\"usb\":").append(s.usbOnline ? 1 : 0)
              .append(",\"hold\":").append(s.holdActive ? 1 : 0)
              .append(",\"rssi\":").append(s.wifiRssi != null ? s.wifiRssi : "null")
              .append(",\"ping\":").append(s.pingMs != null ? fmt1(s.pingMs) : "null")
              .append(",\"preset\":").append(SafetyManager.jsonQuote(s.preset))
              .append('}');
        }
        sb.append(']');

        sb.append(",\"anomalies\":[");
        int maxAnom = Math.min(r.anomalies.size(), 40);
        for (int i = 0; i < maxAnom; i++) {
            if (i > 0) sb.append(',');
            Anomaly a = r.anomalies.get(i);
            sb.append('{')
              .append("\"ts\":").append(a.tsSec)
              .append(",\"kind\":").append(SafetyManager.jsonQuote(a.kind))
              .append(",\"sev\":").append(SafetyManager.jsonQuote(a.severity))
              .append(",\"msg\":").append(SafetyManager.jsonQuote(a.message))
              .append('}');
        }
        sb.append(']');

        sb.append(",\"sessions\":[");
        int sStart = Math.max(0, r.sessions.size() - 20);
        boolean firstS = true;
        for (int i = r.sessions.size() - 1; i >= sStart; i--) {
            Session ses = r.sessions.get(i);
            if (!firstS) sb.append(',');
            firstS = false;
            sb.append('{')
              .append("\"id\":").append(ses.index)
              .append(",\"start\":").append(ses.startSec)
              .append(",\"end\":").append(ses.endSec)
              .append(",\"preset\":").append(SafetyManager.jsonQuote(ses.preset))
              .append(",\"count\":").append(ses.sampleCount)
              .append(",\"avg_cpu\":").append(fmt1(ses.avgCpu))
              .append(",\"max_cpu\":").append(fmt1(ses.maxCpu))
              .append(",\"avg_gpu\":").append(fmt1(ses.avgGpu))
              .append(",\"avg_bat\":").append(fmt1(ses.avgBatTemp))
              .append(",\"max_bat\":").append(fmt1(ses.maxBatTemp))
              .append(",\"avg_ap\":").append(fmt1(ses.avgApTemp))
              .append(",\"avg_pwr\":").append(fmt2(ses.avgPowerW))
              .append(",\"hold_pct\":").append(fmt1(ses.holdSharePct))
              .append(",\"anom\":").append(ses.anomalyCount)
              .append('}');
        }
        sb.append(']');

        sb.append('}');
        return sb.toString();
    }

    private static void addStat(MetricStats st, double v) {
        if (st.count == 0) {
            st.min = v;
            st.avg = v;
            st.max = v;
        } else {
            if (v < st.min) st.min = v;
            if (v > st.max) st.max = v;
            st.avg += (v - st.avg) / (st.count + 1);
        }
        st.count++;
    }

    private static String statJson(MetricStats st, int decimals) {
        if (!st.hasData()) return "{\"min\":null,\"avg\":null,\"max\":null,\"n\":0}";
        String f = decimals == 0 ? "%.0f" : (decimals == 1 ? "%.1f" : "%.2f");
        return String.format(Locale.US, "{\"min\":" + f + ",\"avg\":" + f + ",\"max\":" + f + ",\"n\":%d}",
                st.min, st.avg, st.max, st.count);
    }

    private static int parseIntSafe(String s, int def) {
        try { return Integer.parseInt(s.trim()); } catch (Exception e) { return def; }
    }

    private static long parseLongSafe(String s, long def) {
        try { return Long.parseLong(s.trim()); } catch (Exception e) { return def; }
    }

    private static Integer parseNullableInt(String s, int sentinel) {
        String t = s.trim();
        if (t.isEmpty() || "na".equalsIgnoreCase(t) || "null".equalsIgnoreCase(t)) return null;
        try {
            int v = Integer.parseInt(t);
            return v == sentinel ? null : v;
        } catch (Exception e) {
            return null;
        }
    }

    private static Double parseNullableDouble(String s, double sentinel) {
        String t = s.trim();
        if (t.isEmpty() || "na".equalsIgnoreCase(t) || "null".equalsIgnoreCase(t)) return null;
        try {
            double v = Double.parseDouble(t);
            return Math.abs(v - sentinel) < 0.001 ? null : v;
        } catch (Exception e) {
            return null;
        }
    }

    private static int clampInt(int v, int lo, int hi) {
        return Math.max(lo, Math.min(hi, v));
    }

    private static String fmt1(double v) {
        return String.format(Locale.US, "%.1f", v);
    }

    private static String fmt2(double v) {
        return String.format(Locale.US, "%.2f", v);
    }
}
