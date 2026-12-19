package com.gerf.flexduo;

import android.accessibilityservice.AccessibilityService;
import android.content.ContentResolver;
import android.content.Context;
import android.content.Intent;
import android.content.res.ColorStateList;
import android.net.Uri;
import android.provider.Settings;
import android.view.Gravity;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.SeekBar;
import android.widget.Toast;

/** Volume and brightness sliders plus Back, Home, Recents and Screenshot. */
final class ControlsView extends LinearLayout {
    private final SeekBar vol, bright;
    private final android.media.AudioManager am;
    private boolean volTouch, brightTouch;

    ControlsView(Context c) {
        super(c);
        setOrientation(VERTICAL);
        setBackground(Ui.round(Ui.CARD, Ui.dp(c, 18)));
        int p = Ui.dp(c, 10);
        setPadding(p, Ui.dp(c, 4), p, Ui.dp(c, 10));
        am = (android.media.AudioManager) c.getSystemService(Context.AUDIO_SERVICE);

        vol = slider(c);
        vol.setMax(am == null ? 15 : am.getStreamMaxVolume(android.media.AudioManager.STREAM_MUSIC));
        vol.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override
            public void onProgressChanged(SeekBar s, int v, boolean user) {
                if (user && am != null) am.setStreamVolume(android.media.AudioManager.STREAM_MUSIC, v, 0);
            }

            @Override
            public void onStartTrackingTouch(SeekBar s) {
                volTouch = true;
            }

            @Override
            public void onStopTrackingTouch(SeekBar s) {
                volTouch = false;
            }
        });
        addView(sliderRow(c, R.drawable.ic_volume, vol));

        bright = slider(c);
        bright.setMax(255);
        bright.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override
            public void onProgressChanged(SeekBar s, int v, boolean user) {
                if (user) setBrightness(Math.max(1, v));
            }

            @Override
            public void onStartTrackingTouch(SeekBar s) {
                brightTouch = true;
                if (!Settings.System.canWrite(getContext())) askBrightness();
            }

            @Override
            public void onStopTrackingTouch(SeekBar s) {
                brightTouch = false;
            }
        });
        addView(sliderRow(c, R.drawable.ic_brightness, bright));

        LinearLayout btns = Ui.row(c);
        btns.setGravity(Gravity.CENTER);
        add(btns, R.drawable.ic_back, "Back", AccessibilityService.GLOBAL_ACTION_BACK);
        add(btns, R.drawable.ic_home, "Home", AccessibilityService.GLOBAL_ACTION_HOME);
        add(btns, R.drawable.ic_recents, "Recent apps", AccessibilityService.GLOBAL_ACTION_RECENTS);
        add(btns, R.drawable.ic_screenshot, "Screenshot", AccessibilityService.GLOBAL_ACTION_TAKE_SCREENSHOT);
        LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT);
        blp.topMargin = Ui.dp(c, 4);
        addView(btns, blp);
        tick();
    }

    private static SeekBar slider(Context c) {
        SeekBar s = new SeekBar(c);
        s.setProgressTintList(ColorStateList.valueOf(Ui.ACCENT));
        s.setThumbTintList(ColorStateList.valueOf(Ui.ACCENT));
        return s;
    }

    private LinearLayout sliderRow(Context c, int icon, SeekBar s) {
        LinearLayout r = Ui.row(c);
        ImageView ic = new ImageView(c);
        ic.setImageResource(icon);
        ic.setImageTintList(ColorStateList.valueOf(Ui.DIM));
        r.addView(ic, new LinearLayout.LayoutParams(Ui.dp(c, 22), Ui.dp(c, 22)));
        r.addView(s, Ui.lp(0, LayoutParams.WRAP_CONTENT, 1f));
        r.setLayoutParams(new LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, Ui.dp(c, 38)));
        return r;
    }

    private void add(LinearLayout row, int icon, String desc, final int action) {
        Context c = getContext();
        ImageButton b = Ui.iconButton(c, icon, 44, Ui.CARD2, desc, v -> {
            FlexService s = FlexState.service;
            if (s == null) {
                Toast.makeText(getContext(), "Turn on FlexDuo in Accessibility settings first", Toast.LENGTH_SHORT).show();
            } else {
                s.global(action);
            }
        });
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, Ui.dp(c, 44), 1f);
        lp.leftMargin = lp.rightMargin = Ui.dp(c, 3);
        row.addView(b, lp);
    }

    private void setBrightness(int v) {
        Context c = getContext();
        if (!Settings.System.canWrite(c)) return;
        try {
            ContentResolver cr = c.getContentResolver();
            Settings.System.putInt(cr, Settings.System.SCREEN_BRIGHTNESS_MODE, Settings.System.SCREEN_BRIGHTNESS_MODE_MANUAL);
            Settings.System.putInt(cr, Settings.System.SCREEN_BRIGHTNESS, v);
        } catch (Exception ignored) {
        }
    }

    private void askBrightness() {
        Context c = getContext();
        Toast.makeText(c, "Allow FlexDuo to change system settings to use the brightness slider", Toast.LENGTH_LONG).show();
        Intent i = new Intent(Settings.ACTION_MANAGE_WRITE_SETTINGS, Uri.parse("package:" + c.getPackageName()));
        i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        try {
            c.startActivity(i);
        } catch (Exception ignored) {
        }
    }

    /** Keeps the sliders in step with the hardware keys and auto-brightness. */
    void tick() {
        if (!volTouch && am != null) vol.setProgress(am.getStreamVolume(android.media.AudioManager.STREAM_MUSIC));
        if (!brightTouch) {
            try {
                bright.setProgress(Settings.System.getInt(getContext().getContentResolver(), Settings.System.SCREEN_BRIGHTNESS));
            } catch (Exception ignored) {
            }
        }
    }
}
