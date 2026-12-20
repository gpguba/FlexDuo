package com.gerf.flexduo;

import android.accessibilityservice.AccessibilityService;
import android.accessibilityservice.GestureDescription;
import android.app.ActivityManager;
import android.app.KeyguardManager;
import android.content.ComponentName;
import android.content.Intent;
import android.content.pm.ActivityInfo;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.graphics.Path;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.hardware.display.DisplayManager;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.view.animation.DecelerateInterpolator;
import android.util.DisplayMetrics;
import android.view.ContextThemeWrapper;
import android.view.Display;
import android.view.Gravity;
import android.view.Surface;
import android.view.View;
import android.view.WindowManager;
import android.text.InputType;
import android.view.KeyEvent;
import android.app.ActivityOptions;
import android.view.accessibility.AccessibilityEvent;
import android.view.accessibility.AccessibilityNodeInfo;
import android.view.accessibility.AccessibilityWindowInfo;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodInfo;
import android.view.inputmethod.InputMethodManager;
import android.widget.Toast;
import android.provider.Settings;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Locale;
import java.util.Set;

/**
 * The engine: watches the hinge, notices the seated (laptop) pose, puts the current app in the
 * top half with the panel below, and drives the touchpad pointer and system buttons.
 */
public class FlexService extends AccessibilityService implements Posture.Listener {
    private final Handler h = new Handler(Looper.getMainLooper());
    private Posture posture;
    private int committed = Posture.UNKNOWN;
    private int pending = Posture.UNKNOWN;
    private final Runnable commitRun = this::commitPosture;

    private final Set<String> ignore = new HashSet<>();
    private final Set<String> launchers = new HashSet<>();
    private String lastApp; // last real app in front (not us, launcher, system UI or keyboard)
    private String curPkg;  // what is in front right now

    private boolean manual;     // opened from the tile or the test button
    private boolean attempting; // a split-screen attempt is in flight
    private boolean rotationOff; // opened although the screen hadn't turned with the fold
    private int gen;            // bumps to cancel split attempts in flight

    private WindowManager wm;
    private CursorView cursor;
    private PanelView overlayPanel;
    float cx = -1f, cy = -1f;
    private final Runnable fadeCursor = () -> {
        if (cursor != null) cursor.animate().alpha(0f).setDuration(400).start();
    };

    // ---------------------------------------------------------------- lifecycle

    @Override
    protected void onServiceConnected() {
        super.onServiceConnected();
        FlexState.service = this;
        wm = (WindowManager) getSystemService(WINDOW_SERVICE);
        loadSystemPackages();
        posture = new Posture(this, this);
        posture.start();
        PowerHelper.wake(this);
        diag(posture.hasHinge() ? "Service started, hinge sensor found"
                : "Service started, but this phone reports no hinge sensor");
    }

    @Override
    public boolean onUnbind(Intent intent) {
        shutdown();
        return super.onUnbind(intent);
    }

    @Override
    public void onDestroy() {
        shutdown();
        super.onDestroy();
    }

    private void shutdown() {
        h.removeCallbacksAndMessages(null);
        if (posture != null) posture.stop();
        closePanel();
        if (FlexState.service == this) FlexState.service = null;
    }

    @Override
    public void onInterrupt() {}

    private void loadSystemPackages() {
        ignore.clear();
        launchers.clear();
        ignore.add("android");
        ignore.add("com.android.systemui");
        ignore.add("com.samsung.android.app.cocktailbarservice");
        ignore.add("com.samsung.android.app.taskedge");
        ignore.add("com.samsung.android.biometrics.app.setting");
        PackageManager pm = getPackageManager();
        Intent home = new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME);
        try {
            for (ResolveInfo ri : pm.queryIntentActivities(home, 0)) launchers.add(ri.activityInfo.packageName);
        } catch (Exception ignored) {
        }
        launchers.remove("com.android.settings"); // only a fallback home, it's a normal app
        try {
            InputMethodManager imm = (InputMethodManager) getSystemService(INPUT_METHOD_SERVICE);
            if (imm != null) for (InputMethodInfo i : imm.getInputMethodList()) ignore.add(i.getPackageName());
        } catch (Exception ignored) {
        }
    }

    // ---------------------------------------------------------------- which app is in front

    @Override
    public void onAccessibilityEvent(AccessibilityEvent e) {
        if (e == null || e.getEventType() != AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) return;
        CharSequence p = e.getPackageName();
        if (p == null) return;
        String pkg = p.toString();
        CharSequence clsSeq = e.getClassName();
        String cls = clsSeq == null ? "" : clsSeq.toString();
        if (pkg.equals(getPackageName())) {
            if (cls.endsWith("MainActivity") || cls.endsWith("AppsActivity")) curPkg = pkg;
            return; // the panel and our overlays never count as "the app"
        }
        if (ignore.contains(pkg)) return;
        // Only real app screens count: edge handles, pop-ups and overlays (One Hand Operation+,
        // chat heads, dialogs) also send these events but aren't the app you're looking at.
        if (!isActivity(pkg, cls)) return;
        curPkg = pkg;
        if (!launchers.contains(pkg)) {
            lastApp = pkg;
            if (panelShowing()) FlexState.topPkg = pkg;
        }
    }

    private final HashMap<String, Boolean> activityCache = new HashMap<>();

    private boolean isActivity(String pkg, String cls) {
        if (cls.isEmpty()) return false;
        String k = pkg + "/" + cls;
        Boolean b = activityCache.get(k);
        if (b == null) {
            try {
                getPackageManager().getActivityInfo(new ComponentName(pkg, cls), 0);
                b = true;
            } catch (Exception ex) {
                b = false;
            }
            activityCache.put(k, b);
        }
        return b;
    }

    String lastAppLabel() {
        if (lastApp == null) return null;
        try {
            PackageManager pm = getPackageManager();
            ApplicationInfo ai = pm.getApplicationInfo(lastApp, 0);
            return pm.getApplicationLabel(ai).toString();
        } catch (Exception e) {
            return lastApp;
        }
    }

    // ---------------------------------------------------------------- posture

    private static final long ENTER_MS = 300, EXIT_MS = 400;
    private float pendAngle = -1f;

    @Override
    public void onPostureData(Posture p) {
        int c = p.classify(committed == Posture.SEATED);
        if (c == pending) {
            // Hinge still moving (e.g. closing the phone through 90 degrees): wait until it holds still.
            if (c == Posture.SEATED && committed != Posture.SEATED && Math.abs(p.angle - pendAngle) > 6f) {
                pendAngle = p.angle;
                h.removeCallbacks(commitRun);
                h.postDelayed(commitRun, ENTER_MS);
            }
            return;
        }
        pending = c;
        pendAngle = p.angle;
        h.removeCallbacks(commitRun);
        if (c != committed) h.postDelayed(commitRun, c == Posture.SEATED ? ENTER_MS : EXIT_MS);
    }

    private void commitPosture() {
        int prev = committed;
        committed = pending;
        FlexState.posture = committed;
        if (committed == Posture.SEATED) onSeated();
        else if (prev == Posture.SEATED || committed == Posture.CLOSED) onLeftSeated();
        else if (committed == Posture.FLAT && !manual && (panelShowing() || poppedPkg != null)) closePanel();
    }

    private void onSeated() {
        if (!Prefs.enabled(this)) return;
        if (panelShowing()) {
            diag("Seated, panel already showing");
            return;
        }
        if (isLocked()) {
            diag("Seated, but the phone is locked");
            return;
        }
        if (!innerScreenOn()) {
            diag("Seated, but the inner screen is off");
            return;
        }
        // Which app is really on top, from the window list. The last "window changed" event can be
        // stale, e.g. the home screen that sat behind a pop-up.
        String fg = frontAppFromWindows();
        if (fg == null) fg = curPkg;
        if (fg == null || launchers.contains(fg)) {
            diag("Seated on the home screen, so there's no app to move");
            return;
        }
        if (fg.equals(getPackageName())) {
            diag("Seated while FlexDuo settings were open. Open another app to try it");
            return;
        }
        curPkg = fg;
        lastApp = fg;
        String pkg = lastApp;
        if (!Prefs.appOn(this, pkg)) {
            diag("Seated, but " + pkg + " is switched off in the app list");
            return;
        }
        diag("Seated with " + pkg);
        openWhenRotated(pkg, 32);
    }

    /**
     * One UI's own auto-rotate can take a couple of seconds to turn the screen when part-folded, and
     * it knows which way is up, so give it ~2.5 s. Only if it doesn't turn do we turn it ourselves.
     */
    private void openWhenRotated(final String pkg, final int triesLeft) {
        if (committed != Posture.SEATED || panelShowing()) return;
        if (hingeLevelOnScreen()) {
            rotationOff = false;
            openPanel(pkg);
            return;
        }
        if (triesLeft > 0) {
            h.postDelayed(() -> openWhenRotated(pkg, triesLeft - 1), 80);
            return;
        }
        forceRotation(seatedRotation());
        waitForTurn(pkg, 19, false);
    }

    private void waitForTurn(final String pkg, final int triesLeft, final boolean retried) {
        if (committed != Posture.SEATED || panelShowing()) return;
        int cur = currentRotation();
        if (cur == rotWanted) {
            diag("Turned the screen to rotation " + cur);
            rotationOff = false;
            openPanel(pkg);
            return;
        }
        boolean quarterWanted = rotWanted == Surface.ROTATION_90 || rotWanted == Surface.ROTATION_270;
        if (!retried && quarterWanted && cur == (rotWanted + 2) % 4) {
            // This phone counts landscape the other way round: remember that and ask again.
            Prefs.putBool(this, "rotSwap", !Prefs.sp(this).getBoolean("rotSwap", false));
            forceRotation(rotWanted);
            h.postDelayed(() -> waitForTurn(pkg, 19, true), 80);
            return;
        }
        if (triesLeft > 0) {
            h.postDelayed(() -> waitForTurn(pkg, triesLeft - 1, retried), 80);
            return;
        }
        if (hingeLevelOnScreen()) {
            rotationOff = false; // turned, maybe upside down: the Flip button fixes that
        } else {
            diag("Couldn't turn the screen (still rotation " + cur + ")");
            releaseRotation();
            rotationOff = true;
        }
        openPanel(pkg);
    }

    /** True when the screen is turned so the hinge runs left-right across it. */
    private boolean hingeLevelOnScreen() {
        int r = currentRotation();
        boolean quarter = r == Surface.ROTATION_90 || r == Surface.ROTATION_270;
        return Prefs.hingeAxis(this) == 1 ? quarter : !quarter;
    }

    private int currentRotation() {
        DisplayManager dm = (DisplayManager) getSystemService(DISPLAY_SERVICE);
        Display d = dm == null ? null : dm.getDisplay(Display.DEFAULT_DISPLAY);
        return d == null ? Surface.ROTATION_0 : d.getRotation();
    }

    // ---------------------------------------------------------------- turning the screen ourselves

    private View rotView;       // invisible 1 px overlay that asks for a screen orientation
    private int rotWanted = -1; // Surface.ROTATION_* we asked for, or -1
    private boolean upFromStanding;

    /**
     * Which way is up in laptop pose. Gravity sensor readings point up. If the half holding the
     * sensor is the standing one, up is simply where gravity points across it. If that half is
     * lying flat, up is towards the hinge, and which edge the hinge is on is learnt (and fixed by
     * the Flip button).
     */
    private int seatedRotation() {
        float[] g = posture.g;
        boolean alongY = Prefs.hingeAxis(this) == 1;
        float across = alongY ? g[0] : g[1];
        int up;
        if (posture.hasG && Math.abs(across) >= Math.abs(g[2]) * 0.8f) {
            upFromStanding = true;
            up = across > 0 ? 1 : -1;
            if (Prefs.sp(this).getBoolean("standInvert", false)) up = -up;
            Prefs.putInt(this, "hingeSide", -up);
        } else {
            upFromStanding = false;
            up = Prefs.sp(this).getInt("hingeSide", 1) >= 0 ? 1 : -1;
        }
        if (alongY) return up > 0 ? Surface.ROTATION_90 : Surface.ROTATION_270;
        return up > 0 ? Surface.ROTATION_0 : Surface.ROTATION_180;
    }

    private int orientationFor(int rot) {
        Rect s = screenBounds();
        int cur = currentRotation();
        boolean curQuarter = cur == Surface.ROTATION_90 || cur == Surface.ROTATION_270;
        boolean naturalPortrait = curQuarter ? s.width() > s.height() : s.height() > s.width();
        boolean std = !Prefs.sp(this).getBoolean("rotSwap", false);
        switch (rot) {
            case Surface.ROTATION_0:
                return naturalPortrait ? ActivityInfo.SCREEN_ORIENTATION_PORTRAIT : ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE;
            case Surface.ROTATION_180:
                return naturalPortrait ? ActivityInfo.SCREEN_ORIENTATION_REVERSE_PORTRAIT
                        : ActivityInfo.SCREEN_ORIENTATION_REVERSE_LANDSCAPE;
            case Surface.ROTATION_90:
                if (naturalPortrait) return std ? ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE
                        : ActivityInfo.SCREEN_ORIENTATION_REVERSE_LANDSCAPE;
                return std ? ActivityInfo.SCREEN_ORIENTATION_REVERSE_PORTRAIT : ActivityInfo.SCREEN_ORIENTATION_PORTRAIT;
            default:
                if (naturalPortrait) return std ? ActivityInfo.SCREEN_ORIENTATION_REVERSE_LANDSCAPE
                        : ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE;
                return std ? ActivityInfo.SCREEN_ORIENTATION_PORTRAIT : ActivityInfo.SCREEN_ORIENTATION_REVERSE_PORTRAIT;
        }
    }

    private void forceRotation(int rot) {
        if (wm == null) return;
        rotWanted = rot;
        int o = orientationFor(rot);
        try {
            if (rotView == null) {
                View v = new View(this);
                WindowManager.LayoutParams lp = new WindowManager.LayoutParams(1, 1,
                        WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                        WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE | WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                                | WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
                        PixelFormat.TRANSLUCENT);
                lp.gravity = Gravity.TOP | Gravity.START;
                lp.screenOrientation = o;
                wm.addView(v, lp);
                rotView = v;
            } else {
                WindowManager.LayoutParams lp = (WindowManager.LayoutParams) rotView.getLayoutParams();
                lp.screenOrientation = o;
                wm.updateViewLayout(rotView, lp);
            }
        } catch (Exception ex) {
            diag("Couldn't ask for a screen turn: " + ex.getMessage());
        }
    }

    private void releaseRotation() {
        rotWanted = -1;
        if (rotView == null) return;
        try {
            wm.removeView(rotView);
        } catch (Exception ignored) {
        }
        rotView = null;
    }

    /** Panel's Flip button: turn the screen 180° and remember it for next time. */
    void flipScreen() {
        int cur = currentRotation();
        if (rotWanted >= 0) {
            if (upFromStanding) {
                Prefs.putBool(this, "standInvert", !Prefs.sp(this).getBoolean("standInvert", false));
            } else {
                Prefs.putInt(this, "hingeSide", Prefs.sp(this).getInt("hingeSide", 1) >= 0 ? -1 : 1);
            }
        }
        forceRotation((cur + 2) % 4);
        diag("Flipped the screen to rotation " + rotWanted);
    }

    private void rotationHint() {
        if (!rotationOff) return;
        rotationOff = false;
        h.postDelayed(() -> {
            PanelView pv = FlexState.panelView;
            if (pv != null) pv.showHint("The screen didn't turn with the fold and FlexDuo couldn't turn it. Long-press Auto "
                    + "rotate in Quick Settings and turn on rotating when partly folded. Tap to hide.");
        }, 600);
    }

    private void onLeftSeated() {
        if (manual && committed != Posture.CLOSED) return;
        manual = false;
        closePanel();
    }

    // ---------------------------------------------------------------- opening the panel

    boolean panelShowing() {
        return FlexState.panelActivity != null || overlayPanel != null;
    }

    boolean overlayShowing() {
        return overlayPanel != null;
    }

    /** From the Quick Settings tile. */
    void togglePanelManual() {
        if (panelShowing()) {
            userClosedPanel();
            return;
        }
        final String pkg = (curPkg != null && launchers.contains(curPkg)) ? null : lastApp;
        if (pkg == null) {
            toast("Open an app first, then tap the Flex panel tile.");
            return;
        }
        manual = true;
        if (Build.VERSION.SDK_INT >= 31) performGlobalAction(GLOBAL_ACTION_DISMISS_NOTIFICATION_SHADE);
        h.postDelayed(() -> openPanel(pkg), 500);
    }

    /** From the settings screen's test button (after it has moved itself to the back). */
    void openManual() {
        if (panelShowing()) return;
        if (lastApp == null || curPkg == null || launchers.contains(curPkg) || curPkg.equals(getPackageName())) {
            toast("Open an app first, then try again.");
            return;
        }
        manual = true;
        openPanel(lastApp);
    }

    void openPanel(final String pkg) {
        final int my = ++gen;
        FlexState.topPkg = pkg;
        int m = Prefs.method(this);
        if (m == Prefs.M_OVERLAY) {
            showOverlayPanel();
            diag("Floating panel opened over " + pkg);
            rotationHint();
            // The panel covers the bottom half, so put every app in a pop-up window that covers just
            // the top half: the whole app stays visible.
            if (Prefs.popupVideo(this)) h.post(() -> tryTopPopup(pkg, my));
            return;
        }
        attempting = true;
        int[] order = m == Prefs.M_AUTO ? orderStartingWith(Prefs.lastGood(this)) : new int[]{m};
        attempt(pkg, order, 0, my);
    }

    /**
     * Swap-in puts your app on top. Beside is known to work on One UI but leaves the panel on top,
     * so it's the fallback. Join and Toggle are kept for other phones.
     */
    private static int[] orderStartingWith(int first) {
        int[] all = {Prefs.M_STAGE, Prefs.M_BESIDE, Prefs.M_JOIN, Prefs.M_TOGGLE};
        boolean known = false;
        for (int a : all) if (a == first) known = true;
        if (!known) return all;
        int[] o = new int[all.length];
        o[0] = first;
        int k = 1;
        for (int a : all) if (a != first) o[k++] = a;
        return o;
    }

    static String methodName(int m) {
        switch (m) {
            case Prefs.M_STAGE: return "Swap in";
            case Prefs.M_JOIN: return "Join current app";
            case Prefs.M_BESIDE: return "Open app beside panel";
            case Prefs.M_TOGGLE: return "Toggle split-screen";
            case Prefs.M_OVERLAY: return "Floating panel";
            default: return "Auto";
        }
    }

    /** Try one way of getting into split-screen, check it worked, else try the next. */
    private void attempt(final String pkg, final int[] order, final int i, final int my) {
        if (my != gen) return;
        if (i >= order.length) {
            splitFailed();
            return;
        }
        final int m = order[i];
        final PanelActivity pa = FlexState.panelActivity;
        final boolean hadPanel = pa != null;
        diag("Trying " + methodName(m));
        try {
            switch (m) {
                case Prefs.M_STAGE:
                    if (hadPanel) pa.finishAndRemoveTask();
                    h.postDelayed(() -> {
                        if (my != gen) return;
                        Intent s = new Intent(this, SwapActivity.class);
                        s.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                        s.putExtra(SwapActivity.EXTRA_PKG, pkg);
                        startActivity(s);
                    }, hadPanel ? 600 : 0);
                    break;
                case Prefs.M_JOIN:
                    // Close a full-screen panel left by an earlier try so the join is with your app.
                    if (hadPanel) pa.finishAndRemoveTask();
                    h.postDelayed(() -> {
                        if (my != gen) return;
                        startPanel(Intent.FLAG_ACTIVITY_LAUNCH_ADJACENT, null);
                    }, hadPanel ? 600 : 0);
                    break;
                case Prefs.M_BESIDE:
                    if (pa == null) startPanel(0, pkg);
                    else pa.launchBeside(pkg);
                    break;
                case Prefs.M_TOGGLE: {
                    // A full-screen panel left by an earlier try would be split instead of your app.
                    if (hadPanel) pa.finishAndRemoveTask();
                    h.postDelayed(() -> {
                        if (my != gen) return;
                        performGlobalAction(GLOBAL_ACTION_TOGGLE_SPLIT_SCREEN);
                        h.postDelayed(() -> {
                            if (my != gen) return;
                            startPanel(Intent.FLAG_ACTIVITY_LAUNCH_ADJACENT, null);
                        }, 900);
                    }, hadPanel ? 600 : 0);
                    break;
                }
                default:
                    break;
            }
        } catch (Exception ex) {
            diag(methodName(m) + " failed: " + ex.getMessage());
        }
        h.postDelayed(() -> {
            if (my != gen) return;
            PanelActivity p = FlexState.panelActivity;
            if (p != null && p.isInMultiWindowMode()) splitWorked(m, my);
            else attempt(pkg, order, i + 1, my);
        }, checkDelay(m, hadPanel));
    }

    private static long checkDelay(int m, boolean hadPanel) {
        switch (m) {
            case Prefs.M_STAGE: return hadPanel ? 3600 : 3000;
            case Prefs.M_TOGGLE: return 3300;
            case Prefs.M_JOIN: return hadPanel ? 2300 : 1700;
            default: return 1700;
        }
    }

    private void startPanel(int extraFlags, String besidePkg) {
        Intent i = new Intent(this, PanelActivity.class);
        i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | extraFlags);
        if (besidePkg != null) i.putExtra(PanelActivity.EXTRA_BESIDE, besidePkg);
        startActivity(i);
    }

    private void splitWorked(final int m, final int my) {
        attempting = false;
        h.postDelayed(() -> {
            PanelActivity p = FlexState.panelActivity;
            if (p == null || my != gen) return;
            if (p.isSideBySide()) {
                // One UI split left/right across the hinge (it does this on the Fold 8 in laptop
                // pose), so split-screen can't give app-above-panel. Use the floating panel instead.
                diag(methodName(m) + " opened, but One UI split side by side: switched to the floating panel");
                Prefs.putInt(this, "method", Prefs.M_OVERLAY);
                p.finishAndRemoveTask();
                showOverlayPanel();
                toast("One UI split the screen side by side, so FlexDuo switched to the floating panel.");
                return;
            }
            boolean bottom = p.isOnBottomHalf();
            // Only remember a method that leaves the panel at the bottom.
            if (bottom) Prefs.putInt(this, "lastGood", m);
            diag(methodName(m) + " worked, panel on the " + (bottom ? "bottom" : "TOP"));
            if (!bottom) p.showSwapHint();
        }, 500);
        rotationHint();
    }

    private void splitFailed() {
        attempting = false;
        PanelActivity p = FlexState.panelActivity;
        if (p != null) p.finishAndRemoveTask();
        diag("Split-screen didn't open, so the floating panel was used");
        showOverlayPanel();
        rotationHint();
        toast("Split-screen didn't open, so FlexDuo used the floating panel. You can change this in FlexDuo.");
    }

    /** Keep the floating panel exactly on the bottom half if the screen turns while it's up. */
    @Override
    public void onConfigurationChanged(android.content.res.Configuration newConfig) {
        super.onConfigurationChanged(newConfig);
        h.postDelayed(() -> {
            if (overlayPanel == null) return;
            try {
                WindowManager.LayoutParams lp = (WindowManager.LayoutParams) overlayPanel.getLayoutParams();
                int want = overlayHeight();
                if (lp.height != want) {
                    lp.height = want;
                    wm.updateViewLayout(overlayPanel, lp);
                }
            } catch (Exception ignored) {
            }
        }, 300);
    }

    /** Bottom half of the screen when the hinge runs across it, i.e. from the hinge down. */
    private int overlayHeight() {
        return screenBounds().height() / 2;
    }

    private void showOverlayPanel() {
        if (overlayPanel != null || wm == null) return;
        PanelView pv = new PanelView(new ContextThemeWrapper(this, R.style.AppTheme), true);
        WindowManager.LayoutParams lp = new WindowManager.LayoutParams(
                WindowManager.LayoutParams.MATCH_PARENT, overlayHeight(),
                WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                PixelFormat.TRANSLUCENT);
        lp.gravity = Gravity.BOTTOM;
        lp.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS;
        try {
            pv.setTranslationY(lp.height);
            wm.addView(pv, lp);
            overlayPanel = pv;
            pv.animate().translationY(0).setDuration(180).setInterpolator(new DecelerateInterpolator(2f)).start();
        } catch (Exception ex) {
            diag("Couldn't show the floating panel: " + ex.getMessage());
        }
    }

    private void removeOverlayPanel() {
        if (overlayPanel == null) return;
        try {
            wm.removeView(overlayPanel);
        } catch (Exception ignored) {
        }
        overlayPanel = null;
    }

    void closePanel() {
        gen++;
        attempting = false;
        restoreFromPopup();
        PanelActivity pa = FlexState.panelActivity;
        if (pa != null) pa.finishAndRemoveTask();
        removeOverlayPanel();
        removeTopStrip();
        hideCursorNow();
        releaseRotation();
        setSystemKeyboardHidden(false);
    }

    /** The panel's X button or the tile. */
    void userClosedPanel() {
        manual = false;
        closePanel();
    }

    /** The panel activity went away (closed by us, the user, or the system). */
    void onPanelGone() {
        if (!attempting && overlayPanel == null) {
            manual = false;
            hideCursorNow();
            releaseRotation();
        }
    }

    // ---------------------------------------------------------------- video apps: top-half pop-up

    private static final int WINDOWING_MODE_FULLSCREEN = 1, WINDOWING_MODE_FREEFORM = 5;
    private String poppedPkg;
    private boolean poppedByHelper;
    private int poppedMethod;
    /** Task of an app popped up without the helper (public moveTaskToFront), else -1. */
    private int poppedTask = -1;
    /** ActivityOptions' key for the windowing mode; its setter is hidden, but the bundle key is not checked. */
    private static final String KEY_WINDOWING_MODE = "android.activity.windowingMode";

    /** The task id of the app's window. The getter is hidden, so fall back to its description. */
    private int taskIdOf(String pkg) {
        try {
            for (AccessibilityWindowInfo w : getWindows()) {
                if (w.getType() != AccessibilityWindowInfo.TYPE_APPLICATION) continue;
                AccessibilityNodeInfo root = w.getRoot();
                if (root == null || root.getPackageName() == null || !pkg.equals(root.getPackageName().toString())) continue;
                try {
                    Object id = AccessibilityWindowInfo.class.getMethod("getTaskId").invoke(w);
                    if (id instanceof Integer && (Integer) id >= 0) return (Integer) id;
                } catch (Throwable ignored) {
                }
                java.util.regex.Matcher m = java.util.regex.Pattern.compile("taskId=(\\d+)").matcher(String.valueOf(w));
                if (m.find()) return Integer.parseInt(m.group(1));
                return -1;
            }
        } catch (Exception ignored) {
        }
        return -1;
    }

    /**
     * Move a task to the front in a windowing mode with bounds, using the public
     * ActivityManager.moveTaskToFront (REORDER_TASKS, a normal permission). Android applies launch
     * bounds there when the phone supports pop-up windows: no developer options needed.
     */
    private String moveTaskPublic(int taskId, int mode, Rect bounds) {
        try {
            ActivityOptions o = ActivityOptions.makeBasic();
            o.setLaunchBounds(bounds);
            Bundle b = o.toBundle();
            b.putInt(KEY_WINDOWING_MODE, mode);
            ((ActivityManager) getSystemService(ACTIVITY_SERVICE)).moveTaskToFront(taskId, 0, b);
            return "moved";
        } catch (Exception e) {
            return "refused: " + e.getMessage();
        }
    }

    /** Pop-up without the helper. */
    private void publicPopup(final String pkg, final int my) {
        final int task = taskIdOf(pkg);
        if (task < 0) {
            diag("Pop-up: couldn't find the app's task, trying a relaunch");
            legacyPopup(pkg, my);
            return;
        }
        final Rect before = appWindowBounds(pkg);
        final Rect sb = screenBounds();
        final Rect want = learnedTop(sb);
        final String res = moveTaskPublic(task, WINDOWING_MODE_FREEFORM, want);
        watchWindow(pkg, my, SystemClock.uptimeMillis() + 1500,
                r -> r.height() > 0 && r.bottom <= sb.height() * 0.62f,
                (after, inTop) -> {
                    diag("Pop-up without helper (task " + task + ", " + res + "): window " + shortRect(before) + " -> "
                            + shortRect(after) + (inTop ? ", now in the top half" : ", still full screen"));
                    if (inTop) {
                        poppedPkg = pkg;
                        poppedByHelper = false;
                        poppedTask = task;
                        fitPopup(pkg, my, after, want, 0);
                    } else {
                        legacyPopup(pkg, my);
                    }
                });
    }

    /** Resize the pop-up, with the helper or without it. */
    private void resizePopup(String pkg, Rect want, PowerHelper.Done done) {
        if (poppedByHelper) {
            PowerHelper.resizeTask(pkg, want, done);
        } else if (poppedTask >= 0) {
            done.on(moveTaskPublic(poppedTask, WINDOWING_MODE_FREEFORM, want));
        }
    }

    /**
     * Relaunch the app with launch bounds = top half and, if Android lets us, the freeform
     * (pop-up) windowing mode. Then look at where its window actually went and log it.
     */
    private void tryTopPopup(final String pkg, final int my) {
        if (my != gen) return;
        if (PowerHelper.ready()) {
            helperPopup(pkg, my, 0, appWindowBounds(pkg));
            return;
        }
        publicPopup(pkg, my);
    }

    /** Last resort: relaunch the app with pop-up launch options (Android often ignores this for a running app). */
    private void legacyPopup(final String pkg, final int my) {
        if (my != gen) return;
        Intent li = getPackageManager().getLaunchIntentForPackage(pkg);
        if (li == null) return;
        final Rect before = appWindowBounds(pkg);
        Rect s = screenBounds();
        Rect top = new Rect(0, 0, s.width(), s.height() / 2);
        ActivityOptions o = ActivityOptions.makeBasic();
        o.setLaunchBounds(top);
        boolean modeSet = setWindowingMode(o, WINDOWING_MODE_FREEFORM);
        li.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        Bundle ob = o.toBundle();
        ob.putInt(KEY_WINDOWING_MODE, WINDOWING_MODE_FREEFORM);
        try {
            startActivity(li, ob);
        } catch (Exception ex) {
            diag("Pop-up launch failed: " + ex.getMessage());
            return;
        }
        final String how = modeSet ? "bounds + pop-up mode" : "bounds only (pop-up mode blocked)";
        h.postDelayed(() -> {
            if (my != gen) return;
            Rect after = appWindowBounds(pkg);
            boolean inTop = after != null && after.height() > 0 && after.bottom <= s.height() * 0.62f;
            if (inTop) poppedPkg = pkg;
            diag("Pop-up try (" + how + "): window " + shortRect(before) + " -> " + shortRect(after)
                    + (inTop ? ", now in the top half" : ", still full screen"));
        }, 1500);
    }

    private interface RectTest { boolean ok(Rect r); }
    private interface RectDone { void on(Rect r, boolean ok); }

    /**
     * Look at the app's window every 50 ms until it passes the test or time runs out, so each step
     * follows the last one as soon as it lands instead of after a fixed wait. my < 0: no cancel.
     */
    private void watchWindow(final String pkg, final int my, final long until, final RectTest test, final RectDone done) {
        if (my >= 0 && my != gen) return;
        Rect r = appWindowBounds(pkg);
        boolean ok = r != null && test.ok(r);
        if (ok || SystemClock.uptimeMillis() >= until) {
            done.on(r, ok);
            return;
        }
        h.postDelayed(() -> watchWindow(pkg, my, until, test, done), 50);
    }

    /**
     * Try the helper's ways of moving the window, starting with the one that worked last time and
     * the size that fitted last time, so usually the app lands right first go, in one move.
     */
    private void helperPopup(final String pkg, final int my, final int tryNo, final Rect before) {
        final Rect sb = screenBounds();
        int first = Prefs.sp(this).getInt("popWay", 0);
        int[] order = new int[3];
        order[0] = first;
        for (int m = 0, k = 1; m < 3; m++) if (m != first) order[k++] = m;
        final int method = order[tryNo];
        final Rect want = learnedTop(sb);
        PowerHelper.moveTask(pkg, WINDOWING_MODE_FREEFORM, method, want, res ->
                watchWindow(pkg, my, SystemClock.uptimeMillis() + 1500,
                        r -> r.height() > 0 && r.bottom <= sb.height() * 0.62f,
                        (after, inTop) -> {
                            diag("Pop-up way " + method + " (" + res + "): window " + shortRect(before) + " -> "
                                    + shortRect(after) + (inTop ? ", now in the top half" : ", still full screen"));
                            if (inTop) {
                                poppedPkg = pkg;
                                poppedByHelper = true;
                                poppedMethod = method;
                                Prefs.putInt(this, "popWay", method);
                                fitPopup(pkg, my, after, want, 0);
                            } else if (tryNo < 2) {
                                helperPopup(pkg, my, tryNo + 1, before);
                            } else {
                                toast("Couldn't move the app into the top half. Copy status in FlexDuo shows why.");
                            }
                        }));
    }

    /** The area for the pop-up: under the status bar, down to the hinge, full width. */
    private Rect topHalf() {
        Rect sb = screenBounds();
        return new Rect(0, minTop(), sb.width(), sb.height() / 2);
    }

    /**
     * How high a pop-up may go. We aim for the very top, so the status bar sits over the app like a
     * full-screen app and no wallpaper shows; if One UI keeps pop-ups below the status bar, this
     * remembers where it stopped.
     */
    private int minTop() {
        return Prefs.sp(this).getInt("popMinTop", 0);
    }

    /** The bounds that gave a perfect fit last time on this screen size, else the plain top half. */
    private Rect learnedTop(Rect sb) {
        String v = Prefs.sp(this).getString("popFix", "");
        String[] p = v.split(",");
        if (p.length == 6) {
            try {
                if (Integer.parseInt(p[0]) == sb.width() && Integer.parseInt(p[1]) == sb.height()) {
                    return new Rect(Integer.parseInt(p[2]), Integer.parseInt(p[3]), Integer.parseInt(p[4]), Integer.parseInt(p[5]));
                }
            } catch (NumberFormatException ignored) {
            }
        }
        return topHalf();
    }

    private boolean fitsTop(Rect got, Rect sb) {
        int hinge = sb.height() / 2;
        return got.bottom <= hinge + 6 && got.bottom >= hinge - 24 && got.width() >= sb.width() - 12
                && got.top <= minTop() + 6;
    }

    /**
     * One UI can nudge a pop-up down or shrink it, so its bottom slips under the panel or it leaves
     * gaps. Measure where it landed, correct the request by the error, and remember what fitted.
     */
    private void fitPopup(final String pkg, final int my, final Rect got, final Rect asked, final int attempt) {
        final Rect sb = screenBounds();
        final int hinge = sb.height() / 2;
        if (fitsTop(got, sb)) {
            Prefs.sp(this).edit().putString("popFix", sb.width() + "," + sb.height() + "," + asked.left + ","
                    + asked.top + "," + asked.right + "," + asked.bottom).apply();
            showTopStrip(got.top);
            return;
        }
        if (asked.top <= 0 && got.top > minTop() + 6 && got.top < sb.height() / 4) {
            // We asked for the very top and One UI stopped it lower: that's as high as it goes.
            Prefs.putInt(this, "popMinTop", got.top);
            diag("Pop-ups can't go above y=" + got.top + " on this phone");
            if (fitsTop(got, sb)) {
                Prefs.sp(this).edit().putString("popFix", sb.width() + "," + sb.height() + "," + asked.left + ","
                        + asked.top + "," + asked.right + "," + asked.bottom).apply();
                showTopStrip(got.top);
                return;
            }
        }
        if (attempt >= 3) {
            diag("Pop-up still doesn't fit: " + shortRect(got));
            showTopStrip(got.top);
            return;
        }
        final Rect want = new Rect(asked);
        want.left -= got.left;
        want.right += sb.width() - got.right;
        want.bottom -= got.bottom - hinge;
        if (got.top > minTop() + 6) want.top -= got.top - minTop();
        want.left = Math.max(0, want.left);
        want.top = Math.max(0, want.top);
        want.right = Math.min(sb.width(), Math.max(want.left + 100, want.right));
        want.bottom = Math.max(want.top + 100, want.bottom);
        resizePopup(pkg, want, res -> watchWindow(pkg, my, SystemClock.uptimeMillis() + 800,
                r -> fitsTop(r, sb), (after, ok) -> {
                    diag("Fit pop-up to " + shortRect(want) + " (" + res + "): now " + shortRect(after));
                    if (after != null) fitPopup(pkg, my, after, want, attempt + 1);
                    else showTopStrip(want.top);
                }));
    }

    // ---------------------------------------------------------------- black strip behind the status bar

    private View topStrip;

    /**
     * Pop-ups stay below the status bar, and Android keeps the status bar showing while one is open,
     * so the wallpaper would show behind it. Paint that strip black so it looks like a full-screen
     * app. With "Display over other apps" the strip sits under the status bar and its icons stay;
     * without it, the strip covers them and shows its own clock and battery.
     */
    private void showTopStrip(int height) {
        removeTopStrip();
        if (wm == null || height < 8 || !Prefs.sp(this).getBoolean("blackTop", true) || poppedPkg == null) return;
        boolean under = Settings.canDrawOverlays(this);
        View v = under ? new View(this) : new StatusStripView(this);
        v.setBackgroundColor(0xFF000000);
        WindowManager.LayoutParams lp = new WindowManager.LayoutParams(
                WindowManager.LayoutParams.MATCH_PARENT, height,
                under ? WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY : WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE | WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                        | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN | WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
                PixelFormat.OPAQUE);
        lp.gravity = Gravity.TOP | Gravity.START;
        lp.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS;
        try {
            wm.addView(v, lp);
            topStrip = v;
        } catch (Exception ex) {
            diag("Couldn't show the black top strip: " + ex.getMessage());
        }
    }

    private void removeTopStrip() {
        if (topStrip == null) return;
        try {
            wm.removeView(topStrip);
        } catch (Exception ignored) {
        }
        topStrip = null;
    }

    /** Panel button: move the app in front to the top half, or put it back. */
    void toggleTopPopup() {
        if (poppedPkg != null) {
            restoreFromPopup();
            return;
        }
        String pkg = FlexState.topPkg;
        if (pkg == null) {
            toast("No app to move");
            return;
        }
        tryTopPopup(pkg, gen);
    }

    /** Back to full screen when the panel goes away. */
    private void restoreFromPopup() {
        removeTopStrip();
        final String pkg = poppedPkg;
        poppedPkg = null;
        if (pkg == null) return;
        if (poppedByHelper) {
            poppedByHelper = false;
            restoreAndCheck(pkg, 0);
            return;
        }
        if (poppedTask >= 0) {
            final int task = poppedTask;
            poppedTask = -1;
            h.postDelayed(() -> {
                String res = moveTaskPublic(task, WINDOWING_MODE_FULLSCREEN, screenBounds());
                watchWindow(pkg, -1, SystemClock.uptimeMillis() + 1500,
                        r -> r.height() >= screenBounds().height() * 0.9f,
                        (after, ok) -> {
                            ok = ok || after == null;
                            diag("Back to full screen without helper (" + res + "): window " + shortRect(after)
                                    + (ok ? "" : ", still short"));
                            if (!ok) legacyRestore(pkg);
                        });
            }, 120);
            return;
        }
        legacyRestore(pkg);
    }

    private void legacyRestore(String pkg) {
        Intent li = getPackageManager().getLaunchIntentForPackage(pkg);
        if (li == null) return;
        ActivityOptions o = ActivityOptions.makeBasic();
        boolean modeSet = setWindowingMode(o, WINDOWING_MODE_FULLSCREEN);
        if (!modeSet) o.setLaunchBounds(screenBounds());
        li.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        Bundle ob = o.toBundle();
        ob.putInt(KEY_WINDOWING_MODE, WINDOWING_MODE_FULLSCREEN);
        try {
            startActivity(li, ob);
        } catch (Exception ignored) {
        }
    }

    /** Restore through the helper, then check the window really fills the screen; retry once with am. */
    private void restoreAndCheck(final String pkg, final int attempt) {
        h.postDelayed(() -> PowerHelper.restoreTask(pkg, screenBounds(), res ->
                watchWindow(pkg, -1, SystemClock.uptimeMillis() + 1500,
                        r -> r.height() >= screenBounds().height() * 0.9f,
                        (after, ok) -> {
                            ok = ok || after == null;
                            diag("Back to full screen (" + res + "): window " + shortRect(after) + (ok ? "" : ", still short"));
                            if (!ok && attempt == 0) {
                                PowerHelper.moveTask(pkg, WINDOWING_MODE_FULLSCREEN, 2, null, r2 -> {
                                    diag("Full screen retry: " + r2);
                                    restoreAndCheck(pkg, 1);
                                });
                            }
                        })), attempt == 0 ? 120 : 250);
    }

    /** ActivityOptions#setLaunchWindowingMode is hidden; Android may refuse it. */
    private static boolean setWindowingMode(ActivityOptions o, int mode) {
        try {
            java.lang.reflect.Method m = ActivityOptions.class.getMethod("setLaunchWindowingMode", int.class);
            m.invoke(o, mode);
            return true;
        } catch (Throwable t) {
            return false;
        }
    }

    /** The top-most app window that isn't an overlay: what you're actually looking at. */
    private String frontAppFromWindows() {
        try {
            java.util.List<AccessibilityWindowInfo> ws = new java.util.ArrayList<>(getWindows());
            java.util.Collections.sort(ws, (a, b) -> Integer.compare(b.getLayer(), a.getLayer()));
            for (AccessibilityWindowInfo w : ws) {
                if (w.getType() != AccessibilityWindowInfo.TYPE_APPLICATION) continue;
                AccessibilityNodeInfo root = w.getRoot();
                if (root == null) continue;
                CharSequence p = root.getPackageName();
                if (p == null) continue;
                String pkg = p.toString();
                if (ignore.contains(pkg)) continue;
                return pkg;
            }
        } catch (Exception ignored) {
        }
        return null;
    }

    /** Where the app's window is on screen, from the accessibility window list. */
    private Rect appWindowBounds(String pkg) {
        try {
            for (AccessibilityWindowInfo w : getWindows()) {
                if (w.getType() != AccessibilityWindowInfo.TYPE_APPLICATION) continue;
                AccessibilityNodeInfo root = w.getRoot();
                if (root == null) continue;
                CharSequence p = root.getPackageName();
                if (p != null && pkg.equals(p.toString())) {
                    Rect r = new Rect();
                    w.getBoundsInScreen(r);
                    return r;
                }
            }
        } catch (Exception ignored) {
        }
        return null;
    }

    private static String shortRect(Rect r) {
        return r == null ? "?" : r.width() + "x" + r.height() + "@" + r.left + "," + r.top;
    }

    // ---------------------------------------------------------------- touchpad pointer + gestures

    /** The part of the screen the pointer can reach: everything above (or below) the panel. */
    Rect padArea() {
        Rect s = screenBounds();
        int top = s.top, bottom = s.bottom;
        PanelView pv = FlexState.panelView;
        if (pv != null && pv.isAttachedToWindow() && pv.getHeight() > 0) {
            int[] l = new int[2];
            pv.getLocationOnScreen(l);
            if (l[1] + pv.getHeight() / 2 > s.height() / 2) bottom = l[1];
            else top = l[1] + pv.getHeight();
        } else {
            bottom = s.height() / 2;
        }
        if (bottom - top < 10) {
            top = s.top;
            bottom = s.height() / 2;
        }
        return new Rect(s.left, top, s.right, bottom);
    }

    void wakeCursor() {
        Rect a = padArea();
        if (cx < 0 || cy < 0) {
            cx = a.exactCenterX();
            cy = a.exactCenterY();
        }
        cx = Ui.clamp(cx, a.left, a.right - 2);
        cy = Ui.clamp(cy, a.top, a.bottom - 2);
        showCursor();
    }

    void moveCursor(float dx, float dy) {
        Rect a = padArea();
        if (cx < 0 || cy < 0) {
            cx = a.exactCenterX();
            cy = a.exactCenterY();
        }
        cx = Ui.clamp(cx + dx, a.left, a.right - 2);
        cy = Ui.clamp(cy + dy, a.top, a.bottom - 2);
        showCursor();
    }

    private void showCursor() {
        ensureCursor();
        if (cursor == null) return;
        cursor.setScreenPos(cx, cy);
        cursor.animate().cancel();
        cursor.setAlpha(1f);
        h.removeCallbacks(fadeCursor);
        h.postDelayed(fadeCursor, 6000);
    }

    private void ensureCursor() {
        if (cursor != null || wm == null) return;
        CursorView v = new CursorView(this);
        WindowManager.LayoutParams lp = new WindowManager.LayoutParams(
                WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.MATCH_PARENT,
                WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE | WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                        | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN | WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
                PixelFormat.TRANSLUCENT);
        lp.gravity = Gravity.TOP | Gravity.START;
        lp.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS;
        try {
            wm.addView(v, lp);
            cursor = v;
        } catch (Exception ex) {
            diag("Couldn't show the pointer: " + ex.getMessage());
        }
    }

    private void hideCursorNow() {
        h.removeCallbacks(fadeCursor);
        if (cursor != null) {
            try {
                wm.removeView(cursor);
            } catch (Exception ignored) {
            }
            cursor = null;
        }
        cx = cy = -1f;
    }

    void tapAtCursor() {
        if (cx < 0) {
            wakeCursor();
            return;
        }
        stroke(point(cx, cy), 45);
        if (cursor != null) cursor.pulse();
    }

    void longPressAtCursor() {
        if (cx < 0) return;
        stroke(point(cx, cy), 750);
        if (cursor != null) cursor.pulse();
    }

    /** Swipe the top app by (dx, dy), moving the start point so the whole swipe fits. */
    /**
     * Scroll on release with the speed your fingers had when they lifted, so the page flicks on
     * like a normal swipe (used when the helper isn't running and live scroll isn't possible).
     */
    void flickAtCursor(float dx, float dy, float vx, float vy) {
        float gain = 2.6f;
        float speed = (float) Math.hypot(vx, vy) * gain; // px/s
        float dist = (float) Math.hypot(dx * gain, dy * gain);
        long dur = 320;
        if (speed > 350 && dist > 0) dur = (long) Ui.clamp(dist / speed * 1000f, 45, 320);
        scrollAtCursor(dx * gain, dy * gain, dur);
    }

    void scrollAtCursor(float dx, float dy) {
        scrollAtCursor(dx, dy, 320);
    }

    void scrollAtCursor(float dx, float dy, long dur) {
        Rect a = padArea();
        float maxX = a.width() * 0.85f, maxY = a.height() * 0.85f;
        dx = Ui.clamp(dx, -maxX, maxX);
        dy = Ui.clamp(dy, -maxY, maxY);
        if (Math.hypot(dx, dy) < 10) return;
        float sx = cx >= 0 ? cx : a.exactCenterX();
        float sy = cy >= 0 ? cy : a.exactCenterY();
        sx = Ui.clamp(sx, a.left + Math.max(0, -dx) + 2, a.right - Math.max(0, dx) - 3);
        sy = Ui.clamp(sy, a.top + Math.max(0, -dy) + 2, a.bottom - Math.max(0, dy) - 3);
        Path p = new Path();
        p.moveTo(sx, sy);
        p.lineTo(sx + dx, sy + dy);
        stroke(p, dur);
    }

    /**
     * Live two-finger scroll through the power helper: fingers move up, the page moves up with them.
     * One mouse-wheel step is about 64 dp, so pixels are converted to steps.
     */
    void liveScroll(float dx, float dy) {
        Rect a = padArea();
        float x = cx >= 0 ? cx : a.exactCenterX();
        float y = cy >= 0 ? cy : a.exactCenterY();
        float step = 64f * getResources().getDisplayMetrics().density / 1.6f;
        PowerHelper.scroll(x, y, -dx / step, dy / step);
    }

    /** dir +1 shows more of what's below, -1 goes back up. */
    void scrollPage(int dir) {
        Rect a = padArea();
        scrollAtCursor(0, -dir * a.height() * 0.5f);
    }

    void dragAlong(float[] pts, int n, long durMs) {
        if (n < 2) {
            longPressAtCursor();
            return;
        }
        Path p = new Path();
        p.moveTo(pts[0], pts[1]);
        for (int i = 1; i < n; i++) p.lineTo(pts[2 * i], pts[2 * i + 1]);
        stroke(p, Math.max(400, Math.min(durMs, 5000)) + 300);
    }

    private static Path point(float x, float y) {
        Path p = new Path();
        p.moveTo(x, y);
        p.lineTo(x, y);
        return p;
    }

    private void stroke(Path p, long dur) {
        try {
            GestureDescription g = new GestureDescription.Builder()
                    .addStroke(new GestureDescription.StrokeDescription(p, 0, Math.max(1, dur)))
                    .build();
            dispatchGesture(g, null, null);
        } catch (Exception ex) {
            diag("Gesture failed: " + ex.getMessage());
        }
    }

    boolean global(int action) {
        return performGlobalAction(action);
    }

    // ---------------------------------------------------------------- keyboard panel (Android 13+)

    private android.accessibilityservice.InputMethod.AccessibilityInputConnection kbConn() {
        if (Build.VERSION.SDK_INT < 33) return null;
        android.accessibilityservice.InputMethod im = getInputMethod();
        return im == null ? null : im.getCurrentInputConnection();
    }

    private EditorInfo kbEditor() {
        if (Build.VERSION.SDK_INT < 33) return null;
        android.accessibilityservice.InputMethod im = getInputMethod();
        return im == null ? null : im.getCurrentInputEditorInfo();
    }

    /** A text box is focused in the app and we can type into it. */
    boolean kbReady() {
        return kbConn() != null && kbEditor() != null && kbEditor().inputType != InputType.TYPE_NULL;
    }

    boolean kbCommit(String text) {
        android.accessibilityservice.InputMethod.AccessibilityInputConnection ic = kbConn();
        if (ic == null) return false;
        ic.commitText(text, 1, null);
        return true;
    }

    boolean kbKey(int code) {
        android.accessibilityservice.InputMethod.AccessibilityInputConnection ic = kbConn();
        if (ic == null) return false;
        long now = android.os.SystemClock.uptimeMillis();
        ic.sendKeyEvent(new KeyEvent(now, now, KeyEvent.ACTION_DOWN, code, 0));
        ic.sendKeyEvent(new KeyEvent(now, now, KeyEvent.ACTION_UP, code, 0));
        return true;
    }

    private int kbAction() {
        EditorInfo ei = kbEditor();
        if (ei == null) return EditorInfo.IME_ACTION_NONE;
        if ((ei.imeOptions & EditorInfo.IME_FLAG_NO_ENTER_ACTION) != 0) return EditorInfo.IME_ACTION_NONE;
        if ((ei.inputType & InputType.TYPE_TEXT_FLAG_MULTI_LINE) != 0) return EditorInfo.IME_ACTION_NONE;
        return ei.imeOptions & EditorInfo.IME_MASK_ACTION;
    }

    /** Enter does what the text box asks for (Go, Search, Send...), or a plain new line. */
    boolean kbEnter() {
        android.accessibilityservice.InputMethod.AccessibilityInputConnection ic = kbConn();
        if (ic == null) return false;
        int a = kbAction();
        if (a >= EditorInfo.IME_ACTION_GO && a <= EditorInfo.IME_ACTION_PREVIOUS) ic.performEditorAction(a);
        else kbKey(KeyEvent.KEYCODE_ENTER);
        return true;
    }

    String kbEnterLabel() {
        switch (kbAction()) {
            case EditorInfo.IME_ACTION_GO: return "Go";
            case EditorInfo.IME_ACTION_SEARCH: return "Search";
            case EditorInfo.IME_ACTION_SEND: return "Send";
            case EditorInfo.IME_ACTION_NEXT: return "Next";
            case EditorInfo.IME_ACTION_DONE: return "Done";
            default: return null;
        }
    }

    /** While the keyboard panel is up, keep the phone's own keyboard from popping up. */
    void setSystemKeyboardHidden(boolean hide) {
        try {
            getSoftKeyboardController().setShowMode(hide ? SHOW_MODE_HIDDEN : SHOW_MODE_AUTO);
        } catch (Exception ex) {
            diag("Couldn't change the phone keyboard: " + ex.getMessage());
        }
    }

    // ---------------------------------------------------------------- helpers

    Rect screenBounds() {
        DisplayManager dm = (DisplayManager) getSystemService(DISPLAY_SERVICE);
        Display d = dm == null ? null : dm.getDisplay(Display.DEFAULT_DISPLAY);
        DisplayMetrics m = new DisplayMetrics();
        if (d != null) d.getRealMetrics(m);
        else m = getResources().getDisplayMetrics();
        return new Rect(0, 0, m.widthPixels, m.heightPixels);
    }

    /** The Fold's inner screen is far wider than the cover screen. */
    private boolean innerScreenOn() {
        DisplayManager dm = (DisplayManager) getSystemService(DISPLAY_SERVICE);
        Display d = dm == null ? null : dm.getDisplay(Display.DEFAULT_DISPLAY);
        if (d == null) return true;
        if (d.getState() != Display.STATE_ON) return false;
        DisplayMetrics m = new DisplayMetrics();
        d.getRealMetrics(m);
        float sw = Math.min(m.widthPixels, m.heightPixels) / m.density;
        return sw >= 520f;
    }

    private boolean isLocked() {
        KeyguardManager km = (KeyguardManager) getSystemService(KEYGUARD_SERVICE);
        return km != null && km.isKeyguardLocked();
    }

    /** Keeps the last 10 events for the Live status card. */
    void diag(String s) {
        String line = new SimpleDateFormat("HH:mm:ss", Locale.US).format(new Date()) + "  " + s;
        String old = Prefs.str(this, "diagLog");
        StringBuilder sb = new StringBuilder(line);
        if (!old.isEmpty()) {
            String[] lines = old.split("\n");
            for (int i = 0; i < Math.min(lines.length, 9); i++) sb.append('\n').append(lines[i]);
        }
        Prefs.putStr(this, "diagLog", sb.toString());
        Prefs.putStr(this, "diag", line);
    }

    private void toast(String s) {
        Toast.makeText(this, s, Toast.LENGTH_LONG).show();
    }
}
