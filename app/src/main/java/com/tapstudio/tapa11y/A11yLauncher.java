package com.tapstudio.tapa11y;

import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ActivityInfo;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Build;
import android.provider.Settings;

/**
 * 把用户送到「本应用的无障碍开关」那一页，尽量少让她滑屏。
 * 各家 ROM 的页面不一样，这里按成功率从高到低依次尝试：
 *   1) 设置里的「已安装的服务 / 已下载的服务」子页（列表短，第三方服务都在这里）
 *   2) ACCESSIBILITY_DETAILS_SETTINGS + package（AOSP 原生支持，直达本应用详情）
 *   3) 无障碍总列表 + fragment_args_key（部分 ROM 会滚到对应项）
 *   4) 设置首页兜底
 */
public final class A11yLauncher {

    private static final String SETTINGS_PKG = "com.android.settings";

    private A11yLauncher() {
    }

    public static boolean open(Context c) {
        dumpCandidates(c);
        if (openDetailsExplicit(c)) return true;
        if (openInstalledPage(c)) return true;
        if (openDetail(c)) return true;
        if (openList(c)) return true;
        return openSettingsHome(c);
    }

    /** 把系统设置里所有无障碍相关页面打进日志，万一跳错，开发者能按机型精确适配 */
    private static void dumpCandidates(Context c) {
        try {
            PackageManager pm = c.getPackageManager();
            PackageInfo pi = pm.getPackageInfo(SETTINGS_PKG, PackageManager.GET_ACTIVITIES);
            if (pi == null || pi.activities == null) return;
            StringBuilder sb = new StringBuilder("[无障碍] 设置包里的候选页面: ");
            for (ActivityInfo ai : pi.activities) {
                if (ai.name == null || !ai.name.contains("Accessibility")) continue;
                sb.append("\n  ").append(ai.name).append(" exported=").append(ai.exported);
            }
            LogBus.i(sb.toString());
        } catch (Throwable t) {
            LogBus.w("[无障碍] 枚举设置页失败: " + t);
        }
    }

    /** AOSP 那个"单服务开关页"真正读的参数名，之前漏了它，所以进了页面也是空白 */
    private static final String EXTRA_SVC_CN =
            "android.provider.extra.EXTRA_ACCESSIBILITY_SERVICE_COMPONENT_NAME";

    /**
     * 直接打开「本服务详情页」（截图里那个带总开关的页面）。
     * 依据：日志里枚举出来的候选页中，只有 ToggleAccessibilityServicePreferenceActivity 是
     * AOSP 指定的"某个无障碍服务的开关页"，且 exported=true，可以被外部点名启动。
     * 关键是参数：必须塞 android.provider.extra.EXTRA_ACCESSIBILITY_SERVICE_COMPONENT_NAME。
     */
    private static boolean openDetailsExplicit(Context c) {
        // vivo 给这两个页面加了系统签名权限：
        //   ToggleAccessibilityServicePreferenceActivity -> com.vivo.settings.permission.START_SETTINGS_ACTIVITY
        //   AccessibilityDetailsSettingsActivity        -> android.permission.OPEN_ACCESSIBILITY_DETAILS_SETTINGS
        // 第三方应用永远拿不到，硬启动只会抛 SecurityException。先查权限，没有就别白试。
        boolean hasOpen = c.checkSelfPermission(
                "android.permission.OPEN_ACCESSIBILITY_DETAILS_SETTINGS")
                == android.content.pm.PackageManager.PERMISSION_GRANTED;
        boolean hasVivo = c.checkSelfPermission(
                "com.vivo.settings.permission.START_SETTINGS_ACTIVITY")
                == android.content.pm.PackageManager.PERMISSION_GRANTED;
        if (!hasOpen && !hasVivo) {
            LogBus.i("[无障碍] 开关页被系统权限锁住（vivo 签名权限），直接去无障碍列表");
            return false;
        }
        ComponentName svc = new ComponentName(c.getPackageName(), ClickService.class.getName());
        String[] pkgs = {"com.android.settings", "com.vivo.settings"};
        String[] classes = {
                "com.android.settings.Settings$ToggleAccessibilityServicePreferenceActivity",
                "com.android.settings.Settings$AccessibilityDetailsSettingsActivity",
                "com.android.settings.accessibility.AccessibilityDetailsSettingsActivity",
                "com.android.settings.Settings$AccessibilityServiceDetailsActivity"
        };
        for (String pkg : pkgs) {
            for (String cls : classes) {
                if (!exists(c, pkg, cls)) {
                    LogBus.i("[无障碍] 跳过不存在的页面: " + pkg + "/" + cls);
                    continue;
                }
                try {
                    Intent i = new Intent();
                    i.setComponent(new ComponentName(pkg, cls));
                    i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                    // 四个可能的参数名全塞一遍，各代 ROM 读哪个都能命中
                    try {
                        i.putExtra(EXTRA_SVC_CN, svc);
                    } catch (Throwable ignore) {
                    }
                    i.putExtra("component_name", svc.flattenToString());
                    try {
                        i.putExtra(Intent.EXTRA_COMPONENT_NAME, svc);
                    } catch (Throwable ignore) {
                    }
                    android.os.Bundle b = new android.os.Bundle();
                    b.putString("component_name", svc.flattenToString());
                    b.putParcelable("component", svc);
                    b.putParcelable(EXTRA_SVC_CN, svc);
                    i.putExtra(":settings:show_fragment_args", b);
                    c.startActivity(i);
                    LogBus.i("[无障碍] 已打开服务开关页: " + pkg + "/" + cls);
                    return true;
                } catch (Throwable t) {
                    LogBus.w("[无障碍] 开关页启动失败 " + pkg + "/" + cls + "：" + t);
                }
            }
        }
        return false;
    }

    private static boolean exists(Context c, String pkg, String cls) {
        try {
            c.getPackageManager().getActivityInfo(new ComponentName(pkg, cls), 0);
            return true;
        } catch (Throwable t) {
            return false;
        }
    }

    /** 直达失败时，把所有可能承载开关的页面名字打出来 */
    private static void dumpDetailCandidates(Context c) {
        try {
            PackageManager pm = c.getPackageManager();
            PackageInfo pi = pm.getPackageInfo(SETTINGS_PKG, PackageManager.GET_ACTIVITIES);
            if (pi == null || pi.activities == null) return;
            StringBuilder sb = new StringBuilder("[无障碍] 可尝试的开关页候选:");
            int n = 0;
            for (ActivityInfo ai : pi.activities) {
                if (ai.name == null) continue;
                if (!ai.name.contains("Detail") && !ai.name.contains("Toggle")
                        && !ai.name.contains("Service")) continue;
                sb.append("\n  ").append(ai.name).append(" exported=").append(ai.exported);
                if (++n >= 30) break;
            }
            LogBus.i(sb.toString());
        } catch (Throwable ignore) {
        }
    }

    /** 找得到「已安装的服务」页面就直接进，那一页通常只有几个第三方服务 */
    private static boolean openInstalledPage(Context c) {
        try {
            PackageManager pm = c.getPackageManager();
            PackageInfo pi = pm.getPackageInfo(SETTINGS_PKG, PackageManager.GET_ACTIVITIES);
            if (pi == null || pi.activities == null) return false;
            String best = null;
            for (ActivityInfo ai : pi.activities) {
                String n = ai.name;
                if (n == null) continue;
                if (!n.contains("Accessibility")) continue;
                // 只认「已安装 / 已下载的服务」这一页，别的无障碍子页参数不对会打开空白
                if (n.contains("Installed") || n.contains("Downloaded")) {
                    best = n;
                    break;
                }
            }
            if (best == null) return false;
            Intent i = new Intent();
            i.setClassName(SETTINGS_PKG, best);
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            c.startActivity(i);
            LogBus.i("[无障碍] 打开已安装服务页: " + best);
            return true;
        } catch (Throwable t) {
            LogBus.w("[无障碍] 已安装服务页不可用: " + t);
            return false;
        }
    }

    private static boolean openDetail(Context c) {
        if (Build.VERSION.SDK_INT < 26) return false;
        try {
            Intent i = new Intent("android.settings.ACCESSIBILITY_DETAILS_SETTINGS");
            i.setData(Uri.fromParts("package", c.getPackageName(), null));
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            c.startActivity(i);
            LogBus.i("[无障碍] 打开本应用详情页");
            return true;
        } catch (Throwable t) {
            LogBus.w("[无障碍] 详情页不可用: " + t);
            return false;
        }
    }

    private static boolean openList(Context c) {
        try {
            Intent i = new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS);
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            ComponentName comp = new ComponentName(c.getPackageName(), ClickService.class.getName());
            i.putExtra(":settings:fragment_args_key", comp.flattenToString());
            i.putExtra(":settings:highlight_menu_keys", comp.flattenToString());
            c.startActivity(i);
            LogBus.i("[无障碍] 打开无障碍列表：本服务排在第一项，点它即可开关");
            return true;
        } catch (Throwable t) {
            LogBus.w("[无障碍] 列表打不开: " + t);
            return false;
        }
    }

    private static boolean openSettingsHome(Context c) {
        try {
            c.startActivity(new Intent(Settings.ACTION_SETTINGS)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
            return true;
        } catch (Throwable t) {
            return false;
        }
    }
}
