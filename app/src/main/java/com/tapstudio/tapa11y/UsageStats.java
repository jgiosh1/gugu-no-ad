package com.tapstudio.tapa11y;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.Process;
import android.os.SystemClock;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

/**
 * 本软件的今日用量统计：
 *  · 运行时长：无障碍服务处于连接状态的累计时间（跨天自动归零）
 *  · 耗电量：通过 Shizuku 读 dumpsys batterystats 里本应用 uid 的估算值
 */
public final class UsageStats {

    private static final String PREF = "usage_stats";
    private static long sessionStart = 0L;

    private static String cachedPower = null;
    private static String cachedSys = null;
    private static long cachedAt = 0L;
    private static boolean powerRunning = false;

    private UsageStats() {
    }

    private static String key() {
        return new SimpleDateFormat("yyyyMMdd", Locale.CHINA).format(new Date());
    }

    private static SharedPreferences sp(Context c) {
        return c.getApplicationContext().getSharedPreferences(PREF, Context.MODE_PRIVATE);
    }

    /** 服务连上时开始计时 */
    public static void onServiceConnected(Context c) {
        sessionStart = SystemClock.elapsedRealtime();
        LogBus.i("[统计] 开始计时");
    }

    /** 把当前这段会话的时间结算落盘 */
    public static void flush(Context c) {
        if (sessionStart <= 0) return;
        long now = SystemClock.elapsedRealtime();
        long delta = now - sessionStart;
        if (delta <= 0) return;
        sessionStart = now;
        SharedPreferences p = sp(c);
        String k = key();
        p.edit().putLong(k, p.getLong(k, 0L) + delta).apply();
    }

    public static void onServiceDestroy(Context c) {
        flush(c);
        sessionStart = 0L;
    }

    /** 今天累计运行的毫秒数（含当前这段还没落盘的时间） */
    public static long todayMs(Context c) {
        long base = sp(c).getLong(key(), 0L);
        if (sessionStart > 0) {
            base += Math.max(0L, SystemClock.elapsedRealtime() - sessionStart);
        }
        return base;
    }

    public static String durationText(Context c) {
        long ms = todayMs(c);
        long sec = ms / 1000L;
        long h = sec / 3600L;
        long m = (sec % 3600L) / 60L;
        if (h > 0) return h + " 小时 " + m + " 分";
        if (m > 0) return m + " 分 " + (sec % 60L) + " 秒";
        return sec + " 秒";
    }

    /** 上次读到的耗电值（没有就是 null） */
    public static String cachedPowerText() {
        return cachedPower;
    }

    /**
     * 通过 Shizuku 读一次耗电估算值。
     * 读不到就返回 null，界面上显示"—"，不影响其它功能。
     */
    public static void refreshPower(final Context c, final Runnable onDone) {
        refreshPower(c, false, onDone);
    }

    /**
     * 通过 Shizuku 读一次耗电估算值（读系统 batterystats 的账本）。
     * force=true 时忽略 60 秒缓存。
     */
    public static void refreshPower(final Context c, final boolean force, final Runnable onDone) {
        if (powerRunning) {
            if (onDone != null) onDone.run();
            return;
        }
        if (!force && System.currentTimeMillis() - cachedAt < 60_000L && cachedPower != null) {
            if (onDone != null) onDone.run();
            return;
        }
        if (!ShizukuShell.ready()) {
            cachedPower = null;
            if (onDone != null) onDone.run();
            return;
        }
        powerRunning = true;
        new Thread(new Runnable() {
            @Override
            public void run() {
                try {
                    String pkg = c.getPackageName();
                    // 只抓与本应用相关的行：UID 时间统计 + Proc CPU 时间 + 可能的 mAh 行
                    String seg = ShizukuShell.exec(
                            "dumpsys batterystats --charged | grep -i 'tapstudio' | head -40",
                            20000L);
                    LogBus.i("[统计] 抓取长度=" + (seg == null ? 0 : seg.length())
                            + " 片段=" + head(seg, 400));
                    cachedPower = parseMah(seg);
                    cachedSys = parseSystem(seg);
                    cachedAt = System.currentTimeMillis();
                    LogBus.i("[统计] 结果 耗电=" + cachedPower + " 系统=" + cachedSys);
                } catch (Throwable t) {
                    LogBus.w("[统计] 耗电读取失败: " + t);
                } finally {
                    powerRunning = false;
                }
                if (onDone != null) {
                    new android.os.Handler(android.os.Looper.getMainLooper()).post(onDone);
                }
            }
        }).start();
    }

    private static String head(String s, int n) {
        if (s == null) return "null";
        String t = s.replace('\n', '|');
        return t.length() <= n ? t : t.substring(0, n) + "…";
    }

    /** 从 dumpsys 文本里抓本 uid 的估算 mAh */
    private static String parseMah(String out) {
        if (out == null || out.isEmpty()) return null;
        int uid = Process.myUid();
        long appId = uid - 10000L;
        String want = "u0a" + appId;
        StringBuilder diag = new StringBuilder();
        for (String raw : out.split("\n")) {
            String line = raw.trim();
            String low = line.toLowerCase(Locale.US);
            if (!low.contains("u0a")) continue;
            // 时间统计行（UID u0a333: 429 fg: 194 ...）里的数字是分钟，跳过
            if (low.contains("fg:") || low.contains(" bg:")) continue;
            if (diag.length() < 320) {
                diag.append(line.length() > 70 ? line.substring(0, 70) : line).append(" | ");
            }
            if (!low.contains(want)) continue;
            int colon = line.indexOf(':');
            if (colon < 0) continue;
            String num = firstNumber(line.substring(colon + 1));
            if (num != null) return num;
        }
        if (diag.length() > 0) LogBus.i("[统计] 段内含 u0a 的行: " + diag);
        return null;
    }

    /** 解析 UID 行里的前台/后台时长，以及 Proc 行的 CPU 时间 */
    private static String parseSystem(String seg) {
        if (seg == null) return null;
        String fg = null, bg = null, cpu = null;
        for (String raw : seg.split("\n")) {
            String line = raw.trim();
            String low = line.toLowerCase(Locale.US);
            if (low.contains("uid u0a") || low.contains("uid u")) {
                if (fg == null) fg = group(line, "fg:\\s*[\\d.]+\\s*\\(([^)]+)\\)");
                if (bg == null) bg = group(line, "bg:\\s*[\\d.]+\\s*\\(([^)]+)\\)");
            }
            if (cpu == null && low.contains("proc ") && low.contains("tapstudio")) {
                int eq = line.lastIndexOf('=');
                if (eq > 0) cpu = line.substring(eq + 1).trim();
            }
        }
        StringBuilder sb = new StringBuilder();
        if (fg != null) sb.append("前台 ").append(shortDur(fg)).append(" · ");
        if (bg != null) sb.append("后台 ").append(shortDur(bg)).append(" · ");
        if (cpu != null) sb.append("CPU ").append(cpu);
        String out = sb.toString().trim();
        if (out.endsWith("·")) out = out.substring(0, out.length() - 1).trim();
        return out.isEmpty() ? null : out;
    }

    private static String group(String line, String regex) {
        try {
            java.util.regex.Matcher m = java.util.regex.Pattern
                    .compile(regex, java.util.regex.Pattern.CASE_INSENSITIVE).matcher(line);
            return m.find() ? m.group(1).trim() : null;
        } catch (Throwable t) {
            return null;
        }
    }

    /** "2h 40m 30s 54ms" → "2 小时 40 分" */
    private static String shortDur(String s) {
        int h = numBefore(s, "h");
        int m = numBefore(s, "m");
        int sec = numBefore(s, "s");
        if (h > 0) return h + " 小时 " + m + " 分";
        if (m > 0) return m + " 分";
        return sec + " 秒";
    }

    private static int numBefore(String s, String unit) {
        try {
            java.util.regex.Matcher m = java.util.regex.Pattern
                    .compile("(\\d+)" + unit + "(?![a-z])").matcher(s);
            return m.find() ? Integer.parseInt(m.group(1)) : 0;
        } catch (Throwable t) {
            return 0;
        }
    }

    public static String cachedSysText() {
        return cachedSys;
    }

    private static String firstNumber(String s) {
        int i = 0;
        while (i < s.length() && !(Character.isDigit(s.charAt(i)) || s.charAt(i) == '.')) i++;
        int j = i;
        while (j < s.length() && (Character.isDigit(s.charAt(j)) || s.charAt(j) == '.')) j++;
        if (j <= i) return null;
        return s.substring(i, j);
    }
}
