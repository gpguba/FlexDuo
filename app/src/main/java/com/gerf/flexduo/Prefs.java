package com.gerf.flexduo;

import android.content.Context;
import android.content.SharedPreferences;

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
}
