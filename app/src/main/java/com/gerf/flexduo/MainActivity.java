package com.gerf.flexduo;

import android.app.Activity;
import android.app.NotificationManager;
import android.content.ComponentName;
import android.content.Intent;
import android.content.res.ColorStateList;
import android.graphics.Insets;
import android.net.Uri;
import android.content.pm.PackageManager;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.view.Gravity;
import android.view.View;
import android.view.WindowInsets;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.RadioButton;
import android.widget.RadioGroup;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.Toast;

import java.util.Locale;

/** Setup, live hinge readout and settings. */
public class MainActivity extends Activity implements Posture.Listener {
    private final Handler h = new Handler(Looper.getMainLooper());
    private Posture posture;
    private LinearLayout content;
    private TextView overStatus;
    private TextView accStatus, notifStatus, writeStatus, rotateStatus, live, appsSummary, angleLabel, speedLabel,
            helperStatus;
    private Button testBtn;
    private final Runnable liveTick = new Runnable() {
        @Override
        public void run() {
            updateLive();
            h.postDelayed(this, 300);
        }
    };

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        getWindow().setDecorFitsSystemWindows(false);
        ScrollView sv = new ScrollView(this);
        sv.setBackgroundColor(Ui.BG);
        sv.setOnApplyWindowInsetsListener((v, ins) -> {
            Insets i = ins.getInsets(WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout());
            v.setPadding(i.left, i.top, i.right, i.bottom);
            return WindowInsets.CONSUMED;
        });
        FrameLayout frame = new FrameLayout(this);
        content = Ui.col(this);
        int p = Ui.dp(this, 18);
        content.setPadding(p, p, p, p);
        int screenW = getResources().getDisplayMetrics().widthPixels;
        frame.addView(content, new FrameLayout.LayoutParams(Math.min(screenW, Ui.dp(this, 680)),
                FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.CENTER_HORIZONTAL));
        sv.addView(frame);
        setContentView(sv);
        posture = new Posture(this, this);
        build();
    }

    @Override
    protected void onResume() {
        super.onResume();
        refreshStatus();
        posture.start();
        h.post(liveTick);
    }

    @Override
    protected void onPause() {
        h.removeCallbacks(liveTick);
        posture.stop();
        super.onPause();
    }

    @Override
    public void onPostureData(Posture p) {
        // the live readout polls instead
    }

    // ------------------------------------------------------------ layout

    private void build() {
        TextView t = Ui.text(this, "FlexDuo", 30, Ui.TEXT, true);
        content.addView(t);
        TextView sub = Ui.text(this, "iPhone Duo-style flex mode for your Galaxy Z Fold 8. Half-fold the phone and stand it on a "
                + "table like a laptop: the app you're using moves to the top half, and media controls, a touchpad and "
                + "quick buttons appear on the bottom half. Open it flat again and the app goes back to full screen.",
                15, Ui.DIM, false);
        sub.setPadding(0, Ui.dp(this, 6), 0, Ui.dp(this, 14));
        content.addView(sub);

        // Master switch
        LinearLayout master = card(null);
        Switch sw = makeSwitch("Flex mode", Prefs.enabled(this));
        sw.setOnCheckedChangeListener((b, on) -> Prefs.setEnabled(this, on));
        master.addView(sw);

        // Setup
        LinearLayout setup = card("Setup");
        accStatus = step(setup, "Accessibility",
                "Notices the fold, moves your app to the top half, and runs the touchpad and the Back, Home and screenshot buttons.",
                "Open", v -> openAccessibility());
        TextView tip = Ui.text(this, "If FlexDuo is greyed out there (Android does this for apps installed from a file): "
                + "open App info, tap the ⋮ menu, choose Allow restricted settings, then try again.", 13, Ui.DIM, false);
        tip.setPadding(0, 0, 0, Ui.dp(this, 4));
        setup.addView(tip);
        Button appInfo = smallButton("App info", v -> open(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                Uri.parse("package:" + getPackageName()))));
        setup.addView(appInfo);
        divider(setup);
        notifStatus = step(setup, "Notification access",
                "Shows what's playing with play, pause and seek, and lists your notifications on the panel.",
                "Open", v -> openNotificationAccess());
        divider(setup);
        writeStatus = step(setup, "Change system settings", "Lets the panel's brightness slider work.", "Open",
                v -> open(new Intent(Settings.ACTION_MANAGE_WRITE_SETTINGS, Uri.parse("package:" + getPackageName()))));
        divider(setup);
        overStatus = step(setup, "Display over other apps",
                "Keeps the status bar icons showing over the black strip above an app in the top half. Without it "
                        + "the strip shows FlexDuo's own clock and battery instead.", "Open",
                v -> open(new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:" + getPackageName()))));
        divider(setup);
        rotateStatus = step(setup, "Auto rotate",
                "The screen has to turn with the fold so the hinge runs across it. Turn on Auto rotate in Quick Settings, "
                        + "or long-press it and turn on rotating when partly folded.",
                "Display", v -> open(new Intent(Settings.ACTION_DISPLAY_SETTINGS)));

        // Power helper (built-in Shizuku-style ADB access)
        LinearLayout ph = card("Power helper (optional)");
        ph.addView(Ui.text(this, "Not needed: FlexDuo works without Developer options. Without the helper, two-finger "
                + "scrolling moves the page when you lift your fingers, with a flick like a normal swipe. The helper "
                + "makes it move live with your fingers. It uses your phone's own Wireless debugging (no PC, no extra "
                + "app), so it needs Developer options, and keeps running until the phone restarts.", 13, Ui.DIM, false));
        helperStatus = Ui.text(this, "", 14, Ui.TEXT, true);
        helperStatus.setPadding(0, Ui.dp(this, 8), 0, Ui.dp(this, 4));
        ph.addView(helperStatus);
        step(ph, "1. Wireless debugging",
                "Turn on Developer options (About phone > Software information > tap Build number 7 times), "
                        + "then turn on Wireless debugging. It needs Wi-Fi.",
                "Open", v -> openDevOptions());
        divider(ph);
        step(ph, "2. Pair (once)",
                "Tap Pair, then in Wireless debugging tap Pair device with pairing code, pull down the FlexDuo "
                        + "notification and type the 6-digit code there.",
                "Pair", v -> startPairing());
        divider(ph);
        step(ph, "3. Start",
                "Starts the helper. After a restart FlexDuo starts it again by itself, switching Wireless debugging "
                        + "on just for a moment (it needs Wi-Fi).",
                "Start", v -> PowerHelper.start(this, r -> {
                    Toast.makeText(this, r, Toast.LENGTH_LONG).show();
                    refreshStatus();
                }));
        Switch auto = makeSwitch("Start the helper automatically", Prefs.sp(this).getBoolean("helperAuto", true));
        auto.setOnCheckedChangeListener((b, on) -> Prefs.putBool(this, "helperAuto", on));
        ph.addView(auto);
        ph.addView(smallButton("Stop the helper", v -> PowerHelper.stop(this)));

        // Live readout
        LinearLayout lc = card("Live status");
        live = Ui.text(this, "", 14, Ui.TEXT, false);
        live.setLineSpacing(0, 1.25f);
        live.setTextIsSelectable(true);
        lc.addView(live);
        lc.addView(smallButton("Copy status", v -> copyEvents()));

        // Try it
        LinearLayout test = card("Try it");
        test.addView(Ui.text(this, "Open an app, then stand the phone half-folded like a laptop with the hinge level. "
                + "Without folding: add the Flex panel tile to Quick Settings (pencil button), or use this button.",
                14, Ui.DIM, false));
        testBtn = smallButton("Open the panel now", v -> testPanel());
        test.addView(testBtn);

        // Behaviour
        LinearLayout beh = card("Behaviour");
        LinearLayout appsRow = Ui.row(this);
        LinearLayout appsCol = Ui.col(this);
        appsCol.addView(Ui.text(this, "Apps", 16, Ui.TEXT, true));
        appsSummary = Ui.text(this, "", 13, Ui.DIM, false);
        appsCol.addView(appsSummary);
        appsRow.addView(appsCol, Ui.lp(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        appsRow.addView(button("Choose", v -> startActivity(new Intent(this, AppsActivity.class))));
        beh.addView(appsRow);
        divider(beh);

        beh.addView(label("How the panel opens"));
        String[] methods = {
                "Floating panel (recommended): your app stays put and the panel covers the bottom half",
                "Split-screen, auto: tries each way below. On the Fold 8 One UI splits side by side in laptop pose, "
                        + "so FlexDuo switches back to the floating panel",
                "Split-screen, swap in: a placeholder opens the panel below it, then your app takes its place",
                "Split-screen, beside: panel opens, then reopens your app next to it",
                "Split-screen, join: panel opens next to the app you're using",
                "Split-screen, toggle: uses Android's split-screen shortcut"};
        int[] methodValues = {Prefs.M_OVERLAY, Prefs.M_AUTO, Prefs.M_STAGE, Prefs.M_BESIDE, Prefs.M_JOIN, Prefs.M_TOGGLE};
        radios(beh, methods, methodValues, Prefs.method(this), v -> Prefs.putInt(this, "method", v));
        divider(beh);

        angleLabel = label("");
        beh.addView(angleLabel);
        beh.addView(seek(30, 110, Prefs.minAngle(this), v -> {
            Prefs.putInt(this, "minAngle", v);
            updateAngleLabel();
        }));
        beh.addView(seek(115, 172, Prefs.maxAngle(this), v -> {
            Prefs.putInt(this, "maxAngle", v);
            updateAngleLabel();
        }));
        updateAngleLabel();
        Switch laptop = makeSwitch("Only when the hinge is level (laptop pose, not book pose)", Prefs.requireLaptop(this));
        laptop.setOnCheckedChangeListener((b, on) -> Prefs.putBool(this, "requireLaptop", on));
        beh.addView(laptop);
        divider(beh);

        beh.addView(label("Which panel apps get"));
        radios(beh, new String[]{
                        "Keyboard for every app except media apps (YouTube, Netflix, Spotify, or whatever is playing)",
                        "Keyboard for browsers only, media controls for everything else",
                        "Media controls for every app"},
                new int[]{Prefs.DP_KB_EXCEPT_MEDIA, Prefs.DP_KB_BROWSERS, Prefs.DP_MEDIA_ALL}, Prefs.defaultPanel(this),
                v -> Prefs.putInt(this, "defPanel", v));
        Switch popup = makeSwitch("Move every app into a pop-up window over the top half, so the whole "
                + "app shows and nothing is hidden by the panel", Prefs.popupVideo(this));
        popup.setOnCheckedChangeListener((b, on) -> Prefs.putBool(this, "popupVideo", on));
        Switch blackTop = makeSwitch("Black strip behind the status bar above the app, instead of the wallpaper",
                Prefs.sp(this).getBoolean("blackTop", true));
        blackTop.setOnCheckedChangeListener((b, on) -> Prefs.putBool(this, "blackTop", on));
        beh.addView(popup);
        beh.addView(blackTop);
        beh.addView(Ui.text(this, "The keyboard is split with the touchpad in the middle. Tap a text box in the top half, then "
                + "type; the phone's own keyboard stays hidden while it's up. To pick a panel for one app, tap the keyboard "
                + "button at the top of the panel, or set it in Apps.", 13, Ui.DIM, false));
        divider(beh);

        beh.addView(label("Left side of the media panel shows"));
        radios(beh, new String[]{"Touchpad", "Notifications", "Clock"},
                new int[]{Prefs.PAGE_PAD, Prefs.PAGE_ALERTS, Prefs.PAGE_CLOCK}, Prefs.leftPage(this),
                v -> Prefs.putInt(this, "leftPage", v));
        divider(beh);

        speedLabel = label("");
        beh.addView(speedLabel);
        beh.addView(seek(8, 40, Math.round(Prefs.padSpeed(this) * 10), v -> {
            Prefs.putInt(this, "padSpeed", v);
            updateSpeedLabel();
        }));
        updateSpeedLabel();
        beh.addView(label("Touchpad click"));
        radios(beh, new String[]{
                        "Quick tap clicks",
                        "Double tap clicks (fewest accidental clicks)"},
                new int[]{Prefs.TAP_QUICK, Prefs.TAP_DOUBLE}, Prefs.tapMode(this),
                v -> Prefs.putInt(this, "tapMode", v));
        Switch focus = makeSwitch("Back button and keyboard go to the top app", Prefs.keepFocusOnTop(this));
        focus.setOnCheckedChangeListener((b, on) -> Prefs.putBool(this, "keepFocusTop", on));
        beh.addView(focus);
        divider(beh);

        beh.addView(label("Hinge direction (only change this if laptop pose isn't recognised)"));
        radios(beh, new String[]{"Short side of the sensor", "Long side of the sensor (default)"},
                new int[]{0, 1}, Prefs.hingeAxis(this), v -> Prefs.putInt(this, "hingeAxis", v));
        Button resetTurn = smallButton("Reset screen-turn learning", v -> {
            Prefs.sp(this).edit().remove("hingeSide").remove("standInvert").remove("rotSwap").remove("lastGood")
                    .remove("popFix").remove("popMinTop").remove("popWay").apply();
            Toast.makeText(this, "Cleared. FlexDuo will work it out again next time you fold.", Toast.LENGTH_SHORT).show();
        });
        beh.addView(resetTurn);

        // About
        LinearLayout about = card("How it works");
        about.addView(Ui.text(this, "Android doesn't let one app resize another, and on the Fold 8 One UI's split-screen puts "
                + "apps side by side in laptop pose. So by default the panel floats over the bottom half from the hinge "
                + "down, and your app keeps running underneath (video apps keep the video in the top half). The touchpad "
                + "sends taps and swipes to the top half when you lift your finger. Nothing leaves your phone.",
                14, Ui.DIM, false));
    }

    private LinearLayout card(String title) {
        LinearLayout k = Ui.col(this);
        int p = Ui.dp(this, 16);
        k.setPadding(p, p, p, p);
        k.setBackground(Ui.round(Ui.CARD, Ui.dp(this, 20)));
        if (title != null) {
            TextView t = Ui.text(this, title.toUpperCase(Locale.ROOT), 13, Ui.ACCENT, true);
            t.setLetterSpacing(0.08f);
            t.setPadding(0, 0, 0, Ui.dp(this, 8));
            k.addView(t);
        }
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.bottomMargin = Ui.dp(this, 12);
        content.addView(k, lp);
        return k;
    }

    private TextView step(LinearLayout card, String title, String desc, String btn, View.OnClickListener l) {
        LinearLayout r = Ui.row(this);
        LinearLayout col = Ui.col(this);
        col.addView(Ui.text(this, title, 16, Ui.TEXT, true));
        col.addView(Ui.text(this, desc, 13, Ui.DIM, false));
        TextView status = Ui.text(this, "", 13, Ui.DIM, true);
        status.setPadding(0, Ui.dp(this, 2), 0, 0);
        col.addView(status);
        r.addView(col, Ui.lp(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        r.addView(button(btn, l));
        r.setPadding(0, Ui.dp(this, 6), 0, Ui.dp(this, 6));
        card.addView(r);
        return status;
    }

    private Button button(String s, View.OnClickListener l) {
        Button b = new Button(this);
        b.setText(s);
        b.setAllCaps(false);
        b.setTextColor(Ui.BG);
        b.setTextSize(14);
        b.setStateListAnimator(null);
        b.setBackground(Ui.ripple(Ui.round(Ui.ACCENT, Ui.dp(this, 20))));
        b.setPadding(Ui.dp(this, 16), 0, Ui.dp(this, 16), 0);
        b.setMinHeight(0);
        b.setMinimumHeight(0);
        b.setMinWidth(0);
        b.setMinimumWidth(0);
        b.setOnClickListener(l);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, Ui.dp(this, 40));
        lp.leftMargin = Ui.dp(this, 10);
        b.setLayoutParams(lp);
        return b;
    }

    private Button smallButton(String s, View.OnClickListener l) {
        Button b = button(s, l);
        b.setTextColor(Ui.TEXT);
        b.setBackground(Ui.ripple(Ui.round(Ui.CARD2, Ui.dp(this, 20), Ui.LINE, Ui.dp(this, 1))));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, Ui.dp(this, 40));
        lp.topMargin = Ui.dp(this, 8);
        b.setLayoutParams(lp);
        return b;
    }

    private TextView label(String s) {
        TextView t = Ui.text(this, s, 15, Ui.TEXT, true);
        t.setPadding(0, Ui.dp(this, 4), 0, Ui.dp(this, 4));
        return t;
    }

    private void divider(LinearLayout card) {
        View v = new View(this);
        v.setBackgroundColor(Ui.LINE);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, Ui.dp(this, 1));
        lp.topMargin = lp.bottomMargin = Ui.dp(this, 10);
        card.addView(v, lp);
    }

    private Switch makeSwitch(String text, boolean on) {
        Switch s = new Switch(this);
        s.setText(text);
        s.setTextColor(Ui.TEXT);
        s.setTextSize(15);
        s.setChecked(on);
        s.setThumbTintList(ColorStateList.valueOf(Ui.ACCENT));
        s.setPadding(0, Ui.dp(this, 6), 0, Ui.dp(this, 6));
        return s;
    }

    interface IntPick {
        void on(int v);
    }

    private void radios(LinearLayout parent, String[] labels, int[] values, int selected, IntPick pick) {
        RadioGroup g = new RadioGroup(this);
        for (int i = 0; i < labels.length; i++) {
            RadioButton rb = new RadioButton(this);
            rb.setId(View.generateViewId());
            rb.setText(labels[i]);
            rb.setTextColor(Ui.TEXT);
            rb.setTextSize(14);
            rb.setButtonTintList(ColorStateList.valueOf(Ui.ACCENT));
            rb.setPadding(Ui.dp(this, 6), Ui.dp(this, 6), 0, Ui.dp(this, 6));
            rb.setTag(values[i]);
            g.addView(rb);
            if (values[i] == selected) rb.setChecked(true);
        }
        g.setOnCheckedChangeListener((group, id) -> {
            View v = group.findViewById(id);
            if (v != null && v.getTag() instanceof Integer) pick.on((Integer) v.getTag());
        });
        parent.addView(g);
    }

    private SeekBar seek(final int min, int max, int value, IntPick pick) {
        SeekBar s = new SeekBar(this);
        s.setMax(max - min);
        s.setProgress(Math.max(0, Math.min(max - min, value - min)));
        s.setProgressTintList(ColorStateList.valueOf(Ui.ACCENT));
        s.setThumbTintList(ColorStateList.valueOf(Ui.ACCENT));
        s.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override
            public void onProgressChanged(SeekBar sb, int v, boolean user) {
                if (user) pick.on(v + min);
            }

            @Override
            public void onStartTrackingTouch(SeekBar sb) {}

            @Override
            public void onStopTrackingTouch(SeekBar sb) {}
        });
        s.setPadding(Ui.dp(this, 8), Ui.dp(this, 10), Ui.dp(this, 8), Ui.dp(this, 10));
        return s;
    }

    private void updateAngleLabel() {
        angleLabel.setText("Opens between " + Prefs.minAngle(this) + "° and " + Prefs.maxAngle(this) + "° of hinge angle");
    }

    private void updateSpeedLabel() {
        speedLabel.setText(String.format(Locale.US, "Touchpad speed: %.1fx", Prefs.padSpeed(this)));
    }

    // ------------------------------------------------------------ status

    private void refreshStatus() {
        boolean acc = FlexState.service != null || accessibilityOn();
        accStatus.setText(acc ? "✓ On" : "Off: tap Open, find FlexDuo, turn it on");
        accStatus.setTextColor(acc ? Ui.GOOD : Ui.BAD);

        boolean notif = MediaCard.hasAccess(this);
        notifStatus.setText(notif ? "✓ Allowed" : "Not allowed yet (optional, but media info needs it)");
        notifStatus.setTextColor(notif ? Ui.GOOD : Ui.BAD);

        boolean write = Settings.System.canWrite(this);
        writeStatus.setText(write ? "✓ Allowed" : "Not allowed yet (optional)");
        writeStatus.setTextColor(write ? Ui.GOOD : Ui.DIM);

        boolean over = Settings.canDrawOverlays(this);
        overStatus.setText(over ? "✓ Allowed" : "Not allowed yet (optional)");
        overStatus.setTextColor(over ? Ui.GOOD : Ui.DIM);

        boolean rotate = Settings.System.getInt(getContentResolver(), Settings.System.ACCELEROMETER_ROTATION, 0) == 1;
        rotateStatus.setText(rotate ? "✓ On" : "Off (fine if the partly-folded rotate option is on)");
        rotateStatus.setTextColor(rotate ? Ui.GOOD : Ui.DIM);

        int off = Prefs.offApps(this).size();
        appsSummary.setText(off == 0 ? "Flex mode works with every app" : off + (off == 1 ? " app" : " apps") + " switched off");

        FlexService s = FlexState.service;
        String last = s == null ? null : s.lastAppLabel();
        testBtn.setText(last == null ? "Open the panel now" : "Open the panel beside " + last);
    }

    private boolean accessibilityOn() {
        String s = Settings.Secure.getString(getContentResolver(), Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES);
        return s != null && s.toLowerCase(Locale.ROOT).contains(getPackageName().toLowerCase(Locale.ROOT) + "/");
    }

    private void updateLive() {
        StringBuilder sb = new StringBuilder();
        try {
            android.content.pm.PackageInfo pi = getPackageManager().getPackageInfo(getPackageName(), 0);
            sb.append("FlexDuo ").append(pi.versionName).append('\n');
        } catch (Exception ignored) {
        }
        if (!posture.hasHinge()) {
            sb.append("Hinge sensor: not found on this phone, so fold detection can't work. Use the Flex panel tile.\n");
        } else {
            sb.append("Hinge angle: ").append(posture.angle < 0 ? "–" : Math.round(posture.angle) + "°").append('\n');
            if (posture.hasG) {
                int tilt = Math.round(posture.hingeTilt() * 100);
                sb.append("Hinge: ").append(tilt <= 45 ? "level (laptop pose)" : "upright (book pose)")
                        .append("  ·  tilt ").append(tilt).append("%\n");
            } else {
                sb.append("Hinge: –\n");
            }
            sb.append("Pose: ").append(Posture.name(posture.classify(false))).append('\n');
        }
        int sw = getResources().getConfiguration().smallestScreenWidthDp;
        sb.append("Screen: ").append(sw >= 520 ? "inner" : "cover").append(" (").append(sw).append(" dp)\n");
        sb.append("Service: ").append(FlexState.service != null ? "running" : "off").append('\n');
        sb.append("Power helper: ").append(PowerHelper.status()).append('\n');
        if (helperStatus != null) {
            boolean up = PowerHelper.ready();
            helperStatus.setText(up ? "✓ " + PowerHelper.status() : PowerHelper.status());
            helperStatus.setTextColor(up ? Ui.GOOD : Ui.DIM);
        }
        int lg = Prefs.lastGood(this);
        sb.append("Split method tried first: ").append(FlexService.methodName(lg)).append('\n');
        sb.append("Screen rotation now: ").append(getDisplay() == null ? "–" : getDisplay().getRotation() * 90).append("°\n");
        String d = Prefs.str(this, "diagLog");
        sb.append("\nRecent events (newest first):\n").append(d.isEmpty() ? "–" : d);
        live.setText(sb);
    }

    private void copyEvents() {
        android.content.ClipboardManager cm = (android.content.ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
        if (cm == null) return;
        cm.setPrimaryClip(android.content.ClipData.newPlainText("FlexDuo status", live.getText()));
        Toast.makeText(this, "Copied", Toast.LENGTH_SHORT).show();
    }

    // ------------------------------------------------------------ actions

    private void testPanel() {
        final FlexService s = FlexState.service;
        if (s == null) {
            Toast.makeText(this, "Turn on FlexDuo in Accessibility first", Toast.LENGTH_LONG).show();
            return;
        }
        moveTaskToBack(true);
        h.postDelayed(s::openManual, 800);
    }

    private void openDevOptions() {
        if (!open(new Intent(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS))) open(new Intent(Settings.ACTION_DEVICE_INFO_SETTINGS));
    }

    private void startPairing() {
        if (Build.VERSION.SDK_INT >= 33
                && checkSelfPermission("android.permission.POST_NOTIFICATIONS") != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{"android.permission.POST_NOTIFICATIONS"}, 7);
        }
        PowerHelper.startPairing(this);
        Toast.makeText(this, "Now tap Pair device with pairing code, then enter the code in the FlexDuo notification",
                Toast.LENGTH_LONG).show();
        openDevOptions();
    }

    private void openAccessibility() {
        Intent i = new Intent("android.settings.ACCESSIBILITY_DETAILS_SETTINGS");
        i.putExtra(Intent.EXTRA_COMPONENT_NAME, new ComponentName(this, FlexService.class).flattenToString());
        if (!open(i)) open(new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS));
    }

    private void openNotificationAccess() {
        Intent i = new Intent(Settings.ACTION_NOTIFICATION_LISTENER_DETAIL_SETTINGS);
        i.putExtra(Settings.EXTRA_NOTIFICATION_LISTENER_COMPONENT_NAME,
                new ComponentName(this, NotifListener.class).flattenToString());
        if (!open(i)) open(new Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS));
    }

    private boolean open(Intent i) {
        try {
            startActivity(i);
            return true;
        } catch (Exception e) {
            return false;
        }
    }
}
