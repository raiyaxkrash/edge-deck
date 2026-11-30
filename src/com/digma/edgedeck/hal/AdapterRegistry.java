package com.digma.edgedeck.hal;

import com.digma.edgedeck.SafetyManager;
import com.digma.edgedeck.hal.HardwareAdapter.DeviceIdentity;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * Modular registry for EDGE HAL HardwareAdapters. New MTK/Snapdragon devices can be registered
 * without touching EdgePlatform core logic.
 */
public final class AdapterRegistry {
    private final List<HardwareAdapter> adapters = new ArrayList<>();
    private final HardwareAdapter fallback = new GenericAndroidReadOnlyAdapter();

    public AdapterRegistry() {
        register(new DigmaProEdgeAdapter());
    }

    public void register(HardwareAdapter adapter) {
        if (adapter == null) return;
        for (HardwareAdapter a : adapters) {
            if (a.id().equals(adapter.id())) return;
        }
        adapters.add(adapter);
    }

    public List<HardwareAdapter> listAdapters() {
        List<HardwareAdapter> all = new ArrayList<>(adapters);
        all.add(fallback);
        return Collections.unmodifiableList(all);
    }

    public HardwareAdapter resolve(DeviceIdentity id) {
        for (HardwareAdapter a : adapters) {
            if (a.matches(id)) return a;
        }
        return fallback;
    }

    public String toJsonSummary(HardwareAdapter active, DeviceIdentity id) {
        HardwareAdapter ad = active != null ? active : fallback;
        StringBuilder regIds = new StringBuilder("[");
        List<HardwareAdapter> all = listAdapters();
        for (int i = 0; i < all.size(); i++) {
            if (i > 0) regIds.append(',');
            regIds.append("{\"id\":").append(SafetyManager.jsonQuote(all.get(i).id()))
                  .append(",\"name\":").append(SafetyManager.jsonQuote(all.get(i).displayName()))
                  .append(",\"soc\":").append(SafetyManager.jsonQuote(all.get(i).socFamily()))
                  .append('}');
        }
        regIds.append(']');

        return "{"
                + "\"adapterId\":" + SafetyManager.jsonQuote(ad.id())
                + ",\"adapterName\":" + SafetyManager.jsonQuote(ad.displayName())
                + ",\"socFamily\":" + SafetyManager.jsonQuote(ad.socFamily())
                + ",\"compatLevel\":" + SafetyManager.jsonQuote(ad.compatLevel(id))
                + ",\"capabilities\":" + ad.capabilities().toJson()
                + ",\"limits\":{\"hardThermalBatC\":" + (ad.limits().hardThermalBatDeciC / 10.0)
                + ",\"warnApC\":" + (ad.limits().warnApTempDeciC / 10.0) + "}"
                + ",\"registered\":" + regIds
                + "}";
    }
}
