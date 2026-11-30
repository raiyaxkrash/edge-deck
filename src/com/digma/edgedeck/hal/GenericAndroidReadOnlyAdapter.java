package com.digma.edgedeck.hal;

import com.digma.edgedeck.SafetyManager;
import java.util.Map;

/**
 * Safe read-only fallback HardwareAdapter for unknown or non-verified MTK/Snapdragon Android tablets.
 * Allows battery/thermal inspection without blind sysfs mutations.
 */
public final class GenericAndroidReadOnlyAdapter implements HardwareAdapter {
    public static final String ADAPTER_ID = "generic_android_readonly";

    private final CapabilitySet caps = new CapabilitySet(); // all mutations false by default
    private final SysfsPaths paths = new SysfsPaths();
    private final HardwareLimits limits = new HardwareLimits();

    public GenericAndroidReadOnlyAdapter() {
        caps.wifiLowLatency = false;
        caps.audioDsp = true; // standard Android AudioEffect is safe
        paths.apTempNode = "/sys/class/thermal/thermal_zone0/temp";
        paths.chargerOnlineNode = "/sys/class/power_supply/usb/online";
    }

    @Override
    public String id() { return ADAPTER_ID; }

    @Override
    public String displayName() { return "Generic Android (Read-Only Safe Adapter)"; }

    @Override
    public String socFamily() { return "Generic Android SoC"; }

    @Override
    public boolean matches(DeviceIdentity id) { return true; }

    @Override
    public String compatLevel(DeviceIdentity id) {
        return SafetyManager.COMPAT_UNSUPPORTED;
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
        snap.compatLevel = SafetyManager.COMPAT_UNSUPPORTED;
        if (runner == null) {
            snap.telemetryValid = false;
            return snap;
        }
        try {
            snap.cap = Integer.parseInt(runner.readNode(paths.capacityNode).trim());
            snap.tempDeciC = Integer.parseInt(runner.readNode(paths.batTempNode).trim());
            snap.vbatUv = Long.parseLong(runner.readNode(paths.batVoltNode).trim());
            snap.telemetryValid = true;
            snap.root = true;
        } catch (Exception e) {
            snap.telemetryValid = false;
        }
        return snap;
    }

    @Override
    public WriteResult writeAndVerify(CommandRunner runner, WriteOp op) {
        return new WriteResult(false, "", "READ_ONLY_ADAPTER: hardware writes disabled on unverified device");
    }

    @Override
    public boolean restoreStock(CommandRunner runner, Map<String, String> baselineValues) {
        return true; // Nothing was mutated
    }
}
