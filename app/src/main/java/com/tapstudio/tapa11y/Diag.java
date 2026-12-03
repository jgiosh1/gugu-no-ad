package com.tapstudio.tapa11y;

import android.accessibilityservice.AccessibilityService;
import android.accessibilityservice.AccessibilityServiceInfo;
import android.app.ActivityManager;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageInstaller;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.content.pm.ServiceInfo;
import android.os.Build;
import android.os.PowerManager;
import android.provider.Settings;
import android.view.accessibility.AccessibilityManager;

import java.util.ArrayList;
import java.util.List;

/**
 * 诊断引擎：把"无障碍为什么开不了 / 开了为什么点不动"拆成一条条可验证的检查项。
 * 每一行都会写进日志，级别含义：
 *   OK   正常
 *   INFO 提示（可能是原因，需要人工确认）
 *   WARN 大概率有问题
 *   BAD  一定是问题，必须修
 */
public final class Diag {

    public static final int OK = 0;
    public static final int INFO = 1;
    public static final int WARN = 2;
    public static final int BAD = 3;

    public static class Item {
        public final int level;
        public final String title;
        public final String detail;

        Item(int level, String title, String detail) {
            this.level = level;
            this.title = title;
            this.detail = detail;
        }

        String prefix() {
            switch (level) {
                case OK: return "[正常] ";
                case INFO: return "[提示] ";
                case WARN: return "[警告] ";
                default: return "[故障] ";
            }
        }
    }

    private Diag() {
    }

    public static String component() {
        return ClickService.class.getName();
    }

    public static List<Item> run(Context ctx) {
        List<Item> out = new ArrayList<>();
        String pkg = ctx.getPackageName();
        String cls = component();

        LogBus.init(ctx);
        LogBus.i("==================== 开始自检 ====================");

        // ---------- 0. 设备与环境 ----------
        out.add(new Item(INFO, "设备环境",
                Build.MANUFACTURER + " " + Build.MODEL + " / Android " + Build.VERSION.RELEASE
                        + " (API " + Build.VERSION.SDK_INT + ") / 应用 targetSdk="
                        + ctx.getApplicationInfo().targetSdkVersion));

        // ---------- 1. 系统是否识别到服务声明 ----------
        boolean declared = false;
        try {
            Intent intent = new Intent(AccessibilityService.SERVICE_INTERFACE);
            intent.setPackage(pkg);
            List<ResolveInfo> list = ctx.getPackageManager()
                    .queryIntentServices(intent, PackageManager.GET_META_DATA);
            for (ResolveInfo ri : list) {
                ServiceInfo si = ri.serviceInfo;
                if (si != null && cls.equals(si.name)) {
                    declared = true;
                    boolean hasPerm = "android.permission.BIND_ACCESSIBILITY_SERVICE".equals(si.permission);
                    boolean hasMeta = si.metaData != null
                            && si.metaData.containsKey("android.accessibilityservice");
                    if (!hasPerm) {
                        out.add(new Item(BAD, "服务缺少 BIND_ACCESSIBILITY_SERVICE 权限",
                                "Manifest 里 service 的 android:permission 没写对，系统会直接忽略该服务。"));
                    }
                    if (!hasMeta) {
                        out.add(new Item(BAD, "服务缺少 accessibilityservice 的 meta-data",
                                "meta-data 没指向 res/xml/accessibility_service_config.xml，"
                                        + "系统不知道这个服务具备哪些能力（包括 canPerformGestures）。"));
                    }
                    if (hasPerm && hasMeta) {
                        out.add(new Item(OK, "服务声明正确",
                                "系统已识别到 " + pkg + "/" + cls + "，权限与 meta-data 齐全。"));
                    }
                }
            }
            if (!declared) {
                out.add(new Item(BAD, "系统未识别到无障碍服务",
                        "可能原因：Manifest 缺 intent-filter / 缺权限 / 未声明 service / "
                                + "安装包被安全软件改写 / 应用被停用（设置-应用-果果无广-启用）。"));
            }
        } catch (Throwable t) {
            out.add(new Item(WARN, "查询服务声明失败", String.valueOf(t)));
        }

        // ---------- 2. 系统无障碍总开关 ----------
        int a11yEnabled = 0;
        try {
            a11yEnabled = Settings.Secure.getInt(ctx.getContentResolver(),
                    Settings.Secure.ACCESSIBILITY_ENABLED, 0);
        } catch (Throwable ignore) {
        }
        if (a11yEnabled == 1) {
            out.add(new Item(OK, "无障碍总开关已开", "Settings.Secure.ACCESSIBILITY_ENABLED = 1"));
        } else {
            out.add(new Item(BAD, "无障碍总开关是关闭的",
                    "即使你在列表里勾了本服务，总开关为 0 时服务也不会启动。"
                            + "路径：设置 → 无障碍（或" + romName() + "）→ 已下载的服务。"));
        }

        // ---------- 3. 本服务是否在"已启用列表"里 ----------
        String enabledList = "";
        try {
            enabledList = Settings.Secure.getString(ctx.getContentResolver(),
                    Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES);
        } catch (Throwable ignore) {
        }
        boolean inList = false;
        boolean pkgAnyEnabled = false;
        if (enabledList != null && !enabledList.isEmpty()) {
            for (String s : enabledList.split(":")) {
                ComponentName cn = ComponentName.unflattenFromString(s);
                if (cn == null) continue;
                if (!pkg.equals(cn.getPackageName())) continue;
                pkgAnyEnabled = true;
                String name = cn.getClassName();
                if (name != null && (name.equals(cls) || name.endsWith(".ClickService"))) {
                    inList = true;
                }
            }
        }
        if (inList) {
            out.add(new Item(OK, "本服务已写入系统启用列表",
                    "ENABLED_ACCESSIBILITY_SERVICES 中存在 " + pkg + "/" + cls));
        } else if (pkgAnyEnabled) {
            out.add(new Item(WARN, "启用列表里有本应用，但不是这个服务组件",
                    "列表内容：" + enabledList + "。常见于改过类名后旧包残留，勾选的是旧组件。"));
        } else {
            out.add(new Item(WARN, "本服务不在系统启用列表",
                    "说明开关没有真正生效。若开关是灰的/点了自动弹回，重点看下面『受限设置』与『安全策略』两项。"
                            + "当前列表：" + (enabledList == null || enabledList.isEmpty() ? "(空)" : enabledList)));
        }

        // ---------- 4. AccessibilityManager 是否认可 ----------
        try {
            AccessibilityManager am = (AccessibilityManager)
                    ctx.getSystemService(Context.ACCESSIBILITY_SERVICE);
            boolean sysOn = am != null && am.isEnabled();
            boolean mine = false;
            boolean gestures = false;
            if (am != null) {
                List<AccessibilityServiceInfo> infos = am.getEnabledAccessibilityServiceList(
                        AccessibilityServiceInfo.FEEDBACK_ALL_MASK);
                for (AccessibilityServiceInfo info : infos) {
                    if (info == null || info.getResolveInfo() == null
                            || info.getResolveInfo().serviceInfo == null) continue;
                    if (!pkg.equals(info.getResolveInfo().serviceInfo.packageName)) continue;
                    mine = true;
                    gestures = Caps.canPerformGestures(info);
                }
            }
            if (!sysOn) {
                out.add(new Item(BAD, "AccessibilityManager.isEnabled() = false",
                        "系统层面认为无障碍服务未启用，服务一定收不到 onServiceConnected 回调。"));
            } else if (!mine) {
                out.add(new Item(BAD, "系统已开无障碍，但本服务未生效",
                        "系统开了、列表里也有，但绑定没有完成 —— 典型的被系统『暂停』。"
                                + "排查：重启手机 / 关掉再开一次开关 / 看电池优化与后台限制。"));
            } else if (!gestures) {
                out.add(new Item(BAD, "服务生效但未授予手势能力",
                        "canPerformGestures=false，dispatchGesture() 会一直返回 false。"
                                + "检查 xml 配置里 canPerformGestures=\"true\"，改完需卸载重装。"));
            } else {
                out.add(new Item(OK, "系统认可服务且具备手势能力",
                        "canPerformGestures=true，可以执行模拟点击。"));
            }
        } catch (Throwable t) {
            out.add(new Item(WARN, "读取 AccessibilityManager 失败", String.valueOf(t)));
        }

        // ---------- 5. 服务进程内的实例 ----------
        if (ClickService.get() != null) {
            out.add(new Item(OK, "服务实例存在",
                    "onServiceConnected 已回调，服务正在运行（可以用内部 API 直接点击）。"));
        } else {
            out.add(new Item(inList ? WARN : INFO, "服务实例不存在",
                    "还没收到 onServiceConnected。如果开关刚打开，请等 1~3 秒再自检；"
                            + "如果一直不回调，看下面几项系统限制。"));
        }

        // ---------- 6. Android 13+ 受限设置（侧载） ----------
        if (Build.VERSION.SDK_INT >= 33) {
            boolean sideload = false;
            String installer = null;
            try {
                if (Build.VERSION.SDK_INT >= 30) {
                    installer = ctx.getPackageManager()
                            .getInstallSourceInfo(pkg).getInstallingPackageName();
                    // 文件管理器/浏览器安装同样走 packageinstaller，也算侧载
                    sideload = installer == null
                            || installer.contains("packageinstaller")
                            || installer.contains("documentsui");
                }
            } catch (Throwable ignore) {
            }
            if (sideload) {
                out.add(new Item(WARN, "疑似侧载安装（Android 13+ 受限设置）",
                        "非应用商店安装的 App 默认被『受限设置』保护：无障碍开关点不动、"
                                + "或点了立刻自动关闭，且不弹任何提示。"
                                + "解决：设置 → 应用 → 果果无广 → 右上角⋮ → 『允许受限设置』，然后重新进入无障碍开关。"));
            } else {
                out.add(new Item(INFO, "安装来源：" + (installer == null ? "未知" : installer),
                        "应用商店来源一般不受『受限设置』限制；文件管理器安装的仍算侧载，"
                                + "若开关点不动，去 应用信息 → ⋮ → 允许受限设置。"));
            }
        }

        // ---------- 7. 省电 / 后台限制 ----------
        try {
            PowerManager pm = (PowerManager) ctx.getSystemService(Context.POWER_SERVICE);
            if (pm != null) {
                if (pm.isPowerSaveMode()) {
                    out.add(new Item(WARN, "当前处于省电模式",
                            "部分 ROM 在省电模式下会暂停无障碍服务。插电或关闭省电模式再试。"));
                }
                if (Build.VERSION.SDK_INT >= 23) {
                    boolean ignore = pm.isIgnoringBatteryOptimizations(pkg);
                    out.add(new Item(ignore ? OK : WARN,
                            ignore ? "已忽略电池优化" : "未加入电池优化白名单",
                            ignore ? "系统不会因为这个原因回收服务。"
                                    : "长时间后台会让服务被杀，表现为『开关是开的但功能失效』。"
                                    + "点主界面的『加入电池优化白名单』。"));
                }
            }
        } catch (Throwable t) {
            out.add(new Item(INFO, "读取电源状态失败", String.valueOf(t)));
        }

        if (Build.VERSION.SDK_INT >= 28) {
            try {
                ActivityManager amg = (ActivityManager)
                        ctx.getSystemService(Context.ACTIVITY_SERVICE);
                if (amg != null && amg.isBackgroundRestricted()) {
                    out.add(new Item(BAD, "应用被限制后台运行",
                            "系统把本应用设为『限制后台』，服务会被立即回收。"
                                    + "设置 → 应用 → 果果无广 → 耗电管理 → 允许后台活动。"));
                }
            } catch (Throwable ignore) {
            }
        }

        // ---------- 8. ROM 专项 ----------
        String rom = romName();
        out.add(new Item(INFO, rom + " 需要额外设置的地方",
                romHint()));

        // ---------- 8.5 撤销时序统计 ----------
        if (RevokeWatch.totalRevokes() > 0) {
            out.add(new Item(WARN, "服务曾被系统撤销 " + RevokeWatch.totalRevokes() + " 次",
                    RevokeWatch.summary()));
        }

        // ---------- 9. 日志落盘位置 ----------
        out.add(new Item(INFO, "日志文件", LogBus.filePath()));

        for (Item it : out) {
            LogBus.i(it.prefix() + it.title + " | " + it.detail);
        }
        int bad = 0, warn = 0;
        for (Item it : out) {
            if (it.level == BAD) bad++;
            else if (it.level == WARN) warn++;
        }
        LogBus.i("==================== 自检结束：故障 " + bad + " 项 / 警告 " + warn + " 项 ====================");
        return out;
    }

    public static String summary(List<Item> items) {
        int bad = 0, warn = 0;
        String firstBad = null;
        for (Item it : items) {
            if (it.level == BAD) {
                if (firstBad == null) firstBad = it.title;
                bad++;
            } else if (it.level == WARN) {
                warn++;
            }
        }
        if (bad == 0 && warn == 0) return "全部检查通过";
        StringBuilder sb = new StringBuilder();
        if (bad > 0) sb.append(bad).append(" 项故障");
        if (warn > 0) {
            if (sb.length() > 0) sb.append("、");
            sb.append(warn).append(" 项警告");
        }
        if (firstBad != null) sb.append("\n首要问题：").append(firstBad);
        return sb.toString();
    }

    static String romName() {
        String m = Build.MANUFACTURER == null ? "" : Build.MANUFACTURER.toLowerCase();
        if (m.contains("vivo") || m.contains("iqoo")) return "OriginOS/FuntouchOS";
        if (m.contains("xiaomi") || m.contains("redmi") || m.contains("poco")) return "MIUI/HyperOS";
        if (m.contains("oppo") || m.contains("realme") || m.contains("oneplus")) return "ColorOS";
        if (m.contains("huawei") || m.contains("honor")) return "EMUI/MagicOS";
        if (m.contains("samsung")) return "OneUI";
        return "当前 ROM";
    }

    static String romHint() {
        String m = Build.MANUFACTURER == null ? "" : Build.MANUFACTURER.toLowerCase();
        if (m.contains("vivo") || m.contains("iqoo")) {
            return "i管家 → 应用管理 → 果果无广：开启自启动、后台高耗电、关联启动；"
                    + "设置 → 电池 → 后台耗电管理 → 允许后台高耗电；"
                    + "设置 → 应用与权限 → 权限管理 → 自启动。";
        }
        if (m.contains("xiaomi") || m.contains("redmi") || m.contains("poco")) {
            return "设置 → 应用设置 → 果果无广：自启动、省电策略选『无限制』、允许后台弹出界面；"
                    + "开发者选项里关闭『MIUI 优化』通常能解决无障碍被自动关闭。";
        }
        if (m.contains("oppo") || m.contains("realme") || m.contains("oneplus")) {
            return "手机管家 → 权限隐私 → 自启动管理；电池 → 应用速冻 → 果果无广设为允许后台运行。";
        }
        if (m.contains("huawei") || m.contains("honor")) {
            return "手机管家 → 应用启动管理 → 果果无广改为手动管理并全开；电池 → 更多电池设置 → 休眠时保持网络连接。";
        }
        return "检查自启动、后台限制、电池优化三项，并在无障碍设置里关闭再重新打开本服务。";
    }
}
