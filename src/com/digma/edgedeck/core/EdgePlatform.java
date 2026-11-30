package com.digma.edgedeck.core;

import com.digma.edgedeck.SafetyManager;
import com.digma.edgedeck.SafetyManager.SafetyReport;
import com.digma.edgedeck.SafetyManager.TelemetrySnapshot;
import com.digma.edgedeck.hal.AdapterRegistry;
import com.digma.edgedeck.hal.HardwareAdapter;
import com.digma.edgedeck.hal.HardwareAdapter.CapabilitySet;
import com.digma.edgedeck.hal.HardwareAdapter.CommandRunner;
import com.digma.edgedeck.hal.HardwareAdapter.DeviceIdentity;
import com.digma.edgedeck.hal.HardwareAdapter.WriteOp;
import com.digma.edgedeck.hal.HardwareAdapter.WriteResult;
import java.util.Map;

/**
 * EDGE CORE platform facade uniting HardwareAdapter, SafetyManager, and EdgeEventBus.
 */
public final class EdgePlatform {
    private final AdapterRegistry registry;
    private final EdgeEventBus eventBus = new EdgeEventBus();
    private DeviceIdentity identity;
    private HardwareAdapter activeAdapter;
    private CommandRunner runner;
    private SafetyReport lastSafety = SafetyManager.evaluate(null);

    public EdgePlatform(AdapterRegistry registry, DeviceIdentity identity, CommandRunner runner) {
        this.registry = registry != null ? registry : new AdapterRegistry();
        this.identity = identity != null ? identity : new DeviceIdentity();
        this.runner = runner;
        this.activeAdapter = this.registry.resolve(this.identity);
        eventBus.publish(EdgeEventBus.Type.ADAPTER_SELECTED, "core",
                activeAdapter.id() + " (" + activeAdapter.compatLevel(this.identity) + ")");
    }

    /**
     * Allows explicit injection of a specific HardwareAdapter (e.g. MockDeviceAdapter in tests).
     */
    public void useAdapter(HardwareAdapter adapter, CommandRunner customRunner) {
        if (adapter != null) this.activeAdapter = adapter;
        if (customRunner != null) this.runner = customRunner;
        eventBus.publish(EdgeEventBus.Type.ADAPTER_SELECTED, "core", this.activeAdapter.id());
    }

    public AdapterRegistry registry() { return registry; }
    public HardwareAdapter adapter() { return activeAdapter; }
    public DeviceIdentity identity() { return identity; }
    public EdgeEventBus events() { return eventBus; }
    public SafetyReport lastSafety() { return lastSafety; }

    public SafetyReport probeAndEvaluate() {
        TelemetrySnapshot snap = activeAdapter.readTelemetry(runner);
        SafetyReport next = SafetyManager.evaluate(snap);
        String prevLvl = lastSafety != null ? lastSafety.level : "";
        lastSafety = next;
        eventBus.publish(EdgeEventBus.Type.TELEMETRY_UPDATED, activeAdapter.id(),
                "cap=" + snap.cap + " temp=" + snap.tempDeciC + " valid=" + snap.telemetryValid);
        if (!next.level.equals(prevLvl)) {
            eventBus.publish(EdgeEventBus.Type.SAFETY_CHANGED, "safety", next.level + ":" + next.reason);
        }
        return next;
    }

    public boolean isCapabilitySupported(String capKey) {
        if (capKey == null || capKey.isEmpty()) return true;
        CapabilitySet c = activeAdapter.capabilities();
        switch (capKey) {
            case "powerPathHold": return c.powerPathHold;
            case "chargeLimit": return c.chargeLimit;
            case "bypass": return c.bypass;
            case "abcctControl": return c.abcctControl;
            case "chargeSpeedControl": return c.chargeSpeedControl;
            case "cpuFreqFloor": return c.cpuFreqFloor;
            case "gpuGedBoost": return c.gpuGedBoost;
            case "wifiLowLatency": return c.wifiLowLatency;
            case "wifiRfThermal": return c.wifiRfThermal;
            case "audioDsp": return c.audioDsp;
            default: return false;
        }
    }

    public WriteResult applySafeWrite(WriteOp op) {
        if (op == null) return new WriteResult(false, "", "INVALID_OP");
        if (!isCapabilitySupported(op.capabilityKey)) {
            String msg = "CAPABILITY_UNSUPPORTED: " + op.capabilityKey + " on " + activeAdapter.id();
            eventBus.publish(EdgeEventBus.Type.HAL_WRITE_FAILED, activeAdapter.id(), msg);
            return new WriteResult(false, "", msg);
        }
        SafetyReport rep = probeAndEvaluate();
        boolean isSafeRestore = "0 0".equals(op.value.trim()) && op.path.equals(activeAdapter.paths().chargeCmdNode);
        if (!isSafeRestore && rep.safeFallback) {
            String msg = "SAFETY_BLOCKED: " + rep.reason;
            eventBus.publish(EdgeEventBus.Type.HAL_WRITE_FAILED, "safety", msg);
            return new WriteResult(false, "", msg);
        }
        if (!isSafeRestore && rep.thermalOverride && ("gpuGedBoost".equals(op.capabilityKey) || "bypass".equals(op.capabilityKey))) {
            String msg = "THERMAL_BLOCKED: " + rep.reason;
            eventBus.publish(EdgeEventBus.Type.HAL_WRITE_FAILED, "safety", msg);
            return new WriteResult(false, "", msg);
        }
        WriteResult res = activeAdapter.writeAndVerify(runner, op);
        eventBus.publish(res.ok ? EdgeEventBus.Type.HAL_WRITE_VERIFIED : EdgeEventBus.Type.HAL_WRITE_FAILED,
                activeAdapter.id(), op.path + "=" + op.value + (res.ok ? "" : (" -> " + res.error)));
        return res;
    }

    public boolean restoreStock(Map<String, String> baselineValues) {
        boolean ok = activeAdapter.restoreStock(runner, baselineValues);
        eventBus.publish(EdgeEventBus.Type.STOCK_RESTORED, activeAdapter.id(), ok ? "OK" : "PARTIAL");
        return ok;
    }

    public String getAdapterSummaryJson() {
        return registry.toJsonSummary(activeAdapter, identity);
    }
}
