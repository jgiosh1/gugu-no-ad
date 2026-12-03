package com.tapstudio.tapa11y;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;

import java.io.File;
import java.io.FileOutputStream;
import java.io.OutputStreamWriter;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/**
 * 统一日志总线：
 * 1) 写 Logcat（tag=TapA11y，可以用 adb logcat -s TapA11y 看）
 * 2) 写文件（App 外部目录/tapa11y.log），App 被杀记录也还在
 * 3) 内存环形缓冲，界面实时显示
 *
 * 为什么要三个地方？因为"无障碍开不了"这种问题，往往在界面上根本看不到服务是否被回调，
 * 只能靠文件日志 + logcat 交叉比对。
 */
public final class LogBus {

    public static final String TAG = "TapA11y";
    private static final int MAX_LINES = 800;
    private static final long MAX_FILE = 512 * 1024L;

    private static final Object LOCK = new Object();
    private static final ArrayDeque<String> LINES = new ArrayDeque<>();
    private static final List<Listener> LISTENERS = new ArrayList<>();
    private static final SimpleDateFormat FMT =
            new SimpleDateFormat("MM-dd HH:mm:ss.SSS", Locale.US);

    private static File logFile;
    private static final Handler MAIN = new Handler(Looper.getMainLooper());

    public interface Listener {
        void onNewLine(String line);
    }

    private LogBus() {
    }

    public static void init(Context ctx) {
        if (logFile != null) return;
        synchronized (LOCK) {
            if (logFile != null) return;
            try {
                File dir = ctx.getExternalFilesDir(null);
                if (dir == null) dir = ctx.getFilesDir();
                logFile = new File(dir, "tapa11y.log");
                // 超过 512KB 就轮转一次，避免无限增长
                if (logFile.exists() && logFile.length() > MAX_FILE) {
                    File old = new File(dir, "tapa11y.old.log");
                    if (old.exists()) old.delete();
                    logFile.renameTo(old);
                }
            } catch (Throwable t) {
                Log.e(TAG, "init log file failed", t);
            }
        }
    }

    public static String filePath() {
        return logFile == null ? "(未初始化)" : logFile.getAbsolutePath();
    }

    public static void addListener(Listener l) {
        synchronized (LOCK) {
            if (l != null && !LISTENERS.contains(l)) LISTENERS.add(l);
        }
    }

    public static void removeListener(Listener l) {
        synchronized (LOCK) {
            LISTENERS.remove(l);
        }
    }

    public static void i(String msg) {
        write("I", msg);
    }

    public static void w(String msg) {
        write("W", msg);
    }

    public static void e(String msg) {
        write("E", msg);
    }

    public static void e(String msg, Throwable t) {
        write("E", msg + " :: " + Log.getStackTraceString(t));
    }

    private static void write(String level, String msg) {
        String line = FMT.format(new Date()) + " " + level + "/" + tagOf() + ": " + msg;

        synchronized (LOCK) {
            LINES.addLast(line);
            while (LINES.size() > MAX_LINES) LINES.removeFirst();
            appendToFileLocked(line);
            final List<Listener> snapshot = new ArrayList<>(LISTENERS);
            MAIN.post(new Runnable() {
                @Override
                public void run() {
                    for (Listener l : snapshot) {
                        try {
                            l.onNewLine(line);
                        } catch (Throwable ignore) {
                        }
                    }
                }
            });
        }

        if ("E".equals(level)) Log.e(TAG, msg);
        else if ("W".equals(level)) Log.w(TAG, msg);
        else Log.i(TAG, msg);
    }

    /** 让日志能区分是主进程(UI)还是无障碍服务进程写的 */
    private static String tagOf() {
        try {
            String p = Thread.currentThread().getName();
            return (p == null || p.isEmpty() || "main".equals(p)) ? "main" : p;
        } catch (Throwable t) {
            return "?";
        }
    }

    private static final long MAX_LOG_BYTES = 512 * 1024L;
    private static final long KEEP_LOG_BYTES = 200 * 1024L;
    private static long logBytes = -1L;

    private static void trimLogFile() {
        try {
            long len = logFile.length();
            java.io.RandomAccessFile raf = new java.io.RandomAccessFile(logFile, "r");
            long start = Math.max(0, len - KEEP_LOG_BYTES);
            raf.seek(start);
            byte[] buf = new byte[(int) (len - start)];
            raf.readFully(buf);
            raf.close();
            FileOutputStream fos = new FileOutputStream(logFile, false);
            fos.write("[日志超过 512KB，已裁掉旧内容]\n".getBytes(StandardCharsets.UTF_8));
            fos.write(buf);
            fos.close();
            logBytes = logFile.length();
            LINES.add("[日志] 文件超过 512KB，已裁剪旧内容");
        } catch (Throwable ignore) {
        }
    }

    private static void appendToFileLocked(String line) {
        if (logFile == null) return;
        if (logBytes < 0) logBytes = logFile.length();
        if (logBytes > MAX_LOG_BYTES) trimLogFile();
        logBytes += line.length() + 1;
        FileOutputStream fos = null;
        try {
            fos = new FileOutputStream(logFile, true);
            OutputStreamWriter w = new OutputStreamWriter(fos, StandardCharsets.UTF_8);
            w.write(line);
            w.write('\n');
            w.flush();
        } catch (Throwable ignore) {
        } finally {
            try {
                if (fos != null) fos.close();
            } catch (Throwable ignore) {
            }
        }
    }

    public static String dump() {
        synchronized (LOCK) {
            StringBuilder sb = new StringBuilder();
            for (String s : LINES) sb.append(s).append('\n');
            return sb.toString();
        }
    }

    public static void clear() {
        synchronized (LOCK) {
            LINES.clear();
        }
    }

    /**
     * 清空全部：内存 + 磁盘文件。
     * 文件删不掉时退化为清空内容（部分 ROM 会短暂占用）。
     */
    public static boolean clearAll(Context ctx) {
        init(ctx);
        synchronized (LOCK) {
            LINES.clear();
            if (logFile == null) return false;
            boolean ok = false;
            try {
                if (logFile.exists()) ok = logFile.delete();
                else ok = true;
            } catch (Throwable ignore) {
            }
            if (!ok) {
                FileOutputStream fos = null;
                try {
                    fos = new FileOutputStream(logFile, false);
                    ok = true;
                } catch (Throwable ignore) {
                } finally {
                    try {
                        if (fos != null) fos.close();
                    } catch (Throwable ignore) {
                    }
                }
            }
            // 旧文件一起清掉，避免"清空后还留着上一轮"
            try {
                File dir = logFile.getParentFile();
                if (dir != null) {
                    File old = new File(dir, "tapa11y.old.log");
                    if (old.exists()) old.delete();
                }
            } catch (Throwable ignore) {
            }
            return ok;
        }
    }
}
