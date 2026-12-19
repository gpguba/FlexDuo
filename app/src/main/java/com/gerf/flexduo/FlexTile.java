package com.gerf.flexduo;

import android.app.PendingIntent;
import android.content.Intent;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.service.quicksettings.Tile;
import android.service.quicksettings.TileService;

/** Quick Settings tile: opens or closes the panel by hand, no folding needed. */
public class FlexTile extends TileService {
    private final Handler h = new Handler(Looper.getMainLooper());

    @Override
    public void onStartListening() {
        update();
    }

    @Override
    public void onClick() {
        FlexService s = FlexState.service;
        if (s == null) {
            Intent i = new Intent(this, MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            if (Build.VERSION.SDK_INT >= 34) {
                startActivityAndCollapse(PendingIntent.getActivity(this, 0, i, PendingIntent.FLAG_IMMUTABLE));
            } else {
                startActivityAndCollapse(i);
            }
            return;
        }
        s.togglePanelManual();
        h.postDelayed(this::update, 1500);
    }

    private void update() {
        Tile t = getQsTile();
        if (t == null) return;
        FlexService s = FlexState.service;
        boolean on = s != null && s.panelShowing();
        t.setState(on ? Tile.STATE_ACTIVE : Tile.STATE_INACTIVE);
        t.setLabel(getString(R.string.panel_label));
        t.updateTile();
    }
}
