package com.tapstudio.tapa11y;

import android.content.Context;
import android.graphics.Color;
import android.graphics.PixelFormat;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.util.DisplayMetrics;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.WindowManager;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

/**
 * 悬浮窗：
 *   展开态 —— 圆角小卡片：状态点 + 运行状态 + 已上滑次数 + 「暂停服务 / 继续服务」+ 右上角小叉叉
 *   收起态 —— 屏幕边缘一颗 20% 透明度的小圆点，点一下展开
 *   不操作 6 秒自动吸附回屏幕边缘收起；点卡片以外的地方也会收起；小叉叉 = 关掉整个悬浮窗
 */
public final class FloatingPanel {

    private static FloatingPanel sInstance;

    /** 小圆点：窗口 46dp（方便点），圆点本身 30dp，离屏幕边缘留 10dp 避开系统边缘手势 */
    private static final int DOT_WIN_DP = 46;
    private static final int DOT_VIEW_DP = 30;
    private static final int EDGE_DP = 10;
    private static final long IDLE_MS = 6000L;
    private static final long TICK_MS = 1500L;

    private final Context ctx;
    private final Handler main = new Handler(Looper.getMainLooper());

    private WindowManager wm;
    /** true = 借用无障碍服务自己的层（TYPE_ACCESSIBILITY_OVERLAY），不需要悬浮窗权限 */
    private boolean a11yLayer;
    private WindowManager.LayoutParams lp;
    private FrameLayout root;
    private LinearLayout card;
    private View dot;
    private View dotInner;
    private TextView tvStatus;
    private TextView tvStats;
    private TextView btnPause;
    /** 识别屏幕按钮：手动抓当前节点树进日志 */
    private TextView btnDump;
    private TextView tvDotMark;

    private boolean attached;
    private boolean expanded;
    private int screenW, screenH;
    private int cardX, cardY, dockY;
    /** 窗口实际坐标与 lp 的偏差（状态栏等 inset 造成），用来自动校正 */
    private int offX, offY;
    /** 期望的屏幕坐标 */
    private int wantX, wantY;
    private boolean dockRight = true;

    private final Runnable idleCollapse = new Runnable() {
        @Override
        public void run() {
            if (expanded) collapse();
        }
    };

    private final Runnable tick = new Runnable() {
        @Override
        public void run() {
            if (!attached) return;
            refreshStatus();
            main.postDelayed(this, TICK_MS);
        }
    };

    private FloatingPanel(Context ctx) {
        this.ctx = ctx.getApplicationContext();
    }

    public static FloatingPanel get(Context ctx) {
        if (sInstance == null) sInstance = new FloatingPanel(ctx);
        return sInstance;
    }

    public boolean isAttached() {
        return attached;
    }

    public static boolean canOverlay(Context ctx) {
        // 有系统悬浮窗权限最省事；没有也行——无障碍服务可以直接叠加
        // TYPE_ACCESSIBILITY_OVERLAY 窗口，不需要任何授权
        if (Build.VERSION.SDK_INT < 23) return true;
        if (Settings.canDrawOverlays(ctx)) return true;
        return ClickService.get() != null;
    }

    /** 无障碍服务被系统断开时调用：叠加层窗口会一起消失，这里复位状态，等重连后重建 */
    public static void resetOnServiceGone() {
        FloatingPanel p = sInstance;
        if (p == null) return;
        p.hide();
        p.a11yLayer = false;
        sInstance = null;
    }

    /** 自动上滑前调用：展开的卡片会挡住注入的手势，先收起来 */
    public static void collapseIfExpanded() {
        FloatingPanel p = sInstance;
        if (p != null && p.attached && p.expanded) {
            p.main.post(new Runnable() {
                @Override
                public void run() {
                    p.collapse();
                }
            });
        }
    }

    // ============================ 显示 / 隐藏 ============================

    public void show() {
        if (attached) {
            // 服务一断，叠加层窗口就被系统悄悄摘掉了，此时 attached 还记着 true，
            // 不重建就会"点了没反应、也看不到窗"
            if (root == null || !root.isAttachedToWindow()) {
                LogBus.w("[悬浮窗] 旧窗口已脱离，重建");
                attached = false;
                expanded = false;
                root = null;
                card = null;
                dot = null;
                a11yLayer = false;
            } else {
                if (!expanded) expand();
                return;
            }
        }
        if (!canOverlay(ctx)) {
            LogBus.e("没有悬浮窗权限，无法显示悬浮窗。请点『悬浮窗权限』授权后再试");
            return;
        }
        // 服务在就用它自己的层：窗口随服务销毁，不会留下点不动的僵尸图标
        ClickService svc = ClickService.get();
        a11yLayer = Build.VERSION.SDK_INT >= 26 && svc != null;
        Context host = a11yLayer ? svc : ctx;
        wm = (WindowManager) host.getSystemService(Context.WINDOW_SERVICE);
        if (wm == null) {
            LogBus.e("WindowManager 获取失败");
            return;
        }
        if (a11yLayer) LogBus.i("[悬浮窗] 走无障碍叠加层，不需要悬浮窗权限");
        DisplayMetrics dm = ctx.getResources().getDisplayMetrics();
        screenW = dm.widthPixels;
        screenH = dm.heightPixels;
        if (dockY == 0) dockY = (int) (screenH * 0.35f);

        root = new FrameLayout(ctx);
        // 关键：让无障碍忽略整个悬浮窗，否则它会被当成"当前窗口"，自动上滑直接失效
        root.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);
        card = buildCard();
        dot = buildDot();

        FrameLayout.LayoutParams cardLp = new FrameLayout.LayoutParams(
                dp(214), FrameLayout.LayoutParams.WRAP_CONTENT);
        cardLp.leftMargin = cardX;
        cardLp.topMargin = cardY;
        root.addView(card, cardLp);

        FrameLayout.LayoutParams dotLp = new FrameLayout.LayoutParams(dp(DOT_WIN_DP), dp(DOT_WIN_DP));
        root.addView(dot, dotLp);

        lp = new WindowManager.LayoutParams(
                dp(DOT_WIN_DP), dp(DOT_WIN_DP),
                overlayType(),
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                        | WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS
                        | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                PixelFormat.TRANSLUCENT);
        lp.gravity = Gravity.TOP | Gravity.START;

        applyCollapsedLayout();
        try {
            wm.addView(root, lp);
            attached = true;
            // 布局完成后再量一次真实位置，把状态栏等 inset 的偏差校正掉
            root.post(new Runnable() {
                @Override
                public void run() {
                    if (root == null) return;
                    int[] loc = new int[2];
                    root.getLocationOnScreen(loc);
                    int dx = loc[0] - lp.x;
                    int dy = loc[1] - lp.y;
                    if (dx != 0 || dy != 0) {
                        offX = dx;
                        offY = dy;
                        applyCollapsedLayout();
                        try {
                            wm.updateViewLayout(root, lp);
                        } catch (Throwable ignore) {
                        }
                    }
                    LogBus.i("悬浮窗位置: 屏幕 " + loc[0] + "," + loc[1]
                            + " / 校正偏移 " + offX + "," + offY);
                }
            });
        } catch (Throwable t) {
            LogBus.e("添加悬浮窗失败（常见于 ROM 禁止后台弹窗）", t);
            root = null;
            return;
        }
        showCollapsed();
        main.removeCallbacks(tick);
        main.postDelayed(tick, TICK_MS);
        LogBus.i("悬浮窗已显示（收起为小圆点，点一下展开）");
    }

    public void hide() {
        main.removeCallbacks(idleCollapse);
        main.removeCallbacks(tick);
        if (root != null && wm != null) {
            try {
                wm.removeView(root);
            } catch (Throwable ignore) {
            }
        }
        attached = false;
        expanded = false;
        a11yLayer = false;
        root = null;
        card = null;
        dot = null;
        LogBus.i("悬浮窗已关闭");
    }

    // ============================ 展开 / 收起 ============================

    private void showCollapsed() {
        expanded = false;
        main.removeCallbacks(idleCollapse);
        if (card == null || dot == null) return;
        card.setVisibility(View.GONE);
        dot.setVisibility(View.VISIBLE);
        applyCollapsedLayout();
        if (attached) {
            try {
                wm.updateViewLayout(root, lp);
            } catch (Throwable ignore) {
            }
        }
    }

    private void expand() {
        if (!attached || card == null || dot == null) return;
        expanded = true;
        dot.setVisibility(View.GONE);
        card.setVisibility(View.VISIBLE);

        lp.width = WindowManager.LayoutParams.MATCH_PARENT;
        lp.height = WindowManager.LayoutParams.MATCH_PARENT;
        lp.x = 0;
        lp.y = 0;
        try {
            wm.updateViewLayout(root, lp);
        } catch (Throwable ignore) {
        }

        FrameLayout.LayoutParams clp = (FrameLayout.LayoutParams) card.getLayoutParams();
        if (cardX <= 0 && cardY <= 0) {
            cardX = screenW - dp(214) - dp(12);
            cardY = Math.max(dp(120), Math.min(dockY, screenH / 3));
        }
        cardX = Math.max(dp(4), Math.min(cardX, screenW - dp(214) - dp(4)));
        cardY = Math.max(dp(4), Math.min(cardY, screenH - dp(220)));
        clp.leftMargin = cardX;
        clp.topMargin = cardY;
        card.setLayoutParams(clp);

        refreshStatus();
        main.removeCallbacks(idleCollapse);
        main.postDelayed(idleCollapse, IDLE_MS);
    }

    private void collapse() {
        if (!attached) return;
        // 收起时把卡片位置记下来，下次展开还在原处
        if (card != null) {
            FrameLayout.LayoutParams clp = (FrameLayout.LayoutParams) card.getLayoutParams();
            cardX = clp.leftMargin;
            cardY = clp.topMargin;
            dockRight = (cardX + dp(214) / 2) >= screenW / 2;
            dockY = Math.max(dp(40), Math.min(cardY, screenH - dp(DOT_WIN_DP) - dp(40)));
        }
        showCollapsed();
    }

    private void applyCollapsedLayout() {
        if (lp == null) return;
        lp.width = dp(DOT_WIN_DP);
        lp.height = dp(DOT_WIN_DP);
        wantX = dockRight ? screenW - dp(DOT_WIN_DP) - dp(EDGE_DP) : dp(EDGE_DP);
        wantY = dockY;
        lp.x = wantX - offX;
        lp.y = wantY - offY;
    }

    /** 拖动时按屏幕坐标写回 */
    private void moveTo(int sx, int sy) {
        wantX = Math.max(0, Math.min(sx, screenW - dp(DOT_WIN_DP)));
        wantY = Math.max(0, Math.min(sy, screenH - dp(DOT_WIN_DP)));
        lp.x = wantX - offX;
        lp.y = wantY - offY;
    }

    // ============================ 界面搭建 ============================

    private LinearLayout buildCard() {
        LinearLayout box = new LinearLayout(ctx);
        box.setOrientation(LinearLayout.VERTICAL);
        final Skin.T sk = Skin.cur(ctx);
        GradientDrawable bg = new GradientDrawable();
        bg.setCornerRadius(dp(18));
        bg.setColor(sk.cardBg);
        bg.setStroke(dp(2), sk.cardStroke);
        box.setBackground(bg);
        box.setPadding(dp(14), dp(12), dp(14), dp(14));
        box.setClickable(true); // 吃掉点击，避免点到卡片空白就收起

        // 标题行：果果无广 + 小叉叉
        LinearLayout titleRow = new LinearLayout(ctx);
        titleRow.setOrientation(LinearLayout.HORIZONTAL);
        titleRow.setGravity(Gravity.CENTER_VERTICAL);

        TextView title = new TextView(ctx);
        title.setText("果果无广");
        title.setTextColor(sk.brandDeep);
        title.setTextSize(13);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        LinearLayout.LayoutParams tLp = new LinearLayout.LayoutParams(0,
                LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        titleRow.addView(title, tLp);

        TextView close = new TextView(ctx);
        close.setText("✕");
        close.setTextColor(sk.brandDeep);
        close.setTextSize(15);
        close.setGravity(Gravity.CENTER);
        close.setBackground(roundBg(sk.chipBg, 999, sk.brandDeep));
        close.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                hide();
            }
        });
        titleRow.addView(close, new LinearLayout.LayoutParams(dp(26), dp(26)));
        box.addView(titleRow);

        // 状态行：圆点 + 文案
        LinearLayout statusRow = new LinearLayout(ctx);
        statusRow.setOrientation(LinearLayout.HORIZONTAL);
        statusRow.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams srLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        srLp.topMargin = dp(10);

        tvDotMark = new TextView(ctx);
        tvDotMark.setText("●");
        tvDotMark.setTextSize(9);
        tvDotMark.setTextColor(sk.brand);
        statusRow.addView(tvDotMark, new LinearLayout.LayoutParams(dp(16),
                LinearLayout.LayoutParams.WRAP_CONTENT));

        tvStatus = new TextView(ctx);
        tvStatus.setText("广告页自动上滑：运行中");
        tvStatus.setTextColor(sk.bodyText);
        tvStatus.setTextSize(11.5f);
        statusRow.addView(tvStatus, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT));
        box.addView(statusRow, srLp);

        tvStats = new TextView(ctx);
        tvStats.setText("已判定 0 次 · 已上滑 0 次");
        tvStats.setTextColor(sk.hintColor);
        tvStats.setTextSize(10);
        LinearLayout.LayoutParams stLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        stLp.topMargin = dp(3);
        box.addView(tvStats, stLp);

        // 暂停 / 继续
        btnPause = new TextView(ctx);
        btnPause.setText("暂停服务");
        btnPause.setTextColor(sk.primaryText);
        btnPause.setTextSize(12);
        btnPause.setGravity(Gravity.CENTER);
        GradientDrawable pauseBg = new GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                new int[]{sk.primaryTop, sk.primaryBottom});
        pauseBg.setCornerRadius(dp(14));
        pauseBg.setStroke(dp(1.2f), sk.primaryStroke);
        btnPause.setBackground(pauseBg);
        btnPause.setPadding(0, dp(9), 0, dp(9));
        LinearLayout.LayoutParams bLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        bLp.topMargin = dp(12);
        btnPause.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                if (AutoPilot.isRunning()) {
                    AutoPilot.stop();
                } else {
                    AutoPilot.start();
                }
                refreshStatus();
                main.removeCallbacks(idleCollapse);
                main.postDelayed(idleCollapse, IDLE_MS);
            }
        });
        box.addView(btnPause, bLp);

        // 识别屏幕：把当前这一屏的完整节点树打进日志（横屏没有文字，靠结构对比找广告特征）
        btnDump = new TextView(ctx);
        btnDump.setText("识别屏幕");
        btnDump.setTextColor(sk.brandDeep);
        btnDump.setTextSize(11.5f);
        btnDump.setGravity(Gravity.CENTER);
        btnDump.setBackground(roundBg(sk.chipBg, 14, sk.cardStroke));
        btnDump.setPadding(0, dp(7), 0, dp(7));
        LinearLayout.LayoutParams dLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        dLp.topMargin = dp(7);
        btnDump.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                btnDump.setText("已写入日志");
                main.postDelayed(new Runnable() {
                    @Override
                    public void run() {
                        btnDump.setText("识别屏幕");
                    }
                }, 1600L);
                try {
                    // 单击：打一行可见节点指纹；若这一屏是没见过的横屏版式，顺手收进广告版式库
                    String msg = PlayerProbe.learnCurrent(ctx);
                    Toast.makeText(ctx, msg, Toast.LENGTH_SHORT).show();
                    PlayerProbe.fingerprint("手动");
                } catch (Throwable t) {
                    LogBus.w("识别屏幕失败：" + t);
                }
                main.removeCallbacks(idleCollapse);
                main.postDelayed(idleCollapse, IDLE_MS);
            }
        });
        // 长按：出完整节点树，排障时才用（日志会很长）
        btnDump.setOnLongClickListener(new View.OnLongClickListener() {
            @Override
            public boolean onLongClick(View v) {
                btnDump.setText("完整树已写入");
                main.postDelayed(new Runnable() {
                    @Override
                    public void run() {
                        btnDump.setText("识别屏幕");
                    }
                }, 1600L);
                try {
                    PlayerProbe.dumpAll("完整树");
                } catch (Throwable t) {
                    LogBus.w("完整树失败：" + t);
                }
                main.removeCallbacks(idleCollapse);
                main.postDelayed(idleCollapse, IDLE_MS);
                return true;
            }
        });
        box.addView(btnDump, dLp);

        // 拖动卡片
        final float[] down = new float[2];
        final int[] start = new int[2];
        final boolean[] moved = new boolean[1];
        titleRow.setOnTouchListener(new View.OnTouchListener() {
            @Override
            public boolean onTouch(View v, MotionEvent e) {
                switch (e.getActionMasked()) {
                    case MotionEvent.ACTION_DOWN:
                        down[0] = e.getRawX();
                        down[1] = e.getRawY();
                        FrameLayout.LayoutParams clp = (FrameLayout.LayoutParams) card.getLayoutParams();
                        start[0] = clp.leftMargin;
                        start[1] = clp.topMargin;
                        moved[0] = false;
                        main.removeCallbacks(idleCollapse);
                        return true;
                    case MotionEvent.ACTION_MOVE:
                        int nx = start[0] + (int) (e.getRawX() - down[0]);
                        int ny = start[1] + (int) (e.getRawY() - down[1]);
                        if (Math.abs(e.getRawX() - down[0]) > dp(6)
                                || Math.abs(e.getRawY() - down[1]) > dp(6)) moved[0] = true;
                        nx = Math.max(dp(4), Math.min(nx, screenW - dp(214) - dp(4)));
                        ny = Math.max(dp(4), Math.min(ny, screenH - dp(220)));
                        FrameLayout.LayoutParams l = (FrameLayout.LayoutParams) card.getLayoutParams();
                        l.leftMargin = nx;
                        l.topMargin = ny;
                        card.setLayoutParams(l);
                        return true;
                    case MotionEvent.ACTION_UP:
                    case MotionEvent.ACTION_CANCEL:
                        FrameLayout.LayoutParams u = (FrameLayout.LayoutParams) card.getLayoutParams();
                        cardX = u.leftMargin;
                        cardY = u.topMargin;
                        main.removeCallbacks(idleCollapse);
                        main.postDelayed(idleCollapse, IDLE_MS);
                        return true;
                }
                return false;
            }
        });

        // 点卡片以外的地方 → 收起
        root.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                if (expanded) collapse();
            }
        });
        return box;
    }

    private View buildDot() {
        FrameLayout wrap = new FrameLayout(ctx);

        final Skin.T sk = Skin.cur(ctx);
        final View circle = new View(ctx);
        GradientDrawable ring = new GradientDrawable();
        ring.setShape(GradientDrawable.OVAL);
        ring.setColor(sk.primaryBottom);
        ring.setStroke(dp(1.5f), 0xFFFFFFFF);
        circle.setBackground(ring);
        circle.setAlpha(0.2f);   // 不点的时候只有 20% 透明度
        FrameLayout.LayoutParams clp = new FrameLayout.LayoutParams(dp(DOT_VIEW_DP), dp(DOT_VIEW_DP));
        clp.gravity = Gravity.CENTER;
        wrap.addView(circle, clp);

        dotInner = circle;

        final float[] down = new float[2];
        final int[] start = new int[2];
        final boolean[] moved = new boolean[1];

        wrap.setOnTouchListener(new View.OnTouchListener() {
            @Override
            public boolean onTouch(View v, MotionEvent e) {
                switch (e.getActionMasked()) {
                    case MotionEvent.ACTION_DOWN:
                        down[0] = e.getRawX();
                        down[1] = e.getRawY();
                        start[0] = wantX;
                        start[1] = wantY;
                        moved[0] = false;
                        circle.setAlpha(1f);
                        return true;
                    case MotionEvent.ACTION_MOVE:
                        if (Math.abs(e.getRawX() - down[0]) > dp(6)
                                || Math.abs(e.getRawY() - down[1]) > dp(6)) moved[0] = true;
                        moveTo((int) (start[0] + (e.getRawX() - down[0])),
                                (int) (start[1] + (e.getRawY() - down[1])));
                        try {
                            wm.updateViewLayout(root, lp);
                        } catch (Throwable ignore) {
                        }
                        return true;
                    case MotionEvent.ACTION_UP:
                        circle.setAlpha(0.2f);
                        if (!moved[0]) {
                            expand();
                            return true;
                        }
                        dockRight = wantX + dp(DOT_WIN_DP) / 2 >= screenW / 2;
                        dockY = wantY;
                        applyCollapsedLayout();
                        try {
                            wm.updateViewLayout(root, lp);
                        } catch (Throwable ignore) {
                        }
                        return true;
                    case MotionEvent.ACTION_CANCEL:
                        circle.setAlpha(0.2f);
                        return true;
                }
                return false;
            }
        });
        return wrap;
    }

    private void refreshStatus() {
        if (tvStatus == null) return;
        boolean on = AutoPilot.isRunning();
        if (RunState.reconnecting) {
            tvStatus.setText("无障碍 ◌   服务 重连中…");
        } else {
            tvStatus.setText(on ? "广告页自动上滑：运行中" : "广告页自动上滑：已暂停");
        }
        Skin.T sk = Skin.cur(ctx);
        if (tvDotMark != null) tvDotMark.setTextColor(on ? sk.brand : sk.hintColor);
        if (btnPause != null) btnPause.setText(on ? "暂停服务" : "继续服务");
        if (tvStats != null) {
            tvStats.setText("已判定 " + AutoPilot.hitTotal() + " 次 · 已上滑 "
                    + AutoPilot.swipeTotal() + " 次");
        }
        // 收起态的小圆点也反映状态：暂停时变黄
        if (dotInner != null && dotInner.getBackground() instanceof GradientDrawable) {
            GradientDrawable g = (GradientDrawable) dotInner.getBackground();
            g.setColor(on ? sk.primaryBottom : sk.hintColor);
        }
    }

    /** 主题切换后重建悬浮窗（保持原来的展开 / 收起状态） */
    public void reskin() {
        main.post(new Runnable() {
            @Override
            public void run() {
                if (!attached) return;
                boolean wasExpanded = expanded;
                hide();
                show();
                if (wasExpanded && attached) expand();
            }
        });
    }

    // ============================ 杂项 ============================

    private int overlayType() {
        if (a11yLayer) return WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY;
        return Build.VERSION.SDK_INT >= 26
                ? WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
                : WindowManager.LayoutParams.TYPE_PHONE;
    }

    private GradientDrawable roundBg(int color, int radiusDp, int strokeColor) {
        GradientDrawable g = new GradientDrawable();
        g.setCornerRadius(dp(radiusDp));
        g.setColor(color);
        if (strokeColor != 0) g.setStroke(dp(1), strokeColor);
        return g;
    }

    private int dp(float v) {
        return (int) (v * ctx.getResources().getDisplayMetrics().density + 0.5f);
    }
}
