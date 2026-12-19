package com.gerf.flexduo;

import android.app.Activity;
import android.content.Intent;
import android.graphics.Insets;
import android.hardware.display.DisplayManager;
import android.os.Bundle;
import android.util.DisplayMetrics;
import android.view.Display;
import android.view.View;
import android.view.WindowInsets;
import android.view.WindowManager;

/** Hosts the bottom-half panel as its own app window, so One UI can split it with your app. */
public class PanelActivity extends Activity {
    static final String EXTRA_BESIDE = "beside";

    private PanelView panel;
    private boolean besideDone;

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        getWindow().setDecorFitsSystemWindows(false);
        // Not focusable: Back and the keyboard keep going to the app in the top half.
        if (Prefs.keepFocusOnTop(this)) getWindow().addFlags(WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE);
        panel = new PanelView(this, false);
        panel.setOnApplyWindowInsetsListener((v, ins) -> {
            Insets i = ins.getInsets(WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout());
            v.setPadding(i.left, i.top, i.right, i.bottom);
            return WindowInsets.CONSUMED;
        });
        setContentView(panel);
        FlexState.panelActivity = this;
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        besideDone = false;
    }

    @Override
    protected void onResume() {
        super.onResume();
        final String pkg = getIntent().getStringExtra(EXTRA_BESIDE);
        if (pkg != null && !besideDone) {
            besideDone = true;
            panel.postDelayed(() -> launchBeside(pkg), 250);
        }
    }

    /** Opens the app next to this panel, which puts the pair into split-screen. */
    void launchBeside(String pkg) {
        Intent li = getPackageManager().getLaunchIntentForPackage(pkg);
        if (li == null) return;
        li.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_LAUNCH_ADJACENT);
        try {
            startActivity(li);
        } catch (Exception ignored) {
        }
    }

    boolean isOnBottomHalf() {
        int[] l = new int[2];
        panel.getLocationOnScreen(l);
        DisplayManager dm = (DisplayManager) getSystemService(DISPLAY_SERVICE);
        Display d = dm == null ? null : dm.getDisplay(Display.DEFAULT_DISPLAY);
        DisplayMetrics m = new DisplayMetrics();
        if (d != null) d.getRealMetrics(m);
        else m = getResources().getDisplayMetrics();
        return l[1] + panel.getHeight() / 2 > m.heightPixels / 2;
    }

    /** True when One UI put the two apps left and right instead of one above the other. */
    boolean isSideBySide() {
        DisplayManager dm = (DisplayManager) getSystemService(DISPLAY_SERVICE);
        Display d = dm == null ? null : dm.getDisplay(Display.DEFAULT_DISPLAY);
        DisplayMetrics m = new DisplayMetrics();
        if (d != null) d.getRealMetrics(m);
        else m = getResources().getDisplayMetrics();
        View root = getWindow().getDecorView();
        return root.getWidth() < m.widthPixels * 0.75f && root.getHeight() > m.heightPixels * 0.75f;
    }

    void showSwapHint() {
        panel.showHint("The panel landed on top. Tap the handle between the two apps and choose the option that switches the two windows. Tap to hide.");
    }

    @Override
    public void onBackPressed() {
        FlexService s = FlexState.service;
        if (s != null) s.userClosedPanel();
        else finishAndRemoveTask();
    }

    @Override
    protected void onDestroy() {
        if (FlexState.panelActivity == this) FlexState.panelActivity = null;
        FlexService s = FlexState.service;
        if (s != null) s.onPanelGone();
        super.onDestroy();
    }
}
