package com.digma.edgedeck;

import android.os.Build;
import android.service.quicksettings.Tile;
import android.service.quicksettings.TileService;

public class AudioDspTileService extends TileService {

    @Override
    public void onStartListening() {
        super.onStartListening();
        syncTile();
    }

    @Override
    public void onClick() {
        super.onClick();
        String cur = AudioDspService.getCurrentProfile(this);
        String next;
        switch (cur) {
            case "off":    next = "voice";  break;
            case "voice":  next = "game";   break;
            case "game":   next = "cinema"; break;
            case "cinema": next = "custom"; break;
            default:       next = "off";    break;
        }
        AudioDspService.apply(this, next);
        syncTileWithProfile(next);
    }

    private void syncTile() {
        syncTileWithProfile(AudioDspService.getCurrentProfile(this));
    }

    private void syncTileWithProfile(String prof) {
        Tile tile = getQsTile();
        if (tile == null) return;
        boolean on = !"off".equals(prof);
        tile.setState(on ? Tile.STATE_ACTIVE : Tile.STATE_INACTIVE);
        tile.setLabel("Звук DSP");
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            String sub;
            switch (prof) {
                case "voice":  sub = "YouTube / Речь"; break;
                case "game":   sub = "Игры / Детали"; break;
                case "cinema": sub = "Фильмы+"; break;
                case "custom": sub = "Свой 10-пол."; break;
                default:       sub = "Выкл (сток)"; break;
            }
            tile.setSubtitle(sub);
        }
        tile.updateTile();
    }
}
