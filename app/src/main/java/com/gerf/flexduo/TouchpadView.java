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
import android.view.View;

/**
 * Laptop-style touchpad for the app in the top half.
 * Slide = move pointer, tap = click, two-finger swipe = scroll (sent when you lift),
 * hold = long-press, hold then slide = drag.
 *
 * Android cancels any touch in progress when an accessibility service injects one, so every
 * gesture is sent to the top app after your finger lifts.
 */
final class TouchpadView extends View {
    private float d, slop; // not final: read by the long-press lambda below
    private final Paint bg = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint edge = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint dot = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint ring = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final TextPaint tp = new TextPaint(Paint.ANTI_ALIAS_FLAG);
    private final RectF r = new RectF();

    private float downX, downY, lastX, lastY, maxDist;
    private long downTime, dragStart;
    private boolean two, armed, dragging, pressed, liveScrolled;
    private float twoX0, twoY0, twoX, twoY;
    private final float[] pts = new float[600];
    private int nPts;

    private StaticLayout hintLayout;
    private String hintText;
    private int hintW;

    private final Runnable arm = () -> {
        if (!two && pressed && maxDist < slop) {
            armed = true;
            performHapticFeedback(HapticFeedbackConstants.LONG_PRESS);
            invalidate();
        }
    };

    TouchpadView(Context c) {
        super(c);
        d = c.getResources().getDisplayMetrics().density;
        slop = 10 * d;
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
                : "Slide to move the pointer, tap to click\nTwo fingers to scroll, hold to long-press, hold then slide to drag";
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
        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                downX = lastX = e.getX();
                downY = lastY = e.getY();
                downTime = e.getEventTime();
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
                    if (two && !liveScrolled) s.scrollAtCursor((twoX - twoX0) * 2.6f, (twoY - twoY0) * 2.6f);
                    else if (dragging) s.dragAlong(pts, nPts, e.getEventTime() - dragStart);
                    else if (armed) s.longPressAtCursor();
                    else if (maxDist < slop && e.getEventTime() - downTime < 350) s.tapAtCursor();
                }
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
