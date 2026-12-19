package com.gerf.flexduo;

import android.accessibilityservice.AccessibilityService;
import android.accessibilityservice.GestureDescription;
import android.app.KeyguardManager;
import android.content.Intent;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.graphics.Path;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.hardware.display.DisplayManager;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.util.DisplayMetrics;
import android.view.ContextThemeWrapper;
import android.view.Display;
import android.view.Gravity;
import android.view.Surface;
import android.view.WindowManager;
import android.view.accessibility.AccessibilityEvent;
import android.view.inputmethod.InputMethodInfo;
import android.view.inputmethod.InputMethodManager;
import android.widget.Toast;

import java.text.SimpleDateFormat;
import java.util.Date;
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
        if (pkg.equals(getPackageName())) {
            CharSequence cls = e.getClassName();
            String c = cls == null ? "" : cls.toString();
            if (c.endsWith("MainActivity") || c.endsWith("AppsActivity")) curPkg = pkg;
            return; // the panel and our overlays never count as "the app"
        }
        if (ignore.contains(pkg)) return;
        curPkg = pkg;
        if (!launchers.contains(pkg)) {
            lastApp = pkg;
            if (panelShowing()) FlexState.topPkg = pkg;
        }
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

    @Override
    public void onPostureData(Posture p) {
        int c = p.classify(committed == Posture.SEATED);
        if (c == pending) return;
        pending = c;
        h.removeCallbacks(commitRun);
        if (c != committed) h.postDelayed(commitRun, c == Posture.SEATED ? 650 : 900);
    }

    private void commitPosture() {
        int prev = committed;
        committed = pending;
        FlexState.posture = committed;
        if (committed == Posture.SEATED) onSeated();
        else if (prev == Posture.SEATED || committed == Posture.CLOSED) onLeftSeated();
    }

    private void onSeated() {
        if (!Prefs.enabled(this)) return;
        if (panelShowing()) return;
        if (isLocked()) {
            diag("Seated, but the phone is locked");
            return;
        }
        if (!innerScreenOn()) {
            diag("Seated, but the inner screen is off");
            return;
        }
        String fg = curPkg;
        if (fg == null || launchers.contains(fg)) {
            diag("Seated on the home screen, so there's no app to move");
            return;
        }
        if (fg.equals(getPackageName())) {
            diag("Seated while FlexDuo settings were open. Open another app to try it");
            return;
        }
        String pkg = lastApp;
        if (pkg == null) return;
        if (!Prefs.appOn(this, pkg)) {
            diag("Seated, but " + pkg + " is switched off in the app list");
            return;
        }
        openWhenRotated(pkg, 6);
    }

    /** Auto-rotate turns the screen a moment after you fold; give it up to ~1.5 s before splitting. */
    private void openWhenRotated(final String pkg, final int triesLeft) {
        if (committed != Posture.SEATED || panelShowing()) return;
        boolean level = hingeLevelOnScreen();
        if (level || triesLeft <= 0) {
            rotationOff = !level;
            openPanel(pkg);
            return;
        }
        h.postDelayed(() -> openWhenRotated(pkg, triesLeft - 1), 250);
    }

    /** True when the screen is turned so the hinge runs left-right across it. */
    private boolean hingeLevelOnScreen() {
        DisplayManager dm = (DisplayManager) getSystemService(DISPLAY_SERVICE);
        Display d = dm == null ? null : dm.getDisplay(Display.DEFAULT_DISPLAY);
        if (d == null) return true;
        int r = d.getRotation();
        boolean quarter = r == Surface.ROTATION_90 || r == Surface.ROTATION_270;
        return Prefs.hingeAxis(this) == 1 ? quarter : !quarter;
    }

    private void rotationHint() {
        if (!rotationOff) return;
        rotationOff = false;
        h.postDelayed(() -> {
            PanelView pv = FlexState.panelView;
            if (pv != null) pv.showHint("The screen didn't turn with the fold. If things look sideways, turn on Auto rotate "
                    + "(long-press it in Quick Settings for the partly-folded option). Tap to hide.");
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
            return;
        }
        attempting = true;
        int[] order = m == Prefs.M_AUTO ? orderStartingWith(Prefs.lastGood(this)) : new int[]{m};
        attempt(pkg, order, 0, my);
    }

    /** Join and Toggle leave your app on top; Beside tends to put the panel on top, so it goes last. */
    private static int[] orderStartingWith(int first) {
        int[] all = {Prefs.M_JOIN, Prefs.M_TOGGLE, Prefs.M_BESIDE};
        if (first < Prefs.M_JOIN || first > Prefs.M_TOGGLE) return all;
        int[] o = new int[3];
        o[0] = first;
        int k = 1;
        for (int a : all) if (a != first) o[k++] = a;
        return o;
    }

    static String methodName(int m) {
        switch (m) {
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
        try {
            switch (m) {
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
        }, m == Prefs.M_TOGGLE ? 3300 : (m == Prefs.M_JOIN && hadPanel ? 2300 : 1700));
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

    private void showOverlayPanel() {
        if (overlayPanel != null || wm == null) return;
        Rect s = screenBounds();
        PanelView pv = new PanelView(new ContextThemeWrapper(this, R.style.AppTheme), true);
        WindowManager.LayoutParams lp = new WindowManager.LayoutParams(
                WindowManager.LayoutParams.MATCH_PARENT, s.height() / 2,
                WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                PixelFormat.TRANSLUCENT);
        lp.gravity = Gravity.BOTTOM;
        lp.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS;
        try {
            wm.addView(pv, lp);
            overlayPanel = pv;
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
        PanelActivity pa = FlexState.panelActivity;
        if (pa != null) pa.finishAndRemoveTask();
        removeOverlayPanel();
        hideCursorNow();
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
        }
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
    void scrollAtCursor(float dx, float dy) {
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
        stroke(p, 320);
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

    void diag(String s) {
        String t = new SimpleDateFormat("HH:mm:ss", Locale.US).format(new Date());
        Prefs.putStr(this, "diag", t + "  " + s);
    }

    private void toast(String s) {
        Toast.makeText(this, s, Toast.LENGTH_LONG).show();
    }
}
