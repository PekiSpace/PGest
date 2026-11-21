package cz.peki.gestures;

import android.accessibilityservice.AccessibilityService;
import android.content.ComponentName;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.ActivityInfo;
import android.content.pm.PackageManager;
import android.content.res.Configuration;
import android.graphics.PixelFormat;
import android.graphics.Point;
import android.graphics.Rect;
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
import android.view.WindowManager;
import android.view.accessibility.AccessibilityEvent;
import android.view.animation.DecelerateInterpolator;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * Úchyt na pravém okraji obrazovky. Tažením po úchytu dolů se vysune panel
 * s vybranými aplikacemi ve dvou sloupcích. Aplikaci jde spustit klepnutím, nebo rovnou dotažením prstu
 * na její ikonu a puštěním.
 */
public class EdgeService extends AccessibilityService
        implements SharedPreferences.OnSharedPreferenceChangeListener {

    /** Pozadí panelu: 30 % krytí (70 % průhledné). */
    private static final int PANEL_BG = 0x4D181B20;
    private static final int DIM_BG = 0x66000000;
    private static final int TEXT = 0xFFFFFFFF;
    private static final int TEXT_DIM = 0xFF8C939C;

    private WindowManager wm;
    private SharedPreferences prefs;

    private View handle;
    private WindowManager.LayoutParams handleLp;

    private FrameLayout panelRoot;
    private LinearLayout panel;
    private final List<View> items = new ArrayList<>();
    private boolean panelShown;
    private View hovered;

    private float downX, downY;

    @Override
    protected void onServiceConnected() {
        super.onServiceConnected();
        wm = (WindowManager) getSystemService(WINDOW_SERVICE);
        prefs = Prefs.get(this);
        prefs.registerOnSharedPreferenceChangeListener(this);
        updateHandle();
    }

    @Override
    public void onAccessibilityEvent(AccessibilityEvent event) {
        // Obsah obrazovky se nečte.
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
        hidePanel(false);
        updateHandle();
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

        // Ať systémové gesto Zpět nesebere tah z úchytu (systém to omezuje na ~200 dp výšky).
        if (Build.VERSION.SDK_INT >= 29) {
            handle.setSystemGestureExclusionRects(
                    Collections.singletonList(new Rect(0, 0, w, h)));
        }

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
                    if (dy > dp(14) && dy > dx) {
                        showPanel();
                        haptic(handle);
                    }
                } else {
                    trackHover(x, y);
                }
                return true;
            case MotionEvent.ACTION_UP:
                if (panelShown) {
                    View it = itemAt(x, y);
                    if (it != null) launch((ComponentName) it.getTag());
                    else setHovered(null);
                }
                return true;
            case MotionEvent.ACTION_CANCEL:
                if (panelShown) setHovered(null);
                return true;
        }
        return false;
    }

    // ---------------------------------------------------------------- panel

    private void showPanel() {
        if (panelShown || wm == null) return;
        panelShown = true;
        if (handle != null) handle.setAlpha(0f);

        Point screen = screenSize();
        int icon = dp(Prefs.iconSize(prefs));
        boolean labels = Prefs.labels(prefs);
        PackageManager pm = getPackageManager();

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
            item.setOnClickListener(v -> launch((ComponentName) v.getTag()));

            ImageView iv = new ImageView(this);
            iv.setImageDrawable(ai.loadIcon(pm));
            item.addView(iv, new LinearLayout.LayoutParams(icon, icon));

            if (labels) {
                TextView tv = new TextView(this);
                tv.setText(ai.loadLabel(pm));
                tv.setTextColor(TEXT);
                tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
                tv.setSingleLine(true);
                tv.setEllipsize(TextUtils.TruncateAt.END);
                tv.setGravity(Gravity.CENTER_HORIZONTAL);
                tv.setShadowLayer(dp(3), 0, dp(1), 0xCC000000); // čitelnost na průhledném panelu
                LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(
                        itemW, ViewGroup.LayoutParams.WRAP_CONTENT);
                tlp.topMargin = dp(3);
                item.addView(tv, tlp);
            }

            // dva sloupce vedle sebe, plní se po řádcích zleva doprava
            if (items.size() % 2 == 0) {
                row = new LinearLayout(this);
                row.setOrientation(LinearLayout.HORIZONTAL);
                list.addView(row);
            }
            row.addView(item, new LinearLayout.LayoutParams(
                    itemW, ViewGroup.LayoutParams.WRAP_CONTENT));
            items.add(item);
        }

        if (items.isEmpty()) {
            TextView empty = new TextView(this);
            empty.setText("Žádné aplikace.\nPřidej je\nv nastavení.");
            empty.setTextColor(TEXT_DIM);
            empty.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
            empty.setGravity(Gravity.CENTER);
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

        View divider = new View(this);
        divider.setBackgroundColor(0x33FFFFFF);
        LinearLayout.LayoutParams dlp = new LinearLayout.LayoutParams(icon * 2, dp(1));
        dlp.topMargin = dp(6);
        dlp.bottomMargin = dp(6);
        panel.addView(divider, dlp);

        ImageView gear = new ImageView(this);
        gear.setImageResource(R.drawable.ic_settings);
        gear.setColorFilter(TEXT_DIM);
        gear.setPadding(dp(6), dp(6), dp(6), dp(6));
        gear.setOnClickListener(v -> {
            hidePanel(false);
            Intent i = new Intent(this, SettingsActivity.class)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            try {
                startActivity(i);
            } catch (RuntimeException ignored) {}
        });
        panel.addView(gear, new LinearLayout.LayoutParams(dp(36), dp(36)));

        FrameLayout.LayoutParams plp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.END | Gravity.CENTER_VERTICAL);
        panelRoot.addView(panel, plp);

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
            panelShown = false;
            if (handle != null) handle.setAlpha(1f);
            return;
        }
        panelRoot.requestFocus();

        panelRoot.setAlpha(0f);
        panelRoot.animate().alpha(1f).setDuration(150).start();
        panel.setTranslationX(dp(160));
        panel.animate().translationX(0f).setDuration(180)
                .setInterpolator(new DecelerateInterpolator()).start();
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
        if (animate) {
            p.animate().translationX(p.getWidth()).setDuration(140).start();
            root.animate().alpha(0f).setDuration(140).withEndAction(() -> removeSafe(root)).start();
        } else {
            removeSafe(root);
        }
    }

    private void trackHover(float x, float y) {
        setHovered(itemAt(x, y));
    }

    private void setHovered(View v) {
        if (v == hovered) return;
        if (hovered != null) hovered.animate().scaleX(1f).scaleY(1f).setDuration(90).start();
        hovered = v;
        if (v != null) {
            v.animate().scaleX(1.15f).scaleY(1.15f).setDuration(90).start();
            haptic(v);
        }
    }

    private View itemAt(float x, float y) {
        int[] loc = new int[2];
        for (View it : items) {
            it.getLocationOnScreen(loc);
            if (x >= loc[0] && x < loc[0] + it.getWidth()
                    && y >= loc[1] && y < loc[1] + it.getHeight()) {
                return it;
            }
        }
        return null;
    }

    private void launch(ComponentName cn) {
        hidePanel(false);
        if (cn == null) return;
        Intent i = new Intent(Intent.ACTION_MAIN)
                .addCategory(Intent.CATEGORY_LAUNCHER)
                .setComponent(cn)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED);
        try {
            startActivity(i);
        } catch (RuntimeException ex) {
            Intent alt = getPackageManager().getLaunchIntentForPackage(cn.getPackageName());
            if (alt != null) {
                try {
                    startActivity(alt.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
                } catch (RuntimeException ignored) {}
            }
        }
    }

    // ---------------------------------------------------------------- pomocné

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
