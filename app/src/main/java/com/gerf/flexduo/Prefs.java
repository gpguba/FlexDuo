package com.gerf.flexduo;

import android.content.Context;
import android.content.ComponentName;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.media.session.MediaController;
import android.media.session.MediaSessionManager;
import android.media.session.PlaybackState;
import android.net.Uri;

import java.util.Arrays;

import java.util.HashSet;
import java.util.Set;

/** All settings live in one SharedPreferences file. */
final class Prefs {
    // How the panel gets the app into the top half
    static final int M_AUTO = 0, M_JOIN = 1, M_BESIDE = 2, M_TOGGLE = 3, M_OVERLAY = 4, M_STAGE = 5;
    // Panel pages
    static final int PAGE_PAD = 0, PAGE_ALERTS = 1, PAGE_CLOCK = 2, PAGE_MEDIA = 3, PAGE_CONTROLS = 4;

    private Prefs() {}

    static SharedPreferences sp(Context c) {
        return c.getSharedPreferences("flexduo", Context.MODE_PRIVATE);
    }

    static boolean enabled(Context c) { return sp(c).getBoolean("enabled", true); }
    static void setEnabled(Context c, boolean v) { sp(c).edit().putBoolean("enabled", v).apply(); }

    static int minAngle(Context c) { return sp(c).getInt("minAngle", 55); }
    static int maxAngle(Context c) { return sp(c).getInt("maxAngle", 150); }
    static boolean requireLaptop(Context c) { return sp(c).getBoolean("requireLaptop", true); }
    /** 1 = hinge runs along the sensor Y axis (Samsung book folds), 0 = X axis. */
    static int hingeAxis(Context c) { return sp(c).getInt("hingeAxis", 1); }
    /** Floating panel by default: on the Fold 8 One UI splits side by side in laptop pose. */
    static int method(Context c) { return sp(c).getInt("method", M_OVERLAY); }
    static int lastGood(Context c) { return sp(c).getInt("lastGood", M_STAGE); }
    static int leftPage(Context c) { return sp(c).getInt("leftPage", PAGE_PAD); }
    static final int TAP_QUICK = 0, TAP_DOUBLE = 1;
    /** How the touchpad clicks: a single quick tap, or a double tap (fewer accidental clicks). */
    static int tapMode(Context c) { return sp(c).getInt("tapMode", TAP_QUICK); }
    static float padSpeed(Context c) { return sp(c).getInt("padSpeed", 18) / 10f; }
    static boolean keepFocusOnTop(Context c) { return sp(c).getBoolean("keepFocusTop", true); }
    /** Try to put media apps in a pop-up window over the top half (experimental). */
    static boolean popupVideo(Context c) { return sp(c).getBoolean("popupVideo", true); }

    static void putInt(Context c, String k, int v) { sp(c).edit().putInt(k, v).apply(); }
    static void putBool(Context c, String k, boolean v) { sp(c).edit().putBoolean(k, v).apply(); }
    static void putStr(Context c, String k, String v) { sp(c).edit().putString(k, v).apply(); }
    static String str(Context c, String k) { return sp(c).getString(k, ""); }

    static Set<String> offApps(Context c) {
        Set<String> s = sp(c).getStringSet("offApps", null);
        return s == null ? new HashSet<String>() : new HashSet<String>(s);
    }

    static boolean appOn(Context c, String pkg) {
        Set<String> s = sp(c).getStringSet("offApps", null);
        return s == null || !s.contains(pkg);
    }

    static void setAppOn(Context c, String pkg, boolean on) {
        Set<String> s = offApps(c);
        if (on) s.remove(pkg); else s.add(pkg);
        sp(c).edit().putStringSet("offApps", s).apply();
    }

    static void setOffApps(Context c, Set<String> s) {
        sp(c).edit().putStringSet("offApps", new HashSet<String>(s)).apply();
    }

    private static Set<String> browsers;

    /** Apps that open any web link, i.e. browsers (Chrome, Samsung Internet, Firefox...). */
    static boolean isBrowser(Context c, String pkg) {
        if (browsers == null) {
            Set<String> b = new HashSet<String>();
            try {
                Intent i = new Intent(Intent.ACTION_VIEW, Uri.parse("https://flexduo-check.invalid/"));
                i.addCategory(Intent.CATEGORY_BROWSABLE);
                for (ResolveInfo ri : c.getPackageManager().queryIntentActivities(i, PackageManager.MATCH_ALL)) {
                    b.add(ri.activityInfo.packageName);
                }
            } catch (Exception ignored) {
            }
            browsers = b;
        }
        return browsers.contains(pkg);
    }

    // Which panel apps get unless you pick one for that app
    static final int DP_KB_EXCEPT_MEDIA = 0, DP_KB_BROWSERS = 1, DP_MEDIA_ALL = 2;
    // Per-app choice
    static final int PC_AUTO = 0, PC_KEYBOARD = 1, PC_MEDIA = 2;

    static int defaultPanel(Context c) { return sp(c).getInt("defPanel", DP_KB_EXCEPT_MEDIA); }

    static int panelChoice(Context c, String pkg) { return sp(c).getInt("pt:" + pkg, PC_AUTO); }

    static void setPanelChoice(Context c, String pkg, int v) {
        if (v == PC_AUTO) sp(c).edit().remove("pt:" + pkg).apply();
        else sp(c).edit().putInt("pt:" + pkg, v).apply();
    }

    /**
     * Keyboard panel for this app? A choice made for the app (panel button or app list) wins.
     * Otherwise the default: keyboard for everything except media apps, unless changed in settings.
     */
    static boolean keyboardPanel(Context c, String pkg) {
        if (pkg == null) return defaultPanel(c) != DP_MEDIA_ALL;
        int v = panelChoice(c, pkg);
        if (v == PC_KEYBOARD) return true;
        if (v == PC_MEDIA) return false;
        return autoKeyboard(c, pkg, true);
    }

    /** What "Auto" means for this app. checkPlaying also treats the app playing right now as media. */
    static boolean autoKeyboard(Context c, String pkg, boolean checkPlaying) {
        switch (defaultPanel(c)) {
            case DP_KB_BROWSERS: return isBrowser(c, pkg);
            case DP_MEDIA_ALL: return false;
            default:
                // Browsers stay on the keyboard even while a video plays in a tab.
                return isBrowser(c, pkg) || !isMediaApp(c, pkg, checkPlaying);
        }
    }

    private static final Set<String> MEDIA_APPS = new HashSet<String>(Arrays.asList(
            "com.google.android.youtube", "com.google.android.apps.youtube.music", "com.google.android.apps.youtube.kids",
            "com.google.android.videos", "com.netflix.mediaclient", "com.spotify.music", "com.amazon.avod.thirdpartyclient",
            "com.disney.disneyplus", "com.wbd.stream", "com.cbs.app", "com.plexapp.android", "org.videolan.vlc",
            "org.xbmc.kodi", "com.mxtech.videoplayer.ad", "tv.twitch.android.app", "com.crunchyroll.crunchyroid",
            "com.soundcloud.android", "com.aspiro.tidal", "deezer.android.app", "com.audible.application",
            "au.com.shiftyjelly.pocketcasts", "com.samsung.android.video", "com.sec.android.app.music",
            "com.sec.android.app.videoplayer"));

    /** Known video/music apps, apps that call themselves audio or video, or the app playing right now. */
    static boolean isMediaApp(Context c, String pkg, boolean checkPlaying) {
        if (MEDIA_APPS.contains(pkg)) return true;
        try {
            ApplicationInfo ai = c.getPackageManager().getApplicationInfo(pkg, 0);
            if (ai.category == ApplicationInfo.CATEGORY_AUDIO || ai.category == ApplicationInfo.CATEGORY_VIDEO) return true;
        } catch (Exception ignored) {
        }
        if (!checkPlaying) return false;
        try {
            MediaSessionManager msm = (MediaSessionManager) c.getSystemService(Context.MEDIA_SESSION_SERVICE);
            if (msm != null) {
                for (MediaController m : msm.getActiveSessions(new ComponentName(c, NotifListener.class))) {
                    PlaybackState st = m.getPlaybackState();
                    if (pkg.equals(m.getPackageName()) && st != null && st.getState() == PlaybackState.STATE_PLAYING) {
                        return true;
                    }
                }
            }
        } catch (Exception ignored) {
            // no notification access: fall back to the list above
        }
        return false;
    }

    /** This app has a video or song playing right now (needs notification access). */
    static boolean isPlayingNow(Context c, String pkg) {
        try {
            MediaSessionManager msm = (MediaSessionManager) c.getSystemService(Context.MEDIA_SESSION_SERVICE);
            if (msm == null) return false;
            for (MediaController m : msm.getActiveSessions(new ComponentName(c, NotifListener.class))) {
                PlaybackState st = m.getPlaybackState();
                if (pkg.equals(m.getPackageName()) && st != null && st.getState() == PlaybackState.STATE_PLAYING) return true;
            }
        } catch (Exception ignored) {
        }
        return false;
    }

    static void setKeyboardPanel(Context c, String pkg, boolean kb) {
        setPanelChoice(c, pkg, kb ? PC_KEYBOARD : PC_MEDIA);
    }
}
