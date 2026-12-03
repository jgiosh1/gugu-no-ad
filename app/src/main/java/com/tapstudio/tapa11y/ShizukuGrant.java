package com.tapstudio.tapa11y;

import android.Manifest;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.os.Handler;
import android.os.Looper;

import rikka.shizuku.Shizuku;

/**
 * Shizuku 一键授权：
 *   ① pingBinder 确认 binder 到位
 *   ② checkSelfPermission / requestPermission 拿应用授权
 *   ③ 借 shell 身份跑 pm grant / deviceidle whitelist / settings put
 */
public final class ShizukuGrant {

    public interface Callback {
        void onResult(boolean ok, String msg);
    }

    private static final int REQ_CODE = 2001;
    private static volatile boolean busy = false;

    private ShizukuGrant() {
    }

    public static void retryBind(Context c) {
        try {
            c.getContentResolver().call(
                    android.net.Uri.parse("content://" + c.getPackageName() + ".shizuku"),
                    "getBinder", null, null);
            LogBus.i("[Shizuku] 主动请求 binder");
        } catch (Throwable t) {
            LogBus.w("[Shizuku] 主动请求 binder 失败：" + t);
        }
    }

    public static boolean available() {
        try {
            return Shizuku.pingBinder();
        } catch (Throwable t) {
            return false;
        }
    }

    public static boolean granted() {
        try {
            return Shizuku.pingBinder()
                    && Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED;
        } catch (Throwable t) {
            return false;
        }
    }

    public static boolean hasWriteSecure(Context c) {
        try {
            return c.checkSelfPermission(Manifest.permission.WRITE_SECURE_SETTINGS)
                    == PackageManager.PERMISSION_GRANTED;
        } catch (Throwable t) {
            return false;
        }
    }

    public static void run(final Context ctx, final Callback cb) {
        if (busy) {
            cb.onResult(false, "正在授权中，稍等几秒");
            return;
        }
        busy = true;
        final Context app = ctx.getApplicationContext();

        if (!available()) retryBind(app);
        if (!available()) {
            // 刚装好 / 刚开机时，Shizuku 的 binder 可能还要几百毫秒才递过来，先等一会儿
            awaitBinder(app, cb);
            return;
        }
        doRequest(app, cb);
    }

    /** 等 Shizuku 把 binder 递过来：sticky 监听 + 4 秒超时 */
    private static void awaitBinder(final Context app, final Callback cb) {
        final Handler main = new Handler(Looper.getMainLooper());
        final boolean[] done = new boolean[]{false};
        final Shizuku.OnBinderReceivedListener[] holder = new Shizuku.OnBinderReceivedListener[1];

        Shizuku.OnBinderReceivedListener l = new Shizuku.OnBinderReceivedListener() {
            @Override
            public void onBinderReceived() {
                synchronized (done) {
                    if (done[0]) return;
                    done[0] = true;
                }
                try {
                    Shizuku.removeBinderReceivedListener(holder[0]);
                } catch (Throwable ignore) {
                }
                LogBus.i("[Shizuku] 等待中拿到 binder，继续授权");
                main.post(new Runnable() {
                    @Override
                    public void run() {
                        doRequest(app, cb);
                    }
                });
            }
        };
        holder[0] = l;
        try {
            Shizuku.addBinderReceivedListenerSticky(l);
        } catch (Throwable t) {
            busy = false;
            cb.onResult(false, "Shizuku 接口异常：" + t);
            return;
        }
        main.postDelayed(new Runnable() {
            @Override
            public void run() {
                synchronized (done) {
                    if (done[0]) return;
                    done[0] = true;
                }
                try {
                    Shizuku.removeBinderReceivedListener(holder[0]);
                } catch (Throwable ignore) {
                }
                retryBind(app);
                busy = false;
                LogBus.w("[Shizuku] 4 秒内没等到 binder");
                cb.onResult(false, "没连上 Shizuku。先把 Shizuku 点一次「启动」，或到 Shizuku→「已授权应用」里给果果无广打勾");
            }
        }, 4000L);
    }

    /** binder 到位后：要授权 → 执行 */
    private static void doRequest(final Context app, final Callback cb) {
        new Handler(Looper.getMainLooper()).post(new Runnable() {
            @Override
            public void run() {
                try {
                    if (!available()) {
                        busy = false;
                        cb.onResult(false, "Shizuku 又断开了，重开一次 Shizuku 再点");
                        return;
                    }
                    if (granted()) {
                        LogBus.i("[Shizuku] 已授权，直接执行");
                        go(app, cb);
                        return;
                    }
                    final Handler main = new Handler(Looper.getMainLooper());
                    final boolean[] replied = new boolean[]{false};
                    Shizuku.addRequestPermissionResultListener(
                            new Shizuku.OnRequestPermissionResultListener() {
                                @Override
                                public void onRequestPermissionResult(int requestCode, int grantResult) {
                                    if (requestCode != REQ_CODE) return;
                                    synchronized (replied) {
                                        if (replied[0]) return;
                                        replied[0] = true;
                                    }
                                    try {
                                        Shizuku.removeRequestPermissionResultListener(this);
                                    } catch (Throwable ignore) {
                                    }
                                    if (grantResult == PackageManager.PERMISSION_GRANTED) {
                                        LogBus.i("[Shizuku] 应用授权通过");
                                        go(app, cb);
                                    } else {
                                        busy = false;
                                        cb.onResult(false, "Shizuku 里没给授权：去 Shizuku →「已授权应用」给果果无广打勾");
                                        openManager(app);
                                    }
                                }
                            });
                    LogBus.i("[Shizuku] 请求应用授权");
                    Shizuku.requestPermission(REQ_CODE);

                    // 弹框迟迟不出来（重装后最常见）：给个明确出口，别让按钮看起来像坏了
                    main.postDelayed(new Runnable() {
                        @Override
                        public void run() {
                            synchronized (replied) {
                                if (replied[0]) return;
                                replied[0] = true;
                            }
                            busy = false;
                            LogBus.w("[Shizuku] 6 秒内没有收到授权结果");
                            cb.onResult(false, "Shizuku 没弹授权框。重装后大概率是 Shizuku 里旧授权记录对不上：打开 Shizuku →「已授权应用」给果果无广打勾");
                            openManager(app);
                        }
                    }, 6000L);
                } catch (Throwable t) {
                    busy = false;
                    LogBus.e("[Shizuku] requestPermission 异常", t);
                    cb.onResult(false, "Shizuku 调用失败：" + t);
                }
            }
        });
    }

    private static void go(final Context app, final Callback cb) {
        final Handler main = new Handler(Looper.getMainLooper());
        new Thread(new Runnable() {
            @Override
            public void run() {
                final String pkg = app.getPackageName();
                final String comp = pkg + "/" + pkg + ".ClickService";
                StringBuilder log = new StringBuilder();

                // 共存友好：先读出已开启的无障碍服务，把自己追加进去，绝不覆盖别人的
                String cur = ShizukuShell.exec("/system/bin/settings get secure enabled_accessibility_services", 8000L);
                cur = cur == null ? "" : cur.trim();
                if (cur.equals("null") || cur.toLowerCase(java.util.Locale.US).startsWith("error")) cur = "";
                boolean listed = false;
                for (String t : cur.split(":")) {
                    if (t.trim().equals(comp)) {
                        listed = true;
                        break;
                    }
                }
                final String merged = listed ? cur : (cur.isEmpty() ? comp : cur + ":" + comp);

                String[] cmds = new String[]{
                        "/system/bin/pm grant " + pkg + " android.permission.WRITE_SECURE_SETTINGS",
                        "/system/bin/cmd deviceidle whitelist +" + pkg,
                        "/system/bin/settings put secure enabled_accessibility_services " + merged,
                        "/system/bin/settings put secure accessibility_enabled 1"
                };
                for (String c : cmds) {
                    String out = ShizukuShell.exec(c, 15000L);
                    String one = out == null ? "无输出(调用失败)" : out.replace('\n', ' ').trim();
                    if (one.length() > 70) one = one.substring(0, 70) + "…";
                    log.append(c.substring(c.lastIndexOf('/') + 1)).append(" → ")
                            .append(one.isEmpty() ? "OK" : one).append("; ");
                    LogBus.i("[Shizuku] " + c + " >>> " + out);
                }

                final boolean ok = hasWriteSecure(app);
                if (ok) {
                    // 刚拿到授权，让 canWrite 立刻重新判定，不用等 60 秒缓存过期
                    SelfHeal.invalidate();
                    try {
                        SelfHeal.heal(app);
                    } catch (Throwable ignore) {
                    }
                }
                busy = false;
                final String detail = log.toString();
                main.post(new Runnable() {
                    @Override
                    public void run() {
                        cb.onResult(ok, ok
                                ? "授权成功：强开权限已拿到，无障碍开关也写回去了"
                                : "命令执行了但权限没生效。" + detail);
                    }
                });
            }
        }).start();
    }

    public static boolean openManager(Context c) {
        try {
            Intent i = c.getPackageManager().getLaunchIntentForPackage("moe.shizuku.privileged.api");
            if (i != null) {
                i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                c.startActivity(i);
                return true;
            }
        } catch (Throwable ignore) {
        }
        return false;
    }

    public static void finish() {
        busy = false;
    }
}
