package com.gerf.flexduo;

import android.app.Activity;
import android.content.Context;
import android.content.res.ColorStateList;
import android.os.Handler;
import android.os.Looper;
import android.text.format.DateFormat;
import android.view.Gravity;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.util.Date;

/**
 * The bottom-half panel, in one of two layouts:
 * - Media: a page on the left (touchpad, notifications or clock), media and quick controls on the
 *   right. Narrow screens get one page at a time with five tabs.
 * - Keyboard (browsers by default): split keyboard with the touchpad in the middle.
 * The keyboard button in the header switches layouts and is remembered per app.
 */
final class PanelView extends FrameLayout {
    private static final int[] TAB_ICONS = {R.drawable.ic_touchpad, R.drawable.ic_bell, R.drawable.ic_clock,
            R.drawable.ic_music, R.drawable.ic_tune};
    private static final String[] TAB_NAMES = {"Touchpad", "Alerts", "Clock", "Media", "Controls"};

    private final LinearLayout body;
    private final LinearLayout rightCol;
    private final FrameLayout pageHost;
    private final LinearLayout tabs;
    private final TextView time, date, hint;
    private final ImageButton modeBtn;
    private final NotifsView alerts;
    private final ClockView clock;
    private final MediaCard media;
    private final ControlsView controls;
    private final SplitKeyboard kb;
    private final View padPage;
    private final View[] pages;
    private int page;
    private boolean wide = true;
    private boolean kbMode;

    private final Handler h = new Handler(Looper.getMainLooper());
    private int ticks;
    private final Runnable ticker = new Runnable() {
        @Override
        public void run() {
            tick();
            h.postDelayed(this, 500);
        }
    };

    PanelView(Context c, boolean overlay) {
        super(c);
        setBackgroundColor(Ui.BG);
        int p = Ui.dp(c, 10);
        LinearLayout root = Ui.col(c);
        root.setPadding(p, p, p, overlay ? Ui.dp(c, 20) : p);
        addView(root, new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT));

        // Header: time, date, page tabs, keyboard/media switch, flip, close
        LinearLayout header = Ui.row(c);
        time = Ui.text(c, "", 20, Ui.TEXT, true);
        date = Ui.text(c, "", 13, Ui.DIM, false);
        date.setPadding(Ui.dp(c, 8), 0, 0, 0);
        date.setSingleLine(true);
        header.addView(time);
        header.addView(date);
        HorizontalScrollView tabScroll = new HorizontalScrollView(c);
        tabScroll.setHorizontalScrollBarEnabled(false);
        tabScroll.setFillViewport(true);
        tabs = Ui.row(c);
        tabs.setGravity(Gravity.CENTER_VERTICAL | Gravity.END);
        tabScroll.addView(tabs, new HorizontalScrollView.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT));
        header.addView(tabScroll, Ui.lp(0, LayoutParams.MATCH_PARENT, 1f));
        header.addView(Ui.gap(c, 8, 1));
        modeBtn = Ui.iconButton(c, R.drawable.ic_keyboard, 36, Ui.CARD2, "Switch keyboard or media panel", v -> toggleMode());
        header.addView(modeBtn);
        header.addView(Ui.gap(c, 6, 1));
        header.addView(Ui.iconButton(c, R.drawable.ic_top, 36, Ui.CARD2, "Move the app to the top half, or back", v -> {
            FlexService s = FlexState.service;
            if (s != null) s.toggleTopPopup();
        }));
        header.addView(Ui.gap(c, 6, 1));
        header.addView(Ui.iconButton(c, R.drawable.ic_flip, 36, Ui.CARD2, "Flip the screen", v -> {
            FlexService s = FlexState.service;
            if (s != null) s.flipScreen();
        }));
        header.addView(Ui.gap(c, 6, 1));
        header.addView(Ui.iconButton(c, R.drawable.ic_close, 36, Ui.CARD2, "Close panel", v -> closePanel()));
        root.addView(header, new LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, Ui.dp(c, 44)));

        hint = Ui.text(c, "", 13, Ui.TEXT, false);
        hint.setBackground(Ui.round(Ui.ACCENT_BG, Ui.dp(c, 10)));
        hint.setPadding(p, Ui.dp(c, 6), p, Ui.dp(c, 6));
        hint.setVisibility(GONE);
        hint.setOnClickListener(v -> v.setVisibility(GONE));
        LinearLayout.LayoutParams hlp = new LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT);
        hlp.topMargin = Ui.dp(c, 6);
        root.addView(hint, hlp);

        body = new LinearLayout(c);
        LinearLayout.LayoutParams blp = Ui.lp(LayoutParams.MATCH_PARENT, 0, 1f);
        blp.topMargin = Ui.dp(c, 8);
        root.addView(body, blp);

        pageHost = new FrameLayout(c);
        rightCol = Ui.col(c);

        alerts = new NotifsView(c);
        clock = new ClockView(c);
        media = new MediaCard(c);
        controls = new ControlsView(c);
        kb = new SplitKeyboard(c);
        kb.onNoField = () -> showHint("Tap a text box in the top half first (with your finger or the touchpad), then type. "
                + "Tap to hide.");
        padPage = buildPadPage(c);
        pages = new View[]{padPage, alerts, clock, media, controls};
        page = Prefs.leftPage(c);
        if (page < 0 || page > Prefs.PAGE_CLOCK) page = Prefs.PAGE_PAD;
        kbMode = Prefs.keyboardPanel(c, FlexState.topPkg);
        applyMode();
    }

    /** Touchpad with page-up / page-down buttons on its right edge. */
    private View buildPadPage(Context c) {
        FrameLayout f = new FrameLayout(c);
        f.addView(new TouchpadView(c), new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT));
        LinearLayout arrows = Ui.col(c);
        arrows.addView(Ui.iconButton(c, R.drawable.ic_up, 38, Ui.CARD2, "Scroll up", v -> scroll(-1)));
        arrows.addView(Ui.gap(c, 1, 8));
        arrows.addView(Ui.iconButton(c, R.drawable.ic_down, 38, Ui.CARD2, "Scroll down", v -> scroll(1)));
        LayoutParams alp = new LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT,
                Gravity.END | Gravity.CENTER_VERTICAL);
        alp.rightMargin = Ui.dp(c, 8);
        f.addView(arrows, alp);
        return f;
    }

    private void scroll(int dir) {
        FlexService s = FlexState.service;
        if (s != null) s.scrollPage(dir);
    }

    // ------------------------------------------------------------ layouts

    private void applyMode() {
        modeBtn.setImageResource(kbMode ? R.drawable.ic_tune : R.drawable.ic_keyboard);
        modeBtn.setContentDescription(kbMode ? "Switch to the media panel" : "Switch to the keyboard panel");
        if (kbMode) layoutKeyboard();
        else relayout(wide);
        FlexService s = FlexState.service;
        if (s != null && isAttachedToWindow()) s.setSystemKeyboardHidden(kbMode);
    }

    private void toggleMode() {
        kbMode = !kbMode;
        if (FlexState.topPkg != null) Prefs.setKeyboardPanel(getContext(), FlexState.topPkg, kbMode);
        applyMode();
    }

    /** Left keys | touchpad | right keys. */
    private void layoutKeyboard() {
        Context c = getContext();
        for (View v : pages) Ui.detach(v);
        Ui.detach(kb.left);
        Ui.detach(kb.right);
        Ui.detach(kb.space);
        body.removeAllViews();
        rightCol.removeAllViews();
        pageHost.removeAllViews();
        body.setOrientation(LinearLayout.HORIZONTAL);
        body.addView(kb.left, Ui.lp(0, LayoutParams.MATCH_PARENT, 1.6f));
        body.addView(Ui.gap(c, 8, 1));
        // Middle column: touchpad with one space bar under it, level with the bottom key row.
        LinearLayout mid = Ui.col(c);
        mid.addView(padPage, Ui.lp(LayoutParams.MATCH_PARENT, 0, 5f));
        mid.addView(Ui.gap(c, 1, 6));
        mid.addView(kb.space, Ui.lp(LayoutParams.MATCH_PARENT, 0, 1f));
        body.addView(mid, Ui.lp(0, LayoutParams.MATCH_PARENT, 1.15f));
        body.addView(Ui.gap(c, 8, 1));
        body.addView(kb.right, Ui.lp(0, LayoutParams.MATCH_PARENT, 1.6f));
        buildTabs();
    }

    private void relayout(boolean w) {
        wide = w;
        Context c = getContext();
        for (View v : pages) Ui.detach(v);
        Ui.detach(kb.left);
        Ui.detach(kb.right);
        Ui.detach(kb.space);
        body.removeAllViews();
        rightCol.removeAllViews();
        pageHost.removeAllViews();
        if (wide) {
            body.setOrientation(LinearLayout.HORIZONTAL);
            body.addView(pageHost, Ui.lp(0, LayoutParams.MATCH_PARENT, 1.25f));
            body.addView(Ui.gap(c, 10, 1));
            body.addView(rightCol, Ui.lp(0, LayoutParams.MATCH_PARENT, 1f));
            rightCol.addView(media, Ui.lp(LayoutParams.MATCH_PARENT, 0, 1f));
            rightCol.addView(Ui.gap(c, 1, 8));
            rightCol.addView(controls, new LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT));
            if (page > Prefs.PAGE_CLOCK) page = Prefs.PAGE_PAD;
        } else {
            body.setOrientation(LinearLayout.VERTICAL);
            body.addView(pageHost, Ui.lp(LayoutParams.MATCH_PARENT, 0, 1f));
        }
        showPage(page);
    }

    private void showPage(int i) {
        if (kbMode) return;
        page = i;
        pageHost.removeAllViews();
        View v = pages[i];
        Ui.detach(v);
        pageHost.addView(v, new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT));
        buildTabs();
        if (i == Prefs.PAGE_ALERTS) alerts.refresh();
        if (i == Prefs.PAGE_CLOCK) clock.tick();
    }

    private void buildTabs() {
        Context c = getContext();
        tabs.removeAllViews();
        if (kbMode) return;
        int n = wide ? 3 : 5;
        for (int i = 0; i < n; i++) {
            final int idx = i;
            boolean sel = i == page;
            LinearLayout t = Ui.row(c);
            t.setPadding(Ui.dp(c, 10), 0, Ui.dp(c, 12), 0);
            t.setBackground(Ui.ripple(Ui.round(sel ? Ui.ACCENT_BG : Ui.CARD, Ui.dp(c, 18))));
            ImageView ic = new ImageView(c);
            ic.setImageResource(TAB_ICONS[i]);
            ic.setImageTintList(ColorStateList.valueOf(sel ? Ui.ACCENT : Ui.DIM));
            t.addView(ic, new LinearLayout.LayoutParams(Ui.dp(c, 18), Ui.dp(c, 18)));
            if (sel || wide) {
                TextView tv = Ui.text(c, TAB_NAMES[i], 13, sel ? Ui.TEXT : Ui.DIM, sel);
                tv.setPadding(Ui.dp(c, 6), 0, 0, 0);
                tv.setSingleLine(true);
                t.addView(tv);
            }
            t.setContentDescription(TAB_NAMES[i]);
            t.setOnClickListener(v -> showPage(idx));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(LayoutParams.WRAP_CONTENT, Ui.dp(c, 36));
            lp.leftMargin = Ui.dp(c, 6);
            tabs.addView(t, lp);
        }
    }

    @Override
    protected void onSizeChanged(int w, int hh, int ow, int oh) {
        super.onSizeChanged(w, hh, ow, oh);
        final boolean nowWide = w >= Ui.dp(getContext(), 520);
        final boolean showDate = w >= Ui.dp(getContext(), 700);
        final boolean showTime = w >= Ui.dp(getContext(), 440);
        post(() -> {
            date.setVisibility(showDate ? VISIBLE : GONE);
            time.setVisibility(showTime ? VISIBLE : GONE);
            if (kbMode) wide = nowWide;
            else if (nowWide != wide) relayout(nowWide);
        });
    }

    // ------------------------------------------------------------ lifecycle

    @Override
    protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        FlexState.panelView = this;
        media.start();
        alerts.start();
        FlexService s = FlexState.service;
        if (s != null && kbMode) s.setSystemKeyboardHidden(true);
        h.removeCallbacks(ticker);
        h.post(ticker);
    }

    @Override
    protected void onDetachedFromWindow() {
        h.removeCallbacks(ticker);
        media.stop();
        alerts.stop();
        FlexService s = FlexState.service;
        if (s != null && kbMode) s.setSystemKeyboardHidden(false);
        if (FlexState.panelView == this) FlexState.panelView = null;
        super.onDetachedFromWindow();
    }

    private void tick() {
        ticks++;
        media.tick();
        if (kbMode) kb.refresh();
        if (ticks % 2 == 1) {
            Date now = new Date();
            time.setText(DateFormat.getTimeFormat(getContext()).format(now));
            date.setText(DateFormat.format("EEE d MMM", now));
            clock.tick();
            controls.tick();
        }
    }

    void showHint(String s) {
        hint.setText(s);
        hint.setVisibility(VISIBLE);
    }

    private void closePanel() {
        FlexService s = FlexState.service;
        if (s != null) {
            s.userClosedPanel();
        } else if (getContext() instanceof Activity) {
            ((Activity) getContext()).finishAndRemoveTask();
        }
    }
}
