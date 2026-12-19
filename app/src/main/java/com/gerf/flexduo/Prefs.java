package com.gerf.flexduo;

import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.net.Uri;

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
    static float padSpeed(Context c) { return sp(c).getInt("padSpeed", 18) / 10f; }
    static boolean keepFocusOnTop(Context c) { return sp(c).getBoolean("keepFocusTop", true); }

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

    /** Keyboard panel for this app? Set by the panel's keyboard button; browsers default to yes. */
    static boolean keyboardPanel(Context c, String pkg) {
        if (pkg == null) return false;
        int v = sp(c).getInt("pt:" + pkg, 0);
        if (v == 1) return true;
        if (v == 2) return false;
        return isBrowser(c, pkg);
    }

    static void setKeyboardPanel(Context c, String pkg, boolean kb) {
        sp(c).edit().putInt("pt:" + pkg, kb ? 1 : 2).apply();
    }
}
