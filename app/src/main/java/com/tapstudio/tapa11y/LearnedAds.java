package com.tapstudio.tapa11y;

import android.content.Context;
import android.content.SharedPreferences;

import java.util.ArrayList;
import java.util.List;

/**
 * 广告版式库：用户遇到新广告版式时，在广告页点悬浮窗「识别屏幕」，
 * 把这一屏的"核心结构签名"（可见的大节点 id + 大画面尺寸）收进来。
 * 之后自动判定遇到同样的签名，就当广告上滑跳过。
 *
 * 签名只记结构，不记文字/广告主名字（每次广告内容都不一样）；
 * 收录时还会拒绝正片，避免把正片学成广告。
 * 每条可以带一句备注，主界面「广告版式库」卡片里能改备注、能删除。
 */
public final class LearnedAds {

    /** 一条收录记录 */
    public static final class Entry {
        public final String sig;
        public final String note;

        Entry(String sig, String note) {
            this.sig = sig;
            this.note = note == null ? "" : note;
        }
    }

    /** 内置版式（代码里写死的判据，不属于用户收录，列表里也要列出来让用户看得见） */
    public static final String[][] BUILTIN = {
            {"直播带货版式", "容器 #i5s / #ayh + 播放器 ttlive_player_render_view"},
            {"竖屏素材版式", "容器 #dqs + 608x1080 小画面（竖屏素材嵌在横屏里）"},
            {"「广告」角标版式", "屏幕右上角出现「广告」小角标"},
            {"落地页版式", "页面里出现 WebView"},
            {"倒计时 / 广告位", "读到 6s 倒计时或「立即下载 / 了解更多」类按钮"},
    };

    private static final String PREF = "gugu_learned_ads";
    private static final String KEY = "items";
    private static final String F1 = "\u0001";
    private static final String F2 = "\u0002";

    private LearnedAds() {
    }

    public static List<Entry> list(Context c) {
        List<Entry> out = new ArrayList<>();
        if (c == null) return out;
        String raw = null;
        try {
            SharedPreferences sp = c.getSharedPreferences(PREF, Context.MODE_PRIVATE);
            raw = sp.getString(KEY, null);
            if (raw == null) {
                // 兼容 v9.3.0 之前的纯签名集合
                java.util.Set<String> old = sp.getStringSet("sigs", null);
                if (old != null) {
                    for (String s : old) out.add(new Entry(s, "手动收录"));
                }
            }
        } catch (Throwable ignore) {
        }
        if (raw != null) {
            for (String line : raw.split(F2)) {
                if (line.isEmpty()) continue;
                String sig = line;
                String note = "";
                int i = line.indexOf(F1);
                if (i >= 0) {
                    sig = line.substring(0, i);
                    note = line.substring(i + 1);
                }
                if (!sig.isEmpty()) out.add(new Entry(sig, note));
            }
        }
        return out;
    }

    public static int size(Context c) {
        return list(c).size();
    }

    private static void save(Context c, List<Entry> items) {
        StringBuilder sb = new StringBuilder();
        for (Entry e : items) {
            if (sb.length() > 0) sb.append(F2);
            sb.append(e.sig).append(F1).append(e.note.replace(F1, " ").replace(F2, " "));
        }
        try {
            SharedPreferences sp = c.getSharedPreferences(PREF, Context.MODE_PRIVATE);
            sp.edit().putString(KEY, sb.toString()).remove("sigs").apply();
        } catch (Throwable ignore) {
        }
    }

    /** 收录一条签名；返回 true=新收录，false=已经有了或无效 */
    public static boolean add(Context c, String sig, String note) {
        if (sig == null || sig.isEmpty()) return false;
        List<Entry> items = list(c);
        for (Entry e : items) {
            if (sameLayout(e.sig, sig)) return false;
        }
        items.add(new Entry(sig, note));
        save(c, items);
        return true;
    }

    public static void remove(Context c, String sig) {
        List<Entry> items = list(c);
        int i = indexOf(items, sig);
        if (i >= 0) {
            items.remove(i);
            save(c, items);
        }
    }

    public static void setNote(Context c, String sig, String note) {
        List<Entry> items = list(c);
        int i = indexOf(items, sig);
        if (i >= 0) {
            items.set(i, new Entry(items.get(i).sig, note));
            save(c, items);
        }
    }

    public static void clear(Context c) {
        try {
            SharedPreferences sp = c.getSharedPreferences(PREF, Context.MODE_PRIVATE);
            sp.edit().remove(KEY).remove("sigs").apply();
        } catch (Throwable ignore) {
        }
    }

    private static int indexOf(List<Entry> items, String sig) {
        for (int i = 0; i < items.size(); i++) {
            if (items.get(i).sig.equals(sig)) return i;
        }
        return -1;
    }

    /**
     * 当前屏幕签名是否命中已收录的版式。
     * 严格：收录的每个特征都在当屏存在（允许当屏多出动态挂件）。
     * 宽松：版式 id 是混淆过的短串（#dqs / #i5s 这种），同一版式的新活动可能换 id，
     *      所以当收录特征 >=3 项时，只要命中 2 项以上且比例 >=60% 也算命中——
     *      这样即使 id 变了，画面尺寸这类稳定特征还能把它认出来。
     */
    public static String match(Context c, String cur) {
        if (cur == null || cur.isEmpty()) return null;
        for (Entry e : list(c)) {
            if (sameLayout(e.sig, cur)) return e.sig;
        }
        java.util.Set<String> have = new java.util.HashSet<>();
        for (String t : cur.split("\\|")) if (!t.isEmpty()) have.add(t);
        for (Entry e : list(c)) {
            int n = 0, hit = 0;
            for (String t : e.sig.split("\\|")) {
                if (t.isEmpty()) continue;
                n++;
                if (have.contains(t)) hit++;
            }
            if (n >= 3 && hit >= 2 && hit * 100 >= n * 60) return e.sig;
        }
        return null;
    }

    /** 命中的那一条记录（要给用户看备注时用）；没命中返回 null */
    public static Entry matchEntry(Context c, String cur) {
        String sig = match(c, cur);
        if (sig == null) return null;
        for (Entry e : list(c)) {
            if (e.sig.equals(sig)) return e;
        }
        return null;
    }

    public static boolean contains(Context c, String sig) {
        return match(c, sig) != null;
    }

    private static boolean sameLayout(String saved, String cur) {
        if (saved == null || saved.isEmpty() || cur == null || cur.isEmpty()) return false;
        java.util.Set<String> have = new java.util.HashSet<>();
        for (String t : cur.split("\\|")) if (!t.isEmpty()) have.add(t);
        for (String t : saved.split("\\|")) {
            if (!t.isEmpty() && !have.contains(t)) return false;
        }
        return true;
    }

    /** 给人看的版式摘要：id 加 #，画面尺寸原样，最多三条 */
    public static String pretty(String sig) {
        if (sig == null || sig.isEmpty()) return "空";
        StringBuilder sb = new StringBuilder();
        int n = 0;
        for (String t : sig.split("\\|")) {
            if (t.isEmpty()) continue;
            if (n++ > 0) sb.append(" · ");
            if (n > 3) {
                sb.append("…");
                break;
            }
            sb.append(t.startsWith("id:") ? "#" + t.substring(3) : t);
        }
        return sb.toString();
    }
}