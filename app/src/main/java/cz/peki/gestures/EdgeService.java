package cz.peki.gestures;

import android.accessibilityservice.AccessibilityService;
import android.content.ComponentName;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.ActivityInfo;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.content.res.Configuration;
import android.graphics.PixelFormat;
import android.graphics.Point;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.hardware.display.DisplayManager;
import android.os.Build;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.Display;
import android.view.Gravity;
import android.view.HapticFeedbackConstants;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewTreeObserver;
import android.view.WindowManager;
import android.view.accessibility.AccessibilityEvent;
import android.view.animation.DecelerateInterpolator;
import android.view.inputmethod.InputMethodInfo;
import android.view.inputmethod.InputMethodManager;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Úchyt na pravém okraji obrazovky.
 * Tah po úchytu dolů: panel vybraných aplikací ve dvou sloupcích.
 * Tah po úchytu nahoru: řádkový seznam naposledy použitých aplikací.
 * Tah doleva: systémové Zpět (gesto systému přes úchyt prochází).
 * Aplikaci jde spustit klepnutím, nebo rovnou dotažením prstu na ni a puštěním.
 * Oba panely se plní od spodního řádku a otevírají se na středu úchytu.
 */
public class EdgeService extends AccessibilityService
        implements SharedPreferences.OnSharedPreferenceChangeListener {

    private static final int MODE_APPS = 0;
    private static final int MODE_RECENT = 1;
    private static final int MAX_RECENTS = 20;

    /** Pozadí panelu: 50 % průhledné. */
    private static final int PANEL_BG = 0x80181B20;
    private static final int DIM_BG = 0x66000000;
    private static final int TEXT = 0xFFFFFFFF;
    private static final int TEXT_DIM = 0xFFB4BAC4;
    private static final int ROW_PRESSED = 0x33FFFFFF;

    private WindowManager wm;
    private SharedPreferences prefs;

    private View handle;
    private WindowManager.LayoutParams handleLp;

    private FrameLayout panelRoot;
    private LinearLayout panel;
    private final List<View> items = new ArrayList<>();
    private boolean panelShown;
    private int panelMode;
    private View hovered;

    private float downX, downY;

    // Naposledy použité aplikace (nejnovější první), sledované z přepínání oken.
    private final List<String> recents = new ArrayList<>();
    private String currentPkg;
    private Set<String> ignoredPkgs;
    private final Map<String, Boolean> launchable = new HashMap<>();

    @Override
    protected void onServiceConnected() {
        super.onServiceConnected();
        wm = (WindowManager) getSystemService(WINDOW_SERVICE);
        prefs = Prefs.get(this);
        recents.clear();
        recents.addAll(Prefs.recents(prefs));
        prefs.registerOnSharedPreferenceChangeListener(this);
        preloadIconPack();
        updateHandle();
    }

    @Override
    public void onAccessibilityEvent(AccessibilityEvent event) {
        if (event == null || event.getEventType() != AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) return;
        CharSequence pkg = event.getPackageName();
        if (pkg != null) noteForeground(pkg.toString());
    }

    @Override
    public void onInterrupt() {}

    @Override
    public boolean onUnbind(Intent intent) {
        teardown();
        return super.onUnbind(intent);
    }

    @Override
    public void onDestroy() {
        teardown();
        super.onDestroy();
    }

    private void teardown() {
        if (prefs != null) prefs.unregisterOnSharedPreferenceChangeListener(this);
        hidePanel(false);
        if (handle != null) {
            removeSafe(handle);
            handle = null;
        }
    }

    @Override
    public void onConfigurationChanged(Configuration newConfig) {
        super.onConfigurationChanged(newConfig);
        hidePanel(false);
        updateHandle();
    }

    @Override
    public void onSharedPreferenceChanged(SharedPreferences p, String key) {
        if (Prefs.RECENTS.equals(key)) return; // ukládá to sama služba
        if (Prefs.ICON_PACK.equals(key)) preloadIconPack();
        hidePanel(false);
        updateHandle();
    }

    /** Balíček ikon se načte na pozadí, ať první otevření panelu nečeká na appfilter. */
    private void preloadIconPack() {
        new Thread(() -> IconPack.current(this), "iconpack").start();
    }

    // ---------------------------------------------------------------- naposledy použité

    private void noteForeground(String pkg) {
        if (pkg.equals(getPackageName())) return; // vlastní panel / nastavení
        if (ignoredPkgs == null) ignoredPkgs = loadIgnored();
        if (ignoredPkgs.contains(pkg)) {
            currentPkg = pkg; // plocha apod.: nic se nepřidá, ale nic není „aktuální“
            return;
        }
        if (!isLaunchable(pkg)) return; // dialogy, systémové lišty, služby bez ikony
        currentPkg = pkg;
        if (!recents.isEmpty() && recents.get(0).equals(pkg)) return;
        recents.remove(pkg);
        recents.add(0, pkg);
        while (recents.size() > MAX_RECENTS) recents.remove(recents.size() - 1);
        Prefs.setRecents(prefs, recents);
    }

    private boolean isLaunchable(String pkg) {
        Boolean b = launchable.get(pkg);
        if (b == null) {
            b = getPackageManager().getLaunchIntentForPackage(pkg) != null;
            launchable.put(pkg, b);
        }
        return b;
    }

    /** Plochy (launchery), klávesnice a systémové UI do seznamu nepatří. */
    private Set<String> loadIgnored() {
        Set<String> s = new HashSet<>();
        s.add("com.android.systemui");
        s.add("android");
        PackageManager pm = getPackageManager();
        Intent home = new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME);
        for (ResolveInfo ri : pm.queryIntentActivities(home, 0)) {
            if (ri.activityInfo != null) s.add(ri.activityInfo.packageName);
        }
        InputMethodManager imm = (InputMethodManager) getSystemService(INPUT_METHOD_SERVICE);
        if (imm != null) {
            for (InputMethodInfo im : imm.getInputMethodList()) s.add(im.getPackageName());
        }
        return s;
    }

    // ---------------------------------------------------------------- úchyt

    private void updateHandle() {
        if (wm == null) return;
        boolean landscape = getResources().getConfiguration().orientation
                == Configuration.ORIENTATION_LANDSCAPE;
        boolean show = Prefs.enabled(prefs) && !(landscape && Prefs.hideLandscape(prefs));
        if (!show) {
            if (handle != null) {
                removeSafe(handle);
                handle = null;
            }
            return;
        }

        Point screen = screenSize();
        int h = Math.max(dp(40), screen.y * Prefs.handleHeight(prefs) / 100);
        int y = (screen.y - h) * Prefs.handlePos(prefs) / 100;
        int w = dp(Prefs.handleWidth(prefs));

        boolean added = handle != null;
        if (!added) {
            handle = new View(this);
            handle.setOnTouchListener((v, e) -> onHandleTouch(e));
            handleLp = new WindowManager.LayoutParams(
                    w, h,
                    WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                    WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                            | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
                            | WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
                    PixelFormat.TRANSLUCENT);
            handleLp.gravity = Gravity.TOP | Gravity.END;
            if (Build.VERSION.SDK_INT >= 28) {
                handleLp.layoutInDisplayCutoutMode =
                        WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES;
            }
        }
        handleLp.width = w;
        handleLp.height = h;
        handleLp.x = 0;
        handleLp.y = y;

        int alpha = Prefs.handleAlpha(prefs) * 255 / 100;
        GradientDrawable bg = new GradientDrawable();
        bg.setColor((alpha << 24) | 0xFFFFFF);
        float r = Math.min(w, dp(12));
        bg.setCornerRadii(new float[]{r, r, 0, 0, 0, 0, r, r});
        handle.setBackground(bg);
        handle.setAlpha(1f);

        // Bez výjimky ze systémových gest: vodorovný tah od okraje si dál bere systémové Zpět.

        try {
            if (added) wm.updateViewLayout(handle, handleLp);
            else wm.addView(handle, handleLp);
        } catch (RuntimeException ignored) {
            handle = null;
        }
    }

    private boolean onHandleTouch(MotionEvent e) {
        float x = e.getRawX(), y = e.getRawY();
        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                downX = x;
                downY = y;
                return true;
            case MotionEvent.ACTION_MOVE:
                if (!panelShown) {
                    float dy = y - downY, dx = Math.abs(x - downX);
                    if (Math.abs(dy) > dp(14) && Math.abs(dy) > dx) {
                        showPanel(dy > 0 ? MODE_APPS : MODE_RECENT);
                        haptic(handle);
                    }
                } else {
                    setHovered(itemAt(x, y));
                }
                return true;
            case MotionEvent.ACTION_UP:
                if (panelShown) {
                    View it = itemAt(x, y);
                    if (it != null) launchItem(it);
                    else setHovered(null);
                } else if (downX - x > dp(40) && downX - x > Math.abs(y - downY)) {
                    // Tah doleva, který systém nepřevzal (jinak by sem přišlo CANCEL): Zpět sami.
                    performGlobalAction(GLOBAL_ACTION_BACK);
                }
                return true;
            case MotionEvent.ACTION_CANCEL:
                if (panelShown) setHovered(null);
                return true;
        }
        return false;
    }

    // ---------------------------------------------------------------- panel

    private void showPanel(int mode) {
        if (panelShown || wm == null) return;
        panelShown = true;
        panelMode = mode;
        if (handle != null) handle.setAlpha(0f);

        Point screen = screenSize();

        panelRoot = new FrameLayout(this);
        panelRoot.setBackgroundColor(DIM_BG);
        panelRoot.setOnClickListener(v -> hidePanel(true));
        panelRoot.setFocusableInTouchMode(true);
        panelRoot.setOnKeyListener((v, keyCode, ev) -> {
            if (keyCode == KeyEvent.KEYCODE_BACK && ev.getAction() == KeyEvent.ACTION_UP) {
                hidePanel(true);
                return true;
            }
            return keyCode == KeyEvent.KEYCODE_BACK;
        });

        panel = new LinearLayout(this);
        panel.setOrientation(LinearLayout.VERTICAL);
        panel.setGravity(Gravity.CENTER_HORIZONTAL);
        GradientDrawable pbg = new GradientDrawable();
        pbg.setColor(PANEL_BG);
        float r = dp(22);
        pbg.setCornerRadii(new float[]{r, r, 0, 0, 0, 0, r, r});
        panel.setBackground(pbg);
        panel.setPadding(dp(8), dp(12), dp(8), dp(10));
        panel.setClickable(true); // klepnutí do panelu ho nezavře

        LinearLayout list = new LinearLayout(this);
        list.setOrientation(LinearLayout.VERTICAL);
        list.setGravity(Gravity.CENTER_HORIZONTAL);
        items.clear();

        List<View> rows = mode == MODE_APPS ? buildAppRows() : buildRecentRows();
        // od spodního řádku: první řádek dolů
        for (int i = rows.size() - 1; i >= 0; i--) list.addView(rows.get(i));

        if (items.isEmpty()) {
            TextView empty = new TextView(this);
            empty.setText(mode == MODE_APPS
                    ? "Žádné aplikace.\nPřidej je\nv nastavení."
                    : "Zatím žádné\nnaposledy použité\naplikace.");
            empty.setTextColor(TEXT_DIM);
            empty.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
            empty.setGravity(Gravity.CENTER);
            empty.setShadowLayer(dp(3), 0, dp(1), 0xCC000000);
            empty.setPadding(dp(8), dp(8), dp(8), dp(8));
            list.addView(empty);
        }

        ScrollView sv = new ScrollView(this);
        sv.setVerticalScrollBarEnabled(false);
        sv.setOverScrollMode(View.OVER_SCROLL_NEVER);
        sv.addView(list);
        list.measure(View.MeasureSpec.makeMeasureSpec(screen.x, View.MeasureSpec.AT_MOST),
                View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED));
        int maxH = screen.y - dp(180);
        int svH = Math.min(list.getMeasuredHeight(), Math.max(maxH, dp(120)));
        panel.addView(sv, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, svH));
        // ať je vidět spodní řádek (nejdůležitější), když se vše nevejde
        sv.post(() -> sv.scrollTo(0, list.getHeight()));

        View divider = new View(this);
        divider.setBackgroundColor(0x33FFFFFF);
        LinearLayout.LayoutParams dlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(1));
        dlp.topMargin = dp(6);
        dlp.bottomMargin = dp(6);
        dlp.leftMargin = dp(8);
        dlp.rightMargin = dp(8);
        panel.addView(divider, dlp);
        panel.addView(mode == MODE_APPS ? buildAppsFooter() : buildRecentFooter());

        panelRoot.addView(panel, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.END | Gravity.TOP));

        WindowManager.LayoutParams lp = new WindowManager.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT,
                WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                PixelFormat.TRANSLUCENT);
        if (Build.VERSION.SDK_INT >= 28) {
            lp.layoutInDisplayCutoutMode =
                    WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES;
        }

        try {
            wm.addView(panelRoot, lp);
        } catch (RuntimeException ex) {
            panelRoot = null;
            panel = null;
            panelShown = false;
            items.clear();
            if (handle != null) handle.setAlpha(1f);
            return;
        }
        panelRoot.requestFocus();

        // Panel se otevře na středu úchytu (posunutý jen tolik, aby se vešel na obrazovku).
        final FrameLayout root = panelRoot;
        final LinearLayout p = panel;
        root.getViewTreeObserver().addOnPreDrawListener(new ViewTreeObserver.OnPreDrawListener() {
            @Override
            public boolean onPreDraw() {
                root.getViewTreeObserver().removeOnPreDrawListener(this);
                centerOnHandle(root, p);
                return true;
            }
        });

        panelRoot.setAlpha(0f);
        panelRoot.animate().alpha(1f).setDuration(150).start();
        panel.setTranslationX(dp(160));
        panel.animate().translationX(0f).setDuration(180)
                .setInterpolator(new DecelerateInterpolator()).start();
    }

    private void centerOnHandle(View root, View p) {
        int[] rl = new int[2];
        root.getLocationOnScreen(rl);
        float center;
        if (handle != null && handle.isAttachedToWindow()) {
            int[] hl = new int[2];
            handle.getLocationOnScreen(hl);
            center = hl[1] + handle.getHeight() / 2f - rl[1];
        } else {
            center = root.getHeight() / 2f;
        }
        float top = center - p.getHeight() / 2f;
        float min = dp(8);
        float max = root.getHeight() - p.getHeight() - dp(8);
        if (top > max) top = max;
        if (top < min) top = min;
        p.setY(top);
    }

    /** Vybrané aplikace ve dvou sloupcích; řádky v pořadí od prvního (ten půjde dolů). */
    private List<View> buildAppRows() {
        List<View> rows = new ArrayList<>();
        PackageManager pm = getPackageManager();
        int icon = dp(Prefs.iconSize(prefs));
        boolean labels = Prefs.labels(prefs);
        int itemW = icon + dp(labels ? 24 : 12);
        LinearLayout row = null;

        for (ComponentName cn : Prefs.apps(prefs)) {
            ActivityInfo ai;
            try {
                ai = pm.getActivityInfo(cn, 0);
            } catch (PackageManager.NameNotFoundException ex) {
                continue; // odinstalovaná aplikace
            }
            LinearLayout item = new LinearLayout(this);
            item.setOrientation(LinearLayout.VERTICAL);
            item.setGravity(Gravity.CENTER_HORIZONTAL);
            item.setPadding(0, dp(6), 0, dp(6));
            item.setTag(cn);
            item.setOnClickListener(this::launchItem);

            ImageView iv = new ImageView(this);
            Drawable packed = IconPack.icon(this, cn);
            iv.setImageDrawable(packed != null ? packed : ai.loadIcon(pm));
            item.addView(iv, new LinearLayout.LayoutParams(icon, icon));

            if (labels) {
                TextView tv = label(ai.loadLabel(pm), 11);
                tv.setGravity(Gravity.CENTER_HORIZONTAL);
                LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(
                        itemW, ViewGroup.LayoutParams.WRAP_CONTENT);
                tlp.topMargin = dp(3);
                item.addView(tv, tlp);
            }

            // dva sloupce vedle sebe, v řádku zleva doprava
            if (items.size() % 2 == 0) {
                row = new LinearLayout(this);
                row.setOrientation(LinearLayout.HORIZONTAL);
                rows.add(row);
            }
            row.addView(item, new LinearLayout.LayoutParams(
                    itemW, ViewGroup.LayoutParams.WRAP_CONTENT));
            items.add(item);
        }
        return rows;
    }

    /** Naposledy použité aplikace jako řádky (ikona + název); nejnovější první (půjde dolů). */
    private List<View> buildRecentRows() {
        List<View> rows = new ArrayList<>();
        PackageManager pm = getPackageManager();
        int icon = Math.round(dp(Prefs.iconSize(prefs)) * 0.8f);

        for (String pkg : new ArrayList<>(recents)) {
            if (pkg.equals(currentPkg)) continue; // v té právě jsi
            Intent launch = pm.getLaunchIntentForPackage(pkg);
            if (launch == null) {
                recents.remove(pkg);
                continue;
            }
            CharSequence name;
            Drawable d;
            try {
                ApplicationInfo ai = pm.getApplicationInfo(pkg, 0);
                name = ai.loadLabel(pm);
                Drawable packed = IconPack.icon(this, launch.getComponent());
                d = packed != null ? packed : ai.loadIcon(pm);
            } catch (PackageManager.NameNotFoundException ex) {
                recents.remove(pkg);
                continue;
            }

            LinearLayout item = new LinearLayout(this);
            item.setOrientation(LinearLayout.HORIZONTAL);
            item.setGravity(Gravity.CENTER_VERTICAL);
            item.setPadding(dp(6), dp(5), dp(10), dp(5));
            item.setTag(pkg);
            GradientDrawable ibg = new GradientDrawable();
            ibg.setColor(0x00000000);
            ibg.setCornerRadius(dp(12));
            item.setBackground(ibg);
            item.setOnClickListener(this::launchItem);
            item.setOnLongClickListener(v -> { // dlouhý stisk = odebrat ze seznamu
                recents.remove(pkg);
                Prefs.setRecents(prefs, recents);
                haptic(v);
                v.setVisibility(View.GONE);
                items.remove(v);
                return true;
            });

            ImageView iv = new ImageView(this);
            iv.setImageDrawable(d);
            item.addView(iv, new LinearLayout.LayoutParams(icon, icon));

            TextView tv = label(name, 14);
            tv.setMaxWidth(dp(170));
            tv.setPadding(dp(10), 0, 0, 0);
            item.addView(tv, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));

            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    dp(220), ViewGroup.LayoutParams.WRAP_CONTENT);
            rows.add(item);
            item.setLayoutParams(lp);
            items.add(item);
        }
        return rows;
    }

    private View buildAppsFooter() {
        ImageView gear = new ImageView(this);
        gear.setImageResource(R.drawable.ic_settings);
        gear.setColorFilter(TEXT_DIM);
        gear.setPadding(dp(6), dp(6), dp(6), dp(6));
        gear.setOnClickListener(v -> openSettings());
        gear.setLayoutParams(new LinearLayout.LayoutParams(dp(36), dp(36)));
        return gear;
    }

    private View buildRecentFooter() {
        LinearLayout f = new LinearLayout(this);
        f.setOrientation(LinearLayout.HORIZONTAL);
        f.setGravity(Gravity.CENTER_VERTICAL);
        TextView sys = footerButton("Přehled systému", v -> {
            hidePanel(false);
            performGlobalAction(GLOBAL_ACTION_RECENTS);
        });
        TextView clear = footerButton("Vymazat", v -> {
            recents.clear();
            Prefs.setRecents(prefs, recents);
            hidePanel(true);
        });
        f.addView(sys);
        f.addView(clear);
        return f;
    }

    private TextView footerButton(String s, View.OnClickListener l) {
        TextView t = label(s, 12);
        t.setTextColor(TEXT_DIM);
        t.setPadding(dp(10), dp(6), dp(10), dp(6));
        t.setOnClickListener(l);
        return t;
    }

    private TextView label(CharSequence s, int sp) {
        TextView tv = new TextView(this);
        tv.setText(s);
        tv.setTextColor(TEXT);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, sp);
        tv.setSingleLine(true);
        tv.setEllipsize(TextUtils.TruncateAt.END);
        tv.setShadowLayer(dp(3), 0, dp(1), 0xCC000000); // čitelnost na průhledném panelu
        return tv;
    }

    private void hidePanel(boolean animate) {
        if (!panelShown) return;
        panelShown = false;
        hovered = null;
        items.clear();
        final View root = panelRoot;
        final View p = panel;
        panelRoot = null;
        panel = null;
        if (handle != null) handle.setAlpha(1f);
        if (root == null) return;
        if (animate && p != null) {
            p.animate().translationX(p.getWidth()).setDuration(140).start();
            root.animate().alpha(0f).setDuration(140).withEndAction(() -> removeSafe(root)).start();
        } else {
            removeSafe(root);
        }
    }

    private void setHovered(View v) {
        if (v == hovered) return;
        if (hovered != null) unhighlight(hovered);
        hovered = v;
        if (v != null) {
            if (panelMode == MODE_APPS) {
                v.animate().scaleX(1.15f).scaleY(1.15f).setDuration(90).start();
            } else if (v.getBackground() instanceof GradientDrawable) {
                ((GradientDrawable) v.getBackground()).setColor(ROW_PRESSED);
            }
            haptic(v);
        }
    }

    private void unhighlight(View v) {
        v.animate().scaleX(1f).scaleY(1f).setDuration(90).start();
        if (v.getBackground() instanceof GradientDrawable && panelMode == MODE_RECENT) {
            ((GradientDrawable) v.getBackground()).setColor(0x00000000);
        }
    }

    private View itemAt(float x, float y) {
        int[] loc = new int[2];
        for (View it : items) {
            if (it.getVisibility() != View.VISIBLE) continue;
            it.getLocationOnScreen(loc);
            if (x >= loc[0] && x < loc[0] + it.getWidth()
                    && y >= loc[1] && y < loc[1] + it.getHeight()) {
                return it;
            }
        }
        return null;
    }

    private void launchItem(View it) {
        Object tag = it.getTag();
        hidePanel(false);
        if (tag instanceof ComponentName) {
            ComponentName cn = (ComponentName) tag;
            Intent i = new Intent(Intent.ACTION_MAIN)
                    .addCategory(Intent.CATEGORY_LAUNCHER)
                    .setComponent(cn)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED);
            if (startSafe(i)) return;
            launchPackage(cn.getPackageName());
        } else if (tag instanceof String) {
            launchPackage((String) tag);
        }
    }

    /** Spuštění přes launcher intent: běžící aplikace se jen přepne do popředí. */
    private void launchPackage(String pkg) {
        Intent i = getPackageManager().getLaunchIntentForPackage(pkg);
        if (i == null) return;
        i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED);
        startSafe(i);
    }

    private void openSettings() {
        hidePanel(false);
        startSafe(new Intent(this, SettingsActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
    }

    // ---------------------------------------------------------------- pomocné

    private boolean startSafe(Intent i) {
        try {
            startActivity(i);
            return true;
        } catch (RuntimeException ex) {
            return false;
        }
    }

    private void haptic(View v) {
        if (v != null && Prefs.haptic(prefs)) {
            v.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY);
        }
    }

    @SuppressWarnings("deprecation")
    private Point screenSize() {
        Point p = new Point();
        DisplayManager dm = (DisplayManager) getSystemService(DISPLAY_SERVICE);
        Display d = dm != null ? dm.getDisplay(Display.DEFAULT_DISPLAY) : null;
        if (d != null) d.getRealSize(p);
        if (p.x == 0 || p.y == 0) {
            p.x = getResources().getDisplayMetrics().widthPixels;
            p.y = getResources().getDisplayMetrics().heightPixels;
        }
        return p;
    }

    private void removeSafe(View v) {
        try {
            if (v.isAttachedToWindow()) wm.removeViewImmediate(v);
        } catch (RuntimeException ignored) {}
    }

    private int dp(float v) {
        return Math.round(v * getResources().getDisplayMetrics().density);
    }
}
