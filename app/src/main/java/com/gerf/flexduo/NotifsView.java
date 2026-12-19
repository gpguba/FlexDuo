package com.gerf.flexduo;

import android.app.ActivityOptions;
import android.app.Notification;
import android.app.PendingIntent;
import android.content.Context;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.content.res.ColorStateList;
import android.graphics.drawable.Drawable;
import android.os.Build;
import android.os.Bundle;
import android.service.notification.StatusBarNotification;
import android.text.TextUtils;
import android.text.format.DateUtils;
import android.view.Gravity;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.util.HashMap;
import java.util.List;

/** Notifications list: tap one to open it, X to dismiss. */
final class NotifsView extends FrameLayout {
    private final LinearLayout list;
    private final TextView empty;
    private final Runnable watcher = this::refresh;
    private final HashMap<String, String> labels = new HashMap<>();
    private final HashMap<String, Drawable> icons = new HashMap<>();

    NotifsView(Context c) {
        super(c);
        setBackground(Ui.round(Ui.CARD, Ui.dp(c, 18)));
        ScrollView scroll = new ScrollView(c);
        list = Ui.col(c);
        int p = Ui.dp(c, 8);
        list.setPadding(p, p, p, p);
        scroll.addView(list, new ScrollView.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT));
        addView(scroll, new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT));
        empty = Ui.text(c, "", 14, Ui.DIM, false);
        empty.setGravity(Gravity.CENTER);
        empty.setPadding(Ui.dp(c, 24), 0, Ui.dp(c, 24), 0);
        addView(empty, new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT));
    }

    void start() {
        if (!NotifListener.watchers.contains(watcher)) NotifListener.watchers.add(watcher);
        refresh();
    }

    void stop() {
        NotifListener.watchers.remove(watcher);
    }

    void refresh() {
        list.removeAllViews();
        if (NotifListener.inst == null) {
            empty.setText(MediaCard.hasAccess(getContext())
                    ? "Waiting for notifications..."
                    : "Allow notification access in FlexDuo to see your notifications here");
            empty.setVisibility(VISIBLE);
            return;
        }
        List<StatusBarNotification> items = NotifListener.current();
        empty.setText("No notifications");
        empty.setVisibility(items.isEmpty() ? VISIBLE : GONE);
        int max = Math.min(items.size(), 30);
        for (int i = 0; i < max; i++) list.addView(row(items.get(i)));
    }

    private View row(final StatusBarNotification sbn) {
        Context c = getContext();
        Notification n = sbn.getNotification();
        CharSequence title = n.extras.getCharSequence(Notification.EXTRA_TITLE);
        CharSequence text = n.extras.getCharSequence(Notification.EXTRA_TEXT);

        LinearLayout r = Ui.row(c);
        r.setGravity(Gravity.TOP);
        int p = Ui.dp(c, 10);
        r.setPadding(p, p, Ui.dp(c, 4), p);
        r.setBackground(Ui.ripple(Ui.round(Ui.CARD2, Ui.dp(c, 14))));

        ImageView ic = new ImageView(c);
        Drawable d = icon(sbn.getPackageName());
        if (d != null) {
            ic.setImageDrawable(d);
        } else {
            ic.setImageResource(R.drawable.ic_bell);
            ic.setImageTintList(ColorStateList.valueOf(Ui.DIM));
        }
        LinearLayout.LayoutParams ilp = new LinearLayout.LayoutParams(Ui.dp(c, 32), Ui.dp(c, 32));
        ilp.rightMargin = Ui.dp(c, 10);
        r.addView(ic, ilp);

        LinearLayout col = Ui.col(c);
        CharSequence ago = DateUtils.getRelativeTimeSpanString(sbn.getPostTime(), System.currentTimeMillis(),
                DateUtils.MINUTE_IN_MILLIS, DateUtils.FORMAT_ABBREV_RELATIVE);
        TextView meta = Ui.text(c, label(sbn.getPackageName()) + "  ·  " + ago, 12, Ui.DIM, false);
        meta.setSingleLine(true);
        meta.setEllipsize(TextUtils.TruncateAt.END);
        col.addView(meta);
        if (title != null) {
            TextView t = Ui.text(c, title, 15, Ui.TEXT, true);
            t.setSingleLine(true);
            t.setEllipsize(TextUtils.TruncateAt.END);
            col.addView(t);
        }
        if (text != null) {
            TextView t = Ui.text(c, text, 13, Ui.DIM, false);
            t.setMaxLines(2);
            t.setEllipsize(TextUtils.TruncateAt.END);
            col.addView(t);
        }
        r.addView(col, Ui.lp(0, LayoutParams.WRAP_CONTENT, 1f));
        if (sbn.isClearable()) {
            r.addView(Ui.iconButton(c, R.drawable.ic_close, 32, 0x00000000, "Dismiss",
                    v -> NotifListener.dismiss(sbn.getKey())));
        }
        r.setOnClickListener(v -> open(sbn));

        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT);
        lp.bottomMargin = Ui.dp(c, 6);
        r.setLayoutParams(lp);
        return r;
    }

    private void open(StatusBarNotification sbn) {
        Notification n = sbn.getNotification();
        PendingIntent pi = n.contentIntent;
        if (pi == null) return;
        try {
            Bundle opts = null;
            if (Build.VERSION.SDK_INT >= 34) {
                ActivityOptions o = ActivityOptions.makeBasic();
                o.setPendingIntentBackgroundActivityStartMode(ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOWED);
                opts = o.toBundle();
            }
            pi.send(getContext(), 0, null, null, null, null, opts);
            if ((n.flags & Notification.FLAG_AUTO_CANCEL) != 0) NotifListener.dismiss(sbn.getKey());
        } catch (Exception ignored) {
        }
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
        if (icons.containsKey(pkg)) return icons.get(pkg);
        Drawable d = null;
        try {
            d = getContext().getPackageManager().getApplicationIcon(pkg);
        } catch (Exception ignored) {
        }
        icons.put(pkg, d);
        return d;
    }
}
