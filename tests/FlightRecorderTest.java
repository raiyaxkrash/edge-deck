import com.digma.edgedeck.FlightRecorder;
import com.digma.edgedeck.FlightRecorder.Anomaly;
import com.digma.edgedeck.FlightRecorder.BatteryHwInfo;
import com.digma.edgedeck.FlightRecorder.Sample;
import com.digma.edgedeck.FlightRecorder.WindowResult;
import java.util.List;

/**
 * Host JVM unit test suite for FlightRecorder CSV parsing, window slicing,
 * anomaly detection, session segmentation, Battery Lab wear-sanity, and exports.
 */
public final class FlightRecorderTest {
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
        System.out.println("=== Edge Deck FlightRecorder Unit Tests ===");

        long baseTs = 1700000000L;
        String csv = ""
                + "# comment header\n"
                + (baseTs + 10) + ",18,15,28,10/12/15/18/14/20/25/31,1050,1450,24,450,410,360,310,350,330,2800,5800,900,450,79,800000,4050000,5000,1,0,0,-52,na,na,na,monitor,stream,\n"
                + (baseTs + 20) + ",22,18,34,12/14/16/20/18/22/30/38,1050,1500,32,520,430,370,320,360,340,2850,5800,910,455,80,20000,4080000,5000,1,1,0,-51,12.4,1.2,0,monitor,stream,\n"
                + (baseTs + 30) + ",65,42,88,30/35/40/45/42/50/85/91,1500,2000,72,820,580,440,425,530,380,3100,5800,950,475,80,-350000,4010000,5000,1,0,0,-55,52.0,18.0,5,gaming,boost,THERM_STEP\n"
                + (baseTs + 40) + ",70,45,92,32/38/42/48/46/55/90/94,1500,1300,75,820,760,460,455,610,400,3150,5800,960,480,79,-420000,3990000,5000,1,0,0,-999,na,na,na,gaming,boost,THERM_STEP\n"
                + "malformed,line,only,4,cols\n";

        List<Sample> samples = FlightRecorder.parseCsvRecords(csv);
        check("Parses 4 valid rows and skips malformed/comment", samples.size() == 4);
        check("Core array parsed (core 7 on row 3 == 91)", samples.get(2).cores[7] == 91);
        check("Power calculation matches Vbat*Ibat", Math.abs(samples.get(0).powerWatts() - 3.24) < 0.01);
        check("RSSI -999 sentinel mapped to null (N/A)", samples.get(3).wifiRssi == null && samples.get(0).wifiRssi == -52);
        check("Ping 'na' mapped to null", samples.get(0).pingMs == null && Math.abs(samples.get(1).pingMs - 12.4) < 0.01);

        // Battery HW info & broken kernel DT wear guard (2946 mAh vs 294 mAh design)
        BatteryHwInfo brokenDt = FlightRecorder.parseBatteryHwInfo(
                "health=Good\nstatus=Discharging\ncycle_count=1\ncharge_full=2946000\ncharge_full_design=294000\ncharge_counter=2445180\ntechnology=Li-ion\n");
        check("Battery HW reads chargeFullMah=2946 & cycleCount=1",
                brokenDt.chargeFullMah != null && brokenDt.chargeFullMah == 2946 && brokenDt.cycleCount == 1);
        check("Broken DT design (10x mismatch) yields null wearHealthPct (N/A)", brokenDt.wearHealthPct() == null);

        BatteryHwInfo saneDt = FlightRecorder.parseBatteryHwInfo(
                "charge_full=4800000\ncharge_full_design=5000000\n");
        check("Sane DT yields 96.0% wearHealthPct",
                saneDt.wearHealthPct() != null && Math.abs(saneDt.wearHealthPct() - 96.0) < 0.1);

        // Window query, anomalies, sessions, battery lab
        List<Anomaly> logged = FlightRecorder.parseAnomalies((baseTs + 25) + "|DAEMON_ERR|WARN|Test warning\n");
        WindowResult wr = FlightRecorder.queryWindow(samples, logged, brokenDt, baseTs + 45, 900, 120);
        check("Window rawCount == 4", wr.rawCount == 4);
        check("Stats CPU min=18 max=70", wr.cpuStats.min == 18.0 && wr.cpuStats.max == 70.0);
        check("Detects 2 sessions (monitor -> gaming)", wr.sessions.size() == 2);
        check("Detects OVERHEAT, THERMAL_THROTTLE, USB_UNEXPECTED_DRAIN, PING_SPIKE, DAEMON_ERR",
                hasKind(wr.anomalies, "OVERHEAT")
                && hasKind(wr.anomalies, "THERMAL_THROTTLE")
                && hasKind(wr.anomalies, "USB_UNEXPECTED_DRAIN")
                && hasKind(wr.anomalies, "PING_SPIKE")
                && hasKind(wr.anomalies, "DAEMON_ERR"));
        check("BatteryLab records Power-Path hold share > 0", wr.batteryLab.holdSharePct > 0.0 && wr.batteryLab.minutesOver40C > 0.0);

        // Export CSV & JSON
        String csvExp = FlightRecorder.toCsvExport(samples);
        check("CSV export contains header and N/A for missing ping",
                csvExp.startsWith("ts_epoch,cpu_pct,") && csvExp.contains(",N/A,N/A,N/A,monitor"));
        String jsonExp = FlightRecorder.toJsonResponse(wr);
        check("JSON export contains expected top-level sections",
                jsonExp.contains("\"battery_hw\":") && jsonExp.contains("\"battery_lab\":")
                && jsonExp.contains("\"anomalies\":[") && jsonExp.contains("\"sessions\":["));

        // Downsampling check
        java.util.List<Sample> big = new java.util.ArrayList<>();
        for (int i = 0; i < 300; i++) {
            Sample s = new Sample();
            s.tsSec = baseTs + i * 10L;
            s.cpuPct = i % 100;
            big.add(s);
        }
        check("Downsample caps at 120 points preserving endpoints",
                FlightRecorder.downsample(big, 120).size() == 120
                && FlightRecorder.downsample(big, 120).get(119).tsSec == big.get(299).tsSec);

        System.out.println("=== SUMMARY: passed=" + passed + " failed=" + failed + " ===");
        if (failed > 0) System.exit(1);
    }

    private static boolean hasKind(List<Anomaly> list, String k) {
        for (Anomaly a : list) if (k.equals(a.kind)) return true;
        return false;
    }
}
