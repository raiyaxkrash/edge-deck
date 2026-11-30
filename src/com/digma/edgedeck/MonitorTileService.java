package com.digma.edgedeck;

import android.os.Build;
import android.service.quicksettings.Tile;
import android.service.quicksettings.TileService;
import org.json.JSONObject;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public class MonitorTileService extends TileService {
    private static final String CTRL = "/data/adb/digma-tools/digma-ctrl";
    private final ExecutorService executor = Executors.newSingleThreadExecutor();

    @Override
    public void onStartListening() {
        super.onStartListening();
        executor.execute(this::syncTile);
    }

    @Override
    public void onClick() {
        super.onClick();
        Tile tile = getQsTile();
        final boolean currentlyActive = (tile != null && tile.getState() == Tile.STATE_ACTIVE);
        executor.execute(() -> {
            String target = currentlyActive ? "travel" : "monitor";
            if ("monitor".equals(target) && !isSafetyAllowed("monitor")) {
                syncTile();
                return;
            }
            RootShell.exec(CTRL + " preset " + target, 8);
            syncTile();
        });
    }

    private boolean isSafetyAllowed(String preset) {
        RootShell.Result r = RootShell.exec(CTRL + " json-fast", 5);
        if (!r.ok() || !r.stdout.startsWith("{")) return false;
        try {
            JSONObject obj = new JSONObject(r.stdout);
            SafetyManager.SafetyReport rep = MainActivity.evaluateSafetyFromJson(obj);
            return SafetyManager.canApplyPreset(rep, preset).allowed;
        } catch (Exception e) {
            return false;
        }
    }

    private void syncTile() {
        Tile tile = getQsTile();
        if (tile == null) return;
        RootShell.Result r = RootShell.exec(CTRL + " json-fast", 5);
        if (!r.ok() || !r.stdout.startsWith("{")) {
            tile.setState(Tile.STATE_UNAVAILABLE);
            tile.setLabel("Второй экран");
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                tile.setSubtitle("Нет root");
            }
            tile.updateTile();
            return;
        }
        try {
            JSONObject obj = new JSONObject(r.stdout);
            SafetyManager.SafetyReport rep = MainActivity.evaluateSafetyFromJson(obj);
            if (rep.safeFallback) {
                tile.setState(Tile.STATE_UNAVAILABLE);
                tile.setLabel("Второй экран");
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    tile.setSubtitle("Защита (датчик)");
                }
                tile.updateTile();
                return;
            }
            boolean isMonitor = "monitor".equals(obj.optString("preset", ""));
            tile.setState(isMonitor ? Tile.STATE_ACTIVE : Tile.STATE_INACTIVE);
            tile.setLabel(isMonitor ? "Второй экран" : "В дорогу");
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                tile.setSubtitle(isMonitor ? "30 мин · 80%" : "1 мин · 100%");
            }
            tile.updateTile();
        } catch (Exception ignored) {}
    }

    @Override
    public void onDestroy() {
        executor.shutdownNow();
        super.onDestroy();
    }
}
