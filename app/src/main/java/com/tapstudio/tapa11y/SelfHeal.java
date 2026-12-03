package com.tapstudio.tapa11y;

import android.app.AlarmManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;

/**
 * 自愈守护：
 * vivo/OriginOS 会在跳转系统页面、上滑手势、切后台时把无障碍服务解绑并把总开关写回 0。
 * 应用没有权限直接改这个开关，除非拿到 WRITE_SECURE_SETTINGS（只能靠一次 adb 授权）。
 *
 * 授权后本类可以：
 *   1) 检测到开关被清零时，把组件名重新写回 ENABLED_ACCESSIBILITY_SERVICES 并置 ACCESSIBILITY_ENABLED=1
 *   2) 系统会自动重新绑定服务（等同于用户手动打开开关）
 *   3) 用 AlarmManager 每 60 秒巡检一次，进程被杀后闹钟仍能拉起来
 */
public final class SelfHeal {

    public static final String ACTION_TICK = "com.tapstudio.tapa11y.HEAL_TICK";
    public static final String ADB_CMD =
            "adb shell pm grant com.tapstudio.tapa11y android.permission.WRITE_SECURE_SETTINGS";
    private static final long INTERVAL_MS = 30_000L;
    private static final int REQ = 1001;
    /** 解绑后自动恢复：同一轮对抗里最多尝试这么多次，超过就停手 */
    private static final int MAX_AUTO_HEAL = 8;
    private static final long MIN_GAP_MS = 4_000L;
    private static long lastAutoHealAt = 0L;
    private static int autoHealCount = 0;
    private static long windowStart = 0L;

    private SelfHeal() {
    }

    public static String componentName(Context c) {
        return c.getPackageName() + "/" + ClickService.class.getName();
    }

    /**
     * 权限查询有些 ROM 不准，查不到时实测一次：读出原值再原样写回，不改变任何现状。
     * 结果缓存 60 秒：状态卡每秒刷新一次，不缓存就会每秒写一次系统设置、还刷一条日志。
     */
    private static Boolean writeTested = null;
    private static long writeTestedAt = 0L;
    private static final long RECHECK_MS = 60_000L;

    public static boolean canWrite(Context c) {
        long now = System.currentTimeMillis();
        if (writeTested != null && now - writeTestedAt < RECHECK_MS) return writeTested;
        writeTestedAt = now;

        try {
            if (c.checkSelfPermission("android.permission.WRITE_SECURE_SETTINGS")
                    == PackageManager.PERMISSION_GRANTED) {
                writeTested = true;
                return true;
            }
        } catch (Throwable ignore) {
        }

        try {
            int v = Settings.Secure.getInt(c.getContentResolver(),
                    Settings.Secure.ACCESSIBILITY_ENABLED, 1);
            Settings.Secure.putInt(c.getContentResolver(),
                    Settings.Secure.ACCESSIBILITY_ENABLED, v);
            if (writeTested == null || !writeTested) {
                LogBus.i("[自愈] 实测写入权限=true（权限查询不可靠，用原值写回验证）");
            }
            writeTested = true;
            return true;
        } catch (Throwable t) {
            // 只在"上一次是可用"或"第一次判断"时记一条，避免每秒刷屏
            if (writeTested == null || writeTested) {
                LogBus.i("[自愈] 实测写入权限=false：" + t.getClass().getSimpleName()
                        + "（没有 Shizuku / adb 授权，靠手动开无障碍即可）");
            }
            writeTested = false;
            return false;
        }
    }

    /** 刚拿到授权时调用，立刻重新判定，不用等 60 秒 */
    public static void invalidate() {
        writeTested = null;
        writeTestedAt = 0L;
    }

    /** 系统开关是否真的处于「本服务已启用」状态 */
    public static boolean isEnabled(Context c) {
        try {
            int on = Settings.Secure.getInt(c.getContentResolver(),
                    Settings.Secure.ACCESSIBILITY_ENABLED, 0);
            if (on != 1) return false;
            String list = Settings.Secure.getString(c.getContentResolver(),
                    Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES);
            if (list == null) return false;
            String comp = componentName(c);
            for (String s : list.split(":")) {
                if (comp.equals(s)) return true;
            }
            return false;
        } catch (Throwable t) {
            return false;
        }
    }

    /**
     * 把开关写回去。返回是否写成功。
     */
    public static boolean heal(Context c) {
        if (!canWrite(c)) {
            LogBus.w("自愈失败：没有 WRITE_SECURE_SETTINGS 权限。执行一次：" + ADB_CMD);
            return false;
        }
        try {
            String comp = componentName(c);
            String list = Settings.Secure.getString(c.getContentResolver(),
                    Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES);
            LogBus.w("检测到无障碍被关闭，开始自愈。当前列表=" + (list == null ? "(空)" : list));

            boolean changed = false;
            if (list == null || list.isEmpty()) {
                list = comp;
                changed = true;
            } else if (!list.contains(comp)) {
                list = list + ":" + comp;
                changed = true;
            }
            if (changed) {
                boolean ok = Settings.Secure.putString(c.getContentResolver(),
                        Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES, list);
                LogBus.w("写入 ENABLED_ACCESSIBILITY_SERVICES = " + list + " => " + ok);
            }
            boolean ok2 = Settings.Secure.putInt(c.getContentResolver(),
                    Settings.Secure.ACCESSIBILITY_ENABLED, 1);
            LogBus.w("写入 ACCESSIBILITY_ENABLED = 1 => " + ok2);

            boolean now = isEnabled(c);
            LogBus.w(now ? "✅ 自愈成功，开关已恢复，等待系统重新绑定服务"
                    : "❌ 自愈写入完成但系统仍未认可（可能被安全策略拦截）");
            return now;
        } catch (Throwable t) {
            LogBus.e("自愈异常（多半是权限被收回或 ROM 拦截）", t);
            return false;
        }
    }

    /**
     * 服务刚被解绑时调用：如果守护开着且有权限，1.5 秒后把开关抢回来。
     * 加了节流和次数上限，避免和系统陷入"写了被撤、撤了再写"的死循环。
     */
    public static void autoHealFromUnbind(Context c) {
        if (!guardActive(c)) {
            LogBus.i("自愈未开启，解绑后不自动恢复（可点『10 自愈守护』开启）");
            return;
        }
        if (!canWrite(c)) {
            LogBus.w("自愈已开但缺 WRITE_SECURE_SETTINGS，无法自动恢复");
            return;
        }
        long now = System.currentTimeMillis();
        if (windowStart == 0 || now - windowStart > 120_000L) {
            windowStart = now;
            autoHealCount = 0;
        }
        if (now - lastAutoHealAt < MIN_GAP_MS) {
            LogBus.w("自愈节流：距上次恢复不足 4 秒，本次跳过");
            return;
        }
        if (autoHealCount >= MAX_AUTO_HEAL) {
            LogBus.e("两分钟内已连续恢复 " + MAX_AUTO_HEAL
                    + " 次仍被撤销，停止对抗。建议改用 adb 直写或不再进入无障碍设置页");
            return;
        }
        lastAutoHealAt = now;
        autoHealCount++;
        LogBus.w("解绑后 1.5 秒尝试自动恢复（本轮第 " + autoHealCount + " 次）");
        new Handler(Looper.getMainLooper()).postDelayed(new Runnable() {
            @Override
            public void run() {
                heal(c.getApplicationContext());
            }
        }, 1500L);
    }

    public static void enableGuard(Context c) {
        if (!canWrite(c)) {
            LogBus.e("开启自愈守护失败：先执行 " + ADB_CMD);
            return;
        }
        AlarmManager am = (AlarmManager) c.getSystemService(Context.ALARM_SERVICE);
        if (am == null) {
            LogBus.e("AlarmManager 获取失败，无法开启守护");
            return;
        }
        PendingIntent pi = PendingIntent.getBroadcast(c, REQ,
                new Intent(c, HealReceiver.class).setAction(ACTION_TICK),
                flags());
        try {
            if (Build.VERSION.SDK_INT >= 23) {
                am.setInexactRepeating(AlarmManager.RTC_WAKEUP,
                        System.currentTimeMillis() + INTERVAL_MS, INTERVAL_MS, pi);
            } else {
                am.setRepeating(AlarmManager.RTC_WAKEUP,
                        System.currentTimeMillis() + INTERVAL_MS, INTERVAL_MS, pi);
            }
            LogBus.i("自愈守护已开启：每 " + (INTERVAL_MS / 1000) + " 秒巡检一次开关状态");
        } catch (Throwable t) {
            LogBus.e("注册巡检闹钟失败（部分 ROM 会限制精确闹钟）", t);
        }
    }

    public static void disableGuard(Context c) {
        AlarmManager am = (AlarmManager) c.getSystemService(Context.ALARM_SERVICE);
        if (am == null) return;
        PendingIntent pi = PendingIntent.getBroadcast(c, REQ,
                new Intent(c, HealReceiver.class).setAction(ACTION_TICK),
                flags());
        try {
            am.cancel(pi);
            pi.cancel();
            LogBus.i("自愈守护已关闭");
        } catch (Throwable t) {
            LogBus.e("取消失败", t);
        }
    }

    public static boolean guardActive(Context c) {
        int f = Build.VERSION.SDK_INT >= 23
                ? PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_NO_CREATE
                : PendingIntent.FLAG_NO_CREATE;
        PendingIntent pi = PendingIntent.getBroadcast(c, REQ,
                new Intent(c, HealReceiver.class).setAction(ACTION_TICK), f);
        return pi != null;
    }

    private static int flags() {
        if (Build.VERSION.SDK_INT >= 23) {
            return PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE;
        }
        return PendingIntent.FLAG_UPDATE_CURRENT;
    }
}
