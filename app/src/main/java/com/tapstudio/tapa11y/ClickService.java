package com.tapstudio.tapa11y;

import android.accessibilityservice.AccessibilityService;
import android.accessibilityservice.AccessibilityServiceInfo;
import android.accessibilityservice.GestureDescription;
import android.app.KeyguardManager;
import android.graphics.Path;
import android.graphics.Rect;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.PowerManager;
import android.provider.Settings;
import android.util.DisplayMetrics;
import android.view.accessibility.AccessibilityEvent;
import android.view.accessibility.AccessibilityNodeInfo;

import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * 无障碍服务本体。
 * 生命周期回调全部打日志 —— 这是判断"为什么开不了"的关键证据链：
 *   开关打开后应该依次出现 onServiceConnected；如果没有，说明是系统层没绑定成功。
 *   用着用着失效，会看到 onInterrupt / onUnbind / onDestroy。
 */
public class ClickService extends AccessibilityService {

    private static volatile ClickService instance;

    public static ClickService get() {
        return instance;
    }

    private final Handler main = new Handler(Looper.getMainLooper());
    private final AtomicInteger eventCount = new AtomicInteger();
    private long lastWindowLog;
    /** 解绑时用来还原"当时你在哪个界面" */
    private volatile String lastPkg = "(无)";
    /** 最近一次窗口切换的窗口类名，用来确认"是否还在短剧播放页" */
    private volatile String lastCls = null;
    private long lastSettingsWarn;

    @Override
    public void onCreate() {
        super.onCreate();
        LogBus.init(this);
        LogBus.i("ClickService.onCreate() —— 服务进程已创建（此时还没绑定）");
    }

    @Override
    protected void onServiceConnected() {
        super.onServiceConnected();
        instance = this;
        RunState.markConnected(this);
        RevokeWatch.onConnected();
        // 挂前台常驻通知：把进程优先级提到最高，避免看剧 20 分钟后被系统冻结/回收
        ServiceNotif.attach(this);

        // 服务每次重新绑定（ROM 周期性回收后再绑）都恢复自动跳过，否则循环会悄悄停掉
        if (AutoPilot.wantOn(this) && !AutoPilot.isRunning()) {
            LogBus.i("服务重新绑定：恢复广告页自动上滑");
            AutoPilot.start();
        }
        LogBus.i("ClickService.onServiceConnected() ✅ 系统绑定成功，无障碍已生效");


        AccessibilityServiceInfo info = getServiceInfo();
        if (info == null) {
            LogBus.e("getServiceInfo() 返回 null —— 配置异常，模拟点击一定不可用");
        } else {
            LogBus.i("服务能力: eventTypes=" + info.eventTypes
                    + ", feedbackType=" + info.feedbackType
                    + ", flags=" + info.flags
                    + ", notificationTimeout=" + info.notificationTimeout
                    + ", canPerformGestures=" + Caps.canPerformGestures(info));
            if (Build.VERSION.SDK_INT >= 24 && !Caps.canPerformGestures(info)) {
                LogBus.e("canPerformGestures=false！dispatchGesture 会一直失败，"
                        + "请确认 accessibility_service_config.xml 里写了 canPerformGestures=\"true\" 并卸载重装");
            }
        }

        DisplayMetrics dm = getResources().getDisplayMetrics();
        LogBus.i("屏幕: " + dm.widthPixels + "x" + dm.heightPixels + " density=" + dm.density);

        // 再核对一次系统侧状态，形成完整证据链
        Diag.run(this);

        // 刚从"无障碍设置"页面把开关打开：自动把用户带回果果，不用他自己翻菜单
        try {
            if (RunState.pendingEnable(this) && RunState.openedRecently(this, 5 * 60_000L)) {
                RunState.clearPending(this);
                main.postDelayed(new Runnable() {
                    @Override
                    public void run() {
                        returnFromSettings();
                    }
                }, 700L);
            }
        } catch (Throwable ignore) {
        }
    }

    /** 用户刚在系统设置里打开开关：优先直接拉起本应用，被后台启动限制拦住时再用返回键退回来 */
    private void returnFromSettings() {
        try {
            String pkg = currentPackage();
            if (pkg == null || !pkg.contains("settings")) return;   // 已经不在设置里，别乱动
            LogBus.i("[引导] 检测到刚从设置页打开开关，自动把用户带回果果");
            try {
                android.content.Intent i = new android.content.Intent(this, MainActivity.class);
                i.addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK
                        | android.content.Intent.FLAG_ACTIVITY_CLEAR_TOP
                        | android.content.Intent.FLAG_ACTIVITY_SINGLE_TOP);
                i.putExtra("from_a11y", true);
                startActivity(i);
            } catch (Throwable t) {
                LogBus.w("[引导] 直接拉起被拦：" + t);
            }
            // 机型把后台启动拦下时，用返回键一层层退出设置，最多三次
            for (int k = 0; k < 3; k++) {
                final int step = k;
                main.postDelayed(new Runnable() {
                    @Override
                    public void run() {
                        try {
                            String p2 = currentPackage();
                            if (p2 != null && p2.contains("settings")) {
                                performGlobalAction(GLOBAL_ACTION_BACK);
                                LogBus.i("[引导] 还在设置页，自动返回第 " + (step + 1) + " 次");
                            }
                        } catch (Throwable ignore) {
                        }
                    }
                }, 1100L + k * 500L);
            }
        } catch (Throwable t) {
            LogBus.w("[引导] 自动返回失败：" + t);
        }
    }

    @Override
    public void onAccessibilityEvent(AccessibilityEvent event) {
        if (event == null) return;
        int n = eventCount.incrementAndGet();
        long now = System.currentTimeMillis();
        String prevPkg = lastPkg;
        if (event.getPackageName() != null) {
            lastPkg = event.getPackageName().toString();
        }
        if (event.getEventType() == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED
                && event.getClassName() != null) {
            lastCls = event.getClassName().toString();
        }

        // 用户手指碰屏幕：2 秒内不自动上滑，避免和人抢
        if (event.getEventType() == AccessibilityEvent.TYPE_TOUCH_INTERACTION_START) {
            AutoPilot.noteUserTouch();
        } else if (event.getEventType() == AccessibilityEvent.TYPE_TOUCH_INTERACTION_END) {
            AutoPilot.noteUserTouchEnd();
        }


        // 红果界面变化就立刻判一次（比原来死等 1 秒快得多）
        if ("com.phoenix.read".contentEquals(lastPkg)) {
            int t = event.getEventType();
            if (t == AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED
                    || t == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED
                    || t == AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED) {
                AutoPilot.onWindowChanged();
            }
        }
        // 进系统设置（尤其无障碍设置页）是这台机器解绑的高发触发点，单独标注
        if (event.getEventType() == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED
                && lastPkg.contains("settings") && now - lastSettingsWarn > 8000) {
            lastSettingsWarn = now;
            LogBus.w("检测到进入系统设置页（" + event.getClassName()
                    + "）：本机在这个页面停留/退出时会解绑服务并清零开关，属于 ROM 行为");
        }
        // 只记录窗口切换，并且限流 1 秒 1 条，避免把日志刷爆
        if (event.getEventType() == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED && now - lastWindowLog > 1000) {
            lastWindowLog = now;
            CharSequence pkg = event.getPackageName();
            CharSequence cls = event.getClassName();
            LogBus.i("窗口切换: " + pkg + "/" + cls + "（累计事件 " + n + "）");
        }
    }

    /** 把当前窗口的节点结构写进日志：用来判断「跳过」到底是文字还是画出来的 */
    public void dumpActiveWindow(String tag) {
        AccessibilityNodeInfo root;
        try {
            root = getRootInActiveWindow();
        } catch (Throwable t) {
            LogBus.e("[抓界面] 取根节点异常: " + t);
            return;
        }
        if (root == null) {
            LogBus.e("[抓界面 " + tag + "] 拿不到当前窗口节点（服务未连接，或这个界面禁止读取）");
            return;
        }
        DisplayMetrics dm = getResources().getDisplayMetrics();
        LogBus.i("[抓界面 " + tag + "] 开始 " + root.getPackageName() + " 屏幕 " + dm.widthPixels + "x" + dm.heightPixels);
        int[] c = new int[]{0};
        dumpNode(root, 0, c);
        LogBus.i("[抓界面 " + tag + "] 结束，共 " + c[0] + " 个有效节点");
    }

    private void dumpNode(AccessibilityNodeInfo n, int depth, int[] count) {
        if (n == null || count[0] >= 160) return;
        Rect r = new Rect();
        n.getBoundsInScreen(r);
        String t = n.getText() == null ? "" : n.getText().toString();
        String d = n.getContentDescription() == null ? "" : n.getContentDescription().toString();
        if (!t.isEmpty() || !d.isEmpty() || n.isClickable()) {
            count[0]++;
            String cls = n.getClassName() == null ? "?" : n.getClassName().toString();
            LogBus.i("[抓界面] " + depth + " " + cls.substring(cls.lastIndexOf('.') + 1)
                    + " t=\"" + cut(t) + "\" d=\"" + cut(d) + "\" "
                    + r.left + "," + r.top + "-" + r.right + "," + r.bottom
                    + (n.isClickable() ? " 点" : ""));
        }
        int cc = n.getChildCount();
        for (int i = 0; i < cc; i++) {
            AccessibilityNodeInfo ch = null;
            try {
                ch = n.getChild(i);
            } catch (Throwable ignore) {
            }
            if (ch != null) dumpNode(ch, depth + 1, count);
        }
    }

    private static String cut(String s) {
        if (s == null) return "";
        s = s.replace('\n', ' ');
        return s.length() > 24 ? s.substring(0, 24) + "…" : s;
    }

    @Override
    public void onInterrupt() {
        LogBus.w("ClickService.onInterrupt() —— 服务被系统中断。"
                + "常见原因：系统回收、另一个无障碍服务抢占、省电策略、开关被关");
    }

    @Override
    public boolean onUnbind(android.content.Intent intent) {
        String screen, locked, save, sw;
        try {
            PowerManager pm = (PowerManager) getSystemService(POWER_SERVICE);
            screen = pm != null && pm.isInteractive() ? "亮" : "灭";
            save = pm != null && pm.isPowerSaveMode() ? "开" : "关";
        } catch (Throwable t) {
            screen = "?";
            save = "?";
        }
        try {
            KeyguardManager km = (KeyguardManager) getSystemService(KEYGUARD_SERVICE);
            locked = km != null && km.isKeyguardLocked() ? "已锁" : "未锁";
        } catch (Throwable t) {
            locked = "?";
        }
        try {
            int on = Settings.Secure.getInt(getContentResolver(),
                    Settings.Secure.ACCESSIBILITY_ENABLED, -1);
            String list = Settings.Secure.getString(getContentResolver(),
                    Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES);
            sw = "accessibility_enabled=" + on + ", list=" + (list == null ? "(空)" : list);
        } catch (Throwable t) {
            sw = "?";
        }

        long delta = RevokeWatch.onRevoked();
        LogBus.w("ClickService.onUnbind() —— 服务被解绑，无障碍已失效"
                + (delta >= 0 ? "（绑定后 " + delta + "ms 被撤销）" : ""));
        LogBus.w("  撤销统计: " + RevokeWatch.summary());
        LogBus.w("  解绑现场: 屏幕=" + screen + ", 锁屏=" + locked + ", 省电模式=" + save
                + ", 最后一次前台界面=" + lastPkg + ", 累计事件=" + eventCount.get());
        LogBus.w("  当时的系统开关: " + sw);
        LogBus.w("  判读: 开关被清零 → 系统主动收回授权（ROM 策略）；"
                + "开关仍为 1 → 只是服务被踢掉，多为后台限制");

        instance = null;
        ServiceNotif.detach(this);
        // 无障碍层上的悬浮窗会随服务一起消失，状态必须复位，否则下次显示会多出一个僵尸点
        try {
            FloatingPanel.resetOnServiceGone();
        } catch (Throwable ignore) {
        }
        // 有自愈权限时，解绑后立刻抢回来，不等 60 秒巡检
        SelfHeal.autoHealFromUnbind(this);
        return super.onUnbind(intent);
    }


    @Override
    public void onDestroy() {
        LogBus.w("ClickService.onDestroy() —— 服务销毁");
        instance = null;
        ServiceNotif.detach(this);
        super.onDestroy();
    }

    // ===================== 模拟点击 API =====================

    /**
     * 按屏幕绝对坐标点击（最可靠的方式，走 dispatchGesture）
     */
    public boolean clickAt(final float x, final float y) {
        if (Build.VERSION.SDK_INT < 24) {
            LogBus.e("clickAt: 系统低于 Android 7.0，不支持 dispatchGesture");
            return false;
        }
        AccessibilityServiceInfo info = getServiceInfo();
        if (info != null && !Caps.canPerformGestures(info)) {
            LogBus.e("clickAt 失败：服务没有 canPerformGestures 能力");
            return false;
        }

        Path path = new Path();
        path.moveTo(x, y);
        GestureDescription.StrokeDescription stroke =
                new GestureDescription.StrokeDescription(path, 0, 50);
        GestureDescription gesture = new GestureDescription.Builder()
                .addStroke(stroke)
                .build();

        boolean submitted;
        try {
            submitted = dispatchGesture(gesture, new GestureResultCallback() {
                @Override
                public void onCompleted(GestureDescription gestureDescription) {
                    LogBus.i("✅ 点击注入完成 (" + (int) x + ", " + (int) y + ")");
                }

                @Override
                public void onCancelled(GestureDescription gestureDescription) {
                    LogBus.e("❌ 点击被系统取消 (" + (int) x + ", " + (int) y + ")。"
                            + "原因通常是：无障碍已失效 / 被其他手势打断 / 坐标超出屏幕 / 屏幕已锁");
                }
            }, main);
        } catch (Throwable t) {
            LogBus.e("dispatchGesture 抛异常", t);
            return false;
        }

        LogBus.i((submitted ? "已提交" : "提交失败") + " dispatchGesture: ("
                + (int) x + ", " + (int) y + ")");
        if (!submitted) {
            LogBus.e("dispatchGesture 返回 false = 服务未连接或能力缺失");
        }
        return submitted;
    }

    /**
     * 按文字查找控件并点击：先尝试 ACTION_CLICK，失败则退化为坐标点击
     */
    public boolean clickByText(String text) {
        AccessibilityNodeInfo root = getRootInActiveWindow();
        if (root == null) {
            LogBus.e("clickByText: 拿不到当前窗口节点（canRetrieveWindowContent 未开，或当前是系统敏感界面如密码框）");
            return false;
        }
        List<AccessibilityNodeInfo> nodes = root.findAccessibilityNodeInfosByText(text);
        LogBus.i("clickByText(\"" + text + "\") 匹配到 " + (nodes == null ? 0 : nodes.size()) + " 个节点");
        if (nodes == null || nodes.isEmpty()) {
            LogBus.e("没找到文字为\"" + text + "\"的控件。注意：只支持可见且可被无障碍读取的控件");
            return false;
        }
        for (AccessibilityNodeInfo node : nodes) {
            AccessibilityNodeInfo clickable = node;
            int guard = 0;
            while (clickable != null && !clickable.isClickable() && guard++ < 12) {
                clickable = clickable.getParent();
            }
            if (clickable == null) continue;
            Rect r = new Rect();
            clickable.getBoundsInScreen(r);
            boolean ok = clickable.performAction(AccessibilityNodeInfo.ACTION_CLICK);
            LogBus.i("节点 bounds=" + r + " performAction(ACTION_CLICK)=" + ok);
            if (ok) return true;
            if (!r.isEmpty()) {
                return clickAt(r.centerX(), r.centerY());
            }
        }
        LogBus.e("找到节点但都点不动（可能被父容器拦截，或控件不可点击）");
        return false;
    }

    /**
     * 按 viewId 点击，例如 com.android.settings:id/search
     */
    public boolean clickById(String viewId) {
        AccessibilityNodeInfo root = getRootInActiveWindow();
        if (root == null) {
            LogBus.e("clickById: 拿不到窗口节点");
            return false;
        }
        List<AccessibilityNodeInfo> nodes = root.findAccessibilityNodeInfosByViewId(viewId);
        LogBus.i("clickById(" + viewId + ") 匹配到 " + (nodes == null ? 0 : nodes.size()) + " 个");
        if (nodes == null || nodes.isEmpty()) return false;
        AccessibilityNodeInfo node = nodes.get(0);
        Rect r = new Rect();
        node.getBoundsInScreen(r);
        boolean ok = node.performAction(AccessibilityNodeInfo.ACTION_CLICK);
        LogBus.i("viewId 节点 bounds=" + r + " ACTION_CLICK=" + ok);
        return ok || clickAt(r.centerX(), r.centerY());
    }

    /**
     * 滑动：从 (x1,y1) 拖到 (x2,y2)，durationMs 为时长
     */
    public boolean swipe(float x1, float y1, float x2, float y2, long durationMs) {
        Path path = new Path();
        path.moveTo(x1, y1);
        path.lineTo(x2, y2);
        GestureDescription.StrokeDescription stroke =
                new GestureDescription.StrokeDescription(path, 0, Math.max(60, durationMs));
        boolean ok = dispatchGesture(
                new GestureDescription.Builder().addStroke(stroke).build(), null, main);
        LogBus.i("swipe (" + (int) x1 + "," + (int) y1 + ")→(" + (int) x2 + "," + (int) y2
                + ") " + durationMs + "ms => " + ok);
        return ok;
    }

    /**
     * 长按
     */
    public boolean longPress(float x, float y, long ms) {
        Path path = new Path();
        path.moveTo(x, y);
        GestureDescription.StrokeDescription stroke =
                new GestureDescription.StrokeDescription(path, 0, Math.max(500, ms));
        boolean ok = dispatchGesture(
                new GestureDescription.Builder().addStroke(stroke).build(), null, main);
        LogBus.i("longPress (" + (int) x + "," + (int) y + ") " + ms + "ms => " + ok);
        return ok;
    }

    /** 当前前台包名，取不到返回 null */
    public String currentPackage() {
        try {
            AccessibilityNodeInfo root = getRootInActiveWindow();
            if (root != null && root.getPackageName() != null) {
                return root.getPackageName().toString();
            }
        } catch (Throwable ignore) {
        }
        return "(无)".equals(lastPkg) ? null : lastPkg;
    }

    /** 最近一次窗口切换的类名（例如 com.dragon.read...ShortSeriesActivity），未知返回 null */
    public String currentWindowClass() {
        return lastCls;
    }

    /** 上滑切集：从画面中部滑到上部，避开底部“热评 / 选集 / 评论”按钮带，免得把滑动当成点击 */
    public boolean swipeUp() {
        DisplayMetrics dm = getResources().getDisplayMetrics();
        float x = dm.widthPixels / 2f;
        return swipe(x, dm.heightPixels * 0.60f, x, dm.heightPixels * 0.22f, 300);
    }

    public boolean globalBack() {
        boolean ok = performGlobalAction(GLOBAL_ACTION_BACK);
        LogBus.i("返回键 => " + ok);
        return ok;
    }

    public boolean globalHome() {
        boolean ok = performGlobalAction(GLOBAL_ACTION_HOME);
        LogBus.i("Home 键 => " + ok);
        return ok;
    }

    public boolean globalRecents() {
        boolean ok = performGlobalAction(GLOBAL_ACTION_RECENTS);
        LogBus.i("最近任务 => " + ok);
        return ok;
    }

    /** 打印当前窗口里的可点击控件，用来确定坐标/文字定位是否可行 */
    public void dumpClickables() {
        AccessibilityNodeInfo root = getRootInActiveWindow();
        if (root == null) {
            LogBus.e("dumpClickables: 无窗口节点");
            return;
        }
        CharSequence pkg = root.getPackageName();
        LogBus.i("开始扫描可点击控件，当前窗口包名 = " + pkg);
        int[] count = new int[]{0};
        walk(root, 0, count);
        LogBus.i("扫描结束，共 " + count[0] + " 个可点击控件");
    }

    private void walk(AccessibilityNodeInfo node, int depth, int[] count) {
        if (node == null || depth > 25) return;
        if (node.isClickable()) {
            Rect r = new Rect();
            node.getBoundsInScreen(r);
            CharSequence text = node.getText();
            CharSequence desc = node.getContentDescription();
            LogBus.i("  可点击 " + r + " text=" + text + " desc=" + desc
                    + " id=" + node.getViewIdResourceName());
            count[0]++;
        }
        for (int i = 0; i < node.getChildCount(); i++) {
            walk(node.getChild(i), depth + 1, count);
        }
    }
}
