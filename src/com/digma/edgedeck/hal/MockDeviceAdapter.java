package com.digma.edgedeck.hal;

import com.digma.edgedeck.SafetyManager;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Programmable in-memory MockDeviceAdapter for Host JVM tests (supports sensor faults,
 * thermal overrides, write-verify failures, and rollback verification without hardware).
 */
public final class MockDeviceAdapter implements HardwareAdapter, HardwareAdapter.CommandRunner {
    public static final String ADAPTER_ID = "mock_device_adapter";

    private final CapabilitySet caps = new CapabilitySet();
    private final SysfsPaths paths = new SysfsPaths();
    private final HardwareLimits limits = new HardwareLimits();
    private final Map<String, String> sysfsStore = new LinkedHashMap<>();
    private final List<String> writeLog = new ArrayList<>();

    private boolean forceSensorFault = false;
    private String forcedVerifyMismatchPath = "";

    public MockDeviceAdapter() {
        caps.powerPathHold = true;
        caps.chargeLimit = true;
        caps.bypass = true;
        caps.abcctControl = true;
        caps.chargeSpeedControl = true;
        caps.cpuFreqFloor = true;
        caps.gpuGedBoost = true;
        caps.wifiLowLatency = true;
        caps.wifiRfThermal = true;
        caps.audioDsp = true;

        paths.chargeCmdNode = "/mock/mtk_battery_cmd/current_cmd";
        paths.cpu0MinFreqNode = "/mock/cpu0/scaling_min_freq";
        paths.cpu6MinFreqNode = "/mock/cpu6/scaling_min_freq";
        paths.gpuBoostNode = "/mock/ged/boost_gpu_enable";
        paths.apTempNode = "/mock/thermal_zone11/temp";

        // Default healthy mock telemetry
        sysfsStore.put(paths.capacityNode, "78");
        sysfsStore.put(paths.batTempNode, "330");
        sysfsStore.put(paths.batVoltNode, "4020000");
        sysfsStore.put(paths.batCurrNode, "-850000");
        sysfsStore.put(paths.chargerOnlineNode, "1");
        sysfsStore.put(paths.apTempNode, "39000");
        sysfsStore.put(paths.chargeCmdNode, "0 0");
        sysfsStore.put(paths.cpu0MinFreqNode, "500000");
        sysfsStore.put(paths.cpu6MinFreqNode, "850000");
        sysfsStore.put(paths.gpuBoostNode, "0");
    }

    public void setSensorFault(boolean fault) { this.forceSensorFault = fault; }
    public void setVerifyMismatchPath(String path) { this.forcedVerifyMismatchPath = path != null ? path : ""; }
    public void setNode(String path, String val) { sysfsStore.put(path, val); }
    public List<String> getWriteLog() { return writeLog; }

    @Override
    public String readNode(String path) {
        if (forceSensorFault && (path.equals(paths.batTempNode) || path.equals(paths.capacityNode))) {
            return "";
        }
        String v = sysfsStore.get(path);
        return v != null ? v : "";
    }

    @Override
    public boolean writeNode(String path, String value) {
        writeLog.add(path + "=" + value);
        if (!path.equals(forcedVerifyMismatchPath)) {
            sysfsStore.put(path, value);
        } else {
            sysfsStore.put(path, "STUCK_HW_VAL");
        }
        return true;
    }

    @Override public String id() { return ADAPTER_ID; }
    @Override public String displayName() { return "Mock Hardware Adapter (Host JVM)"; }
    @Override public String socFamily() { return "Mock SoC"; }
    @Override public boolean matches(DeviceIdentity id) { return false; }
    @Override public String compatLevel(DeviceIdentity id) { return SafetyManager.COMPAT_VERIFIED; }
    @Override public CapabilitySet capabilities() { return caps; }
    @Override public SysfsPaths paths() { return paths; }
    @Override public HardwareLimits limits() { return limits; }

    @Override
    public SafetyManager.TelemetrySnapshot readTelemetry(CommandRunner runner) {
        CommandRunner r = runner != null ? runner : this;
        SafetyManager.TelemetrySnapshot snap = new SafetyManager.TelemetrySnapshot();
        snap.root = true;
        snap.compatLevel = SafetyManager.COMPAT_VERIFIED;
        snap.daemonAlive = true;
        try {
            String capS = r.readNode(paths.capacityNode);
            String tempS = r.readNode(paths.batTempNode);
            String voltS = r.readNode(paths.batVoltNode);
            if (capS.isEmpty() || tempS.isEmpty() || voltS.isEmpty()) {
                snap.telemetryValid = false;
                return snap;
            }
            snap.cap = Integer.parseInt(capS.trim());
            snap.tempDeciC = Integer.parseInt(tempS.trim());
            snap.vbatUv = Long.parseLong(voltS.trim());
            snap.apTempDeciC = Integer.parseInt(r.readNode(paths.apTempNode).trim()) / 100;
            snap.usbOnline = "1".equals(r.readNode(paths.chargerOnlineNode).trim());
            snap.telemetryValid = true;
        } catch (Exception e) {
            snap.telemetryValid = false;
        }
        return snap;
    }

    @Override
    public WriteResult writeAndVerify(CommandRunner runner, WriteOp op) {
        CommandRunner r = runner != null ? runner : this;
        if (op == null || op.path.isEmpty()) return new WriteResult(false, "", "INVALID_OP");
        r.writeNode(op.path, op.value);
        String rb = r.readNode(op.path);
        if (op.value.trim().equals(rb.trim())) return new WriteResult(true, rb, "");
        return new WriteResult(false, rb, "VERIFY_MISMATCH: want=" + op.value + " got=" + rb);
    }

    @Override
    public boolean restoreStock(CommandRunner runner, Map<String, String> baselineValues) {
        CommandRunner r = runner != null ? runner : this;
        boolean ok = writeAndVerify(r, new WriteOp("chargeLimit", paths.chargeCmdNode, "0 0")).ok;
        if (baselineValues != null) {
            for (Map.Entry<String, String> e : baselineValues.entrySet()) {
                ok &= writeAndVerify(r, new WriteOp("", e.getKey(), e.getValue())).ok;
            }
        }
        return ok;
    }
}
