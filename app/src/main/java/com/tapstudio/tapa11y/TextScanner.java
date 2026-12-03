package com.tapstudio.tapa11y;

import android.graphics.Rect;
import android.view.accessibility.AccessibilityNodeInfo;

import java.util.ArrayList;
import java.util.List;

/**
 * 屏幕文字识别（基于无障碍节点树）。
 *
 * 相比截图 + OCR，这种方式：
 *   优点：不需要模型、不联网、毫秒级、拿到的是"控件"而不是"像素"，点击更准（可定位到可点击父容器）
 *   局限：只能读到应用暴露给无障碍的文字；视频画面里的硬字幕、Canvas 绘制的文字读不到
 *
 * 对"进入直播间""开始游戏""下一集"这类按钮，节点树是最可靠的来源。
 */
public final class TextScanner {

    public static class Hit {
        public final String text;
        public final Rect bounds;
        public final boolean clickable;
        public final String viewId;

        Hit(String text, Rect bounds, boolean clickable, String viewId) {
            this.text = text;
            this.bounds = bounds;
            this.clickable = clickable;
            this.viewId = viewId;
        }

        public int cx() {
            return bounds.centerX();
        }

        public int cy() {
            return bounds.centerY();
        }

        @Override
        public String toString() {
            return "\"" + text + "\" @" + bounds + (clickable ? " [可点]" : " [不可点]");
        }
    }

    private TextScanner() {
    }

    public static List<Hit> scan(AccessibilityNodeInfo root, int max) {
        List<Hit> out = new ArrayList<>();
        if (root == null) return out;
        walk(root, 0, out, max);
        return out;
    }

    private static void walk(AccessibilityNodeInfo node, int depth, List<Hit> out, int max) {
        if (node == null || depth > 30 || out.size() >= max) return;
        String text = textOf(node);
        if (text != null && !text.isEmpty()) {
            Rect r = new Rect();
            // 文字节点本身常常不可点，往上找可点击的父容器，取它的区域
            AccessibilityNodeInfo target = node;
            int guard = 0;
            while (target != null && !target.isClickable() && guard++ < 10) {
                target = target.getParent();
            }
            boolean clickable = target != null && target.isClickable();
            if (target == null) target = node;
            target.getBoundsInScreen(r);
            if (!r.isEmpty() && r.width() > 0 && r.height() > 0) {
                out.add(new Hit(text, r, clickable, safeId(node)));
            }
        }
        for (int i = 0; i < node.getChildCount(); i++) {
            walk(node.getChild(i), depth + 1, out, max);
        }
    }

    private static String textOf(AccessibilityNodeInfo n) {
        CharSequence t = n.getText();
        if (t != null && t.length() > 0) return t.toString().trim();
        CharSequence d = n.getContentDescription();
        if (d != null && d.length() > 0) return d.toString().trim();
        return null;
    }

    private static String safeId(AccessibilityNodeInfo n) {
        try {
            return n.getViewIdResourceName();
        } catch (Throwable t) {
            return null;
        }
    }

    /** 命中任意关键字即返回，按数组顺序优先 */
    public static Hit find(List<Hit> hits, String... keywords) {
        for (String k : keywords) {
            if (k == null || k.isEmpty()) continue;
            for (Hit h : hits) {
                if (h.text.contains(k)) return h;
            }
        }
        return null;
    }

    /** 只在可点击的命中项里找，避免点到纯文本标题 */
    public static Hit findClickable(List<Hit> hits, String... keywords) {
        for (String k : keywords) {
            if (k == null || k.isEmpty()) continue;
            for (Hit h : hits) {
                if (h.clickable && h.text.contains(k)) return h;
            }
        }
        return null;
    }

    /** 打印成一行行日志，用于调试"到底能读到哪些文字" */
    public static void dumpToLog(List<Hit> hits, String tag) {
        LogBus.i("屏幕文字识别[" + tag + "]: 共 " + hits.size() + " 条");
        for (int i = 0; i < hits.size() && i < 40; i++) {
            LogBus.i("  " + (i + 1) + ". " + hits.get(i));
        }
        if (hits.isEmpty()) {
            LogBus.w("  一条也没读到：可能当前是视频/Canvas 界面，或该应用禁止无障碍读取");
        }
    }
}
