package com.gerf.flexduo;

import android.app.NotificationManager;
import android.content.ComponentName;
import android.content.Context;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.content.res.ColorStateList;
import android.graphics.Bitmap;
import android.graphics.drawable.Drawable;
import android.media.AudioManager;
import android.media.MediaMetadata;
import android.media.session.MediaController;
import android.media.session.MediaSessionManager;
import android.media.session.PlaybackState;
import android.os.SystemClock;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.SeekBar;
import android.widget.TextView;

import java.util.HashMap;
import java.util.List;

/** What's playing, with play/pause, skip, 10-second jumps and a seek bar. */
final class MediaCard extends LinearLayout implements MediaSessionManager.OnActiveSessionsChangedListener {
    private final ImageView art;
    private final TextView title, sub, pos, dur;
    private final SeekBar seek;
    private final ImageButton playBtn;
    private final HashMap<String, String> labels = new HashMap<>();

    private MediaSessionManager msm;
    private MediaController mc;
    private boolean listening, seeking, playing;
    private long durMs;
    private int ticks;

    private final MediaController.Callback cb = new MediaController.Callback() {
        @Override
        public void onPlaybackStateChanged(PlaybackState state) {
            refresh();
        }

        @Override
        public void onMetadataChanged(MediaMetadata metadata) {
            refresh();
        }

        @Override
        public void onSessionDestroyed() {
            setController(null);
        }
    };

    MediaCard(Context c) {
        super(c);
        setOrientation(VERTICAL);
        setGravity(Gravity.CENTER_VERTICAL);
        setBackground(Ui.round(Ui.CARD, Ui.dp(c, 18)));
        int p = Ui.dp(c, 12);
        setPadding(p, p, p, Ui.dp(c, 8));

        LinearLayout top = Ui.row(c);
        art = new ImageView(c);
        art.setScaleType(ImageView.ScaleType.CENTER_CROP);
        art.setBackground(Ui.round(Ui.CARD2, Ui.dp(c, 10)));
        art.setClipToOutline(true);
        top.addView(art, new LinearLayout.LayoutParams(Ui.dp(c, 52), Ui.dp(c, 52)));
        LinearLayout tc = Ui.col(c);
        tc.setPadding(Ui.dp(c, 10), 0, 0, 0);
        title = Ui.text(c, "Nothing playing", 15, Ui.TEXT, true);
        title.setSingleLine(true);
        title.setEllipsize(TextUtils.TruncateAt.END);
        sub = Ui.text(c, "", 13, Ui.DIM, false);
        sub.setSingleLine(true);
        sub.setEllipsize(TextUtils.TruncateAt.END);
        tc.addView(title);
        tc.addView(sub);
        top.addView(tc, Ui.lp(0, LayoutParams.WRAP_CONTENT, 1f));
        addView(top);

        LinearLayout sr = Ui.row(c);
        pos = Ui.text(c, "0:00", 12, Ui.DIM, false);
        dur = Ui.text(c, "0:00", 12, Ui.DIM, false);
        seek = new SeekBar(c);
        seek.setProgressTintList(ColorStateList.valueOf(Ui.ACCENT));
        seek.setThumbTintList(ColorStateList.valueOf(Ui.ACCENT));
        seek.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override
            public void onProgressChanged(SeekBar s, int v, boolean user) {
                if (user) pos.setText(Ui.mmss(v * 1000L));
            }

            @Override
            public void onStartTrackingTouch(SeekBar s) {
                seeking = true;
            }

            @Override
            public void onStopTrackingTouch(SeekBar s) {
                seeking = false;
                if (mc != null) mc.getTransportControls().seekTo(s.getProgress() * 1000L);
            }
        });
        sr.addView(pos);
        sr.addView(seek, Ui.lp(0, LayoutParams.WRAP_CONTENT, 1f));
        sr.addView(dur);
        LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT);
        slp.topMargin = Ui.dp(c, 4);
        addView(sr, slp);

        LinearLayout ctl = Ui.row(c);
        ctl.setGravity(Gravity.CENTER);
        ctl.addView(btn(R.drawable.ic_prev, "Previous", 40, v -> skip(false)));
        ctl.addView(btn(R.drawable.ic_rewind, "Back 10 seconds", 40, v -> jump(-10000)));
        playBtn = btn(R.drawable.ic_play, "Play or pause", 54, v -> playPause());
        playBtn.setBackground(Ui.ripple(Ui.round(Ui.ACCENT, Ui.dp(c, 27))));
        playBtn.setImageTintList(ColorStateList.valueOf(Ui.BG));
        ctl.addView(playBtn);
        ctl.addView(btn(R.drawable.ic_forward, "Forward 10 seconds", 40, v -> jump(10000)));
        ctl.addView(btn(R.drawable.ic_next, "Next", 40, v -> skip(true)));
        LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT);
        clp.topMargin = Ui.dp(c, 2);
        addView(ctl, clp);
        refresh();
    }

    private ImageButton btn(int icon, String desc, int size, View.OnClickListener l) {
        Context c = getContext();
        ImageButton b = Ui.iconButton(c, icon, size, 0x00000000, desc, l);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(Ui.dp(c, size), Ui.dp(c, size));
        lp.leftMargin = lp.rightMargin = Ui.dp(c, 4);
        b.setLayoutParams(lp);
        return b;
    }

    // ------------------------------------------------------------ sessions

    void start() {
        Context c = getContext();
        msm = (MediaSessionManager) c.getSystemService(Context.MEDIA_SESSION_SERVICE);
        if (msm == null) return;
        ComponentName cn = new ComponentName(c, NotifListener.class);
        try {
            msm.addOnActiveSessionsChangedListener(this, cn);
            listening = true;
            onActiveSessionsChanged(msm.getActiveSessions(cn));
        } catch (SecurityException e) {
            listening = false;
            setController(null);
        }
    }

    void stop() {
        if (listening && msm != null) {
            try {
                msm.removeOnActiveSessionsChangedListener(this);
            } catch (Exception ignored) {
            }
        }
        listening = false;
        setController(null);
    }

    @Override
    public void onActiveSessionsChanged(List<MediaController> list) {
        MediaController best = null;
        if (list != null) {
            String top = FlexState.topPkg;
            for (MediaController m : list) {
                if (isPlaying(m.getPlaybackState()) && (best == null || m.getPackageName().equals(top))) best = m;
            }
            if (best == null && top != null) {
                for (MediaController m : list) {
                    if (m.getPackageName().equals(top)) {
                        best = m;
                        break;
                    }
                }
            }
            if (best == null && !list.isEmpty()) best = list.get(0);
        }
        setController(best);
    }

    private static boolean isPlaying(PlaybackState s) {
        return s != null && (s.getState() == PlaybackState.STATE_PLAYING || s.getState() == PlaybackState.STATE_BUFFERING);
    }

    private void setController(MediaController m) {
        if (mc != null && m != null && mc.getSessionToken().equals(m.getSessionToken())) {
            refresh();
            return;
        }
        if (mc != null) {
            try {
                mc.unregisterCallback(cb);
            } catch (Exception ignored) {
            }
        }
        mc = m;
        if (mc != null) mc.registerCallback(cb);
        refresh();
    }

    // ------------------------------------------------------------ display

    private void refresh() {
        Context c = getContext();
        if (mc == null) {
            boolean granted = hasAccess(c);
            title.setText(granted ? "Nothing playing" : "Media controls");
            sub.setText(granted ? "Play something in the top app" : "Allow notification access in FlexDuo to see the track");
            art.setImageDrawable(null);
            playing = false;
            durMs = 0;
            playBtn.setImageResource(R.drawable.ic_play);
            seek.setEnabled(false);
            seek.setProgress(0);
            pos.setText("0:00");
            dur.setText("0:00");
            return;
        }
        MediaMetadata md = mc.getMetadata();
        CharSequence t = null, a = null;
        Bitmap bm = null;
        durMs = 0;
        if (md != null) {
            t = md.getText(MediaMetadata.METADATA_KEY_TITLE);
            if (t == null) t = md.getText(MediaMetadata.METADATA_KEY_DISPLAY_TITLE);
            a = md.getText(MediaMetadata.METADATA_KEY_ARTIST);
            if (a == null) a = md.getText(MediaMetadata.METADATA_KEY_DISPLAY_SUBTITLE);
            bm = md.getBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART);
            if (bm == null) bm = md.getBitmap(MediaMetadata.METADATA_KEY_ART);
            if (bm == null) bm = md.getBitmap(MediaMetadata.METADATA_KEY_DISPLAY_ICON);
            durMs = md.getLong(MediaMetadata.METADATA_KEY_DURATION);
        }
        String app = label(mc.getPackageName());
        title.setText(t != null ? t : app);
        sub.setText(a != null ? a + "  ·  " + app : app);
        if (bm != null) art.setImageBitmap(bm);
        else art.setImageDrawable(icon(mc.getPackageName()));
        playing = isPlaying(mc.getPlaybackState());
        playBtn.setImageResource(playing ? R.drawable.ic_pause : R.drawable.ic_play);
        seek.setEnabled(durMs > 0);
        seek.setMax((int) Math.max(1, durMs / 1000));
        dur.setText(durMs > 0 ? Ui.mmss(durMs) : "--:--");
        updatePos();
    }

    private long livePosition(PlaybackState st) {
        long p = st.getPosition();
        if (st.getState() == PlaybackState.STATE_PLAYING) {
            p += (long) ((SystemClock.elapsedRealtime() - st.getLastPositionUpdateTime()) * st.getPlaybackSpeed());
        }
        return Math.max(0, p);
    }

    private void updatePos() {
        if (mc == null || seeking || durMs <= 0) return;
        PlaybackState st = mc.getPlaybackState();
        if (st == null) return;
        long p = Math.min(livePosition(st), durMs);
        seek.setProgress((int) (p / 1000));
        pos.setText(Ui.mmss(p));
    }

    /** Called twice a second by the panel. */
    void tick() {
        updatePos();
        if (++ticks % 6 == 0 && !playing && listening && msm != null) {
            // Something else may have started playing: pick again.
            try {
                onActiveSessionsChanged(msm.getActiveSessions(new ComponentName(getContext(), NotifListener.class)));
            } catch (Exception ignored) {
            }
        }
    }

    // ------------------------------------------------------------ buttons

    private void playPause() {
        if (mc == null) {
            key(KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE);
            return;
        }
        if (playing) mc.getTransportControls().pause();
        else mc.getTransportControls().play();
    }

    private void skip(boolean next) {
        if (mc == null) {
            key(next ? KeyEvent.KEYCODE_MEDIA_NEXT : KeyEvent.KEYCODE_MEDIA_PREVIOUS);
            return;
        }
        if (next) mc.getTransportControls().skipToNext();
        else mc.getTransportControls().skipToPrevious();
    }

    private void jump(long ms) {
        if (mc == null) {
            key(ms > 0 ? KeyEvent.KEYCODE_MEDIA_FAST_FORWARD : KeyEvent.KEYCODE_MEDIA_REWIND);
            return;
        }
        PlaybackState st = mc.getPlaybackState();
        if (st == null) return;
        long t = Math.max(0, livePosition(st) + ms);
        if (durMs > 0) t = Math.min(t, durMs);
        mc.getTransportControls().seekTo(t);
    }

    /** Without notification access, buttons still work by sending media keys. */
    private void key(int code) {
        AudioManager am = (AudioManager) getContext().getSystemService(Context.AUDIO_SERVICE);
        if (am == null) return;
        long now = SystemClock.uptimeMillis();
        am.dispatchMediaKeyEvent(new KeyEvent(now, now, KeyEvent.ACTION_DOWN, code, 0));
        am.dispatchMediaKeyEvent(new KeyEvent(now, now, KeyEvent.ACTION_UP, code, 0));
    }

    // ------------------------------------------------------------ helpers

    static boolean hasAccess(Context c) {
        NotificationManager nm = (NotificationManager) c.getSystemService(Context.NOTIFICATION_SERVICE);
        return nm != null && nm.isNotificationListenerAccessGranted(new ComponentName(c, NotifListener.class));
    }

    private String label(String pkg) {
        String l = labels.get(pkg);
        if (l != null) return l;
        try {
            PackageManager pm = getContext().getPackageManager();
            ApplicationInfo ai = pm.getApplicationInfo(pkg, 0);
            l = pm.getApplicationLabel(ai).toString();
        } catch (Exception e) {
            l = pkg;
        }
        labels.put(pkg, l);
        return l;
    }

    private Drawable icon(String pkg) {
        try {
            return getContext().getPackageManager().getApplicationIcon(pkg);
        } catch (Exception e) {
            return null;
        }
    }
}
