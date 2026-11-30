package com.digma.edgedeck;

import android.os.Build;
import android.service.quicksettings.Tile;
import android.service.quicksettings.TileService;
import org.json.JSONObject;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public class GamingTileService extends TileService {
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
            String next = currentlyActive ? "monitor" : "gaming";
            RootShell.Result r = RootShell.exec(CTRL + " json-fast", 5);
            if (r.ok() && r.stdout.startsWith("{")) {
                try {
                    SafetyManager.SafetyReport rep = MainActivity.evaluateSafetyFromJson(new JSONObject(r.stdout));
                    if (!SafetyManager.canApplyPreset(rep, next).allowed) {
                        syncTile();
                        return;
                    }
                } catch (Exception ignored) {}
            }
            RootShell.exec(CTRL + " preset " + next, 8);
            AudioDspService.apply(GamingTileService.this, currentlyActive ? "off" : "game");
            syncTile();
        });
    }

    private void syncTile() {
        Tile tile = getQsTile();
        if (tile == null) return;
        RootShell.Result r = RootShell.exec(CTRL + " json-fast", 5);
        if (!r.ok() || !r.stdout.startsWith("{")) {
            tile.setState(Tile.STATE_UNAVAILABLE);
            tile.setLabel("Игры + Bypass");
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                tile.setSubtitle("Нет root");
            }
            tile.updateTile();
            return;
        }
        try {
            JSONObject obj = new JSONObject(r.stdout);
            SafetyManager.SafetyReport rep = MainActivity.evaluateSafetyFromJson(obj);
            if (rep.safeFallback || rep.thermalOverride) {
                tile.setState(Tile.STATE_UNAVAILABLE);
                tile.setLabel("Игры + Bypass");
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    tile.setSubtitle(rep.thermalOverride ? "Перегрев >=45°C" : "Защита (датчик)");
                }
                tile.updateTile();
                return;
            }
            boolean isGaming = "gaming".equals(obj.optString("preset", ""));
            tile.setState(isGaming ? Tile.STATE_ACTIVE : Tile.STATE_INACTIVE);
            tile.setLabel("Игры + Bypass");
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                tile.setSubtitle(isGaming ? "Boost · DND · Bypass" : "Выключен");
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
