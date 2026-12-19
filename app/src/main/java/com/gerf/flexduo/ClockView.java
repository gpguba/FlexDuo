package com.gerf.flexduo;

import android.app.AlarmManager;
import android.content.Context;
import android.graphics.Typeface;
import android.os.BatteryManager;
import android.text.format.DateFormat;
import android.util.TypedValue;
import android.view.Gravity;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.util.Date;

/** Big clock with date, battery and next alarm. */
final class ClockView extends LinearLayout {
    private final TextView time, date, info;

    ClockView(Context c) {
        super(c);
        setOrientation(VERTICAL);
        setGravity(Gravity.CENTER);
        setBackground(Ui.round(Ui.CARD, Ui.dp(c, 18)));
        time = Ui.text(c, "", 72, Ui.TEXT, false);
        time.setTypeface(Typeface.create("sans-serif-light", Typeface.NORMAL));
        time.setIncludeFontPadding(false);
        time.setSingleLine(true);
        time.setGravity(Gravity.CENTER);
        date = Ui.text(c, "", 18, Ui.ACCENT, true);
        date.setGravity(Gravity.CENTER);
        info = Ui.text(c, "", 14, Ui.DIM, false);
        info.setGravity(Gravity.CENTER);
        info.setPadding(0, Ui.dp(c, 6), 0, 0);
        addView(time);
        addView(date);
        addView(info);
    }

    @Override
    protected void onSizeChanged(int w, int h, int ow, int oh) {
        super.onSizeChanged(w, h, ow, oh);
        final float px = Math.max(24f, Math.min(h * 0.42f, w * 0.24f));
        post(() -> time.setTextSize(TypedValue.COMPLEX_UNIT_PX, px));
    }

    void tick() {
        if (!isShown()) return;
        Context c = getContext();
        Date now = new Date();
        time.setText(DateFormat.format(DateFormat.is24HourFormat(c) ? "HH:mm" : "h:mm", now));
        date.setText(DateFormat.format("EEEE d MMMM", now));
        StringBuilder sb = new StringBuilder();
        BatteryManager bm = (BatteryManager) c.getSystemService(Context.BATTERY_SERVICE);
        if (bm != null) {
            int lvl = bm.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY);
            if (lvl > 0) sb.append("Battery ").append(lvl).append('%');
            if (bm.isCharging()) sb.append(", charging");
        }
        AlarmManager am = (AlarmManager) c.getSystemService(Context.ALARM_SERVICE);
        AlarmManager.AlarmClockInfo next = am == null ? null : am.getNextAlarmClock();
        if (next != null && next.getTriggerTime() - System.currentTimeMillis() < 24L * 3600 * 1000) {
            if (sb.length() > 0) sb.append("   ·   ");
            sb.append("Alarm ").append(DateFormat.getTimeFormat(c).format(new Date(next.getTriggerTime())));
        }
        info.setText(sb);
    }
}
