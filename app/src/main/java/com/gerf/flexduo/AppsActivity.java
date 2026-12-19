package com.gerf.flexduo;

import android.app.Activity;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.content.res.ColorStateList;
import android.graphics.Insets;
import android.graphics.drawable.Drawable;
import android.os.Bundle;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowInsets;
import android.widget.BaseAdapter;
import android.widget.Button;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.Switch;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/** Per-app on/off list for flex mode. */
public class AppsActivity extends Activity {
    private static final class App {
        String pkg, label;
        Drawable icon;
    }

    private final List<App> all = new ArrayList<>();
    private final List<App> shown = new ArrayList<>();
    private Set<String> off = new HashSet<>();
    private String query = "";
    private BaseAdapter adapter;
    private TextView status;

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        getWindow().setDecorFitsSystemWindows(false);
        off = Prefs.offApps(this);

        LinearLayout root = Ui.col(this);
        root.setBackgroundColor(Ui.BG);
        int p = Ui.dp(this, 16);
        LinearLayout inner = Ui.col(this);
        inner.setPadding(p, p, p, 0);
        root.addView(inner, Ui.lp(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f));
        root.setOnApplyWindowInsetsListener((v, ins) -> {
            Insets i = ins.getInsets(WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout());
            v.setPadding(i.left, i.top, i.right, i.bottom);
            return WindowInsets.CONSUMED;
        });

        inner.addView(Ui.text(this, "Apps", 26, Ui.TEXT, true));
        status = Ui.text(this, "Loading apps...", 14, Ui.DIM, false);
        status.setPadding(0, Ui.dp(this, 4), 0, Ui.dp(this, 10));
        inner.addView(status);

        EditText search = new EditText(this);
        search.setHint("Search");
        search.setSingleLine(true);
        search.setTextColor(Ui.TEXT);
        search.setHintTextColor(Ui.DIM);
        search.setBackground(Ui.round(Ui.CARD, Ui.dp(this, 14)));
        search.setPadding(p, Ui.dp(this, 10), p, Ui.dp(this, 10));
        search.addTextChangedListener(new TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence s, int a, int b, int c) {}

            @Override
            public void onTextChanged(CharSequence s, int a, int b, int c) {
                query = s.toString().trim().toLowerCase(Locale.ROOT);
                filter();
            }

            @Override
            public void afterTextChanged(Editable e) {}
        });
        inner.addView(search, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT));

        LinearLayout btns = Ui.row(this);
        btns.setPadding(0, Ui.dp(this, 8), 0, Ui.dp(this, 8));
        btns.addView(pill("All on", v -> setAll(true)));
        btns.addView(Ui.gap(this, 8, 1));
        btns.addView(pill("All off", v -> setAll(false)));
        inner.addView(btns);

        ListView lv = new ListView(this);
        lv.setDivider(null);
        lv.setOnItemClickListener((parent, view, pos, id) -> {
            App a = shown.get(pos);
            boolean nowOn = off.contains(a.pkg);
            if (nowOn) off.remove(a.pkg); else off.add(a.pkg);
            Prefs.setAppOn(this, a.pkg, nowOn);
            adapter.notifyDataSetChanged();
            updateStatus();
        });
        adapter = new BaseAdapter() {
            @Override
            public int getCount() {
                return shown.size();
            }

            @Override
            public Object getItem(int i) {
                return shown.get(i);
            }

            @Override
            public long getItemId(int i) {
                return i;
            }

            @Override
            public View getView(int i, View convert, ViewGroup parent) {
                return rowView(shown.get(i), convert);
            }
        };
        lv.setAdapter(adapter);
        inner.addView(lv, Ui.lp(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f));
        setContentView(root);

        new Thread(this::load).start();
    }

    private Button pill(String s, View.OnClickListener l) {
        Button b = new Button(this);
        b.setText(s);
        b.setAllCaps(false);
        b.setTextColor(Ui.TEXT);
        b.setStateListAnimator(null);
        b.setBackground(Ui.ripple(Ui.round(Ui.CARD2, Ui.dp(this, 18), Ui.LINE, Ui.dp(this, 1))));
        b.setMinHeight(0);
        b.setMinimumHeight(0);
        b.setPadding(Ui.dp(this, 16), 0, Ui.dp(this, 16), 0);
        b.setOnClickListener(l);
        b.setLayoutParams(new LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, Ui.dp(this, 38)));
        return b;
    }

    private View rowView(App a, View convert) {
        LinearLayout r;
        ImageView ic;
        TextView tv, chip;
        Switch sw;
        if (convert instanceof LinearLayout && convert.getTag() instanceof Object[]) {
            r = (LinearLayout) convert;
            Object[] t = (Object[]) convert.getTag();
            ic = (ImageView) t[0];
            tv = (TextView) t[1];
            chip = (TextView) t[2];
            sw = (Switch) t[3];
        } else {
            r = Ui.row(this);
            r.setPadding(Ui.dp(this, 4), Ui.dp(this, 8), Ui.dp(this, 4), Ui.dp(this, 8));
            ic = new ImageView(this);
            r.addView(ic, new LinearLayout.LayoutParams(Ui.dp(this, 36), Ui.dp(this, 36)));
            tv = Ui.text(this, "", 16, Ui.TEXT, false);
            tv.setPadding(Ui.dp(this, 14), 0, Ui.dp(this, 8), 0);
            tv.setSingleLine(true);
            r.addView(tv, Ui.lp(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
            chip = Ui.text(this, "", 13, Ui.TEXT, false);
            chip.setPadding(Ui.dp(this, 12), Ui.dp(this, 6), Ui.dp(this, 12), Ui.dp(this, 6));
            chip.setSingleLine(true);
            chip.setFocusable(false);
            LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT);
            clp.rightMargin = Ui.dp(this, 10);
            r.addView(chip, clp);
            sw = new Switch(this);
            sw.setClickable(false);
            sw.setFocusable(false);
            sw.setThumbTintList(ColorStateList.valueOf(Ui.ACCENT));
            r.addView(sw);
            r.setTag(new Object[]{ic, tv, chip, sw});
        }
        ic.setImageDrawable(a.icon);
        tv.setText(a.label);
        sw.setChecked(!off.contains(a.pkg));
        bindChip(chip, a);
        return r;
    }

    /** Which panel this app gets: tap to go Auto → Keyboard → Media → Auto. */
    private void bindChip(final TextView chip, final App a) {
        int v = Prefs.panelChoice(this, a.pkg);
        String label;
        if (v == Prefs.PC_KEYBOARD) label = "Keyboard";
        else if (v == Prefs.PC_MEDIA) label = "Media";
        else label = "Auto: " + (Prefs.autoKeyboard(this, a.pkg, false) ? "Keyboard" : "Media");
        chip.setText(label);
        boolean picked = v != Prefs.PC_AUTO;
        chip.setTextColor(picked ? Ui.TEXT : Ui.DIM);
        chip.setBackground(Ui.ripple(Ui.round(picked ? Ui.ACCENT_BG : Ui.CARD, Ui.dp(this, 16), Ui.LINE, Ui.dp(this, 1))));
        chip.setContentDescription("Panel for " + a.label + ": " + label + ". Tap to change.");
        chip.setOnClickListener(x -> {
            int next = v == Prefs.PC_AUTO ? Prefs.PC_KEYBOARD : (v == Prefs.PC_KEYBOARD ? Prefs.PC_MEDIA : Prefs.PC_AUTO);
            Prefs.setPanelChoice(this, a.pkg, next);
            bindChip(chip, a);
        });
    }

    private void load() {
        PackageManager pm = getPackageManager();
        Intent i = new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER);
        List<ResolveInfo> ris = pm.queryIntentActivities(i, 0);
        Set<String> seen = new HashSet<>();
        final List<App> list = new ArrayList<>();
        for (ResolveInfo ri : ris) {
            String pkg = ri.activityInfo.packageName;
            if (pkg.equals(getPackageName()) || !seen.add(pkg)) continue;
            App a = new App();
            a.pkg = pkg;
            CharSequence l = ri.loadLabel(pm);
            a.label = l == null ? pkg : l.toString();
            a.icon = ri.loadIcon(pm);
            list.add(a);
        }
        Collections.sort(list, (x, y) -> x.label.compareToIgnoreCase(y.label));
        runOnUiThread(() -> {
            all.clear();
            all.addAll(list);
            filter();
            updateStatus();
        });
    }

    private void filter() {
        shown.clear();
        for (App a : all) {
            if (query.isEmpty() || a.label.toLowerCase(Locale.ROOT).contains(query)
                    || a.pkg.toLowerCase(Locale.ROOT).contains(query)) shown.add(a);
        }
        if (adapter != null) adapter.notifyDataSetChanged();
    }

    private void setAll(boolean on) {
        off.clear();
        if (!on) for (App a : all) off.add(a.pkg);
        Prefs.setOffApps(this, off);
        adapter.notifyDataSetChanged();
        updateStatus();
    }

    private void updateStatus() {
        int n = 0;
        for (App a : all) if (off.contains(a.pkg)) n++;
        status.setText("The switch turns flex mode on or off for an app. The chip picks its panel: Auto follows "
                + "the setting in FlexDuo, or tap it for Keyboard or Media. " + (n == 0
                ? "All " + all.size() + " apps are on."
                : n + " of " + all.size() + " switched off."));
    }
}
