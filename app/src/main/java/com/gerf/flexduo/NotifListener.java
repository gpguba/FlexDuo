package com.gerf.flexduo;

import android.app.Notification;
import android.os.Handler;
import android.os.Looper;
import android.service.notification.NotificationListenerService;
import android.service.notification.StatusBarNotification;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/** Gives the panel the list of notifications and (through Android) access to media sessions. */
public class NotifListener extends NotificationListenerService {
    static NotifListener inst;
    static final List<Runnable> watchers = new ArrayList<>();
    private static final Handler MAIN = new Handler(Looper.getMainLooper());

    @Override
    public void onListenerConnected() {
        inst = this;
        fire();
    }

    @Override
    public void onListenerDisconnected() {
        if (inst == this) inst = null;
        fire();
    }

    @Override
    public void onNotificationPosted(StatusBarNotification sbn) {
        fire();
    }

    @Override
    public void onNotificationRemoved(StatusBarNotification sbn) {
        fire();
    }

    static void fire() {
        MAIN.post(() -> {
            for (Runnable r : new ArrayList<>(watchers)) r.run();
        });
    }

    static List<StatusBarNotification> current() {
        List<StatusBarNotification> out = new ArrayList<>();
        NotifListener l = inst;
        if (l == null) return out;
        StatusBarNotification[] arr;
        try {
            arr = l.getActiveNotifications();
        } catch (Exception e) {
            return out;
        }
        if (arr == null) return out;
        for (StatusBarNotification s : arr) {
            Notification n = s.getNotification();
            if (n == null) continue;
            if ((n.flags & Notification.FLAG_GROUP_SUMMARY) != 0) continue;
            if ((n.flags & Notification.FLAG_FOREGROUND_SERVICE) != 0) continue;
            if (Notification.CATEGORY_TRANSPORT.equals(n.category)) continue; // media is in its own card
            if (s.getPackageName().equals(l.getPackageName())) continue;
            CharSequence t = n.extras.getCharSequence(Notification.EXTRA_TITLE);
            CharSequence x = n.extras.getCharSequence(Notification.EXTRA_TEXT);
            if (t == null && x == null) continue;
            out.add(s);
        }
        Collections.sort(out, (a, b) -> Long.compare(b.getPostTime(), a.getPostTime()));
        return out;
    }

    static void dismiss(String key) {
        NotifListener l = inst;
        if (l == null) return;
        try {
            l.cancelNotification(key);
        } catch (Exception ignored) {
        }
    }
}
