package cz.peki.gestures;

import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.content.res.Resources;
import android.content.res.XmlResourceParser;
import android.graphics.drawable.Drawable;

import org.xmlpull.v1.XmlPullParser;
import org.xmlpull.v1.XmlPullParserFactory;

import java.io.InputStream;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Balíček ikon ve standardním formátu (ADW / Nova / Apex): appfilter.xml mapuje
 * ComponentInfo{balíček/třída} na název drawable v balíčku ikon.
 * Aplikace, které balíček nepokrývá, mají svou původní ikonu.
 */
public final class IconPack {

    /** Akce, kterými se balíčky ikon hlásí launcherům. */
    static final String[] ACTIONS = {
            "org.adw.launcher.THEMES",
            "com.novalauncher.THEME",
            "com.teslacoilsw.launcher.THEME",
            "com.anddoes.launcher.THEME",
            "com.gau.go.launcherex.theme",
            "org.adw.launcher.icons.ACTION_PICK_ICON",
    };

    public final String pkg;
    private final Resources res;
    private final Map<String, String> byComponent = new HashMap<>();
    private final Map<String, String> byPackage = new HashMap<>();

    private IconPack(String pkg, Resources res) {
        this.pkg = pkg;
        this.res = res;
    }

    /** Nainstalované balíčky ikon: balíček → název, seřazené podle názvu. */
    public static Map<String, String> installed(Context c) {
        PackageManager pm = c.getPackageManager();
        Map<String, String> found = new HashMap<>();
        for (String a : ACTIONS) {
            for (ResolveInfo ri : pm.queryIntentActivities(new Intent(a), PackageManager.GET_META_DATA)) {
                if (ri.activityInfo == null) continue;
                String p = ri.activityInfo.packageName;
                if (found.containsKey(p)) continue;
                CharSequence label = ri.activityInfo.applicationInfo.loadLabel(pm);
                found.put(p, label != null ? label.toString() : p);
            }
        }
        List<Map.Entry<String, String>> list = new ArrayList<>(found.entrySet());
        java.text.Collator col = java.text.Collator.getInstance();
        list.sort((x, y) -> col.compare(x.getValue(), y.getValue()));
        Map<String, String> out = new LinkedHashMap<>();
        for (Map.Entry<String, String> e : list) out.put(e.getKey(), e.getValue());
        return out;
    }

    private static IconPack cached;
    private static String cachedPkg = "";

    /** Balíček ikon zvolený v nastavení (načtený jednou a držený v paměti). */
    public static synchronized IconPack current(Context c) {
        String p = Prefs.iconPack(Prefs.get(c));
        if (!p.equals(cachedPkg)) {
            cachedPkg = p;
            cached = load(c.getApplicationContext(), p);
        }
        return cached;
    }

    /** Ikona aktivity ze zvoleného balíčku ikon, nebo null (pak se použije původní). */
    public static Drawable icon(Context c, ComponentName cn) {
        IconPack ip = current(c);
        return ip != null ? ip.get(cn) : null;
    }

    /** Načte balíček ikon; null, když není nainstalovaný nebo nemá appfilter. */
    public static IconPack load(Context c, String pkg) {
        if (pkg == null || pkg.isEmpty()) return null;
        try {
            Resources res = c.getPackageManager().getResourcesForApplication(pkg);
            IconPack ip = new IconPack(pkg, res);
            if (!ip.parse()) return null;
            return ip;
        } catch (PackageManager.NameNotFoundException | RuntimeException e) {
            return null;
        }
    }

    private boolean parse() {
        XmlPullParser xp = null;
        InputStream in = null;
        try {
            int id = res.getIdentifier("appfilter", "xml", pkg);
            if (id != 0) {
                xp = res.getXml(id);
            } else {
                in = res.getAssets().open("appfilter.xml");
                XmlPullParserFactory f = XmlPullParserFactory.newInstance();
                xp = f.newPullParser();
                xp.setInput(in, "utf-8");
            }
            int ev = xp.getEventType();
            while (ev != XmlPullParser.END_DOCUMENT) {
                if (ev == XmlPullParser.START_TAG && "item".equals(xp.getName())) {
                    add(xp.getAttributeValue(null, "component"),
                            xp.getAttributeValue(null, "drawable"));
                }
                ev = xp.next();
            }
            return !byComponent.isEmpty();
        } catch (Exception e) {
            return !byComponent.isEmpty();
        } finally {
            if (xp instanceof XmlResourceParser) ((XmlResourceParser) xp).close();
            if (in != null) try { in.close(); } catch (Exception ignored) {}
        }
    }

    private void add(String component, String drawable) {
        if (component == null || drawable == null || drawable.isEmpty()) return;
        // ComponentInfo{balíček/třída}
        int a = component.indexOf('{'), b = component.lastIndexOf('}');
        if (a < 0 || b <= a) return;
        String inner = component.substring(a + 1, b);
        int slash = inner.indexOf('/');
        if (slash <= 0) return;
        String p = inner.substring(0, slash);
        String cls = inner.substring(slash + 1);
        if (cls.startsWith(".")) cls = p + cls;
        byComponent.put(p + "/" + cls, drawable);
        if (!byPackage.containsKey(p)) byPackage.put(p, drawable);
    }

    /** Ikona z balíčku pro danou aktivitu, nebo null, když ji balíček nemá. */
    public Drawable get(ComponentName cn) {
        if (cn == null) return null;
        String name = byComponent.get(cn.getPackageName() + "/" + cn.getClassName());
        if (name == null) name = byPackage.get(cn.getPackageName());
        if (name == null) return null;
        try {
            int id = res.getIdentifier(name, "drawable", pkg);
            if (id == 0) id = res.getIdentifier(name, "mipmap", pkg);
            return id != 0 ? res.getDrawable(id, null) : null;
        } catch (RuntimeException e) {
            return null;
        }
    }
}
