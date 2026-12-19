package com.gerf.flexduo;

import android.app.Activity;
import android.content.Intent;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.View;

/**
 * Stand-in that gets your app on top and the panel below.
 *
 * One UI puts the window that launches split-screen on top and the newly launched one below.
 * So this placeholder goes full screen, opens the panel beside itself (panel lands below), then
 * opens your app from the top half (it takes the placeholder's place) and closes.
 */
public class SwapActivity extends Activity {
    static final String EXTRA_PKG = "pkg";

    private final Handler h = new Handler(Looper.getMainLooper());
    private boolean started;

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        View v = new View(this);
        v.setBackgroundColor(Ui.BG);
        setContentView(v);
        overridePendingTransition(0, 0);
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (started) return;
        started = true;
        final String pkg = getIntent().getStringExtra(EXTRA_PKG);
        h.postDelayed(() -> {
            Intent p = new Intent(this, PanelActivity.class);
            p.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_LAUNCH_ADJACENT);
            try {
                startActivity(p);
            } catch (Exception ignored) {
            }
        }, 150);
        h.postDelayed(() -> {
            Intent li = pkg == null ? null : getPackageManager().getLaunchIntentForPackage(pkg);
            if (li != null) {
                li.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                try {
                    startActivity(li);
                } catch (Exception ignored) {
                }
            }
            h.postDelayed(this::finishAndRemoveTask, 700);
        }, 1200);
    }

    @Override
    protected void onDestroy() {
        h.removeCallbacksAndMessages(null);
        super.onDestroy();
    }
}
