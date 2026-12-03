package com.tapstudio.tapa11y;

import android.content.Context;
import android.content.SharedPreferences;

/**
 * 运行状态标记：判断"现在是正常 / 掉线 / 本次开机还没开过 / 正在重连"全靠这几个。
 *
 *  ever_ok      这台机器以前成功连上过（服务第一次 onServiceConnected 时置真，永不回落）
 *  boot_flag    本次开机还没连上过（收到 BOOT_COMPLETED 置真，服务连上时清掉）
 *  pending     点了"去打开无障碍"，正在等用户从设置页回来
 *  reconnecting 此刻正在抢服务（内存标记，不落地）
 */
public final class RunState {

    private static final String PREF = "gugu";
    public static final String K_EVER_OK = "ever_ok";
    public static final String K_BOOT_FLAG = "boot_flag";
    public static final String K_PENDING = "pending_enable";
    public static final String K_OPEN_AT = "a11y_open_at";

    /** 内存标记：正在重连服务 */
    public static volatile boolean reconnecting = false;

    private RunState() {
    }

    private static SharedPreferences sp(Context c) {
        return c.getSharedPreferences(PREF, Context.MODE_PRIVATE);
    }

    public static boolean everOk(Context c) {
        return sp(c).getBoolean(K_EVER_OK, false);
    }

    /** 服务连上：这台机器"开过"，并且本次开机也算开过了 */
    public static void markConnected(Context c) {
        reconnecting = false;
        try {
            sp(c).edit().putBoolean(K_EVER_OK, true).putBoolean(K_BOOT_FLAG, false).apply();
        } catch (Throwable ignore) {
        }
    }

    public static boolean bootFlag(Context c) {
        return sp(c).getBoolean(K_BOOT_FLAG, false);
    }

    /** 开机广播：本次开机还没开过 */
    public static void setBootFlag(Context c, boolean v) {
        try {
            sp(c).edit().putBoolean(K_BOOT_FLAG, v).apply();
        } catch (Throwable ignore) {
        }
    }

    /** 点"去打开无障碍"：写 pending + 时间戳，回来才好确认 */
    public static void markOpenRequest(Context c) {
        try {
            sp(c).edit().putBoolean(K_PENDING, true)
                    .putLong(K_OPEN_AT, System.currentTimeMillis()).apply();
        } catch (Throwable ignore) {
        }
    }

    public static boolean pendingEnable(Context c) {
        return sp(c).getBoolean(K_PENDING, false);
    }

    public static void clearPending(Context c) {
        try {
            sp(c).edit().putBoolean(K_PENDING, false).apply();
        } catch (Throwable ignore) {
        }
    }

    /** 最近几分钟内点过"去打开无障碍" */
    public static boolean openedRecently(Context c, long windowMs) {
        try {
            long at = sp(c).getLong(K_OPEN_AT, 0L);
            return at > 0 && System.currentTimeMillis() - at < windowMs;
        } catch (Throwable t) {
            return false;
        }
    }

    /** 三种走向：0=正常可直接看剧，1=掉线可重连，2=本次开机还没开过 */
    public static int shortcutBranch(Context c, boolean liveConnected) {
        if (liveConnected) return 0;
        if (everOk(c) && !bootFlag(c)) return 1;
        return 2;
    }
}
