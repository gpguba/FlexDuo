package com.gerf.flexduo;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.text.Layout;
import android.text.StaticLayout;
import android.text.TextPaint;
import android.util.TypedValue;
import android.view.HapticFeedbackConstants;
import android.view.MotionEvent;
import android.view.VelocityTracker;
import android.view.View;

/**
 * Laptop-style touchpad for the app in the top half.
 * Slide = move pointer, tap (or double tap, in settings) = click, two-finger swipe = scroll,
 * a finger landing right after a scroll never clicks,
 * hold = long-press, hold then slide = drag.
 *
 * Android cancels any touch in progress when an accessibility service injects one, so every
 * gesture is sent to the top app after your finger lifts.
 */
final class TouchpadView extends View {
    private float d, slop, tapSlop; // not final: read by the long-press lambda below
    private final Paint bg = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint edge = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint dot = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint ring = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final TextPaint tp = new TextPaint(Paint.ANTI_ALIAS_FLAG);
    private final RectF r = new RectF();

    private float downX, downY, lastX, lastY, maxDist;
    private long downTime, dragStart;
    private boolean two, armed, dragging, pressed, liveScrolled;
    /** A finger that lands just after a two-finger scroll is the scroll ending, never a click. */
    private boolean residual;
    private long multiEnd = -10000, lastTapTime = -10000;
    private float lastTapX, lastTapY;
    private static final long AFTER_SCROLL_MS = 450, TAP_MS = 230, DOUBLE_MS = 380;
    private float twoX0, twoY0, twoX, twoY;
    private VelocityTracker vt;
    private final float[] pts = new float[600];
    private int nPts;

    private StaticLayout hintLayout;
    private String hintText;
    private int hintW;

    private final Runnable arm = () -> {
        if (!two && !residual && pressed && maxDist < slop) {
            armed = true;
            performHapticFeedback(HapticFeedbackConstants.LONG_PRESS);
            invalidate();
        }
    };

    TouchpadView(Context c) {
        super(c);
        d = c.getResources().getDisplayMetrics().density;
        slop = 10 * d;
        tapSlop = 6 * d;
        bg.setColor(Ui.CARD);
        edge.setStyle(Paint.Style.STROKE);
        edge.setStrokeWidth(1.2f * d);
        edge.setColor(Ui.LINE);
        dot.setColor(0xFF242A38);
        ring.setStyle(Paint.Style.STROKE);
        ring.setStrokeWidth(3 * d);
        ring.setColor(Ui.ACCENT);
        tp.setColor(Ui.DIM);
        tp.setTextSize(TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, 13, c.getResources().getDisplayMetrics()));
        setHapticFeedbackEnabled(true);
        setContentDescription("Touchpad for the app in the top half");
    }

    @Override
    protected void onDraw(Canvas c) {
        float sw = edge.getStrokeWidth();
        float rad = 18 * d;
        r.set(sw, sw, getWidth() - sw, getHeight() - sw);
        bg.setColor(pressed ? 0xFF1A1F2B : Ui.CARD);
        c.drawRoundRect(r, rad, rad, bg);
        c.drawRoundRect(r, rad, rad, edge);
        float step = 22 * d;
        for (float x = r.left + step; x < r.right - step / 2; x += step) {
            for (float y = r.top + step; y < r.bottom - step / 2; y += step) c.drawCircle(x, y, 1.1f * d, dot);
        }
        String txt = FlexState.service == null
                ? "Turn on FlexDuo in Settings > Accessibility to use the touchpad"
                : "Slide to move the pointer, " + (Prefs.tapMode(getContext()) == Prefs.TAP_DOUBLE ? "double tap" : "tap")
                + " to click\nTwo fingers to scroll, hold to long-press, hold then slide to drag";
        int w = (int) (r.width() - 100 * d);
        if (w > 0 && (hintLayout == null || !txt.equals(hintText) || w != hintW)) {
            hintText = txt;
            hintW = w;
            hintLayout = StaticLayout.Builder.obtain(txt, 0, txt.length(), tp, w)
                    .setAlignment(Layout.Alignment.ALIGN_CENTER).build();
        }
        if (hintLayout != null && !pressed && w > 0) {
            c.save();
            c.translate(r.left + 50 * d, r.bottom - hintLayout.getHeight() - 14 * d);
            hintLayout.draw(c);
            c.restore();
        }
        if (armed) c.drawCircle(lastX, lastY, 28 * d, ring);
    }

    @Override
    public boolean onTouchEvent(MotionEvent e) {
        FlexService s = FlexState.service;
        if (vt == null) vt = VelocityTracker.obtain();
        if (e.getActionMasked() == MotionEvent.ACTION_DOWN) vt.clear();
        vt.addMovement(e);
        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                downX = lastX = e.getX();
                downY = lastY = e.getY();
                downTime = e.getEventTime();
                residual = downTime - multiEnd < AFTER_SCROLL_MS;
                maxDist = 0;
                two = false;
                armed = false;
                dragging = false;
                nPts = 0;
                pressed = true;
                postDelayed(arm, 420);
                if (s != null) s.wakeCursor();
                invalidate();
                return true;

            case MotionEvent.ACTION_POINTER_UP:
                // One finger of a two-finger scroll lifted; the other may linger or bounce.
                if (two) multiEnd = e.getEventTime();
                return true;

            case MotionEvent.ACTION_POINTER_DOWN:
                if (!dragging) {
                    two = true;
                    liveScrolled = false;
                    armed = false;
                    removeCallbacks(arm);
                    twoX0 = twoX = avg(e, true);
                    twoY0 = twoY = avg(e, false);
                }
                return true;

            case MotionEvent.ACTION_MOVE: {
                if (two) {
                    if (e.getPointerCount() >= 2) {
                        float nx = avg(e, true), ny = avg(e, false);
                        // With the power helper running, scroll as the fingers move (mouse-wheel events).
                        if (s != null && PowerHelper.ready()) {
                            s.liveScroll(nx - twoX, ny - twoY);
                            liveScrolled = true;
                        }
                        twoX = nx;
                        twoY = ny;
                    }
                    return true;
                }
                float x = e.getX(), y = e.getY();
                float dx = x - lastX, dy = y - lastY;
                lastX = x;
                lastY = y;
                maxDist = Math.max(maxDist, (float) Math.hypot(x - downX, y - downY));
                if (maxDist > slop) removeCallbacks(arm);
                if (s != null) {
                    if (armed && !dragging && maxDist > slop) {
                        dragging = true;
                        dragStart = e.getEventTime();
                        nPts = 0;
                        addPt(s.cx, s.cy);
                    }
                    float v = (float) Math.hypot(dx, dy) / d;
                    float gain = Prefs.padSpeed(getContext()) * (1f + Math.min(v / 10f, 1.6f));
                    s.moveCursor(dx * gain, dy * gain);
                    if (dragging) addPt(s.cx, s.cy);
                }
                if (armed) invalidate();
                return true;
            }

            case MotionEvent.ACTION_UP: {
                removeCallbacks(arm);
                pressed = false;
                if (s != null) {
                    if (two && !liveScrolled) {
                        vt.computeCurrentVelocity(1000);
                        int id = e.getPointerId(0);
                        s.flickAtCursor(twoX - twoX0, twoY - twoY0, vt.getXVelocity(id), vt.getYVelocity(id));
                    }
                    else if (dragging) s.dragAlong(pts, nPts, e.getEventTime() - dragStart);
                    else if (armed && !residual) s.longPressAtCursor();
                    else if (!two && !residual && maxDist < tapSlop && e.getEventTime() - downTime < TAP_MS) onTap(s, e);
                }
                if (two) multiEnd = e.getEventTime();
                two = false;
                armed = false;
                dragging = false;
                invalidate();
                return true;
            }

            case MotionEvent.ACTION_CANCEL:
                removeCallbacks(arm);
                pressed = false;
                two = false;
                armed = false;
                dragging = false;
                invalidate();
                return true;

            default:
                return true;
        }
    }

    private void onTap(FlexService s, MotionEvent e) {
        long t = e.getEventTime();
        if (Prefs.tapMode(getContext()) == Prefs.TAP_QUICK) {
            s.tapAtCursor();
            return;
        }
        // Double tap: click only when a second tap comes quickly, close to the first.
        if (t - lastTapTime < DOUBLE_MS && Math.hypot(e.getX() - lastTapX, e.getY() - lastTapY) < 40 * d) {
            lastTapTime = -10000;
            s.tapAtCursor();
        } else {
            lastTapTime = t;
            lastTapX = e.getX();
            lastTapY = e.getY();
        }
    }

    private static float avg(MotionEvent e, boolean xAxis) {
        int n = Math.min(e.getPointerCount(), 2);
        float sum = 0;
        for (int i = 0; i < n; i++) sum += xAxis ? e.getX(i) : e.getY(i);
        return sum / n;
    }

    private void addPt(float x, float y) {
        if (x < 0 || y < 0 || nPts >= pts.length / 2) return;
        if (nPts > 0) {
            float px = pts[(nPts - 1) * 2], py = pts[(nPts - 1) * 2 + 1];
            if (Math.hypot(x - px, y - py) < 6) return;
        }
        pts[nPts * 2] = x;
        pts[nPts * 2 + 1] = y;
        nPts++;
    }
}
