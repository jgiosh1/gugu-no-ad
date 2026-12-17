package com.tapstudio.tapa11y;

import android.content.Context;
import android.content.res.Configuration;
import android.os.Handler;
import android.os.PowerManager;
import android.os.SystemClock;
import android.os.Looper;

/**
 * 自动跳过广告（纯无障碍，不截屏、不 OCR）。
 *
 * 规则只有一条：红果短剧的播放页配有"播放器标志"，广告页没有。
 *   1) 判定为播放页（有播放器 viewId，或读到"第N集"）→ 什么都不做
 *   2) 从播放页变成"两个依据都没了"（连续两次确认）→ 判定为广告页
 *   3) 广告页只上滑一次，提示"已触发上滑"，然后上锁
 *   4) 重新回到播放页 → 解锁；下一段广告出现时再滑一次
 *
 * 上锁是关键：同一条广告不重复滑，避免"一直自动上滑"。
 */
public final class AutoPilot {

    public static final int MODE_OFF = 0;
    public static final int MODE_ON = 1;
    /** 兼容旧代码里的常量名 */
    public static final int MODE_DRAMA = MODE_ON;
    public static final int MODE_LIVE = MODE_ON;
    public static final int MODE_GAME = MODE_ON;

    /** 目标应用：红果短剧 */
    private static final String TARGET_PKG = "com.phoenix.read";
    /** 目标页面：短剧播放流（广告也在这个页面里播） */
    private static final String TARGET_ACT = "ShortSeries";

    private static final String PREF = "tapa11y_state";
    private static final String K_WANT = "autopilot_on";

    private static final Handler H = new Handler(Looper.getMainLooper());
    /** 两次动作之间的最小间隔（配合 adLatched：同一条广告滑一次后由 adLatched 兜住） */
    private static final long ACTION_COOLDOWN = 1_000L;
    /** 扫描间隔：只读节点树，很轻。1s 一检，配合 2 次确认约 1.3~2.3 秒划走 */
    private static final long TICK_MS = 1_000L;
    /** 连续几次"没有播放器标志"才算真的进了广告页（防切集瞬间误判） */
    private static final int CONFIRM_TICKS = 2;
    /** 正片连续正常几轮才重新"上膛"，防止广告页里的瞬时回跳导致连着滑 */
    private static final int ARM_TICKS = 2;

    private static boolean swipeOnHit = true;

    private static int mode = MODE_OFF;
    private static boolean running = false;
    private static int round = 0;
    private static int clickCount = 0;
    private static int swipeCount = 0;
    private static int hitCount = 0;
    private static long lastActionAt = 0;

    /** 上一轮是不是播放页 */
    private static boolean wasPlayback = false;
    /** 连续多少轮没看到播放器标志 */
    private static int missStreak = 0;
    /** 连续多少轮是正常播放页 */
    private static int playbackStreak = 0;
    /** 是否已"上膛"：现在只要读到"第N集"就置真，不再作为放行门槛 */
    private static boolean armed = false;
    /** 本轮广告是否已经滑过（滑过就不再动） */
    private static int swipeInAd = 0;
    /** 每次广告最多连滑几次（还有 6 秒倒计时这类长广告，要多滑几轮才走完） */
    private static final int MAX_SWIPE_PER_AD = 6;
    /** 横屏既读不到集数也读不到备案号时，静默多少秒才第一次判广告（横屏正片只有备案号一个指纹，给足容错） */
    private static final int LAND_SILENT_TICKS = 8;
    /** 横屏已经滑过一次后，静默多少秒就允许再滑（连续广告要跟上节奏） */
    private static final int LAND_SILENT_AFTER_SWIPE = 3;
    /** 用户手指在屏幕上时暂停自动上滑 */
    private static volatile long userTouchUntil = 0L;
    /** 手指正按着（长按倍速会按好几秒，必须整段压制） */
    private static volatile boolean touchDown = false;
    private static volatile long touchStartAt = 0L;
    /** 按住超过这个时长还没收到抬手指事件，视为事件丢了，自动放开 */
    private static final long TOUCH_STUCK_MS = 30_000L;
    /** 横屏下连续多少轮没有正片指纹 */
    private static int landSilent = 0;
    /** 最近一次看到倍速提示的时间：长按加速时"第N集"会消失，不能当广告 */
    private static volatile long lastSpeedAt = 0L;
    /** 倍速提示消失后的冷静期，等播放器 UI 恢复 */
    private static final long SPEED_CALM_MS = 8_000L;
    /** 事件驱动判定的最小间隔 */
    private static long lastFastTick = 0L;
    private static String lastSummary = "";

    /** 这些界面不碰：系统弹窗、设置、安装器、权限页 */
    private static final String[] SKIP_PACKAGES = {
            "com.android.intentresolver", "com.android.systemui", "com.android.settings",
            "com.android.packageinstaller", "com.google.android.packageinstaller",
            "com.android.permissioncontroller", "com.google.android.permissioncontroller",
            "com.vivo.settings", "com.android.providers.media.module"
    };

    private static final Runnable LOOP = new Runnable() {
        @Override
        public void run() {
            if (!running) return;
            round++;
            tick(false);
            H.postDelayed(this, TICK_MS);
        }
    };

    private AutoPilot() {
    }

    public static boolean isRunning() {
        return running;
    }

    /** 用户希望的开关状态（落盘），服务被 ROM 回收重新绑定后靠它自动恢复 */
    public static boolean wantOn(android.content.Context c) {
        return c.getApplicationContext()
                .getSharedPreferences(PREF, android.content.Context.MODE_PRIVATE)
                .getBoolean(K_WANT, false);
    }

    private static void setWantOn(android.content.Context c, boolean v) {
        if (c == null) return;
        c.getApplicationContext()
                .getSharedPreferences(PREF, android.content.Context.MODE_PRIVATE)
                .edit().putBoolean(K_WANT, v).apply();
    }

    public static boolean swipeOnHit() {
        return swipeOnHit;
    }

    public static void setSwipeOnHit(boolean v) {
        swipeOnHit = v;
        LogBus.i("命中后的动作已切换为: " + (v ? "上滑" : "点击"));
    }

    public static int mode() {
        return mode;
    }

    public static String modeName() {
        return running ? "广告页自动上滑" : "关闭";
    }

    public static int hitTotal() {
        return hitCount;
    }

    public static int swipeTotal() {
        return swipeCount;
    }

    /** 手指按下：整段按住期间都不上滑（长按倍速就是靠这个兜住的） */
    public static void noteUserTouch() {
        long now = System.currentTimeMillis();
        if (!touchDown) touchStartAt = now;
        touchDown = true;
        userTouchUntil = now + 2_000L;
    }

    /** 手指抬起：再让 1.5 秒，等界面稳定 */
    public static void noteUserTouchEnd() {
        touchDown = false;
        userTouchUntil = System.currentTimeMillis() + 1_500L;
    }

    /** 红果界面变化时立刻判一次（事件驱动，300ms 节流） */
    public static void onWindowChanged() {
        if (!running) return;
        long now = SystemClock.uptimeMillis();
        if (now - lastFastTick < 300L) return;
        lastFastTick = now;
        H.post(TICK_ONCE);
    }

    private static final Runnable TICK_ONCE = new Runnable() {
        @Override
        public void run() {
            if (!running) return;
            round++;
            tick(false);
        }
    };

    public static String stats() {
        return "第 " + round + " 轮 / 判定广告 " + hitCount + " 次 / 上滑 " + swipeCount
                + " 次 / 最近一屏: " + lastSummary;
    }

    /** 测试：只跑一轮，把判定依据打进日志，不动作 */
    public static void runTest() {
        LogBus.i("收到测试请求：只做结构判定（无截图 / 无 OCR / 不联网）");
        tick(true);
    }

    public static void start() {
        if (running) {
            LogBus.i("自动循环已在运行，忽略重复启动");
            return;
        }
        mode = MODE_ON;
        running = true;
        round = 0;
        clickCount = 0;
        swipeCount = 0;
        hitCount = 0;
        wasPlayback = false;
        missStreak = 0;
        playbackStreak = 0;
        armed = false;
        swipeInAd = 0;
        ClickService cs = ClickService.get();
        if (cs != null) {
            setWantOn(cs, true);
            ServiceNotif.refresh(cs);
        }
        LogBus.i("自动循环已启动：红果进入广告页就上滑一次，回到正片不动（判据：屏幕上真的看不到“第N集”即广告）");
        H.removeCallbacks(LOOP);
        H.postDelayed(LOOP, 800);
    }

    public static void stop() {
        if (running) LogBus.i("自动循环已停止（" + stats() + "）");
        ClickService cs = ClickService.get();
        if (cs != null) {
            setWantOn(cs, false);
            ServiceNotif.refresh(cs);
        }
        running = false;
        mode = MODE_OFF;
        round = 0;
        wasPlayback = false;
        missStreak = 0;
        playbackStreak = 0;
        armed = false;
        swipeInAd = 0;
        H.removeCallbacks(LOOP);
    }

    public static void toggle() {
        if (running) stop();
        else start();
    }

    // ===================== 主循环 =====================

    /** 上一轮 tick 的墙上时间：用来发现进程被系统冻结过 */
    private static long lastTickWall = 0;

    private static void tick(boolean test) {
        ClickService s = ClickService.get();
        if (s == null) {
            LogBus.e("[自动] 无障碍服务未连接，无法执行");
            return;
        }
        if (!test) {
            long nowW = System.currentTimeMillis();
            if (lastTickWall > 0 && nowW - lastTickWall > 8_000L) {
                LogBus.w("[自动] 循环停顿了 " + ((nowW - lastTickWall) / 1000)
                        + " 秒（疑似被系统冻结），现已恢复；如频繁出现请给本应用开『后台高耗电』");
            }
            lastTickWall = nowW;
        }
        if (!test) {
            // 熄屏不折腾
            try {
                PowerManager pm = (PowerManager) s.getSystemService(Context.POWER_SERVICE);
                if (pm != null && !pm.isInteractive()) return;
            } catch (Throwable ignore) {
            }
            // 用户手指正按着（长按倍速常见 3~5 秒），整段都不动手
            long nowTouch = System.currentTimeMillis();
            if (touchDown && nowTouch - touchStartAt > TOUCH_STUCK_MS) {
                touchDown = false;
                LogBus.w("[自动] 按住状态超过 30 秒未收到抬起事件，已自动恢复");
            }
            if (touchDown) return;
            if (nowTouch < userTouchUntil) return;
        }
        String pkg = s.currentPackage();
        if (!test && pkg != null && round % 180 == 0) {
            LogBus.i("[心跳] 运行中 · 第 " + round + " 轮 · 前台 " + pkg + " · 已滑 " + swipeCount + " 次");
        }
        if (pkg == null) {
            if (test) LogBus.w("[自动] 拿不到当前窗口（可能是锁屏或系统敏感界面）");
            return;
        }
        if (pkg.equals(s.getPackageName())) {
            if (test) LogBus.w("[自动] 当前在本应用界面，读到的是自己的按钮");
            else if (round % 10 == 1) LogBus.i("[自动] 当前在本应用界面，跳过本轮。请先切到红果");
            return;
        }
        if (isSkipPackage(pkg)) {
            if (test) LogBus.w("[自动] 当前是系统界面（" + pkg + "），测试也跳过");
            else if (round % 10 == 1) LogBus.i("[自动] 当前是系统界面（" + pkg + "），不动作");
            return;
        }
        if (!TARGET_PKG.equals(pkg)) {
            if (test) LogBus.w("[自动] 当前前台是 " + pkg + "，不是红果，不做判定");
            else if (round % 15 == 1) LogBus.i("[自动] 当前前台是 " + pkg + "，等着切回红果");
            wasPlayback = false;
            missStreak = 0;
            playbackStreak = 0;
            armed = false;
            swipeInAd = 0;
            return;
        }

        String cls = s.currentWindowClass();
        boolean rightPage = cls == null || cls.contains(TARGET_ACT);
        PlayerProbe.Result p = PlayerProbe.scan(s.getRootInActiveWindow());
        lastSummary = p.summary();
        // 只有"第N集已经读不到"时才把倍速提示当作长按加速的证据；
        // 正片页常驻的倍速按钮不会刷新冷静期，避免广告页永远不判
        if (p.speedHint && !p.episodeText) {
            long sp = System.currentTimeMillis();
            if (sp - lastSpeedAt > 3_000L) {
                LogBus.i("[自动] 检测到倍速提示（" + p.summary() + "），判定为正片里的长按加速");
            }
            lastSpeedAt = sp;
        }

        if (test) {
            LogBus.i("===== 结构判定测试（单轮）=====");
            LogBus.i("第 1 步 目标包名: " + pkg + " / 页面: " + cls);
            LogBus.i("第 2 步 " + p.summary());
            LogBus.i("第 3 步 结论: " + (isLandscape(s) ? "横屏全屏，按正片处理 → 不动作"
                    : p.isPlayback() ? "读到“第N集”或备案号，这是正片 → 不动作"
                    : "读不到“第N集”，这屏是广告 → 上滑一次"));
            LogBus.i("第 4 步 当前累计: " + stats());
            LogBus.i("===== 测试结束 =====");
            return;
        }

        if (!rightPage) {
            if (round % 15 == 1) {
                LogBus.i("[自动] 当前不在播放页（" + cls + "），不判定。本屏: " + p.summary());
            }
            wasPlayback = false;
            missStreak = 0;
            swipeInAd = 0;
            return;
        }

        // 0) 横屏（v8.5.1 按结构判）
        //    横屏播放页是 RecyclerView 里竖排的整屏页，无障碍树里一条文字都没有（实测 文字=0），
        //    所以文字判据在横屏全部失效。真机抓到的指纹：
        //      正片：页面容器 #dzx → #i3y，可见 SurfaceView 1920x1080，可见可点节点 0 个
        //      广告：页面容器 #i5s → #ayh，直播间播放器 ttlive 608x1080，多一个可点 ImageView#gh4
        //    按这个判，不再靠“静默几秒”这种猜法。
        boolean land = isLandscape(s);
        boolean certainAd = false;

        if (land) {
            boolean landPlayback = p.playLayout || p.bigSurface;
            // 广告版式库：用户在广告页点过「识别屏幕」收录的结构，下次遇到同样结构直接当广告
            boolean learnedAd = !landPlayback && LearnedAds.match(s, p.adSig) != null;
            boolean landAd = p.adLayout || p.livePlayer || p.adLabel || p.smallSurface || learnedAd;

            if (p.episodeText || p.speedHint || (landPlayback && !landAd)) {
                if (!wasPlayback) {
                    LogBus.i("[自动] 横屏正片（" + p.summary() + "），待命");
                } else if (round % 60 == 1) {
                    LogBus.i("[自动] 横屏正片播放中，不动作。本屏: " + p.summary());
                }
                wasPlayback = true;
                missStreak = 0;
                landSilent = 0;
                playbackStreak++;
                if (swipeInAd > 0 && playbackStreak >= ARM_TICKS) {
                    swipeInAd = 0;
                    LogBus.i("[自动] 横屏回到正片，解锁");
                }
                return;
            }

            if (!landAd && !p.hasAdSignal() && !p.hasWeb) {
                // 结构既不像正片也不像已知的广告版式：保守不动，只在结构变化时留一条指纹
                String fp = clsOf(s) + " | " + p.nodeCount + "|" + p.visibleClicks + "|" + p.structure;
                if (!fp.equals(lastLandFp)) {
                    lastLandFp = fp;
                    LogBus.i("[横屏指纹] 未知版式 节点=" + p.nodeCount + " 可见可点="
                            + p.visibleClicks + " 结构=" + p.structure + " 签名=" + p.adSig);
                    LogBus.i("[提示] 如果这一屏是广告，点悬浮窗「识别屏幕」即可收进广告版式库，下次自动跳过");
                }
                landSilent++;
                missStreak = 0;
                return;
            }

            certainAd = true;
            String why = p.adLayout ? "命中广告版式 #i5s/#ayh/#dqs"
                    : p.livePlayer ? "命中直播间播放器"
                    : p.adLabel ? "命中「广告」角标"
                    : p.smallSurface ? "命中 608 小画面（竖屏素材嵌在横屏广告里）"
                    : learnedAd ? "命中已收录的广告版式（广告库）"
                    : p.hasAdSignal() ? "命中倒计时/广告位"
                    : "命中 WebView";
            LogBus.i("[自动] 横屏判广告（" + why + "）。本屏: " + p.summary());
        }

        // 1) 正片播放页：不动作；连续稳定几轮才解除广告锁定，避免广告页里“第N集”闪一下就被当成回到正片
        //    备案号单独不能判正片——实测广告页也会挂「（番茄）微短剧备字…」，
        //    所以只在“读到备案号且没有任何广告信号”时才算正片兜底。
        boolean licensePlayback = p.licenseText && !p.hasAdSignal() && !p.episodeHidden;
        if (p.isPlayback() || licensePlayback) {
            if (!wasPlayback) {
                LogBus.i("[自动] 播放页正常（" + p.summary() + "），待命中");
            } else if (round % 30 == 1) {
                LogBus.i("[自动] 播放页正常（" + p.summary() + "），不动作");
            }
            wasPlayback = true;
            missStreak = 0;
            landSilent = 0;
            playbackStreak++;
            if (swipeInAd > 0 && playbackStreak >= ARM_TICKS) {
                swipeInAd = 0;
                LogBus.i("[自动] 回到正片（连续 " + playbackStreak + " 轮），解锁，等下一段广告");
            }
            return;
        }

        // 2) 刚出现过倍速提示：长按加速会让"第N集"消失，先等界面恢复，别急着判广告
        if (System.currentTimeMillis() - lastSpeedAt < SPEED_CALM_MS) {
            if (round % 5 == 1) {
                LogBus.i("[自动] 倍速冷静期内（长按加速常见），暂不判定。本屏: " + p.summary());
            }
            playbackStreak = 0;
            missStreak = 0;
            return;
        }

        // 3) 播放页里读不到"第N集"：就是广告，不需要先见过正片也能判
        playbackStreak = 0;

        // 广告版式库（竖屏也认）：收录时已排除正片，这里再兜一层正片判据
        LearnedAds.Entry learned = LearnedAds.matchEntry(s, p.adSig);
        boolean learnedAdV = learned != null && !p.isPlayback() && !licensePlayback;
        if (learnedAdV) {
            LogBus.i("[自动] 竖屏判广告（命中已收录版式「" + learned.note + "」）。本屏: " + p.summary());
        } else if (learned == null && p.adSig != null && !p.adSig.isEmpty()
                && !p.adSig.equals(lastPortraitSig)) {
            lastPortraitSig = p.adSig;
            LogBus.i("[竖屏指纹] 没命中已知版式 签名=" + p.adSig + " 本屏: " + p.summary());
            LogBus.i("[提示] 如果这一屏是广告，点悬浮窗「识别屏幕」即可收进广告版式库，下次自动跳过");
        }

        // 3) 读不到“第N集”：广告。有倒计时角标或落地页 CTA 时不再等第二次确认，直接动手
        boolean strongAd = certainAd || p.hasAdSignal() || learnedAdV;
        missStreak = strongAd ? CONFIRM_TICKS : missStreak + 1;
        if (missStreak < CONFIRM_TICKS) {
            LogBus.i("[自动] 读不到“第N集”（第 " + missStreak + "/" + CONFIRM_TICKS
                    + " 次），再确认一次。本屏: " + p.summary());
            return;
        }

        // 4) 本条广告已滑过：3 秒后还是广告，说明是连播的下一条，允许再滑（最多 MAX_SWIPE_PER_AD 次）
        if (swipeInAd >= MAX_SWIPE_PER_AD) {
            if (round % 15 == 1) {
                LogBus.i("[自动] 广告页仍在（本条已滑 " + swipeInAd + " 次，到上限），不动作");
            }
            return;
        }

        long now = System.currentTimeMillis();
        // 连播广告要跟得上：第一次用常规冷却，后续 2.2 秒就允许再滑
        long cooldown = swipeInAd == 0 ? ACTION_COOLDOWN : 2_200L;
        if (now - lastActionAt < cooldown) return;
        lastActionAt = now;
        swipeInAd++;
        if (swipeInAd == 1) hitCount++;
        armed = false;
        missStreak = 0;
        landSilent = 0;
        swipeCount++;
        ClickService cs0 = ClickService.get();
        if (cs0 != null) {
            if (swipeInAd == 1) DailyCounters.bump(cs0, "hit");
            DailyCounters.bump(cs0, "swipe");
        }
        LogBus.i("[自动] 判定广告页（" + p.summary() + "）→ 已触发上滑（第 " + swipeCount
                + " 次，本条广告第 " + swipeInAd + " 滑）");
        if (swipeOnHit) FloatingPanel.collapseIfExpanded();
        if (p.firstTexts != null && !p.firstTexts.isEmpty()) {
            LogBus.i("[自动] 广告页这一屏读到的文字: " + p.firstTexts);
        }
        s.swipeUp();
        ServiceNotif.refresh(s);
        toast("已触发上滑");
    }

    /** 每次真的上滑了，就给用户一个轻提示，不打断当前应用 */
    private static void toast(final String msg) {
        ClickService s = ClickService.get();
        if (s == null) return;
        try {
            android.widget.Toast.makeText(s, msg, android.widget.Toast.LENGTH_SHORT).show();
        } catch (Throwable ignore) {
        }
    }

    private static boolean isSkipPackage(String pkg) {
        for (String p : SKIP_PACKAGES) {
            if (pkg.equals(p) || pkg.startsWith(p + ".")) return true;
        }
        return false;
    }

    /** 当前是不是横屏：横屏全屏播放时无障碍树没有文字，不能当广告判 */
    private static String clsOf(ClickService s) {
        try {
            String c = s.currentWindowClass();
            return c == null ? "?" : c.substring(c.lastIndexOf('.') + 1);
        } catch (Throwable t) {
            return "?";
        }
    }

    private static String lastLandFp = "";
    private static String lastPortraitSig = "";

    private static boolean isLandscape(ClickService s) {
        // 首选窗口类名：红果横屏用的是独立的 ShortSeriesLandActivity，
        // Configuration 在服务里要晚一拍才更新（实测差 1~2 秒），那一拍足够误滑一次
        try {
            String cls = s.currentWindowClass();
            if (cls != null && cls.contains("Land")) return true;
        } catch (Throwable ignore) {
        }
        try {
            return s.getResources().getConfiguration().orientation
                    == Configuration.ORIENTATION_LANDSCAPE;
        } catch (Throwable t) {
            return false;
        }
    }
}
