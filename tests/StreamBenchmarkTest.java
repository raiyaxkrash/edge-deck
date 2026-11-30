import com.digma.edgedeck.BenchmarkLab;
import com.digma.edgedeck.BenchmarkLab.AbMetricDelta;
import com.digma.edgedeck.BenchmarkLab.BenchRun;
import com.digma.edgedeck.BenchmarkLab.BenchSample;
import com.digma.edgedeck.StreamLab;
import com.digma.edgedeck.StreamLab.CodecStat;
import com.digma.edgedeck.StreamLab.ModeCompare;
import com.digma.edgedeck.StreamLab.ProbeSample;
import com.digma.edgedeck.StreamLab.ScoreReport;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * Host JVM unit tests for Phase 4: StreamLab scoring/band-channel/Stock-vs-LL comparison
 * and BenchmarkLab aggregation/A-B delta calculations.
 */
public final class StreamBenchmarkTest {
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
        System.out.println("=== Edge Deck StreamLab & BenchmarkLab (Phase 4) Unit Tests ===");

        // 1. Frequency -> band & channel mapping
        ProbeSample f5 = new ProbeSample();
        f5.freqMhz = 5180;
        StreamLab.resolveBandAndChannel(f5);
        check("5180 MHz resolves to 5 GHz channel 36", "5 GHz".equals(f5.band) && f5.channel == 36);

        ProbeSample f24 = new ProbeSample();
        f24.freqMhz = 2437;
        StreamLab.resolveBandAndChannel(f24);
        check("2437 MHz resolves to 2.4 GHz channel 6", "2.4 GHz".equals(f24.band) && f24.channel == 6);

        // 2. Stability scoring & transparent diagnostics
        ProbeSample na = new ProbeSample();
        ScoreReport rNa = StreamLab.evaluateStability(na);
        check("Disconnected Wi-Fi yields score=-1 and N/A", rNa.score == -1 && "N/A".equals(rNa.grade));

        ProbeSample ideal = new ProbeSample();
        ideal.tsEpoch = 1700001000L;
        ideal.ssid = "Home5G";
        ideal.rssiDbm = -51;
        ideal.freqMhz = 5180;
        ideal.linkMbps = 390;
        ideal.wifiLl = true;
        ideal.modeTag = "ll";
        ideal.pingAvgMs = 3.2;
        ideal.jitterMs = 0.8;
        ideal.lossPct = 0.0;
        ideal.wifiTempDeciC = 410;
        StreamLab.resolveBandAndChannel(ideal);
        ScoreReport rIdeal = StreamLab.evaluateStability(ideal);
        check("Ideal 5 GHz + LL + low ping/jitter scores 100 (Отлично)",
                rIdeal.score == 100 && "Отлично".equals(rIdeal.grade));

        ProbeSample noisy = new ProbeSample();
        noisy.tsEpoch = 1700001100L;
        noisy.ssid = "Home24";
        noisy.rssiDbm = -77;
        noisy.freqMhz = 2412;
        noisy.linkMbps = 72;
        noisy.wifiLl = false;
        noisy.modeTag = "stock";
        noisy.pingAvgMs = 28.0;
        noisy.jitterMs = 11.5;
        noisy.lossPct = 3.0;
        noisy.duraspeedOn = true;
        noisy.wifiTempDeciC = 540;
        StreamLab.resolveBandAndChannel(noisy);
        ScoreReport rNoisy = StreamLab.evaluateStability(noisy);
        check("2.4 GHz + weak RSSI + jitter + loss drops score below 30 (Плохо)",
                rNoisy.score >= 0 && rNoisy.score < 30 && "Плохо".equals(rNoisy.grade));
        check("Diagnostic issues identify BAND_24G, RSSI_CRIT, JITTER_HIGH, PKT_LOSS",
                rNoisy.issues.stream().anyMatch(i -> "BAND_24G".equals(i.code))
                        && rNoisy.issues.stream().anyMatch(i -> "JITTER_HIGH".equals(i.code))
                        && rNoisy.issues.stream().anyMatch(i -> "PKT_LOSS".equals(i.code)));

        // 3. Stock vs Low-Latency comparison & JSON roundtrip
        ProbeSample stockGood = new ProbeSample();
        stockGood.tsEpoch = 1700001200L;
        stockGood.rssiDbm = -53;
        stockGood.freqMhz = 5180;
        stockGood.linkMbps = 390;
        stockGood.wifiLl = false;
        stockGood.modeTag = "stock";
        stockGood.pingAvgMs = 9.4;
        stockGood.jitterMs = 4.6;
        stockGood.lossPct = 0.0;
        StreamLab.resolveBandAndChannel(stockGood);

        List<ProbeSample> sessions = Arrays.asList(stockGood, ideal);
        ModeCompare cmp = StreamLab.compareStockVsLowLatency(sessions);
        check("Stock vs LL comparison computes exact averages",
                cmp.stockCount == 1 && cmp.llCount == 1
                        && cmp.llAvgPing < cmp.stockAvgPing
                        && cmp.llAvgJitter < cmp.stockAvgJitter
                        && cmp.llAvgScore > cmp.stockAvgScore);

        String sessJson = StreamLab.sessionsToJson(sessions);
        List<ProbeSample> reSess = StreamLab.sessionsFromJson(sessJson);
        check("Stream sessions JSON roundtrip preserves count and RSSI/ping",
                reSess.size() == 2 && reSess.get(1).rssiDbm == -51 && Math.abs(reSess.get(0).pingAvgMs - 9.4) < 0.01);

        CodecStat cs = new CodecStat();
        cs.codec = "c2.mtk.hevc.decoder";
        cs.width = 1920; cs.height = 1080; cs.latAvgMs = 8.74; cs.frames = 35717;
        String uiBundle = StreamLab.buildUiBundleJson(ideal, Arrays.asList(cs), null, sessions);
        check("UI bundle JSON embeds codecs, score, and null gfx when N/A",
                uiBundle.contains("c2.mtk.hevc.decoder") && uiBundle.contains("\"gfx\":null"));

        // 4. BenchmarkLab summarize & A/B compare
        List<BenchSample> runASamples = new ArrayList<>();
        for (int i = 0; i < 4; i++) {
            BenchSample b = new BenchSample();
            b.offsetSec = i * 2;
            b.batTempDeciC = 360 + i * 5;
            b.apTempDeciC = 480 + i * 10;
            b.powerWatts = 5.4;
            b.c0Mhz = 1500;
            b.c6Mhz = (i < 2) ? 2000 : 1200; // thermal droop to 60%
            b.gpuMhz = 820;
            b.cpuPct = 55;
            b.gpuBusy = 65;
            b.pingMs = 11.2;
            b.jitterMs = 4.2;
            runASamples.add(b);
        }
        BenchRun stockRun = BenchmarkLab.summarize("run_a", "Stock M3", "travel", "eco", false,
                "com.limelight.noir", 16, 1700002000L, runASamples);

        List<BenchSample> runBSamples = new ArrayList<>();
        for (int i = 0; i < 4; i++) {
            BenchSample b = new BenchSample();
            b.offsetSec = i * 2;
            b.batTempDeciC = 330;
            b.apTempDeciC = 420;
            b.powerWatts = 2.9;
            b.c0Mhz = 1500;
            b.c6Mhz = 1800; // rock steady 100%
            b.gpuMhz = 820;
            b.cpuPct = 48;
            b.gpuBusy = 60;
            b.pingMs = 3.5;
            b.jitterMs = 0.9;
            b.p50Ms = 14;
            b.p95Ms = 21;
            b.jankyPct = 1.2;
            runBSamples.add(b);
        }
        BenchRun edgeRun = BenchmarkLab.summarize("run_b", "Edge Deck M1", "monitor", "stream", true,
                "com.limelight.noir", 16, 1700002100L, runBSamples);

        check("Stock droop reduces C6 stability below 80%, while steady run is 100%",
                stockRun.c6StabilityPct < 80.0 && Math.abs(edgeRun.c6StabilityPct - 100.0) < 0.1);
        List<AbMetricDelta> deltas = BenchmarkLab.abCompare(stockRun, edgeRun);
        check("A/B compare produces 8 metric rows including N/A when Run A gfx is absent",
                deltas.size() == 8 && "N/A".equals(deltas.get(7).valA) && deltas.get(7).valB.contains("14/21"));

        String runsJson = BenchmarkLab.runsToJson(Arrays.asList(stockRun, edgeRun));
        List<BenchRun> reRuns = BenchmarkLab.runsFromJson(runsJson);
        check("Benchmark runs JSON roundtrip preserves count and metrics",
                reRuns.size() == 2 && "Edge Deck M1".equals(reRuns.get(1).name) && reRuns.get(1).wifiLl);

        System.out.println("Result: " + passed + " passed, " + failed + " failed");
        if (failed > 0) System.exit(1);
    }
}
