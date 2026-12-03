package com.tapstudio.tapa11y;

import android.os.ParcelFileDescriptor;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;

import moe.shizuku.server.IRemoteProcess;
import moe.shizuku.server.IShizukuService;
import rikka.shizuku.Shizuku;
import rikka.shizuku.ShizukuBinderWrapper;

/** 借 Shizuku 的 shell（uid 2000）执行系统命令。 */
public final class ShizukuShell {

    private static final String PATH = "PATH=/sbin:/system/sbin:/system/bin:/system/xbin";

    private ShizukuShell() {
    }

    public static boolean ready() {
        try {
            return Shizuku.pingBinder()
                    && Shizuku.checkSelfPermission() == android.content.pm.PackageManager.PERMISSION_GRANTED;
        } catch (Throwable t) {
            return false;
        }
    }

    public static String exec(String cmd) {
        return exec(cmd, 20000L);
    }

    public static String exec(String cmd, long timeoutMs) {
        IShizukuService svc = null;
        try {
            svc = IShizukuService.Stub.asInterface(Shizuku.getBinder());
        } catch (Throwable ignore) {
        }
        if (svc == null) {
            // 退回包装过的 binder 再试一次
            try {
                svc = IShizukuService.Stub.asInterface(
                        new ShizukuBinderWrapper(Shizuku.getBinder()));
            } catch (Throwable t) {
                LogBus.e("[Shizuku] 拿不到 IShizukuService", t);
                return null;
            }
        }

        IRemoteProcess proc = null;
        try {
            proc = svc.newProcess(
                    new String[]{"sh", "-c", cmd},
                    new String[]{PATH},
                    "/");
            final IRemoteProcess fp = proc;
            final ByteArrayOutputStream sink = new ByteArrayOutputStream(4096);

            Thread t1 = new Thread(new Runnable() {
                @Override
                public void run() {
                    drain(fp, true, sink);
                }
            });
            Thread t2 = new Thread(new Runnable() {
                @Override
                public void run() {
                    drain(fp, false, sink);
                }
            });
            t1.start();
            t2.start();

            try {
                proc.waitForTimeout(timeoutMs, "MILLISECONDS");
            } catch (Throwable ignore) {
            }
            try {
                t1.join(1500L);
                t2.join(1500L);
            } catch (InterruptedException ignore) {
            }
            try {
                proc.destroy();
            } catch (Throwable ignore) {
            }
            return sink.toString("UTF-8");
        } catch (Throwable t) {
            LogBus.e("[Shizuku] newProcess 失败", t);
            if (proc != null) {
                try {
                    proc.destroy();
                } catch (Throwable ignore) {
                }
            }
            return null;
        }
    }

    private static void drain(IRemoteProcess p, boolean stdout, ByteArrayOutputStream sink) {
        InputStream in = null;
        try {
            ParcelFileDescriptor pfd = stdout ? p.getInputStream() : p.getErrorStream();
            in = new ParcelFileDescriptor.AutoCloseInputStream(pfd);
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) > 0) {
                synchronized (sink) {
                    sink.write(buf, 0, n);
                }
            }
        } catch (Throwable ignore) {
        } finally {
            if (in != null) {
                try {
                    in.close();
                } catch (Throwable ignore) {
                }
            }
        }
    }
}
