package com.tapstudio.tapa11y;

import android.view.accessibility.AccessibilityNodeInfo;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;

/**
 * 播放页结构探测（纯无障碍，不截屏、不 OCR）。
 *
 * 实测结论（红果短剧 com.phoenix.read）：
 *   正片页：读到 30~40 条文字（含"第59集""选集""1.25x"），
 *           并且节点树里有播放器标志 viewId：
 *             - ttlive_player_render_view（播放器渲染层）
 *             - fw0（播放器容器）
 *   广告页：广告画面是视频/图片像素，文字一条都读不到（只有金币挂件"立即领取"），
 *           而且上面两个播放器 viewId 都不存在。
 *
 * 修正（实测）：直播间类广告仍然带有 fw0 / ttlive_player_render_view，
 * 因此播放器 viewId 不能作为"正片"依据，唯一稳定判据是"第N集"这行文字：
 *   正片 → 有"第N集"；广告页（猜歌、直播间带货等）→ 没有"第N集"。
 * 所以"是不是广告页"= 曾经是正片，现在读不到"第N集"。
 */
public final class PlayerProbe {

    /** "第59集""第 12 集" */
    private static final Pattern EPISODE = Pattern.compile("第\\s*\\d+\\s*集");

    /** 长按倍速时的角标：2X / 3X / 2.0X（排除选集面板里 1.25x 这类小倍速选项） */
    private static final Pattern SPEED_X =
            Pattern.compile("(?:^|[^0-9.])[2-9](?:\\.0+)?\\s*[xX](?:$|[^0-9a-zA-Z])");

    /** 长按加速的文案 */
    private static final String[] SPEED_WORDS = {
            "加速播放", "长按加速", "快进中", "倍速播放", "倍速中", "2倍速", "三倍速"};

    /** 正片页才有的播放器节点 id（后缀匹配，兼容不同前缀） */
    private static final String[] PLAYER_IDS = {
            "ttlive_player_render_view",
            "fw0"
    };

    public static class Result {
        public int nodeCount;
        public int textCount;
        /** 命中的播放器标志 id，null = 没有（疑似广告页） */
        public String playerId;
        /** 是否读到并**真的显示在屏幕上**的"第N集" */
        public boolean episodeText;
        /** 树里还有"第N集"但被广告盖住/不可见（广告页的典型特征） */
        public boolean episodeHidden;
        /** 屏幕上出现倍速提示：说明在正片里长按加速，不是广告 */
        public boolean speedHint;
        /** 前几条文字，便于日志核对 */
        public String firstTexts = "";

        /** 只认"第N集"：广告页也会挂着播放器 viewId，靠 id 判会把广告当成正片 */
        public boolean isPlayback() {
            return episodeText || speedHint;
        }

        public String summary() {
            return "节点 " + nodeCount + " / 文字 " + textCount
                    + " / 播放器标志 " + (playerId == null ? "无" : playerId)
                    + " / 第N集 " + (episodeText ? "有" : (episodeHidden ? "被盖住" : "无"))
                    + " / 倍速 " + (speedHint ? "有" : "无");
        }
    }

    private PlayerProbe() {
    }

    public static Result scan(AccessibilityNodeInfo root) {
        Result r = new Result();
        if (root == null) return r;
        List<String> texts = new ArrayList<>();
        walk(root, 0, r, texts);
        r.textCount = texts.size();
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < texts.size() && i < 6; i++) {
            if (i > 0) sb.append(" | ");
            sb.append(texts.get(i));
        }
        r.firstTexts = sb.toString();
        return r;
    }

    private static void walk(AccessibilityNodeInfo n, int depth, Result r, List<String> texts) {
        if (n == null || depth > 40) return;
        r.nodeCount++;

        if (r.playerId == null) {
            try {
                String id = n.getViewIdResourceName();
                if (id != null) {
                    for (String p : PLAYER_IDS) {
                        if (id.endsWith(p) || id.endsWith(":id/" + p)) {
                            r.playerId = p;
                            break;
                        }
                    }
                }
            } catch (Throwable ignore) {
            }
        }

        CharSequence t = null;
        try {
            t = n.getText();
        } catch (Throwable ignore) {
        }
        if (t == null || t.length() == 0) {
            try {
                t = n.getContentDescription();
            } catch (Throwable ignore) {
            }
        }
        if (t != null && t.length() > 0) {
            String s = t.toString().trim();
            if (!s.isEmpty()) {
                if (texts.size() < 40) texts.add(s);
                if (!r.speedHint && isSpeedHint(s) && isVisibleToUser(n)) r.speedHint = true;
                if (!r.episodeText && EPISODE.matcher(s).find()) {
                    // 只承认"用户真的看得见"的集数文字：广告盖在播放器上时，
                    // 底下的"第N集"还留在无障碍树里但 isVisibleToUser=false
                    if (isVisibleToUser(n)) r.episodeText = true;
                    else r.episodeHidden = true;
                }
            }
        }

        int c = 0;
        try {
            c = n.getChildCount();
        } catch (Throwable ignore) {
        }
        for (int i = 0; i < c; i++) {
            AccessibilityNodeInfo child = null;
            try {
                child = n.getChild(i);
            } catch (Throwable ignore) {
            }
            if (child != null) walk(child, depth + 1, r, texts);
        }
    }

    /** 这行文字是不是"长按二倍速"的提示 */
    private static boolean isSpeedHint(String s) {
        for (String w : SPEED_WORDS) {
            if (s.contains(w)) return true;
        }
        try {
            return SPEED_X.matcher(s).find();
        } catch (Throwable t) {
            return false;
        }
    }

    private static boolean isVisibleToUser(AccessibilityNodeInfo n) {
        try {
            return n.isVisibleToUser();
        } catch (Throwable t) {
            return true;
        }
    }

    /** 打到日志：给用户/开发者看这一轮到底判成了什么 */
    public static void dumpToLog(Result r, String tag) {
        LogBus.i("结构探测[" + tag + "]: " + r.summary());
        if (r.firstTexts != null && !r.firstTexts.isEmpty()) {
            LogBus.i("  读到: " + r.firstTexts);
        }
    }
}
