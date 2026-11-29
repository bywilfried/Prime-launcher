package com.android.launcher3.model;

import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.util.AtomicFile;
import android.util.Log;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import com.android.launcher3.model.data.ItemInfo;

/** Opt-in bounded local trace. Never records URLs, titles or raw intents. */
public final class PrimeWebDiagnostic {
    private PrimeWebDiagnostic() {}
    private static SharedPreferences prefs(Context c) {
        return c.getSharedPreferences("prime_web_diagnostic", Context.MODE_PRIVATE);
    }
    public static boolean enabled(Context c) { return prefs(c).getBoolean("enabled", false); }
    private static AtomicFile journal(Context c) {
        return new AtomicFile(new File(c.getApplicationContext().getNoBackupFilesDir(),
                "prime-web-diagnostic.log"));
    }
    public static synchronized void setEnabled(Context c, boolean enabled) {
        prefs(c).edit().putBoolean("enabled", enabled).commit();
        if (enabled) event(c, "capture-enabled");
    }
    public static synchronized String dump(Context c) {
        AtomicFile file = journal(c);
        try {
            return new String(file.readFully(), StandardCharsets.UTF_8);
        } catch (java.io.FileNotFoundException e) {
            return prefs(c).getString("log", "");
        } catch (IOException e) {
            return "Journal read error: " + e.getClass().getSimpleName();
        }
    }
    public static synchronized void clear(Context c) {
        journal(c).delete();
        prefs(c).edit().remove("log").commit();
        event(c, "journal-cleared");
    }
    public static synchronized void event(Context c, String event) {
        if (!enabled(c)) return;
        String log = dump(c) + System.currentTimeMillis() + " pid="
                + android.os.Process.myPid() + " " + event + "\n";
        if (log.length() > 48000) {
            int cut = log.indexOf('\n', log.length() - 48000);
            log = log.substring(cut + 1);
        }
        AtomicFile file = journal(c);
        FileOutputStream stream = null;
        try {
            stream = file.startWrite();
            stream.write(log.getBytes(StandardCharsets.UTF_8));
            file.finishWrite(stream);
        } catch (IOException e) {
            if (stream != null) file.failWrite(stream);
            Log.w("PrimeWebDiagnostic", "Journal write failed", e);
        }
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
        event(c, event + " id=" + id + " type=" + type
                + " https=" + web + " virtual=" + virtual
                + " view=" + (intent != null && Intent.ACTION_VIEW.equals(intent.getAction()))
                + " component=" + (intent != null && intent.getComponent() != null));
    }
}
