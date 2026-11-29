package com.android.launcher3.model;

import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import com.android.launcher3.model.data.ItemInfo;

/** Opt-in bounded local trace. Never records URLs, titles or raw intents. */
public final class PrimeWebDiagnostic {
    private PrimeWebDiagnostic() {}
    private static SharedPreferences prefs(Context c) {
        return c.getSharedPreferences("prime_web_diagnostic", Context.MODE_PRIVATE);
    }
    public static boolean enabled(Context c) { return prefs(c).getBoolean("enabled", false); }
    public static synchronized void setEnabled(Context c, boolean enabled) {
        prefs(c).edit().putBoolean("enabled", enabled).commit();
    }
    public static synchronized String dump(Context c) { return prefs(c).getString("log", ""); }
    public static synchronized void clear(Context c) { prefs(c).edit().remove("log").commit(); }
    public static synchronized void event(Context c, String event) {
        if (!enabled(c)) return;
        String log = dump(c) + System.currentTimeMillis() + " " + event + "\n";
        if (log.length() > 48000) {
            int cut = log.indexOf('\n', log.length() - 48000);
            log = log.substring(cut + 1);
        }
        prefs(c).edit().putString("log", log).commit();
    }
    public static void item(Context c, String event, ItemInfo item) {
        intent(c, event, item.id, item.itemType, item.getIntent());
    }
    public static void intent(Context c, String event, int id, int type, Intent intent) {
        if (!enabled(c)) return;
        boolean web = intent != null && Intent.ACTION_VIEW.equals(intent.getAction())
                && intent.getData() != null && "https".equalsIgnoreCase(intent.getData().getScheme());
        boolean virtual = intent != null && intent.getComponent() != null
                && intent.getComponent().getClassName().contains(".prime.webapps.Web_");
        if (web || virtual) event(c, event + " id=" + id + " type=" + type
                + " https=" + web + " virtual=" + virtual);
    }
}
