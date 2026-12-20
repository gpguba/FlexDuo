package com.gerf.flexduo;

import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.os.BatteryManager;
import android.text.format.DateFormat;
import android.util.TypedValue;
import android.view.View;

import java.util.Date;

/** Black strip with a small clock and battery level, used when it has to cover the status bar. */
final class StatusStripView extends View {
    private final Paint tp = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final float d;
    private final Runnable tick = new Runnable() {
        @Override
        public void run() {
            invalidate();
            postDelayed(this, 20_000);
        }
    };

    StatusStripView(Context c) {
        super(c);
        d = c.getResources().getDisplayMetrics().density;
        tp.setColor(0xFFE8EAF0);
        tp.setTextSize(TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, 14, c.getResources().getDisplayMetrics()));
    }

    @Override
    protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        post(tick);
    }

    @Override
    protected void onDetachedFromWindow() {
        removeCallbacks(tick);
        super.onDetachedFromWindow();
    }

    @Override
    protected void onDraw(Canvas c) {
        float y = getHeight() / 2f - (tp.descent() + tp.ascent()) / 2f;
        String time = DateFormat.getTimeFormat(getContext()).format(new Date());
        tp.setTextAlign(Paint.Align.LEFT);
        c.drawText(time, 22 * d, y, tp);
        Intent b = getContext().registerReceiver(null, new IntentFilter(Intent.ACTION_BATTERY_CHANGED));
        if (b != null) {
            int level = b.getIntExtra(BatteryManager.EXTRA_LEVEL, -1), scale = b.getIntExtra(BatteryManager.EXTRA_SCALE, 100);
            boolean charging = b.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) != 0;
            if (level >= 0 && scale > 0) {
                tp.setTextAlign(Paint.Align.RIGHT);
                c.drawText((charging ? "\u26A1 " : "") + Math.round(level * 100f / scale) + "%", getWidth() - 22 * d, y, tp);
            }
        }
    }
}
