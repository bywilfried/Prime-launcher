package com.android.launcher3.widget;

import android.content.Context;
import android.content.SharedPreferences;

import java.util.Arrays;

/** Shared margin range, pixel conversion and persistence used by layout and widget sizing. */
public final class PrimeWidgetMargins {
    public static final int INHERIT = Integer.MIN_VALUE;
    public static final int MIN_PERCENT = -100;
    public static final int MAX_PERCENT = 200;
    private static final String PREFERENCES = "prime_widget_margins";

    private PrimeWidgetMargins() { }

    public static int clampPercent(int percent) {
        return Math.max(MIN_PERCENT, Math.min(MAX_PERCENT, percent));
    }

    /** Preserve native positive scaling and use an explicit overflow reference for negatives. */
    public static int scaleInset(int nativeInset, int overflowInset, float factor) {
        float clamped = Math.max(-1f, Math.min(2f, factor));
        int base = clamped < 0f ? Math.max(nativeInset, overflowInset) : nativeInset;
        return Math.round(base * clamped);
    }

    public static int[] readOverrides(Context context, int widgetId) {
        int[] overrides = new int[4];
        Arrays.fill(overrides, INHERIT);
        if (widgetId <= 0) return overrides;
        SharedPreferences prefs = preferences(context);
        for (int i = 0; i < overrides.length; i++) {
            String key = key(widgetId, i);
            if (prefs.contains(key)) overrides[i] = clampPercent(prefs.getInt(key, 0));
        }
        return overrides;
    }

    public static void writeOverrides(Context context, int widgetId, int[] overrides) {
        if (widgetId <= 0 || overrides.length != 4) return;
        SharedPreferences.Editor editor = preferences(context).edit();
        for (int i = 0; i < overrides.length; i++) {
            String key = key(widgetId, i);
            if (overrides[i] == INHERIT) editor.remove(key);
            else editor.putInt(key, clampPercent(overrides[i]));
        }
        editor.apply();
    }

    public static void clearOverrides(Context context, int widgetId) {
        if (widgetId <= 0) return;
        int[] overrides = new int[4];
        Arrays.fill(overrides, INHERIT);
        writeOverrides(context, widgetId, overrides);
    }

    private static SharedPreferences preferences(Context context) {
        return context.getSharedPreferences(PREFERENCES, Context.MODE_PRIVATE);
    }

    private static String key(int widgetId, int side) {
        // Keep the existing per-side factor keys; older signed offsets used different keys.
        return widgetId + "_factor_" + side;
    }
}
