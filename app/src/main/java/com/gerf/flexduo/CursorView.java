package com.gerf.flexduo;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.os.SystemClock;
import android.view.View;

/** The touchpad pointer, drawn in a see-through, untouchable overlay over the whole screen. */
final class CursorView extends View {
    private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint edge = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint ring = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path arrow = new Path();
    private final float d;
    private final int[] loc = new int[2];
    private float x = -100f, y = -100f;
    private long pulseAt;

    CursorView(Context c) {
        super(c);
        d = c.getResources().getDisplayMetrics().density;
        fill.setColor(0xFFFFFFFF);
        edge.setColor(0xFF000000);
        edge.setStyle(Paint.Style.STROKE);
        edge.setStrokeWidth(1.6f * d);
        edge.setStrokeJoin(Paint.Join.ROUND);
        ring.setStyle(Paint.Style.STROKE);
        ring.setStrokeWidth(2.5f * d);
        ring.setColor(Ui.ACCENT);
        arrow.moveTo(0, 0);
        arrow.lineTo(0, 21 * d);
        arrow.lineTo(5 * d, 16 * d);
        arrow.lineTo(8.8f * d, 24 * d);
        arrow.lineTo(12.2f * d, 22.4f * d);
        arrow.lineTo(8.5f * d, 14.6f * d);
        arrow.lineTo(15 * d, 14.6f * d);
        arrow.close();
    }

    void setScreenPos(float sx, float sy) {
        getLocationOnScreen(loc);
        x = sx - loc[0];
        y = sy - loc[1];
        invalidate();
    }

    void pulse() {
        pulseAt = SystemClock.uptimeMillis();
        invalidate();
    }

    @Override
    protected void onDraw(Canvas c) {
        long age = SystemClock.uptimeMillis() - pulseAt;
        if (age < 320) {
            float t = age / 320f;
            ring.setAlpha((int) (255 * (1f - t)));
            c.drawCircle(x, y, (6 + 20 * t) * d, ring);
            postInvalidateOnAnimation();
        }
        c.save();
        c.translate(x, y);
        c.drawPath(arrow, fill);
        c.drawPath(arrow, edge);
        c.restore();
    }
}
