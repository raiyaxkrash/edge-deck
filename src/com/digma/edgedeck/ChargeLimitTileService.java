package com.digma.edgedeck;

import android.os.Build;
import android.service.quicksettings.Tile;
import android.service.quicksettings.TileService;
import org.json.JSONObject;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public class ChargeLimitTileService extends TileService {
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
            if (currentlyActive) {
                RootShell.exec(CTRL + " charge off", 8);
            } else {
                RootShell.Result r = RootShell.exec(CTRL + " json-fast", 5);
                if (r.ok() && r.stdout.startsWith("{")) {
                    try {
                        SafetyManager.SafetyReport rep = MainActivity.evaluateSafetyFromJson(new JSONObject(r.stdout));
                        if (!SafetyManager.canSetChargeLimit(rep, 80).allowed) {
                            syncTile();
                            return;
                        }
                    } catch (Exception ignored) {}
                }
                RootShell.exec(CTRL + " charge on 80 70", 8);
            }
            syncTile();
        });
    }

    private void syncTile() {
        Tile tile = getQsTile();
        if (tile == null) return;
        RootShell.Result r = RootShell.exec(CTRL + " json-fast", 5);
        if (!r.ok() || !r.stdout.startsWith("{")) {
            tile.setState(Tile.STATE_UNAVAILABLE);
            tile.setLabel("Лимит 80%");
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
                tile.setLabel("Лимит 80%");
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    tile.setSubtitle("Защита (датчик)");
                }
                tile.updateTile();
                return;
            }
            boolean enabled = obj.optInt("limit_enabled", 0) == 1;
            int stop = obj.optInt("stop_pct", 80);
            boolean bypassed = "0 1".equals(obj.optString("hw_cmd", "").trim()) || obj.optInt("hold_active", 0) == 1;
            tile.setState(enabled ? Tile.STATE_ACTIVE : Tile.STATE_INACTIVE);
            tile.setLabel(enabled ? ("Лимит " + stop + "%") : "Заряд 100%");
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                tile.setSubtitle(enabled ? (bypassed ? "Bypass активен" : "Ограничен") : "Без лимита");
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
