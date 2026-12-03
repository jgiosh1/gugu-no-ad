package com.tapstudio.tapa11y;

import android.content.Context;
import android.content.SharedPreferences;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

/** 今日判定/上滑次数，按自然日归零 */
public final class DailyCounters {

    private static final String PREF = "daily_counters";

    private DailyCounters() {
    }

    private static String key(String name) {
        return name + "_" + new SimpleDateFormat("yyyyMMdd", Locale.CHINA).format(new Date());
    }

    public static void bump(Context c, String name) {
        if (c == null) return;
        try {
            SharedPreferences p = c.getApplicationContext()
                    .getSharedPreferences(PREF, Context.MODE_PRIVATE);
            String k = key(name);
            p.edit().putInt(k, p.getInt(k, 0) + 1).apply();
        } catch (Throwable ignore) {
        }
    }

    public static int get(Context c, String name) {
        if (c == null) return 0;
        try {
            return c.getApplicationContext()
                    .getSharedPreferences(PREF, Context.MODE_PRIVATE).getInt(key(name), 0);
        } catch (Throwable t) {
            return 0;
        }
    }
}
