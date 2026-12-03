package com.tapstudio.tapa11y;

import java.util.ArrayDeque;

/**
 * 撤销计时器：专门量化"绑定成功 → 被系统撤销"的间隔。
 *
 * 为什么值得单独统计？
 *   1) 间隔固定（如每次都是 ~1500ms）→ 系统定时校验后撤销，是策略，不是你的操作
 *   2) 间隔随机（几百 ms ~ 几分钟）→ 由具体交互触发（切页面 / 上滑 / 锁屏）
 *   这两个结论对应完全不同的解法，靠肉眼数日志很容易数错。
 */
public final class RevokeWatch {

    private static final int KEEP = 5;
    private static final ArrayDeque<Long> INTERVALS = new ArrayDeque<>();
    private static long connectAt = 0L;
    private static long lastInterval = 0L;
    private static int totalRevokes = 0;

    private RevokeWatch() {
    }

    public static void onConnected() {
        connectAt = System.currentTimeMillis();
    }

    /** 返回本次绑定到撤销的间隔（毫秒），没有记录时返回 -1 */
    public static long onRevoked() {
        if (connectAt <= 0) return -1;
        long d = System.currentTimeMillis() - connectAt;
        lastInterval = d;
        totalRevokes++;
        synchronized (INTERVALS) {
            INTERVALS.addLast(d);
            while (INTERVALS.size() > KEEP) INTERVALS.removeFirst();
        }
        connectAt = 0L;
        return d;
    }

    public static int totalRevokes() {
        return totalRevokes;
    }

    public static long lastInterval() {
        return lastInterval;
    }

    /** 给日志/界面用的一句话结论 */
    public static String summary() {
        StringBuilder sb = new StringBuilder();
        synchronized (INTERVALS) {
            if (INTERVALS.isEmpty()) return "暂无撤销记录";
            sb.append("最近 ").append(INTERVALS.size()).append(" 次绑定→撤销间隔: ");
            boolean first = true;
            long min = Long.MAX_VALUE, max = 0;
            for (Long v : INTERVALS) {
                if (!first) sb.append(" / ");
                sb.append(v).append("ms");
                first = false;
                if (v < min) min = v;
                if (v > max) max = v;
            }
            sb.append("（累计 ").append(totalRevokes).append(" 次）");
            // 波动小于 400ms 视为"定时策略"
            if (!first && max - min < 400) {
                sb.append(" → 间隔高度稳定，判定为系统定时校验后撤销（与你的操作无关）");
            } else if (!first) {
                sb.append(" → 间隔波动大，判定为交互触发（切换页面/手势/锁屏等）");
            }
        }
        return sb.toString();
    }
}
