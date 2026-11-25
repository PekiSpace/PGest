package cz.peki.gestures;

import android.content.ComponentName;
import android.content.Context;
import android.content.SharedPreferences;

import java.util.ArrayList;
import java.util.List;

/** Nastavení úchytu a panelu; vše jen lokálně v SharedPreferences. */
public final class Prefs {
    public static final String FILE = "gestures";

    public static final String ENABLED = "enabled";
    public static final String APPS = "apps";
    public static final String RECENTS = "recents";               // naposledy použité balíčky
    public static final String HANDLE_HEIGHT = "handle_height";   // % výšky obrazovky
    public static final String HANDLE_POS = "handle_pos";         // % – 0 nahoře, 100 dole
    public static final String HANDLE_WIDTH = "handle_width";     // dp
    public static final String HANDLE_ALPHA = "handle_alpha";     // % viditelnosti
    public static final String ICON_SIZE = "icon_size";           // dp
    public static final String ICON_PACK = "icon_pack";           // balíček ikon, "" = systémové
    public static final String LABELS = "labels";
    public static final String HAPTIC = "haptic";
    public static final String HIDE_LANDSCAPE = "hide_landscape";

    private Prefs() {}

    public static SharedPreferences get(Context c) {
        return c.getSharedPreferences(FILE, Context.MODE_PRIVATE);
    }

    public static boolean enabled(SharedPreferences p) { return p.getBoolean(ENABLED, true); }
    public static int handleHeight(SharedPreferences p) { return p.getInt(HANDLE_HEIGHT, 30); }
    public static int handlePos(SharedPreferences p) { return p.getInt(HANDLE_POS, 40); }
    public static int handleWidth(SharedPreferences p) { return p.getInt(HANDLE_WIDTH, 16); }
    public static int handleAlpha(SharedPreferences p) { return p.getInt(HANDLE_ALPHA, 35); }
    public static int iconSize(SharedPreferences p) { return p.getInt(ICON_SIZE, 46); }
    public static String iconPack(SharedPreferences p) { return p.getString(ICON_PACK, ""); }
    public static boolean labels(SharedPreferences p) { return p.getBoolean(LABELS, true); }
    public static boolean haptic(SharedPreferences p) { return p.getBoolean(HAPTIC, true); }
    public static boolean hideLandscape(SharedPreferences p) { return p.getBoolean(HIDE_LANDSCAPE, false); }

    /** Vybrané aplikace v pořadí, v jakém jsou v panelu. */
    public static List<ComponentName> apps(SharedPreferences p) {
        List<ComponentName> out = new ArrayList<>();
        for (String s : split(p.getString(APPS, ""))) {
            ComponentName cn = ComponentName.unflattenFromString(s);
            if (cn != null) out.add(cn);
        }
        return out;
    }

    public static void setApps(SharedPreferences p, List<ComponentName> apps) {
        List<String> l = new ArrayList<>();
        for (ComponentName cn : apps) l.add(cn.flattenToString());
        p.edit().putString(APPS, String.join(";", l)).apply();
    }

    /** Naposledy použité aplikace (názvy balíčků), nejnovější první. */
    public static List<String> recents(SharedPreferences p) {
        return split(p.getString(RECENTS, ""));
    }

    public static void setRecents(SharedPreferences p, List<String> pkgs) {
        p.edit().putString(RECENTS, String.join(";", pkgs)).apply();
    }

    private static List<String> split(String raw) {
        List<String> out = new ArrayList<>();
        if (raw == null || raw.isEmpty()) return out;
        for (String s : raw.split(";")) if (!s.isEmpty()) out.add(s);
        return out;
    }
}
