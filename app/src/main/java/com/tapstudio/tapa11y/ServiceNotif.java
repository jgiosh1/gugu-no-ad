package com.tapstudio.tapa11y;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.os.Build;

/**
 * 通知栏常驻（前台服务通知）。
 *
 * 目的：无障碍服务虽然由系统绑定，但国产 ROM 在后台放一段时间仍可能把进程冻结/回收，
 * 表现就是悬浮窗还在、自动上滑却不动了。挂一个前台服务通知能把进程优先级提到最高，
 * 同时在通知栏明确显示“正在守护 + 已滑 N 次”，用户一眼能看出它是不是活着。
 */
public final class ServiceNotif {

    private static final String CHANNEL_ID = "gugu_guard";
    private static final int NOTIF_ID = 0x67756775; // 'gugu'

    private ServiceNotif() {
    }

    private static void ensureChannel(Context ctx) {
        if (Build.VERSION.SDK_INT < 26) return;
        NotificationManager nm = (NotificationManager) ctx.getSystemService(Context.NOTIFICATION_SERVICE);
        if (nm == null) return;
        if (nm.getNotificationChannel(CHANNEL_ID) != null) return;
        NotificationChannel ch = new NotificationChannel(
                CHANNEL_ID, "后台守护", NotificationManager.IMPORTANCE_LOW);
        ch.setDescription("广告自动上滑服务在后台运行时的常驻通知");
        ch.setShowBadge(false);
        ch.setSound(null, null);
        ch.enableVibration(false);
        nm.createNotificationChannel(ch);
    }

    private static String textOf(Context ctx) {
        boolean on = AutoPilot.isRunning();
        if (!on) return "已暂停 · 点开可重新开启自动上滑";
        return "正在守护 · 已自动上滑 " + AutoPilot.swipeTotal() + " 次 · 不触发广告";
    }

    private static Notification build(Context ctx) {
        ensureChannel(ctx);
        Intent i = new Intent(ctx, MainActivity.class);
        i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP
                | Intent.FLAG_ACTIVITY_SINGLE_TOP);
        int flags = PendingIntent.FLAG_UPDATE_CURRENT;
        if (Build.VERSION.SDK_INT >= 23) flags |= PendingIntent.FLAG_IMMUTABLE;
        PendingIntent pi = PendingIntent.getActivity(ctx, 0, i, flags);

        Notification.Builder b = Build.VERSION.SDK_INT >= 26
                ? new Notification.Builder(ctx, CHANNEL_ID)
                : new Notification.Builder(ctx);
        b.setSmallIcon(R.drawable.ic_stat_guard);
        b.setContentTitle("果果无广");
        b.setContentText(textOf(ctx));
        b.setOngoing(true);
        b.setOnlyAlertOnce(true);
        b.setShowWhen(false);
        b.setContentIntent(pi);
        if (Build.VERSION.SDK_INT >= 21) b.setCategory(Notification.CATEGORY_SERVICE);
        if (Build.VERSION.SDK_INT < 26) b.setPriority(Notification.PRIORITY_LOW);
        return b.build();
    }

    /** 服务绑定成功时调用：把本服务挂成前台，常驻通知栏 */
    public static void attach(ClickService s) {
        if (s == null) return;
        try {
            Notification n = build(s);
            if (Build.VERSION.SDK_INT >= 34) {
                s.startForeground(NOTIF_ID, n,
                        android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE);
            } else {
                s.startForeground(NOTIF_ID, n);
            }
            LogBus.i("[常驻] 已挂到通知栏常驻，降低被系统冻结/回收的概率");
        } catch (Throwable t) {
            // 没给通知权限或被系统拒绝时不能影响主功能
            LogBus.w("[常驻] 常驻通知开启失败（不影响自动上滑）：" + t);
        }
    }

    /** 状态变化（启动/暂停/上滑次数增加）时刷新通知文字 */
    public static void refresh(Context ctx) {
        if (ctx == null) return;
        try {
            NotificationManager nm = (NotificationManager) ctx.getSystemService(Context.NOTIFICATION_SERVICE);
            if (nm == null) return;
            nm.notify(NOTIF_ID, build(ctx));
        } catch (Throwable ignore) {
        }
    }

    /** 服务被解绑/销毁时撤掉常驻通知 */
    public static void detach(ClickService s) {
        if (s == null) return;
        try {
            if (Build.VERSION.SDK_INT >= 24) {
                s.stopForeground(ClickService.STOP_FOREGROUND_REMOVE);
            } else {
                s.stopForeground(true);
            }
        } catch (Throwable ignore) {
        }
    }
}