import com.digma.edgedeck.SafetyManager;
import com.digma.edgedeck.core.EdgeEventBus;
import com.digma.edgedeck.core.EdgePlatform;
import com.digma.edgedeck.hal.AdapterRegistry;
import com.digma.edgedeck.hal.DigmaProEdgeAdapter;
import com.digma.edgedeck.hal.GenericAndroidReadOnlyAdapter;
import com.digma.edgedeck.hal.HardwareAdapter;
import com.digma.edgedeck.hal.HardwareAdapter.CapabilitySet;
import com.digma.edgedeck.hal.HardwareAdapter.CommandRunner;
import com.digma.edgedeck.hal.HardwareAdapter.DeviceIdentity;
import com.digma.edgedeck.hal.HardwareAdapter.HardwareLimits;
import com.digma.edgedeck.hal.HardwareAdapter.SysfsPaths;
import com.digma.edgedeck.hal.HardwareAdapter.WriteOp;
import com.digma.edgedeck.hal.HardwareAdapter.WriteResult;
import com.digma.edgedeck.hal.MockDeviceAdapter;
import java.util.Collections;
import java.util.HashMap;
import java.util.Map;

/**
 * Host JVM unit tests for Phase 5 Modular Core & Hardware Adapters:
 * AdapterRegistry detection, DigmaProEdgeAdapter, GenericAndroidReadOnlyAdapter,
 * MockDeviceAdapter fault injection, EdgeEventBus, and EdgePlatform safety gating.
 */
public final class ModularCoreHalTest {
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
        System.out.println("=== Edge Deck Modular Core & EDGE HAL (Phase 5) Unit Tests ===");

        // 1. AdapterRegistry device detection & safe fallback
        AdapterRegistry reg = new AdapterRegistry();
        DeviceIdentity digmaId = new DeviceIdentity();
        digmaId.model = "Edge TA2D1M01";
        digmaId.platform = "mt6768";
        digmaId.firmwareId = "DIGMA_PRO_Edge_TA2D1M01_10.07.2026";
        HardwareAdapter resolvedDigma = reg.resolve(digmaId);
        check("Resolves TA2D1M01 to DigmaProEdgeAdapter with SUPPORTED_VERIFIED",
                DigmaProEdgeAdapter.ADAPTER_ID.equals(resolvedDigma.id())
                        && SafetyManager.COMPAT_VERIFIED.equals(resolvedDigma.compatLevel(digmaId))
                        && resolvedDigma.capabilities().powerPathHold);

        DeviceIdentity unknownId = new DeviceIdentity();
        unknownId.model = "Snapdragon Tab S9";
        unknownId.platform = "kalama";
        unknownId.firmwareId = "OTHER_FW_1.0";
        HardwareAdapter resolvedUnknown = reg.resolve(unknownId);
        check("Unknown tablet falls back to GenericAndroidReadOnlyAdapter",
                GenericAndroidReadOnlyAdapter.ADAPTER_ID.equals(resolvedUnknown.id())
                        && !resolvedUnknown.capabilities().chargeLimit
                        && SafetyManager.COMPAT_UNSUPPORTED.equals(resolvedUnknown.compatLevel(unknownId)));

        WriteResult roDeny = resolvedUnknown.writeAndVerify(null, new WriteOp("chargeLimit", "/proc/x", "0 1"));
        check("GenericAndroidReadOnlyAdapter rejects hardware write", !roDeny.ok && roDeny.error.contains("READ_ONLY"));

        // 2. Pluggable third-party HardwareAdapter registration without modifying EdgePlatform
        reg.register(new HardwareAdapter() {
            @Override public String id() { return "sample_qcom_tablet"; }
            @Override public String displayName() { return "Sample Qualcomm Tablet"; }
            @Override public String socFamily() { return "Snapdragon"; }
            @Override public boolean matches(DeviceIdentity id) { return "kalama".equals(id.platform); }
            @Override public String compatLevel(DeviceIdentity id) { return SafetyManager.COMPAT_PARTIAL; }
            @Override public CapabilitySet capabilities() { return new CapabilitySet(); }
            @Override public SysfsPaths paths() { return new SysfsPaths(); }
            @Override public HardwareLimits limits() { return new HardwareLimits(); }
            @Override public SafetyManager.TelemetrySnapshot readTelemetry(CommandRunner r) { return new SafetyManager.TelemetrySnapshot(); }
            @Override public WriteResult writeAndVerify(CommandRunner r, WriteOp op) { return new WriteResult(false, "", "UNIMPL"); }
            @Override public boolean restoreStock(CommandRunner r, Map<String, String> b) { return true; }
        });
        check("Custom Snapdragon adapter resolves dynamically via AdapterRegistry",
                "sample_qcom_tablet".equals(reg.resolve(unknownId).id()));

        // 3. EdgePlatform + MockDeviceAdapter + EdgeEventBus
        MockDeviceAdapter mock = new MockDeviceAdapter();
        EdgePlatform platform = new EdgePlatform(reg, digmaId, mock);
        platform.useAdapter(mock, mock);

        final int[] eventCount = { 0 };
        platform.events().subscribe(ev -> eventCount[0]++);

        SafetyManager.SafetyReport rep = platform.probeAndEvaluate();
        check("Healthy MockDeviceAdapter telemetry evaluates to OK and emits event",
                "OK".equals(rep.level) && !rep.safeFallback && eventCount[0] >= 1);

        WriteResult wrOk = platform.applySafeWrite(
                new WriteOp("gpuGedBoost", mock.paths().gpuBoostNode, "1"));
        check("applySafeWrite succeeds and passes read-after-write verify",
                wrOk.ok && "1".equals(wrOk.readback));

        // Simulate thermal override >= 45.0C -> must block GPU boost!
        mock.setNode(mock.paths().batTempNode, "455");
        WriteResult wrHot = platform.applySafeWrite(
                new WriteOp("gpuGedBoost", mock.paths().gpuBoostNode, "1"));
        check("applySafeWrite blocks GPU boost at 45.5C thermal override",
                !wrHot.ok && wrHot.error.contains("THERMAL_BLOCKED"));

        // Safe restore current_cmd=0 0 must STILL succeed even during overheat/fault!
        WriteResult wrSafeExit = platform.applySafeWrite(
                new WriteOp("chargeLimit", mock.paths().chargeCmdNode, "0 0"));
        check("Safe restore current_cmd=0 0 allowed during thermal override", wrSafeExit.ok);

        // Simulate write-verify mismatch
        mock.setNode(mock.paths().batTempNode, "320");
        mock.setVerifyMismatchPath(mock.paths().cpu6MinFreqNode);
        WriteResult wrMismatch = platform.applySafeWrite(
                new WriteOp("cpuFreqFloor", mock.paths().cpu6MinFreqNode, "1354000"));
        check("Read-after-write mismatch detected and reported as failure",
                !wrMismatch.ok && wrMismatch.error.contains("VERIFY_MISMATCH"));
        mock.setVerifyMismatchPath("");

        // Simulate sensor read fault -> blocks mutations in SAFE_FALLBACK
        mock.setSensorFault(true);
        WriteResult wrFault = platform.applySafeWrite(
                new WriteOp("gpuGedBoost", mock.paths().gpuBoostNode, "1"));
        check("Sensor fault puts EdgePlatform into SAFE_FALLBACK and blocks GPU boost",
                !wrFault.ok && wrFault.error.contains("SAFETY_BLOCKED"));
        mock.setSensorFault(false);

        // Baseline stock restoration
        Map<String, String> baseline = new HashMap<>();
        baseline.put(mock.paths().gpuBoostNode, "0");
        boolean restored = platform.restoreStock(baseline);
        check("restoreStock restores baseline values and emits STOCK_RESTORED",
                restored && "0".equals(mock.readNode(mock.paths().gpuBoostNode))
                        && platform.events().recentEvents().stream().anyMatch(e -> e.type == EdgeEventBus.Type.STOCK_RESTORED));

        String summary = platform.getAdapterSummaryJson();
        check("Adapter summary JSON contains adapterId and registered list",
                summary.contains(MockDeviceAdapter.ADAPTER_ID) && summary.contains("registered"));

        System.out.println("Result: " + passed + " passed, " + failed + " failed");
        if (failed > 0) System.exit(1);
    }
}
