package com.tapstudio.tapa11y;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

/**
 * 巡检入口：由 AlarmManager 或开机广播触发。
 * 只在「开关真的被关了」时才动，避免无谓写系统设置。
 */
public class HealReceiver extends BroadcastReceiver {

    @Override
    public void onReceive(Context context, Intent intent) {
        LogBus.init(context);
        String action = intent == null ? "" : intent.getAction();
        LogBus.i("自愈巡检触发: " + action);

        if (Intent.ACTION_BOOT_COMPLETED.equals(action)) {
            // 本次开机还没开过：快捷方式按下时据此判断"要不要先让人开一次"
            RunState.setBootFlag(context, true);
            if (SelfHeal.guardActive(context)) {
                SelfHeal.enableGuard(context);
            }
            return;
        }

        if (!SelfHeal.canWrite(context)) {
            LogBus.w("巡检跳过：没有 WRITE_SECURE_SETTINGS");
            return;
        }
        if (SelfHeal.isEnabled(context)) {
            // 正常状态不打印，避免每 60 秒刷一条
            if (ClickService.get() == null) {
                LogBus.w("开关是开的，但服务实例不在（可能刚被解绑），尝试重新写入以触发重连");
                SelfHeal.heal(context);
            }
            return;
        }
        SelfHeal.heal(context);
    }
}
