package com.digma.edgedeck.hal;

import com.digma.edgedeck.SafetyManager;
import java.util.Map;

/**
 * Reference verified HardwareAdapter for Digma Pro Edge (TA2D1M01 / MediaTek Helio G85 MT6768).
 */
public final class DigmaProEdgeAdapter implements HardwareAdapter {
    public static final String ADAPTER_ID = "digma_pro_edge_ta2d1m01";
    private static final String VERIFIED_FW = "DIGMA_PRO_Edge_TA2D1M01_10.07.2026";

    private final CapabilitySet caps = new CapabilitySet();
    private final SysfsPaths paths = new SysfsPaths();
    private final HardwareLimits limits = new HardwareLimits();

    public DigmaProEdgeAdapter() {
        caps.powerPathHold = true;
        caps.chargeLimit = true;
        caps.bypass = true; // software/IC current-balancing hold above 25% SOC
        caps.abcctControl = true;
        caps.chargeSpeedControl = true;
        caps.cpuFreqFloor = true;
        caps.gpuGedBoost = true;
        caps.wifiLowLatency = true;
        caps.wifiRfThermal = true;
        caps.audioDsp = true;

        paths.chargeCmdNode = "/proc/mtk_battery_cmd/current_cmd";
        paths.capacityNode = "/sys/class/power_supply/battery/capacity";
        paths.batTempNode = "/sys/class/power_supply/battery/temp";
        paths.batVoltNode = "/sys/class/power_supply/battery/voltage_now";
        paths.batCurrNode = "/sys/class/power_supply/battery/current_now";
        paths.chargerOnlineNode = "/sys/class/power_supply/charger/online";
        paths.vbusNode = "/sys/class/power_supply/mtk-master-charger/voltage_now";
        paths.masterChgMaxNode = "/sys/class/power_supply/mtk-master-charger/constant_charge_current_max";
        paths.slaveChgMaxNode = "/sys/class/power_supply/mtk-slave-charger/constant_charge_current_max";
        paths.inputLimitNode = "/sys/class/power_supply/mtk-master-charger/input_current_limit";
        paths.abcctNode = "/proc/driver/thermal/clabcct";
        paths.cpu0MinFreqNode = "/sys/devices/system/cpu/cpu0/cpufreq/scaling_min_freq";
        paths.cpu6MinFreqNode = "/sys/devices/system/cpu/cpu6/cpufreq/scaling_min_freq";
        paths.gpuBoostNode = "/sys/module/ged/parameters/boost_gpu_enable";
        paths.gpuSmartBoostNode = "/sys/module/ged/parameters/ged_smart_boost";
        paths.gpuFreqNode = "/sys/module/ged/parameters/gpu_cust_boost_freq";
        paths.apTempNode = "/sys/class/thermal/thermal_zone11/temp";
        paths.wifiTempNode = "/sys/class/thermal/thermal_zone29/temp";
    }

    @Override
    public String id() { return ADAPTER_ID; }

    @Override
    public String displayName() { return "Digma Pro Edge (TA2D1M01 / Helio G85)"; }

    @Override
    public String socFamily() { return "MediaTek MT6768 (Helio G85)"; }

    @Override
    public boolean matches(DeviceIdentity id) {
        if (id == null) return false;
        String m = id.model != null ? id.model : "";
        String f = id.firmwareId != null ? id.firmwareId : "";
        String p = id.platform != null ? id.platform : "";
        return m.contains("TA2D1M01") || m.contains("Edge") || f.contains("TA2D1M01")
                || ("mt6768".equalsIgnoreCase(p) && f.contains("DIGMA"));
    }

    @Override
    public String compatLevel(DeviceIdentity id) {
        if (id != null && VERIFIED_FW.equals(id.firmwareId)) {
            return SafetyManager.COMPAT_VERIFIED;
        }
        return matches(id) ? SafetyManager.COMPAT_PARTIAL : SafetyManager.COMPAT_UNSUPPORTED;
    }

    @Override
    public CapabilitySet capabilities() { return caps; }

    @Override
    public SysfsPaths paths() { return paths; }

    @Override
    public HardwareLimits limits() { return limits; }

    @Override
    public SafetyManager.TelemetrySnapshot readTelemetry(CommandRunner runner) {
        SafetyManager.TelemetrySnapshot snap = new SafetyManager.TelemetrySnapshot();
        if (runner == null) {
            snap.telemetryValid = false;
            return snap;
        }
        snap.root = true;
        Integer cap = parseIntOrNull(runner.readNode(paths.capacityNode));
        Integer temp = parseIntOrNull(runner.readNode(paths.batTempNode));
        Long vbat = parseLongOrNull(runner.readNode(paths.batVoltNode));
        Integer apMc = parseIntOrNull(runner.readNode(paths.apTempNode));
        Integer usb = parseIntOrNull(runner.readNode(paths.chargerOnlineNode));

        if (cap == null || temp == null || vbat == null) {
            snap.telemetryValid = false;
            snap.cap = -1;
            snap.tempDeciC = -9999;
            snap.vbatUv = 0;
            return snap;
        }
        snap.telemetryValid = true;
        snap.cap = cap;
        snap.tempDeciC = temp;
        snap.vbatUv = vbat;
        snap.apTempDeciC = apMc != null ? apMc / 100 : 350;
        snap.usbOnline = usb != null && usb == 1;
        snap.daemonAlive = true;
        snap.compatLevel = SafetyManager.COMPAT_VERIFIED;
        return snap;
    }

    @Override
    public WriteResult writeAndVerify(CommandRunner runner, WriteOp op) {
        if (runner == null || op == null || op.path.isEmpty()) {
            return new WriteResult(false, "", "INVALID_OP");
        }
        if (!runner.writeNode(op.path, op.value)) {
            return new WriteResult(false, "", "WRITE_SYSCALL_FAILED");
        }
        String rb = runner.readNode(op.path).trim();
        String want = op.value.trim();
        if (rb.equals(want)) {
            return new WriteResult(true, rb, "");
        }
        try {
            if (Long.parseLong(rb) == Long.parseLong(want)) {
                return new WriteResult(true, rb, "");
            }
        } catch (NumberFormatException ignored) {}
        return new WriteResult(false, rb, "VERIFY_MISMATCH: want=" + want + " got=" + rb);
    }

    @Override
    public boolean restoreStock(CommandRunner runner, Map<String, String> baselineValues) {
        if (runner == null) return false;
        boolean ok = true;
        ok &= writeAndVerify(runner, new WriteOp("chargeLimit", paths.chargeCmdNode, "0 0")).ok;
        if (baselineValues != null) {
            if (baselineValues.containsKey(paths.cpu0MinFreqNode)) {
                ok &= writeAndVerify(runner, new WriteOp("cpuFreqFloor", paths.cpu0MinFreqNode, baselineValues.get(paths.cpu0MinFreqNode))).ok;
            }
            if (baselineValues.containsKey(paths.cpu6MinFreqNode)) {
                ok &= writeAndVerify(runner, new WriteOp("cpuFreqFloor", paths.cpu6MinFreqNode, baselineValues.get(paths.cpu6MinFreqNode))).ok;
            }
            if (baselineValues.containsKey(paths.gpuBoostNode)) {
                ok &= writeAndVerify(runner, new WriteOp("gpuGedBoost", paths.gpuBoostNode, baselineValues.get(paths.gpuBoostNode))).ok;
            }
        }
        return ok;
    }

    private static Integer parseIntOrNull(String s) {
        if (s == null || s.trim().isEmpty()) return null;
        try { return Integer.parseInt(s.trim()); } catch (Exception e) { return null; }
    }

    private static Long parseLongOrNull(String s) {
        if (s == null || s.trim().isEmpty()) return null;
        try { return Long.parseLong(s.trim()); } catch (Exception e) { return null; }
    }
}
