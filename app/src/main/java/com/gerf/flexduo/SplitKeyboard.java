package com.gerf.flexduo;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.drawable.Drawable;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.util.SparseArray;
import android.view.HapticFeedbackConstants;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;

import java.util.ArrayList;
import java.util.Locale;

/**
 * Two-thumb split keyboard. The left and right halves are separate views so the touchpad can sit
 * between them. Keys type into whatever text box has focus in the top app, through the
 * accessibility service's input connection (Android 13+), while the phone's own keyboard is hidden.
 */
final class SplitKeyboard {
    static final int K_CHAR = 0, K_SHIFT = 1, K_BKSP = 2, K_ENTER = 3, K_SPACE = 4, K_SYM = 5, K_LEFT = 6, K_RIGHT = 7, K_DEL = 8;

    static final class Key {
        final String text;
        final int type;
        final float w;

        Key(String text, int type, float w) {
            this.text = text;
            this.type = type;
            this.w = w;
        }
    }

    private static Key ch(String s) {
        return new Key(s, K_CHAR, 1f);
    }

    private static Key ch(String s, float w) {
        return new Key(s, K_CHAR, w);
    }

    static final int SIDE_LEFT = 0, SIDE_RIGHT = 1, SIDE_SPACE = 2;

    // Each row adds up to 5 units so the halves line up. The top two rows are always there:
    // shifted number symbols, then the numbers with Del. Backspace sits after the dot, and one
    // space bar runs under the touchpad.
    private static final Key[] L_SPEC = {ch("!"), ch("@"), ch("#"), ch("$"), ch("%")};
    private static final Key[] R_SPEC = {ch("^"), ch("&"), ch("*"), ch("("), ch(")")};
    private static final Key[] L_NUM = {ch("1"), ch("2"), ch("3"), ch("4"), ch("5")};
    private static final Key[] R_NUM = {ch("6", 0.8f), ch("7", 0.8f), ch("8", 0.8f), ch("9", 0.8f), ch("0", 0.8f),
            new Key("Del", K_DEL, 1f)};
    private static final Key[] R_BOTTOM = {new Key("", K_LEFT, 1.25f), new Key("", K_RIGHT, 1.25f),
            new Key("", K_ENTER, 2.5f)};
    private static final Key[][] L_LET = {
            L_SPEC,
            L_NUM,
            {ch("q"), ch("w"), ch("e"), ch("r"), ch("t")},
            {ch("a"), ch("s"), ch("d"), ch("f"), ch("g")},
            {new Key("", K_SHIFT, 1f), ch("z"), ch("x"), ch("c"), ch("v")},
            {new Key("#+=", K_SYM, 2f), ch(",", 1.5f), ch("?", 1.5f)}};
    private static final Key[][] R_LET = {
            R_SPEC,
            R_NUM,
            {ch("y"), ch("u"), ch("i"), ch("o"), ch("p")},
            {ch("h"), ch("j"), ch("k"), ch("l"), ch("'")},
            {ch("b"), ch("n"), ch("m"), ch("."), new Key("", K_BKSP, 1f)},
            R_BOTTOM};
    private static final Key[][] L_SYM = {
            L_SPEC,
            L_NUM,
            {ch("-"), ch("+"), ch("="), ch("_"), ch("/")},
            {ch("~"), ch("`"), ch("["), ch("]"), ch("\\")},
            {ch("<"), ch(">"), ch("{"), ch("}"), ch("|")},
            {new Key("ABC", K_SYM, 2f), ch(",", 1.5f), ch("?", 1.5f)}};
    private static final Key[][] R_SYM = {
            R_SPEC,
            R_NUM,
            {ch(":"), ch(";"), ch("\""), ch("'"), ch("!")},
            {ch("€"), ch("£"), ch("¥"), ch("°"), ch("•")},
            {ch("¢"), ch("©"), ch("®"), ch("…"), new Key("", K_BKSP, 1f)},
            R_BOTTOM};
    private static final Key[][] SPACE = {{new Key("space", K_SPACE, 5f)}};

    final Half left, right, space;
    Runnable onNoField;
    boolean shift, caps, sym, ready;
    String enterLabel;
    private long lastShiftAt;

    SplitKeyboard(Context c) {
        left = new Half(c, this, SIDE_LEFT);
        right = new Half(c, this, SIDE_RIGHT);
        space = new Half(c, this, SIDE_SPACE);
    }

    Key[][] rows(int side) {
        if (side == SIDE_SPACE) return SPACE;
        if (sym) return side == SIDE_LEFT ? L_SYM : R_SYM;
        return side == SIDE_LEFT ? L_LET : R_LET;
    }

    /** Called by the panel twice a second: is a text box focused, and what does Enter do. */
    void refresh() {
        FlexService s = FlexState.service;
        boolean r = s != null && s.kbReady();
        String e = r ? s.kbEnterLabel() : null;
        if (r != ready || !same(e, enterLabel)) {
            ready = r;
            enterLabel = e;
            redraw();
        }
    }

    private static boolean same(String a, String b) {
        return a == null ? b == null : a.equals(b);
    }

    private void redraw() {
        left.relayoutKeys();
        right.relayoutKeys();
        space.relayoutKeys();
    }

    void press(Key k) {
        FlexService s = FlexState.service;
        switch (k.type) {
            case K_CHAR: {
                String t = (shift || caps) && !sym ? k.text.toUpperCase(Locale.ROOT) : k.text;
                if (!type(s, t)) return;
                if (shift && !caps) {
                    shift = false;
                    redraw();
                }
                break;
            }
            case K_SPACE:
                type(s, " ");
                break;
            case K_SHIFT: {
                long now = SystemClock.uptimeMillis();
                if (caps) {
                    caps = false;
                    shift = false;
                } else if (shift && now - lastShiftAt < 400) {
                    caps = true; // double tap = caps lock
                } else {
                    shift = !shift;
                }
                lastShiftAt = now;
                redraw();
                break;
            }
            case K_SYM:
                sym = !sym;
                shift = false;
                caps = false;
                redraw();
                break;
            case K_BKSP:
                key(s, KeyEvent.KEYCODE_DEL);
                break;
            case K_DEL:
                key(s, KeyEvent.KEYCODE_FORWARD_DEL);
                break;
            case K_LEFT:
                key(s, KeyEvent.KEYCODE_DPAD_LEFT);
                break;
            case K_RIGHT:
                key(s, KeyEvent.KEYCODE_DPAD_RIGHT);
                break;
            case K_ENTER:
                if (s == null || !s.kbEnter()) noField();
                break;
            default:
                break;
        }
    }

    private boolean type(FlexService s, String t) {
        if (s != null && s.kbCommit(t)) return true;
        noField();
        return false;
    }

    private void key(FlexService s, int code) {
        if (s == null || !s.kbKey(code)) noField();
    }

    private void noField() {
        if (onNoField != null) onNoField.run();
    }

    // ------------------------------------------------------------ one half of the keyboard

    static final class Half extends View {
        private final SplitKeyboard kb;
        private final int side;
        private final float d;
        private final Paint keyP = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint textP = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final ArrayList<Key> keys = new ArrayList<>();
        private final ArrayList<RectF> rects = new ArrayList<>();
        private final SparseArray<Key> down = new SparseArray<>();
        private final Handler h = new Handler(Looper.getMainLooper());
        private final Drawable icShift, icBksp, icEnter, icLeft, icRight;
        private Key repeating;
        private final Runnable repeat = new Runnable() {
            @Override
            public void run() {
                if (repeating == null) return;
                kb.press(repeating);
                h.postDelayed(this, 55);
            }
        };

        Half(Context c, SplitKeyboard kb, int side) {
            super(c);
            this.kb = kb;
            this.side = side;
            d = c.getResources().getDisplayMetrics().density;
            textP.setTextAlign(Paint.Align.CENTER);
            icShift = icon(c, R.drawable.ic_shift);
            icBksp = icon(c, R.drawable.ic_backspace);
            icEnter = icon(c, R.drawable.ic_enter);
            icLeft = icon(c, R.drawable.ic_left);
            icRight = icon(c, R.drawable.ic_right);
            setHapticFeedbackEnabled(true);
            setContentDescription(side == SIDE_LEFT ? "Keyboard, left half"
                    : side == SIDE_RIGHT ? "Keyboard, right half" : "Space bar");
        }

        private static Drawable icon(Context c, int res) {
            Drawable dr = c.getDrawable(res);
            return dr == null ? null : dr.mutate();
        }

        @Override
        protected void onSizeChanged(int w, int h, int ow, int oh) {
            super.onSizeChanged(w, h, ow, oh);
            relayoutKeys();
        }

        void relayoutKeys() {
            keys.clear();
            rects.clear();
            Key[][] rows = kb.rows(side);
            float gap = 6 * d;
            float rowH = (getHeight() - gap * (rows.length - 1)) / rows.length;
            for (int i = 0; i < rows.length; i++) {
                Key[] row = rows[i];
                float units = 0;
                for (Key k : row) units += k.w;
                float unitW = (getWidth() - gap * (row.length - 1)) / units;
                float x = 0, y = i * (rowH + gap);
                for (Key k : row) {
                    float w = k.w * unitW;
                    keys.add(k);
                    rects.add(new RectF(x, y, x + w, y + rowH));
                    x += w + gap;
                }
            }
            invalidate();
        }

        private Key keyAt(float x, float y) {
            Key best = null;
            float bestD = Float.MAX_VALUE;
            for (int i = 0; i < rects.size(); i++) {
                RectF r = rects.get(i);
                if (r.contains(x, y)) return keys.get(i);
                float dx = Math.max(Math.max(r.left - x, 0), x - r.right);
                float dy = Math.max(Math.max(r.top - y, 0), y - r.bottom);
                float dist = dx * dx + dy * dy;
                if (dist < bestD) {
                    bestD = dist;
                    best = keys.get(i);
                }
            }
            return bestD < (14 * d) * (14 * d) ? best : null;
        }

        /** Backspace, Del and the arrows act as soon as they're touched and repeat while held. */
        private static boolean repeats(Key k) {
            return k.type == K_BKSP || k.type == K_DEL || k.type == K_LEFT || k.type == K_RIGHT;
        }

        private boolean isDown(Key k) {
            for (int i = 0; i < down.size(); i++) if (down.valueAt(i) == k) return true;
            return false;
        }

        @Override
        protected void onDraw(Canvas c) {
            float rad = 10 * d;
            for (int i = 0; i < keys.size(); i++) {
                Key k = keys.get(i);
                RectF r = rects.get(i);
                boolean special = k.type != K_CHAR && k.type != K_SPACE;
                int bg = isDown(k) ? Ui.ACCENT_BG : (special ? Ui.CARD : Ui.CARD2);
                if (k.type == K_ENTER && kb.ready) bg = isDown(k) ? Ui.ACCENT_BG : 0xFF2E4A86;
                if (k.type == K_SHIFT && (kb.shift || kb.caps)) bg = Ui.ACCENT_BG;
                keyP.setColor(bg);
                c.drawRoundRect(r, rad, rad, keyP);
                int fg = kb.ready ? Ui.TEXT : Ui.DIM;
                switch (k.type) {
                    case K_SHIFT:
                        drawIcon(c, icShift, r, kb.shift || kb.caps ? Ui.ACCENT : fg);
                        if (kb.caps) {
                            keyP.setColor(Ui.ACCENT);
                            c.drawRect(r.centerX() - 7 * d, r.bottom - 9 * d, r.centerX() + 7 * d, r.bottom - 7 * d, keyP);
                        }
                        break;
                    case K_BKSP:
                        drawIcon(c, icBksp, r, fg);
                        break;
                    case K_LEFT:
                        drawIcon(c, icLeft, r, fg);
                        break;
                    case K_RIGHT:
                        drawIcon(c, icRight, r, fg);
                        break;
                    case K_ENTER:
                        if (kb.enterLabel != null) drawText(c, kb.enterLabel, r, fg, 0.3f);
                        else drawIcon(c, icEnter, r, fg);
                        break;
                    case K_SPACE:
                        drawText(c, k.text, r, Ui.DIM, 0.26f);
                        break;
                    case K_SYM:
                    case K_DEL:
                        drawText(c, k.text, r, fg, 0.3f);
                        break;
                    default: {
                        String t = (kb.shift || kb.caps) && !kb.sym ? k.text.toUpperCase(Locale.ROOT) : k.text;
                        drawText(c, t, r, fg, 0.42f);
                        break;
                    }
                }
            }
        }

        private void drawText(Canvas c, String t, RectF r, int color, float scale) {
            textP.setColor(color);
            textP.setTextSize(Math.min(r.height() * scale, Math.max(r.width() * 0.5f, 12 * d)));
            float y = r.centerY() - (textP.descent() + textP.ascent()) / 2f;
            c.drawText(t, r.centerX(), y, textP);
        }

        private void drawIcon(Canvas c, Drawable dr, RectF r, int color) {
            if (dr == null) return;
            int s = (int) Math.min(Math.min(r.width(), r.height()) * 0.5f, 28 * d);
            int cx = (int) r.centerX(), cy = (int) r.centerY();
            dr.setBounds(cx - s / 2, cy - s / 2, cx + s / 2, cy + s / 2);
            dr.setTint(color);
            dr.draw(c);
        }

        @Override
        public boolean onTouchEvent(MotionEvent e) {
            int a = e.getActionMasked();
            if (a == MotionEvent.ACTION_DOWN || a == MotionEvent.ACTION_POINTER_DOWN) {
                int idx = e.getActionIndex();
                Key k = keyAt(e.getX(idx), e.getY(idx));
                if (k != null) {
                    down.put(e.getPointerId(idx), k);
                    performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP);
                    if (repeats(k)) {
                        kb.press(k); // these act at once and repeat while held
                        repeating = k;
                        h.removeCallbacks(repeat);
                        h.postDelayed(repeat, 420);
                    }
                    invalidate();
                }
                return true;
            }
            if (a == MotionEvent.ACTION_UP || a == MotionEvent.ACTION_POINTER_UP) {
                int id = e.getPointerId(e.getActionIndex());
                Key k = down.get(id);
                down.remove(id);
                if (k != null) {
                    if (k == repeating) {
                        repeating = null;
                        h.removeCallbacks(repeat);
                    } else if (!repeats(k)) {
                        kb.press(k);
                    }
                }
                invalidate();
                return true;
            }
            if (a == MotionEvent.ACTION_CANCEL) {
                down.clear();
                repeating = null;
                h.removeCallbacks(repeat);
                invalidate();
            }
            return true;
        }
    }
}
