package com.digma.edgedeck.hal;

import com.digma.edgedeck.SafetyManager;
import java.util.Map;

/**
 * EDGE HAL contract separating platform-independent core logic from device-specific sysfs/proc interfaces.
 */
public interface HardwareAdapter {

    final class DeviceIdentity {
        public String model = "";
        public String manufacturer = "";
        public String board = "";
        public String platform = "";
        public String hardware = "";
        public String firmwareId = "";
        public int sdkInt = 34;
    }

    final class CapabilitySet {
        public boolean powerPathHold;
        public boolean chargeLimit;
        public boolean bypass;
        public boolean abcctControl;
        public boolean chargeSpeedControl;
        public boolean cpuFreqFloor;
        public boolean gpuGedBoost;
        public boolean wifiLowLatency;
        public boolean wifiRfThermal;
        public boolean audioDsp;

        public String toJson() {
            return "{"
                    + "\"powerPathHold\":" + powerPathHold
                    + ",\"chargeLimit\":" + chargeLimit
                    + ",\"bypass\":" + bypass
                    + ",\"abcctControl\":" + abcctControl
                    + ",\"chargeSpeedControl\":" + chargeSpeedControl
                    + ",\"cpuFreqFloor\":" + cpuFreqFloor
                    + ",\"gpuGedBoost\":" + gpuGedBoost
                    + ",\"wifiLowLatency\":" + wifiLowLatency
                    + ",\"wifiRfThermal\":" + wifiRfThermal
                    + ",\"audioDsp\":" + audioDsp
                    + "}";
        }
    }

    final class SysfsPaths {
        public String chargeCmdNode = "";
        public String capacityNode = "/sys/class/power_supply/battery/capacity";
        public String batTempNode = "/sys/class/power_supply/battery/temp";
        public String batVoltNode = "/sys/class/power_supply/battery/voltage_now";
        public String batCurrNode = "/sys/class/power_supply/battery/current_now";
        public String chargerOnlineNode = "/sys/class/power_supply/charger/online";
        public String vbusNode = "";
        public String masterChgMaxNode = "";
        public String slaveChgMaxNode = "";
        public String inputLimitNode = "";
        public String abcctNode = "";
        public String cpu0MinFreqNode = "";
        public String cpu6MinFreqNode = "";
        public String gpuBoostNode = "";
        public String gpuSmartBoostNode = "";
        public String gpuFreqNode = "";
        public String apTempNode = "";
        public String wifiTempNode = "";
    }

    final class HardwareLimits {
        public int minCap = 0;
        public int maxCap = 100;
        public int minBatTempDeciC = -100;
        public int maxValidBatTempDeciC = 850;
        public int hardThermalBatDeciC = 450;
        public int warnApTempDeciC = 520;
        public int[] validChargeLimits = new int[] { 70, 75, 80, 85, 90, 100 };
        public int[] validDpis = new int[] { 240, 280 };
    }

    interface CommandRunner {
        /**
         * Reads single-line or small text value from a device node. Returns empty string on error.
         */
        String readNode(String path);

        /**
         * Writes text value to a device node. Returns true if write syscall succeeded.
         */
        boolean writeNode(String path, String value);
    }

    final class WriteOp {
        public final String capabilityKey; // e.g. "chargeLimit", "cpuFreqFloor", "gpuGedBoost"
        public final String path;
        public final String value;

        public WriteOp(String capabilityKey, String path, String value) {
            this.capabilityKey = capabilityKey != null ? capabilityKey : "";
            this.path = path != null ? path : "";
            this.value = value != null ? value : "";
        }
    }

    final class WriteResult {
        public final boolean ok;
        public final String readback;
        public final String error;

        public WriteResult(boolean ok, String readback, String error) {
            this.ok = ok;
            this.readback = readback != null ? readback : "";
            this.error = error != null ? error : "";
        }
    }

    String id();
    String displayName();
    String socFamily();
    boolean matches(DeviceIdentity id);
    String compatLevel(DeviceIdentity id);
    CapabilitySet capabilities();
    SysfsPaths paths();
    HardwareLimits limits();
    SafetyManager.TelemetrySnapshot readTelemetry(CommandRunner runner);
    WriteResult writeAndVerify(CommandRunner runner, WriteOp op);
    boolean restoreStock(CommandRunner runner, Map<String, String> baselineValues);
}
