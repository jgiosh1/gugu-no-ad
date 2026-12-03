package com.tapstudio.tapa11y;

import android.content.Context;
import android.content.SharedPreferences;

import java.util.ArrayList;
import java.util.List;

/**
 * 关键字配置：只有一组词，不分短剧/直播/游戏。
 *
 * 只要屏幕里出现任意一个词，就执行同一个动作（默认上滑）。
 * 这样用户不用先想"我现在是哪一类场景"，也不用在三种模式之间切换。
 */
public final class KeywordStore {

    private static final String PREF = "tapa11y_kw";
    private static final String K_ALL = "all";

    /** 默认词：把短剧、直播、游戏三类词合并去重后的一组 */
    public static final String DEF_ALL =
            "跳过广告,跳过,关闭广告,下一集,继续观看,立即播放,重播,下一章,解锁下一集,"
            + "进入直播间,进入直播,正在直播,去看看,点击进入,"
            + "进入游戏,开始游戏,立即进入,开始对局,去游戏";

    private KeywordStore() {
    }

    public static String raw(Context c) {
        SharedPreferences p = prefs(c);
        String v = p.getString(K_ALL, null);
        if (v != null) return v;
        // 从 v1.7 升级：把旧的三组词合并成一组，不丢用户改过的词
        StringBuilder sb = new StringBuilder();
        for (String legacy : new String[]{"drama", "live", "game"}) {
            String s = p.getString(legacy, null);
            if (s != null && !s.trim().isEmpty()) {
                if (sb.length() > 0) sb.append(',');
                sb.append(s.trim());
            }
        }
        v = sb.length() > 0 ? dedup(sb.toString()) : DEF_ALL;
        p.edit().putString(K_ALL, v).apply();
        return v;
    }

    public static void save(Context c, String csv) {
        String v = csv == null ? "" : dedup(csv);
        prefs(c).edit().putString(K_ALL, v).apply();
    }

    public static void reset(Context c) {
        prefs(c).edit().putString(K_ALL, DEF_ALL).apply();
    }

    public static String[] list(Context c) {
        String csv = raw(c);
        if (csv == null || csv.trim().isEmpty()) return new String[0];
        String[] parts = csv.split("[,，、\\s]+");
        List<String> out = new ArrayList<>();
        for (String p : parts) {
            if (p != null && !p.trim().isEmpty() && !out.contains(p.trim())) out.add(p.trim());
        }
        return out.toArray(new String[0]);
    }

    /** 给界面显示用：把数组拼成"a / b / c" */
    public static String pretty(Context c) {
        String[] arr = list(c);
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < arr.length; i++) {
            if (i > 0) sb.append(" / ");
            sb.append(arr[i]);
        }
        return sb.length() == 0 ? "(空)" : sb.toString();
    }

    public static int count(Context c) {
        return list(c).length;
    }

    private static String dedup(String csv) {
        String[] parts = csv.split("[,，、\\s]+");
        StringBuilder sb = new StringBuilder();
        List<String> seen = new ArrayList<>();
        for (String p : parts) {
            if (p == null) continue;
            String t = p.trim();
            if (t.isEmpty() || seen.contains(t)) continue;
            seen.add(t);
            if (sb.length() > 0) sb.append(',');
            sb.append(t);
        }
        return sb.toString();
    }

    private static SharedPreferences prefs(Context c) {
        return c.getApplicationContext().getSharedPreferences(PREF, Context.MODE_PRIVATE);
    }
}
