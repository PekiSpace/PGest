package cz.peki.gestures;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ComponentName;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.ActivityInfo;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Bundle;
import android.provider.Settings;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.CheckBox;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.Switch;
import android.widget.TextView;

import java.text.Collator;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/** Nastavení: zapnutí služby, výběr a pořadí aplikací v panelu, vzhled úchytu a panelu. */
public class SettingsActivity extends Activity {
    private static final int BG = 0xFF0E1014;
    private static final int CARD = 0xFF181B20;
    private static final int TEXT = 0xFFFFFFFF;
    private static final int TEXT_DIM = 0xFF8C939C;
    private static final int ACCENT = 0xFF6699CC;
    private static final int OK = 0xFF7FAF8A;
    private static final int WARN = 0xFFE0A060;

    private SharedPreferences prefs;
    private TextView statusText;
    private TextView statusHint;
    private TextView statusButton;
    private TextView infoButton;
    private LinearLayout appList;
    private TextView iconPackButton;

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        prefs = Prefs.get(this);
        getWindow().setStatusBarColor(BG);
        getWindow().setNavigationBarColor(BG);

        ScrollView scroll = new ScrollView(this);
        scroll.setBackgroundColor(BG);
        scroll.setFitsSystemWindows(true);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(16), dp(20), dp(16), dp(32));
        scroll.addView(root);

        TextView title = text("PekiGest", 26, TEXT);
        title.setPadding(dp(4), 0, 0, dp(16));
        root.addView(title);

        // --- stav služby
        LinearLayout status = card(root);
        statusText = text("", 16, TEXT);
        status.addView(statusText);
        statusHint = text("", 13, TEXT_DIM);
        statusHint.setPadding(0, dp(6), 0, 0);
        status.addView(statusHint);
        LinearLayout btns = new LinearLayout(this);
        btns.setOrientation(LinearLayout.HORIZONTAL);
        btns.setPadding(0, dp(10), 0, 0);
        statusButton = button("Otevřít Přístupnost", v ->
                startSafe(new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)));
        btns.addView(statusButton);
        infoButton = button("Informace o aplikaci", v ->
                startSafe(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                        Uri.fromParts("package", getPackageName(), null))));
        LinearLayout.LayoutParams ilp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        ilp.leftMargin = dp(8);
        btns.addView(infoButton, ilp);
        status.addView(btns);

        LinearLayout onCard = card(root);
        onCard.addView(switchRow("Úchyt zapnutý", Prefs.ENABLED, true));

        // --- aplikace
        root.addView(section("Aplikace v panelu"));
        LinearLayout apps = card(root);
        appList = new LinearLayout(this);
        appList.setOrientation(LinearLayout.VERTICAL);
        apps.addView(appList);
        TextView add = button("+ Přidat aplikace", v -> showPicker());
        LinearLayout.LayoutParams alp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        alp.topMargin = dp(8);
        apps.addView(add, alp);

        // --- úchyt
        root.addView(section("Úchyt na pravém okraji"));
        LinearLayout h = card(root);
        h.addView(seekRow("Výška", Prefs.HANDLE_HEIGHT, 10, 90, Prefs.handleHeight(prefs), " %"));
        h.addView(seekRow("Poloha (nahoře → dole)", Prefs.HANDLE_POS, 0, 100, Prefs.handlePos(prefs), " %"));
        h.addView(seekRow("Šířka dotykové plochy", Prefs.HANDLE_WIDTH, 6, 40, Prefs.handleWidth(prefs), " dp"));
        h.addView(seekRow("Viditelnost", Prefs.HANDLE_ALPHA, 0, 100, Prefs.handleAlpha(prefs), " %"));
        h.addView(switchRow("Skrýt na šířku", Prefs.HIDE_LANDSCAPE, false));

        // --- panel
        root.addView(section("Panel"));
        LinearLayout p = card(root);
        p.addView(seekRow("Velikost ikon", Prefs.ICON_SIZE, 32, 64, Prefs.iconSize(prefs), " dp"));
        LinearLayout packRow = new LinearLayout(this);
        packRow.setOrientation(LinearLayout.HORIZONTAL);
        packRow.setGravity(Gravity.CENTER_VERTICAL);
        packRow.setPadding(0, dp(6), 0, dp(8));
        packRow.addView(text("Balíček ikon", 15, TEXT), new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        iconPackButton = button("", v -> showIconPackPicker());
        iconPackButton.setMaxWidth(dp(200));
        iconPackButton.setSingleLine(true);
        iconPackButton.setEllipsize(TextUtils.TruncateAt.END);
        packRow.addView(iconPackButton);
        p.addView(packRow);
        p.addView(switchRow("Názvy aplikací", Prefs.LABELS, true));
        p.addView(switchRow("Vibrace", Prefs.HAPTIC, true));

        TextView how = text("Tah po úchytu dolů: vybrané aplikace. Tah nahoru: naposledy "
                + "použité aplikace (dlouhý stisk řádku ho ze seznamu odebere). Aplikaci "
                + "spustíš klepnutím, nebo prst rovnou dotáhni na ni a pusť. Panel zavřeš "
                + "klepnutím mimo něj nebo tlačítkem Zpět.", 13, TEXT_DIM);
        how.setPadding(dp(4), dp(16), dp(4), 0);
        root.addView(how);

        String ver = "";
        try {
            ver = getPackageManager().getPackageInfo(getPackageName(), 0).versionName;
        } catch (PackageManager.NameNotFoundException ignored) {}
        TextView verText = text("Verze " + ver, 12, TEXT_DIM);
        verText.setPadding(dp(4), dp(12), 0, 0);
        root.addView(verText);

        setContentView(scroll);
    }

    @Override
    protected void onResume() {
        super.onResume();
        refreshStatus();
        refreshIconPack();
        refreshApps();
    }

    // ---------------------------------------------------------------- stav služby

    private void refreshStatus() {
        boolean on = serviceEnabled();
        statusText.setText(on ? "Služba je zapnutá" : "Služba je vypnutá");
        statusText.setTextColor(on ? OK : WARN);
        statusHint.setText(on
                ? "Úchyt běží na pravém okraji obrazovky."
                : "Zapni „PekiGest“ v Nastavení → Přístupnost → Stažené aplikace. "
                + "Když je volba šedá: Informace o aplikaci → ⋮ → Povolit omezená nastavení, "
                + "pak to zkus znovu.");
        statusButton.setVisibility(View.VISIBLE);
        infoButton.setVisibility(on ? View.GONE : View.VISIBLE);
    }

    private boolean serviceEnabled() {
        String list = Settings.Secure.getString(getContentResolver(),
                Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES);
        if (list == null) return false;
        ComponentName me = new ComponentName(this, EdgeService.class);
        TextUtils.SimpleStringSplitter sp = new TextUtils.SimpleStringSplitter(':');
        sp.setString(list);
        for (String s : sp) {
            ComponentName cn = ComponentName.unflattenFromString(s);
            if (me.equals(cn)) return true;
        }
        return false;
    }

    // ---------------------------------------------------------------- balíček ikon

    private void refreshIconPack() {
        String cur = Prefs.iconPack(prefs);
        String name = "Systémové";
        if (!cur.isEmpty()) {
            Map<String, String> packs = IconPack.installed(this);
            name = packs.containsKey(cur) ? packs.get(cur) : "Systémové (balíček chybí)";
        }
        iconPackButton.setText(name);
    }

    private void showIconPackPicker() {
        Map<String, String> packs = IconPack.installed(this);
        final List<String> pkgs = new ArrayList<>();
        List<String> names = new ArrayList<>();
        pkgs.add("");
        names.add("Systémové");
        for (Map.Entry<String, String> e : packs.entrySet()) {
            pkgs.add(e.getKey());
            names.add(e.getValue());
        }
        int checked = Math.max(0, pkgs.indexOf(Prefs.iconPack(prefs)));
        AlertDialog.Builder b = new AlertDialog.Builder(this,
                android.R.style.Theme_DeviceDefault_Dialog_Alert)
                .setTitle("Balíček ikon")
                .setSingleChoiceItems(names.toArray(new String[0]), checked, (d, which) -> {
                    prefs.edit().putString(Prefs.ICON_PACK, pkgs.get(which)).apply();
                    d.dismiss();
                    refreshIconPack();
                    refreshApps();
                })
                .setNegativeButton("Zrušit", null);
        if (packs.isEmpty()) b.setMessage("Žádný balíček ikon není nainstalovaný.");
        b.show();
    }

    // ---------------------------------------------------------------- seznam aplikací

    private void refreshApps() {
        appList.removeAllViews();
        List<ComponentName> apps = Prefs.apps(prefs);
        PackageManager pm = getPackageManager();
        if (apps.isEmpty()) {
            appList.addView(text("Zatím žádné. Přidej aplikace, které chceš mít v panelu.", 14, TEXT_DIM));
            return;
        }
        for (int i = 0; i < apps.size(); i++) {
            final int idx = i;
            ComponentName cn = apps.get(i);
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(0, dp(4), 0, dp(4));

            ImageView iv = new ImageView(this);
            TextView label = text(cn.getPackageName(), 15, TEXT);
            try {
                ActivityInfo ai = pm.getActivityInfo(cn, 0);
                Drawable packed = IconPack.icon(this, cn);
                iv.setImageDrawable(packed != null ? packed : ai.loadIcon(pm));
                label.setText(ai.loadLabel(pm));
            } catch (PackageManager.NameNotFoundException e) {
                label.setTextColor(TEXT_DIM);
                label.setText(cn.getPackageName() + " (nenainstalováno)");
            }
            row.addView(iv, new LinearLayout.LayoutParams(dp(36), dp(36)));
            label.setSingleLine(true);
            label.setEllipsize(TextUtils.TruncateAt.END);
            label.setPadding(dp(12), 0, dp(4), 0);
            row.addView(label, new LinearLayout.LayoutParams(0,
                    ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

            row.addView(iconButton("▲", idx > 0, v -> move(idx, -1)));
            row.addView(iconButton("▼", idx < apps.size() - 1, v -> move(idx, 1)));
            row.addView(iconButton("✕", true, v -> {
                List<ComponentName> l = Prefs.apps(prefs);
                l.remove(idx);
                Prefs.setApps(prefs, l);
                refreshApps();
            }));
            appList.addView(row);
        }
    }

    private void move(int idx, int dir) {
        List<ComponentName> l = Prefs.apps(prefs);
        int j = idx + dir;
        if (j < 0 || j >= l.size()) return;
        ComponentName t = l.get(idx);
        l.set(idx, l.get(j));
        l.set(j, t);
        Prefs.setApps(prefs, l);
        refreshApps();
    }

    private void showPicker() {
        PackageManager pm = getPackageManager();
        Intent main = new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER);
        List<ResolveInfo> all = pm.queryIntentActivities(main, 0);
        List<Object[]> entries = new ArrayList<>(); // {ComponentName, label, ResolveInfo}
        for (ResolveInfo ri : all) {
            if (ri.activityInfo == null) continue;
            if (getPackageName().equals(ri.activityInfo.packageName)) continue;
            entries.add(new Object[]{
                    new ComponentName(ri.activityInfo.packageName, ri.activityInfo.name),
                    String.valueOf(ri.loadLabel(pm)), ri});
        }
        Collator col = Collator.getInstance(new Locale("cs", "CZ"));
        entries.sort((a, b) -> col.compare((String) a[1], (String) b[1]));

        final Set<ComponentName> chosen = new HashSet<>(Prefs.apps(prefs));

        LinearLayout list = new LinearLayout(this);
        list.setOrientation(LinearLayout.VERTICAL);
        list.setPadding(dp(16), dp(8), dp(16), dp(8));
        for (Object[] e : entries) {
            final ComponentName cn = (ComponentName) e[0];
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(0, dp(4), 0, dp(4));
            ImageView iv = new ImageView(this);
            Drawable packed = IconPack.icon(this, cn);
            iv.setImageDrawable(packed != null ? packed : ((ResolveInfo) e[2]).loadIcon(pm));
            row.addView(iv, new LinearLayout.LayoutParams(dp(32), dp(32)));
            TextView tv = text((String) e[1], 15, TEXT);
            tv.setSingleLine(true);
            tv.setEllipsize(TextUtils.TruncateAt.END);
            tv.setPadding(dp(12), 0, dp(8), 0);
            row.addView(tv, new LinearLayout.LayoutParams(0,
                    ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            CheckBox cb = new CheckBox(this);
            cb.setChecked(chosen.contains(cn));
            cb.setOnCheckedChangeListener((b, checked) -> {
                if (checked) chosen.add(cn);
                else chosen.remove(cn);
            });
            row.addView(cb);
            row.setOnClickListener(v -> cb.toggle());
            list.addView(row);
        }
        ScrollView sv = new ScrollView(this);
        sv.addView(list);

        new AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
                .setTitle("Aplikace v panelu")
                .setView(sv)
                .setNegativeButton("Zrušit", null)
                .setPositiveButton("Uložit", (d, w) -> {
                    List<ComponentName> result = new ArrayList<>();
                    for (ComponentName cn : Prefs.apps(prefs)) {
                        if (chosen.contains(cn)) result.add(cn); // zachová pořadí
                    }
                    for (Object[] e : entries) {
                        ComponentName cn = (ComponentName) e[0];
                        if (chosen.contains(cn) && !result.contains(cn)) result.add(cn);
                    }
                    Prefs.setApps(prefs, result);
                    refreshApps();
                })
                .show();
    }

    // ---------------------------------------------------------------- stavební kostky

    private LinearLayout card(LinearLayout parent) {
        LinearLayout c = new LinearLayout(this);
        c.setOrientation(LinearLayout.VERTICAL);
        c.setPadding(dp(16), dp(14), dp(16), dp(14));
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(CARD);
        bg.setCornerRadius(dp(16));
        c.setBackground(bg);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.bottomMargin = dp(10);
        parent.addView(c, lp);
        return c;
    }

    private TextView section(String s) {
        TextView t = text(s, 13, ACCENT);
        t.setPadding(dp(4), dp(14), 0, dp(8));
        return t;
    }

    private TextView text(String s, int sp, int color) {
        TextView t = new TextView(this);
        t.setText(s);
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, sp);
        t.setTextColor(color);
        return t;
    }

    private TextView button(String s, View.OnClickListener l) {
        TextView b = text(s, 14, TEXT);
        b.setPadding(dp(14), dp(8), dp(14), dp(8));
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(0xFF262A31);
        bg.setCornerRadius(dp(20));
        b.setBackground(bg);
        b.setOnClickListener(l);
        return b;
    }

    private TextView iconButton(String s, boolean enabled, View.OnClickListener l) {
        TextView b = text(s, 16, enabled ? TEXT : 0x33FFFFFF);
        b.setGravity(Gravity.CENTER);
        b.setEnabled(enabled);
        if (enabled) b.setOnClickListener(l);
        b.setLayoutParams(new LinearLayout.LayoutParams(dp(40), dp(40)));
        return b;
    }

    private View switchRow(String label, String key, boolean def) {
        Switch sw = new Switch(this);
        sw.setText(label);
        sw.setTextColor(TEXT);
        sw.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
        sw.setPadding(0, dp(6), 0, dp(6));
        sw.setChecked(prefs.getBoolean(key, def));
        sw.setOnCheckedChangeListener((b, c) -> prefs.edit().putBoolean(key, c).apply());
        return sw;
    }

    private View seekRow(String label, String key, int min, int max, int value, String unit) {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(0, dp(4), 0, dp(6));
        LinearLayout top = new LinearLayout(this);
        top.setOrientation(LinearLayout.HORIZONTAL);
        TextView l = text(label, 15, TEXT);
        top.addView(l, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        TextView val = text(value + unit, 14, TEXT_DIM);
        top.addView(val);
        box.addView(top);
        SeekBar sb = new SeekBar(this);
        sb.setMin(min);
        sb.setMax(max);
        sb.setProgress(value);
        sb.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override
            public void onProgressChanged(SeekBar s, int p, boolean fromUser) {
                val.setText(p + unit);
                if (fromUser) prefs.edit().putInt(key, p).apply();
            }
            @Override public void onStartTrackingTouch(SeekBar s) {}
            @Override public void onStopTrackingTouch(SeekBar s) {}
        });
        box.addView(sb);
        return box;
    }

    private void startSafe(Intent i) {
        try {
            startActivity(i);
        } catch (RuntimeException ignored) {}
    }

    private int dp(float v) {
        return Math.round(v * getResources().getDisplayMetrics().density);
    }
}
