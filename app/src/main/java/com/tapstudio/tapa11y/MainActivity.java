package com.tapstudio.tapa11y;

import android.accessibilityservice.AccessibilityServiceInfo;
import android.app.Activity;
import android.app.AlertDialog;
import android.app.PendingIntent;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.DialogInterface;
import android.content.Intent;
import android.content.pm.ShortcutInfo;
import android.content.pm.ShortcutManager;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.Icon;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.PowerManager;
import android.provider.Settings;
import android.util.DisplayMetrics;
import android.view.MotionEvent;
import android.view.View;
import android.view.accessibility.AccessibilityManager;
import android.view.animation.OvershootInterpolator;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import rikka.shizuku.Shizuku;

import java.util.List;

public class MainActivity extends Activity implements LogBus.Listener {

    /** 红果短剧包名 */
    private static final String RED_PKG = "com.phoenix.read";
    /** 快捷方式名字 */
    /** 快捷方式带进来的标记：进主界面后自动跳红果 */
    public static final String EXTRA_AUTO_RED = "auto_open_red";

    private TextView tvStatus, tvSummary, tvLog;
    private ScrollView scrollLog;
    private final Handler main = new Handler(Looper.getMainLooper());
    private List<Diag.Item> lastItems;
    private long lastLaunchHeal = 0L;

    /** 打开 App 后自动跑完“授权 → 开权限 → 进红果”的流程 */
    private boolean autoFlowStarted = false;
    private boolean autoGrantTried = false;
    private boolean autoJumped = false;
    /** 用户点开日志面板：说明在排障，不要把他弹进红果 */
    private boolean logExpanded = false;
    private static final String REPO_URL = "https://github.com/jgiosh1/gugu-no-ad";
    /** 这一次是从无障碍设置页回来的：回来就直接进红果，平时打开 App 不打扰 */
    private boolean fromA11y = false;
    /** 运行日志默认收起，点按钮才展开 */
    private boolean logOpen = false;
    private Button btnLogToggle;
    private boolean autoOverlayAsked = false;
    private boolean autoA11yPageOpened = false;

    private final Runnable refresh = new Runnable() {
        @Override
        public void run() {
            updateStatus();
            main.postDelayed(this, 1000);
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        LogBus.init(this);
        setContentView(R.layout.activity_main);

        tvStatus = (TextView) findViewById(R.id.tvStatus);
        tvSummary = (TextView) findViewById(R.id.tvSummary);
        tvLog = (TextView) findViewById(R.id.tvLog);
        scrollLog = (ScrollView) findViewById(R.id.scrollLog);
        setupAbout();
        // Android 13+ 通知权限：没有它，通知栏常驻看不见（服务本身仍会跑）
        try {
            if (Build.VERSION.SDK_INT >= 33
                    && checkSelfPermission("android.permission.POST_NOTIFICATIONS")
                    != android.content.pm.PackageManager.PERMISSION_GRANTED) {
                requestPermissions(new String[]{"android.permission.POST_NOTIFICATIONS"}, 9101);
            }
        } catch (Throwable ignore) {
        }

        // 日志默认收起：少一屏噪音，需要排障时再点开
        btnLogToggle = (Button) findViewById(R.id.btnLogToggle);
        if (scrollLog != null) scrollLog.setVisibility(View.GONE);
        if (btnLogToggle != null) {
            btnLogToggle.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    logExpanded = scrollLog != null && scrollLog.getVisibility() != View.VISIBLE;
                    toggleLog();
                }
            });
        }

        // Shizuku binder 到位就立刻刷新状态（Sticky 版在已就位时会马上回调一次）
        try {
            Shizuku.addBinderReceivedListenerSticky(new Shizuku.OnBinderReceivedListener() {
                @Override
                public void onBinderReceived() {
                    LogBus.i("[Shizuku] 收到 binder");
                    runOnUiThread(new Runnable() {
                        @Override
                        public void run() {
                            updateStatus();
                        }
                    });
                }
            });
        } catch (Throwable ignore) {
        }

        // 标题描边（动漫风）：深浅两套配色
        boolean night = isNight();
        View title = findViewById(R.id.tvTitle);
        if (title instanceof StrokeTextView) {
            if (night) {
                ((StrokeTextView) title).setStroke(2.4f, 0xFF0B1220);
                ((StrokeTextView) title).setGradient(0xFF9CC6FF, 0xFF4F86E8);
            } else {
                ((StrokeTextView) title).setStroke(2.6f, 0xFFFFFFFF);
                ((StrokeTextView) title).setGradient(0xFF8FC0FF, 0xFF2E66DA);
            }
        }
        // 状态栏 / 导航栏跟页面同色系
        try {
            getWindow().setStatusBarColor(0xFF000000 | getResources().getColor(R.color.page_bg));
            getWindow().setNavigationBarColor(0xFF000000 | getResources().getColor(R.color.bar_bg));
            if (android.os.Build.VERSION.SDK_INT >= 30) {
                android.view.WindowInsetsController c = getWindow().getInsetsController();
                if (c != null) {
                    int light = android.view.WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS
                            | android.view.WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS;
                    // 深色模式下用浅色图标，否则状态栏图标会看不见
                    c.setSystemBarsAppearance(night ? 0 : light, light);
                }
            } else {
                getWindow().getDecorView().setSystemUiVisibility(
                        night ? 0 : android.view.View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR);
            }
        } catch (Throwable ignore) {
        }
        // 按钮按压缩放动效
        if (savedInstanceState == null) {
            main.postDelayed(new Runnable() {
                @Override
                public void run() {
                    autoBootFlow();
                }
            }, 600L);
        }

        handleFromEnable(getIntent());

        // 应用当前主题皮肤（6 套）
        Skin.applyMain(this);
        findViewById(R.id.btnShortcut).setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                addToDesktop();
            }
        });

        findViewById(R.id.btnTheme).setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                Skin.showPicker(MainActivity.this);
            }
        });

        bindPressAnim();
        // 进页面整体淡入 + 上移
        View page = findViewById(R.id.pageScroll);
        if (page != null) {
            page.setAlpha(0f);
            page.setTranslationY(24f);
            page.animate().alpha(1f).translationY(0f).setDuration(320).start();
        }

        LogBus.i("===== 果果无广启动 =====");
        handleAutoRed(getIntent());
        LogBus.i("日志文件: " + LogBus.filePath());
        LogBus.i("提示：手机连电脑后可用 adb logcat -s TapA11y 实时观看");

        findViewById(R.id.btnOpenSettings).setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                openA11ySettings();
            }
        });

        findViewById(R.id.btnDiag).setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                lastItems = Diag.run(MainActivity.this);
                tvSummary.setText(Diag.summary(lastItems));
                Toast.makeText(MainActivity.this,
                        "自检完成，结果见下方日志", Toast.LENGTH_SHORT).show();
            }
        });

        // 清空运行日志（只清界面缓冲，不动磁盘里的历史文件）
        View logClear = findViewById(R.id.tvLogClear);
        if (logClear != null) {
            logClear.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    LogBus.clear();
                    tvLog.setText("");
                    LogBus.i("界面运行日志已清空");
                }
            });
        }

        // 显示 / 隐藏悬浮窗
        findViewById(R.id.btnFloat).setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                FloatingPanel p = FloatingPanel.get(MainActivity.this);
                if (p.isAttached()) {
                    p.hide();
                    Toast.makeText(MainActivity.this, "悬浮窗已关闭", Toast.LENGTH_SHORT).show();
                    return;
                }
                if (!FloatingPanel.canOverlay(MainActivity.this)) {
                    LogBus.e("还没有悬浮窗权限，先点『悬浮窗权限』");
                    Toast.makeText(MainActivity.this, "请先授予悬浮窗权限", Toast.LENGTH_SHORT).show();
                    requestOverlay();
                    return;
                }
                p.show();
                Toast.makeText(MainActivity.this,
                        "悬浮窗已显示：点小圆点展开", Toast.LENGTH_SHORT).show();
            }
        });

        // 手动启动服务：自动启动失效时的兜底（会先把无障碍开关写回去，再拉起自动循环）
        findViewById(R.id.btnStartSvc).setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                LogBus.i("手动启动服务：检查无障碍开关 → 启动自动上滑");
                if (!SelfHeal.isEnabled(MainActivity.this)) {
                    boolean ok = SelfHeal.canWrite(MainActivity.this)
                            && SelfHeal.heal(MainActivity.this);
                    if (!ok) {
                        Toast.makeText(MainActivity.this,
                                "无障碍开关被系统关掉了，请到『无障碍设置』里打开", Toast.LENGTH_LONG).show();
                        LogBus.e("手动启动失败：无障碍开关未开启且无法自动写回");
                        openA11ySettings();
                        return;
                    }
                }
                AutoPilot.start();
                if (!FloatingPanel.get(MainActivity.this).isAttached()
                        && FloatingPanel.canOverlay(MainActivity.this)) {
                    FloatingPanel.get(MainActivity.this).show();
                }
                Toast.makeText(MainActivity.this,
                        "已启动：红果广告页会自动上滑", Toast.LENGTH_SHORT).show();
            }
        });

        // 启动果果：直接跳到红果短剧
        findViewById(R.id.btnLaunchRed).setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                launchRed();
            }
        });

        // Shizuku 一键授权：拿到 WRITE_SECURE_SETTINGS + 电池白名单 + 写回无障碍开关
        findViewById(R.id.btnShizuku).setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                if (!ShizukuGrant.available()) ShizukuGrant.retryBind(MainActivity.this);
                if (!ShizukuGrant.available()) {
                    Toast.makeText(MainActivity.this,
                            "还是连不上 Shizuku。到 Shizuku 首页确认「正在运行」，然后把果果无广从后台划掉、重新打开再点",
                            Toast.LENGTH_LONG).show();
                    LogBus.w("连不上 Shizuku binder（已尝试主动拉取）");
                    return;
                }
                Toast.makeText(MainActivity.this, "正在向 Shizuku 申请权限…", Toast.LENGTH_SHORT).show();
                ShizukuGrant.run(MainActivity.this, new ShizukuGrant.Callback() {
                    @Override
                    public void onResult(boolean ok, String msg) {
                        Toast.makeText(MainActivity.this, msg, Toast.LENGTH_LONG).show();
                        if (!ok) LogBus.w("[Shizuku] " + msg);
                    }
                });
            }
        });
        findViewById(R.id.tvLogCopy).setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                findViewById(R.id.btnCopy).performClick();
            }
        });

        findViewById(R.id.btnOverlayPerm).setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                requestOverlay();
            }
        });

        findViewById(R.id.btnBattery).setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                requestIgnoreBattery();
            }
        });

        findViewById(R.id.btnScan).setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                ClickService s = ClickService.get();
                if (s == null) {
                    LogBus.e("扫描控件失败：无障碍服务未连接");
                    Toast.makeText(MainActivity.this, "无障碍未开启", Toast.LENGTH_SHORT).show();
                } else {
                    s.dumpClickables();
                    Toast.makeText(MainActivity.this, "扫描结果见日志", Toast.LENGTH_SHORT).show();
                }
            }
        });

        findViewById(R.id.btnCopy).setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                String all = "文件日志: " + LogBus.filePath() + "\n\n" + LogBus.dump();
                ClipboardManager cm = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
                if (cm != null) {
                    cm.setPrimaryClip(ClipData.newPlainText("tapa11y-log", all));
                    Toast.makeText(MainActivity.this, "日志已复制", Toast.LENGTH_SHORT).show();
                }
                LogBus.i("日志已复制到剪贴板，共 " + all.length() + " 字符");
            }
        });

        findViewById(R.id.btnClear).setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                LogBus.clear();
                tvLog.setText("");
                LogBus.i("界面日志已清空（文件里的历史记录仍保留，要全删点『9 清空全部日志』）");
            }
        });

        findViewById(R.id.btnClearAll).setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                confirmClearAll();
            }
        });

        findViewById(R.id.btnAdb).setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                copyText(SelfHeal.ADB_CMD);
                Toast.makeText(MainActivity.this,
                        "命令已复制，粘到电脑终端执行一次即可", Toast.LENGTH_LONG).show();
                LogBus.i("已复制授权命令: " + SelfHeal.ADB_CMD);
            }
        });

        findViewById(R.id.btnHeal).setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                if (!SelfHeal.canWrite(MainActivity.this)) {
                    copyText(SelfHeal.ADB_CMD);
                    LogBus.e("自愈未授权，命令已复制到剪贴板，在电脑上执行一次：");
                    LogBus.e("  " + SelfHeal.ADB_CMD);
                    LogBus.e("  执行后回到本页再点一次即可。手机需先开 USB 调试。");
                    Toast.makeText(MainActivity.this,
                            "未授权：命令已复制，需先用 adb 执行一次", Toast.LENGTH_LONG).show();
                    return;
                }
                if (SelfHeal.guardActive(MainActivity.this)) {
                    SelfHeal.disableGuard(MainActivity.this);
                    Toast.makeText(MainActivity.this, "自愈守护已关闭", Toast.LENGTH_SHORT).show();
                } else {
                    SelfHeal.enableGuard(MainActivity.this);
                    if (!SelfHeal.isEnabled(MainActivity.this)) {
                        LogBus.w("开启守护时发现开关本来就是关的，立即恢复一次");
                        SelfHeal.heal(MainActivity.this);
                    }
                    Toast.makeText(MainActivity.this,
                            "自愈守护已开启，每 60 秒巡检一次", Toast.LENGTH_SHORT).show();
                }
            }
        });

        // 主按钮：已隐藏（全自动运行），代码入口保留
        // 长按 = 隐藏的关键字编辑入口（界面上不放按钮，但不影响修改）
        findViewById(R.id.btnScanText).setOnLongClickListener(new View.OnLongClickListener() {
            @Override
            public boolean onLongClick(View v) {
                editKeywords();
                return true;
            }
        });
        findViewById(R.id.btnScanText).setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                if (AutoPilot.isRunning()) {
                    AutoPilot.stop();
                    Toast.makeText(MainActivity.this, "已停止识别", Toast.LENGTH_SHORT).show();
                } else {
                    AutoPilot.start();
                    Toast.makeText(MainActivity.this,
                            "已启动：红果进广告页就上滑一次", Toast.LENGTH_LONG).show();
                }
            }
        });

        findViewById(R.id.btnAutoTest).setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                AutoPilot.runTest();
                Toast.makeText(MainActivity.this,
                        "测试已开始：识别→上滑→再识别，结果看日志", Toast.LENGTH_LONG).show();
            }
        });

        findViewById(R.id.btnAutoMode).setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                chooseAutoMode();
            }
        });

        findViewById(R.id.btnKeywords).setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                editKeywords();
            }
        });

        if (lastItems == null) {
            lastItems = Diag.run(this);
            tvSummary.setText(Diag.summary(lastItems));
        }

        // 打开应用就一条龙：写回无障碍开关 → 显示悬浮窗 → 启动广告页自动上滑
        main.postDelayed(new Runnable() {
            @Override
            public void run() {
                autoStartOnLaunch();
            }
        }, 600);
    }

    /** 打开即全自动：无障碍、悬浮窗、自动循环三件套 */
    private void autoStartOnLaunch() {
        LogBus.i("---- 启动自动配置开始 ----");

        // 1) 无障碍开关
        autoEnableOnLaunch();

        // 2) 悬浮窗
        if (FloatingPanel.canOverlay(this)) {
            FloatingPanel.get(this).show();
        } else {
            LogBus.w("启动检查：还没有悬浮窗权限，自动跳转授权页，勾选后返回即可");
            requestOverlay();
        }

        // 3) 自动循环（广告页自动上滑）
        main.postDelayed(new Runnable() {
            @Override
            public void run() {
                if (AutoPilot.isRunning()) {
                    LogBus.i("启动检查：自动循环已在运行，无需重复开启");
                } else {
                    AutoPilot.start();
                }
                lastItems = Diag.run(MainActivity.this);
                tvSummary.setText(Diag.summary(lastItems));
            }
        }, 2000);
    }

    /** 打开应用时，如果开关又被系统清零了，就直接写回去 —— 不用再进无障碍设置页 */
    private void autoEnableOnLaunch() {
        if (!SelfHeal.canWrite(this)) {
            LogBus.i("未授予 WRITE_SECURE_SETTINGS，启动时无法自动开启无障碍"
                    + "（点『11 复制 adb 授权命令』，在电脑上执行一次即可）");
            return;
        }
        if (SelfHeal.isEnabled(this)) {
            LogBus.i("启动检查：无障碍开关正常，无需处理");
            return;
        }
        long now = System.currentTimeMillis();
        if (now - lastLaunchHeal < 5000) return;
        lastLaunchHeal = now;

        LogBus.w("启动检查：无障碍开关处于关闭状态，自动写回（走 WRITE_SECURE_SETTINGS，不经过设置页）");
        boolean ok = SelfHeal.heal(this);
        if (ok) {
            LogBus.i("已写回开关，等待系统绑定服务…");
            main.postDelayed(new Runnable() {
                @Override
                public void run() {
                    lastItems = Diag.run(MainActivity.this);
                    tvSummary.setText(Diag.summary(lastItems));
                }
            }, 1800);
        } else {
            LogBus.e("自动开启失败：写入被系统拒绝，可能被 ROM 安全策略拦截");
        }
    }

    private void editKeywords() {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        int pad = (int) (12 * getResources().getDisplayMetrics().density);
        box.setPadding(pad, pad, pad, 0);

        final EditText edAll = new EditText(this);
        edAll.setHint("关键字，逗号分隔（命中任意一个就上滑）");
        edAll.setMinLines(5);
        edAll.setGravity(android.view.Gravity.TOP);
        edAll.setText(KeywordStore.raw(this));
        box.addView(edAll);

        new AlertDialog.Builder(this)
                .setTitle("自定义关键字（共 " + KeywordStore.count(this) + " 个）")
                .setView(box)
                .setNegativeButton("取消", null)
                .setPositiveButton("保存", new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface dialog, int which) {
                        KeywordStore.save(MainActivity.this, edAll.getText().toString());
                        LogBus.i("关键字已更新（共 " + KeywordStore.count(MainActivity.this) + " 个）：");
                        LogBus.i("  " + KeywordStore.pretty(MainActivity.this));
                    }
                })
                .setNeutralButton("恢复默认", new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface dialog, int which) {
                        KeywordStore.reset(MainActivity.this);
                        LogBus.i("关键字已恢复默认（共 " + KeywordStore.count(MainActivity.this) + " 个）");
                        LogBus.i("  " + KeywordStore.pretty(MainActivity.this));
                    }
                })
                .show();
    }

    /** 自动循环只有开 / 关，没有场景之分 */
    private void chooseAutoMode() {
        final String[] items = {"开启：识别到任意关键字就上滑", "关闭"};
        int checked = AutoPilot.isRunning() ? 0 : 1;
        LogBus.i("当前命中动作: " + (AutoPilot.swipeOnHit() ? "上滑" : "点击"));
        new AlertDialog.Builder(this)
                .setTitle("自动循环")
                .setSingleChoiceItems(items, checked, new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface dialog, int which) {
                        if (which == 0) {
                            AutoPilot.start();
                        } else {
                            AutoPilot.stop();
                        }
                        dialog.dismiss();
                        Toast.makeText(MainActivity.this,
                                which == 0 ? "已开启：命中关键字就上滑\n请先切到目标应用"
                                        : "已关闭自动循环", Toast.LENGTH_LONG).show();
                    }
                })
                .setNegativeButton("取消", null)
                .setNeutralButton(AutoPilot.swipeOnHit() ? "改用点击" : "改用上滑",
                        new DialogInterface.OnClickListener() {
                            @Override
                            public void onClick(DialogInterface dialog, int which) {
                                AutoPilot.setSwipeOnHit(!AutoPilot.swipeOnHit());
                                Toast.makeText(MainActivity.this,
                                        "命中后动作：" + (AutoPilot.swipeOnHit() ? "上滑" : "点击"),
                                        Toast.LENGTH_SHORT).show();
                            }
                        })
                .show();
    }

    /** 清空全部日志：内存 + 界面 + 磁盘文件 */
    private void confirmClearAll() {
        new AlertDialog.Builder(this)
                .setTitle("清空全部日志？")
                .setMessage("会同时删除内存里的记录和磁盘上的 tapa11y.log，删除后无法恢复。\n\n"
                        + "日志文件：" + LogBus.filePath())
                .setNegativeButton("取消", null)
                .setPositiveButton("清空", new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface dialog, int which) {
                        boolean ok = LogBus.clearAll(MainActivity.this);
                        tvLog.setText("");
                        LogBus.i(ok ? "✅ 已清空全部日志并删除文件"
                                : "已清空内存日志，但文件删除失败（可能被系统占用）");
                        LogBus.i("新的日志从这里开始记录");
                        Toast.makeText(MainActivity.this,
                                ok ? "已清空全部日志" : "内存已清空，文件删除失败",
                                Toast.LENGTH_SHORT).show();
                    }
                })
                .show();
    }

    private void copyText(String s) {
        try {
            ClipboardManager cm = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
            if (cm != null) cm.setPrimaryClip(ClipData.newPlainText("tapa11y", s));
        } catch (Throwable t) {
            LogBus.e("复制到剪贴板失败", t);
        }
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        handleAutoRed(intent);
        handleFromEnable(intent);
    }

    /** 进红果，再把悬浮窗挂上去 */
    private void goRedAndPanel() {
        launchRed();
        main.postDelayed(new Runnable() {
            @Override
            public void run() {
                try {
                    if (FloatingPanel.canOverlay(MainActivity.this)) {
                        FloatingPanel.get(getApplicationContext()).show();
                    }
                } catch (Throwable t) {
                    LogBus.w("快捷方式：悬浮窗没挂上 " + t);
                }
            }
        }, 500L);
    }

    /** 快捷方式启动：按"现在是什么情况"分三种走 */
    private void handleAutoRed(Intent intent) {
        if (intent == null || !intent.getBooleanExtra(EXTRA_AUTO_RED, false)) return;
        intent.removeExtra(EXTRA_AUTO_RED);

        boolean live = a11yMine() && ClickService.get() != null;
        int branch = RunState.shortcutBranch(this, live);

        if (branch == 0) {
            LogBus.i("快捷方式：无障碍已就绪，1 秒后打开红果");
            main.postDelayed(new Runnable() {
                @Override
                public void run() {
                    goRedAndPanel();
                }
            }, 1000L);
            return;
        }

        if (branch == 1) {
            LogBus.i("快捷方式：无障碍掉线 → 重连中 → 进红果");
            RunState.reconnecting = true;
            updateStatus();
            boolean ok = SelfHeal.canWrite(this) && SelfHeal.heal(this);
            LogBus.i("快捷方式：重连结果 " + ok);
            main.postDelayed(new Runnable() {
                @Override
                public void run() {
                    goRedAndPanel();
                }
            }, 800L);
            return;
        }

        LogBus.i("快捷方式：本次开机还没开过无障碍，停在首页");
        main.postDelayed(new Runnable() {
            @Override
            public void run() {
                Toast.makeText(MainActivity.this,
                        "还没开启无障碍：点上面的大按钮开一次，之后点快捷方式就直接看剧",
                        Toast.LENGTH_LONG).show();
            }
        }, 300L);
    }

    /** 刚从无障碍设置页开完开关回跳：0.5 秒进红果 */
    private void handleFromEnable(Intent intent) {
        if (intent == null || !intent.getBooleanExtra("from_a11y", false)) return;
        intent.removeExtra("from_a11y");
        LogBus.i("回跳：无障碍已开，0.5 秒后进红果");
        main.postDelayed(new Runnable() {
            @Override
            public void run() {
                goRedAndPanel();
            }
        }, 500L);
    }

    @Override
    protected void onResume() {
        super.onResume();
        LogBus.addListener(this);
        if (logOpen) {
            tvLog.setText(LogBus.dump());
            scrollToBottom();
        }
        main.post(refresh);
        if (ClickService.get() != null) ServiceNotif.refresh(this);
        refreshLearned();
        // 刚从无障碍开关页回来：如果已经开了，直接告诉用户，不用他自己找状态
        android.content.SharedPreferences sp = getSharedPreferences("gugu", MODE_PRIVATE);
        if (sp.getBoolean("pending_enable", false)) {
            sp.edit().putBoolean("pending_enable", false).apply();
            if (a11yMine()) {
                LogBus.i("[引导] 检测到无障碍已打开，自动接管");
                Toast.makeText(this, "无障碍已打开，开始自动跳过广告", Toast.LENGTH_SHORT).show();
                main.postDelayed(new Runnable() {
                    @Override
                    public void run() {
                        goRedAndPanel();
                    }
                }, 500L);
            } else {
                LogBus.w("[引导] 回到本页但仍未检测到无障碍开启");
            }
        }

        // 从设置页返回时自动再跑一次自检，马上能看到开关是否真的生效
        LogBus.i("---- 回到主界面，自动复检 ----");
        lastItems = Diag.run(this);
        tvSummary.setText(Diag.summary(lastItems));

        // 自愈：只有开了守护、且确实被关掉，才动手
        if (SelfHeal.canWrite(this) && !SelfHeal.isEnabled(this)) {
            LogBus.w("复检发现开关又处于关闭状态，触发自愈");
            if (SelfHeal.heal(this)) {
                LogBus.i("开关已写回，重新检测以确认服务是否重新绑定");
                lastItems = Diag.run(this);
                tvSummary.setText(Diag.summary(lastItems));
            }
        }


        if (autoFlowStarted && !autoJumped) {
            main.postDelayed(new Runnable() {
                @Override
                public void run() {
                    step();
                }
            }, 1000L);
        }
    }

    @Override
    protected void onPause() {
        super.onPause();
        LogBus.removeListener(this);
        main.removeCallbacks(refresh);
    }

    /** 展开 / 收起运行日志 */
    private void toggleLog() {
        logOpen = !logOpen;
        if (scrollLog != null) scrollLog.setVisibility(logOpen ? View.VISIBLE : View.GONE);
        if (btnLogToggle != null) {
            btnLogToggle.setText(logOpen ? "收起运行日志" : "展开运行日志");
        }
        if (logOpen) {
            tvLog.setText(LogBus.dump());
            scrollToBottom();
        }
        LogBus.i(logOpen ? "运行日志已展开" : "运行日志已收起");
    }

    @Override
    public void onNewLine(String line) {
        if (!logOpen) return;   // 收起时不往不可见的控件里堆文本，展开时一次性补全
        tvLog.append(line);
        tvLog.append("\n");
        scrollToBottom();
    }

    private void scrollToBottom() {
        scrollLog.post(new Runnable() {
            @Override
            public void run() {
                scrollLog.fullScroll(View.FOCUS_DOWN);
            }
        });
    }

    /** 一键流程入口 */
    private void autoBootFlow() {
        if (autoFlowStarted) return;
        autoFlowStarted = true;
        LogBus.i("[自动] 启动一键流程：授权 → 开权限 → 进红果");
        step();
    }

    private boolean a11yMine() {
        try {
            AccessibilityManager am =
                    (AccessibilityManager) getSystemService(Context.ACCESSIBILITY_SERVICE);
            if (am == null) return false;
            for (AccessibilityServiceInfo info : am.getEnabledAccessibilityServiceList(
                    AccessibilityServiceInfo.FEEDBACK_ALL_MASK)) {
                if (info != null && info.getResolveInfo() != null
                        && info.getResolveInfo().serviceInfo != null
                        && getPackageName().equals(
                        info.getResolveInfo().serviceInfo.packageName)) {
                    return true;
                }
            }
        } catch (Throwable ignore) {
        }
        return false;
    }


    /** 关于：版本号取真实安装包信息，开源地址点一下复制 */
    private void setupAbout() {
        TextView tvVer = (TextView) findViewById(R.id.tvAboutVersion);
        TextView tvRepo = (TextView) findViewById(R.id.tvAboutRepo);
        if (tvVer != null) {
            String ver = "?";
            long code = 0;
            try {
                if (Build.VERSION.SDK_INT >= 28) {
                    android.content.pm.PackageInfo pi = getPackageManager()
                            .getPackageInfo(getPackageName(), 0);
                    ver = pi.versionName;
                    code = pi.getLongVersionCode();
                } else {
                    android.content.pm.PackageInfo pi = getPackageManager()
                            .getPackageInfo(getPackageName(), 0);
                    ver = pi.versionName;
                    code = pi.versionCode;
                }
            } catch (Throwable ignore) {
            }
            tvVer.setText("版本 " + ver + "（" + code + "）");
        }
        refreshLearned();
        if (tvRepo != null) {
            // 以前 XML 里写了 autoLink="web"，系统自带的链接处理会先吃掉点击直接开浏览器，
            // 我们的复制逻辑根本没机会执行。去掉 autoLink 后：单击只复制，长按才开浏览器。
            tvRepo.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    copyText(REPO_URL);
                    Toast.makeText(MainActivity.this, "开源地址已复制：" + REPO_URL, Toast.LENGTH_LONG).show();
                    LogBus.i("[关于] 开源地址已复制到剪贴板");
                }
            });
            tvRepo.setOnLongClickListener(new View.OnLongClickListener() {
                @Override
                public boolean onLongClick(View v) {
                    try {
                        startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(REPO_URL)));
                    } catch (Throwable t) {
                        Toast.makeText(MainActivity.this, "没有可用的浏览器，地址已在上一条提示里", Toast.LENGTH_SHORT).show();
                    }
                    return true;
                }
            });
        }
    }

    private int dp(float v) {
        return Skin.dp(this, v);
    }

    /** 广告版式库：逐条列出，能改备注、能删除 */
    void refreshLearned() {
        View card = findViewById(R.id.cardLearned);
        if (card != null) card.setBackground(Skin.cardBg(this, Skin.cur(this)));
        Skin.T t = Skin.cur(this);
        TextView tvCount = (TextView) findViewById(R.id.tvLearnedCount);
        TextView tvTip = (TextView) findViewById(R.id.tvLearnedTip);
        LinearLayout box = (LinearLayout) findViewById(R.id.llLearnedRows);
        if (box == null || tvCount == null) return;
        List<LearnedAds.Entry> items = LearnedAds.list(this);
        tvCount.setText(items.size() == 0
                ? "内置 " + LearnedAds.BUILTIN.length + " 种"
                : "内置 " + LearnedAds.BUILTIN.length + " 种 + 自收录 " + items.size() + " 种");
        if (tvTip != null) tvTip.setTextColor(t.hintColor);
        box.removeAllViews();

        // ① 先列内置版式：写在代码里的判据，跟着版本走，不能删
        for (int i = 0; i < LearnedAds.BUILTIN.length; i++) {
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(android.view.Gravity.CENTER_VERTICAL);
            LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            rlp.topMargin = dp(i == 0 ? 4 : 8);
            row.setLayoutParams(rlp);

            LinearLayout left = new LinearLayout(this);
            left.setOrientation(LinearLayout.VERTICAL);
            left.setLayoutParams(new LinearLayout.LayoutParams(0,
                    LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

            TextView name = new TextView(this);
            name.setText("内置 " + (i + 1) + " · " + LearnedAds.BUILTIN[i][0]);
            name.setTextColor(t.bodyText);
            name.setTextSize(11.5f);
            name.setSingleLine(true);
            left.addView(name);

            TextView desc = new TextView(this);
            desc.setText(LearnedAds.BUILTIN[i][1]);
            desc.setTextColor(t.hintColor);
            desc.setTextSize(10.5f);
            desc.setSingleLine(true);
            desc.setEllipsize(android.text.TextUtils.TruncateAt.END);
            left.addView(desc);
            row.addView(left);

            TextView tag = new TextView(this);
            tag.setText("内置");
            tag.setTextColor(t.hintColor);
            tag.setTextSize(10.5f);
            tag.setGravity(android.view.Gravity.CENTER);
            tag.setPadding(dp(10), dp(5), dp(10), dp(5));
            row.addView(tag);

            box.addView(row);
        }

        if (items.isEmpty()) {
            TextView empty = new TextView(this);
            empty.setText("自收录：还没有。遇到上面 5 种都不认的新广告时，在那个广告页点悬浮窗「识别屏幕」即可收录。");
            empty.setTextColor(t.hintColor);
            empty.setTextSize(11f);
            empty.setPadding(0, dp(8), 0, dp(2));
            box.addView(empty);
            return;
        }
        for (int i = 0; i < items.size(); i++) {
            final LearnedAds.Entry e = items.get(i);
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(android.view.Gravity.CENTER_VERTICAL);
            LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            rlp.topMargin = dp(i == 0 ? 4 : 8);
            row.setLayoutParams(rlp);

            LinearLayout left = new LinearLayout(this);
            left.setOrientation(LinearLayout.VERTICAL);
            left.setLayoutParams(new LinearLayout.LayoutParams(0,
                    LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

            TextView name = new TextView(this);
            String note = e.note == null || e.note.isEmpty() ? "未备注" : e.note;
            name.setText("自收录 " + (i + 1) + " · " + note);
            name.setTextColor(t.bodyText);
            name.setTextSize(11.5f);
            name.setSingleLine(true);
            left.addView(name);

            TextView sig = new TextView(this);
            sig.setText(LearnedAds.pretty(e.sig));
            sig.setTextColor(t.hintColor);
            sig.setTextSize(10.5f);
            sig.setSingleLine(true);
            sig.setEllipsize(android.text.TextUtils.TruncateAt.END);
            left.addView(sig);
            row.addView(left);

            TextView btnNote = new TextView(this);
            btnNote.setText("备注");
            btnNote.setTextColor(t.chipText);
            btnNote.setTextSize(11f);
            btnNote.setGravity(android.view.Gravity.CENTER);
            btnNote.setPadding(dp(10), dp(5), dp(10), dp(5));
            btnNote.setBackground(Skin.chipBg(this, t));
            btnNote.setClickable(true);
            btnNote.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    editNote(e.sig, e.note);
                }
            });
            LinearLayout.LayoutParams nlp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            nlp.leftMargin = dp(6);
            row.addView(btnNote, nlp);

            TextView btnDel = new TextView(this);
            btnDel.setText("删除");
            btnDel.setTextColor(t.chipText);
            btnDel.setTextSize(11f);
            btnDel.setGravity(android.view.Gravity.CENTER);
            btnDel.setPadding(dp(10), dp(5), dp(10), dp(5));
            btnDel.setBackground(Skin.chipBg(this, t));
            btnDel.setClickable(true);
            btnDel.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    confirmDelete(e);
                }
            });
            LinearLayout.LayoutParams dlp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            dlp.leftMargin = dp(6);
            row.addView(btnDel, dlp);

            box.addView(row);
        }
    }

    private void editNote(final String sig, final String oldNote) {
        final android.widget.EditText ed = new android.widget.EditText(this);
        ed.setText(oldNote == null ? "" : oldNote);
        ed.setHint("例如：三快竖屏小窗广告 / 直播间带货");
        ed.setSingleLine(true);
        int pad = dp(16);
        ed.setPadding(pad, dp(8), pad, dp(8));
        new android.app.AlertDialog.Builder(this)
                .setTitle("给这个版式写个备注")
                .setView(ed)
                .setNegativeButton("取消", null)
                .setPositiveButton("保存", new android.content.DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(android.content.DialogInterface d, int w) {
                        LearnedAds.setNote(MainActivity.this, sig, ed.getText().toString().trim());
                        refreshLearned();
                        LogBus.i("[收录] 已更新备注：" + sig);
                    }
                }).show();
    }

    private void confirmDelete(final LearnedAds.Entry e) {
        new android.app.AlertDialog.Builder(this)
                .setTitle("删除这一条版式")
                .setMessage("删掉后，这种广告页会重新变回「未知版式」，不会自动上滑。确定删除吗？")
                .setNegativeButton("取消", null)
                .setPositiveButton("删除", new android.content.DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(android.content.DialogInterface d, int w) {
                        LearnedAds.remove(MainActivity.this, e.sig);
                        refreshLearned();
                        LogBus.i("[收录] 已删除版式：" + e.sig);
                        Toast.makeText(MainActivity.this, "已删除", Toast.LENGTH_SHORT).show();
                    }
                }).show();
    }

    /** 一步一步推进，条件满足就跳红果 */
    private void step() {
        if (autoJumped) return;
        final boolean perm = SelfHeal.canWrite(this);
        final boolean a11y = a11yMine() && ClickService.get() != null;
        // 悬浮窗这一项不再只看系统权限：无障碍开着就能用叠加层，一样能显示
        final boolean overlay = FloatingPanel.canOverlay(this);
        LogBus.i("[自动] 当前状态 强开权限=" + perm + " 无障碍=" + a11y + " 悬浮窗=" + overlay);

        if (getIntent() != null && getIntent().getBooleanExtra("from_a11y", false)) fromA11y = true;

        // 关键：没有 Shizuku 也能走到这一步 —— 从开关页回来且无障碍已开，直接进红果
        if (a11y && overlay && fromA11y) {
            autoJumped = true;
            LogBus.i("[自动] 全部功能已就绪，1 秒后进入红果短剧");
            main.postDelayed(new Runnable() {
                @Override
                public void run() {
                    launchRed();
                }
            }, 1000L);
            return;
        }

        // ① 缺强开权限：先找 Shizuku
        if (!perm && !a11y && !autoGrantTried) {
            autoGrantTried = true;
            if (!ShizukuGrant.available()) ShizukuGrant.retryBind(this);
            if (ShizukuGrant.available()) {
                LogBus.i("[自动] 自动请求 Shizuku 授权");
                ShizukuGrant.run(this, new ShizukuGrant.Callback() {
                    @Override
                    public void onResult(boolean ok, String msg) {
                        LogBus.i("[自动] Shizuku 结果：" + msg);
                        main.postDelayed(new Runnable() {
                            @Override
                            public void run() {
                                step();
                            }
                        }, 500L);
                    }
                });
                return;
            }
            LogBus.w("[自动] Shizuku 没运行，跳过强开权限");
        }

        // ② 有强开权限就把无障碍写回去
        if (!a11y && SelfHeal.canWrite(this)) {
            if (SelfHeal.heal(this)) {
                LogBus.i("[自动] 已写回无障碍开关，1.5 秒后复查");
                main.postDelayed(new Runnable() {
                    @Override
                    public void run() {
                        step();
                    }
                }, 1500L);
                return;
            }
        }

        // ③ 悬浮窗没给：弹一次系统授权页
        if (!overlay && !a11y && !autoOverlayAsked) {
            autoOverlayAsked = true;
            LogBus.i("[自动] 申请悬浮窗权限");
            requestOverlay();
            return;
        }

        // ④ 无障碍还是没开：打开一次无障碍设置页
        if (!a11y && !autoA11yPageOpened) {
            autoA11yPageOpened = true;
            LogBus.i("[自动] 打开无障碍设置页，请手动开启果果无广");
            openA11ySettings();
            return;
        }

        // ⑤ 三项其实都齐了（比如从无障碍设置页手动返回、或从桌面重进），
        //    以前这里要求 from_a11y 标记，标记丢了就永远卡在“条件还没齐”。
        //    现在只要三项真的都满足就直接进红果；用户手动展开日志时取消这次跳转。
        if (perm && a11y && overlay) {
            if (logExpanded) {
                LogBus.i("[自动] 三项已就绪，但你正在看日志，留在本页不跳转");
                return;
            }
            autoJumped = true;
            fromA11y = true;
            LogBus.i("[自动] 三项已就绪（无需从开关页返回），1 秒后进入红果短剧");
            main.postDelayed(new Runnable() {
                @Override
                public void run() {
                    launchRed();
                }
            }, 1000L);
            return;
        }

        LogBus.w("[自动] 条件还没齐，留在本页。补齐后再打开一次即可自动进入");
    }

    /** 当前是不是系统深色模式 */
    private boolean isNight() {
        try {
            int mode = getResources().getConfiguration().uiMode
                    & android.content.res.Configuration.UI_MODE_NIGHT_MASK;
            return mode == android.content.res.Configuration.UI_MODE_NIGHT_YES;
        } catch (Throwable t) {
            return false;
        }
    }

    private void updateStatus() {
        boolean sysOn = false;
        boolean mine = false;
        boolean gestures = false;
        try {
            AccessibilityManager am =
                    (AccessibilityManager) getSystemService(Context.ACCESSIBILITY_SERVICE);
            sysOn = am != null && am.isEnabled();
            if (am != null) {
                for (AccessibilityServiceInfo info : am.getEnabledAccessibilityServiceList(
                        AccessibilityServiceInfo.FEEDBACK_ALL_MASK)) {
                    if (info != null && info.getResolveInfo() != null
                            && info.getResolveInfo().serviceInfo != null
                            && getPackageName().equals(
                            info.getResolveInfo().serviceInfo.packageName)) {
                        mine = true;
                        gestures = Caps.canPerformGestures(info);
                    }
                }
            }
        } catch (Throwable ignore) {
        }
        boolean connected = ClickService.get() != null;

        StringBuilder sb = new StringBuilder();
        String head = RunState.reconnecting ? "正在重连服务…"
                : (AutoPilot.isRunning() ? "运行中 ✅" : "已停止");
        sb.append("广告页自动上滑：").append(head);
        sb.append("\n无障碍：").append(mine ? "已开启" : "未开启 ❌");
        sb.append("   服务：").append(connected ? "已连接"
                : (RunState.reconnecting ? "重连中…" : "未连接 ❌"));
        sb.append("\nShizuku：").append(ShizukuGrant.available() ? "运行中" : "未运行 ❌")
                .append("   强开权限：").append(SelfHeal.canWrite(this) ? "有 ✅" : "无 ❌");
        sb.append("\n今日：判定广告 ").append(DailyCounters.get(this, "hit")).append(" 次 / 上滑 ")
                .append(DailyCounters.get(this, "swipe")).append(" 次");
        android.text.SpannableString sp = new android.text.SpannableString(sb.toString());
        int firstEnd = sb.indexOf("\n");
        if (firstEnd > 0) {
            sp.setSpan(new android.text.style.StyleSpan(android.graphics.Typeface.BOLD), 0, firstEnd,
                    android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            sp.setSpan(new android.text.style.RelativeSizeSpan(1.12f), 0, firstEnd,
                    android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        }
        int lastLine = sb.lastIndexOf("判定广告 ");
        if (lastLine >= 0) {
            sp.setSpan(new android.text.style.StyleSpan(android.graphics.Typeface.BOLD), lastLine,
                    sb.length(), android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        }
        tvStatus.setText(sp);

        // 界面上不再放"识别屏幕"按钮：全自动运行，按钮只保留代码入口（隐藏）
        View main = findViewById(R.id.btnScanText);
        main.setVisibility(View.GONE);

        Button floatBtn = (Button) findViewById(R.id.btnFloat);
        if (floatBtn != null) {
            floatBtn.setText(FloatingPanel.get(this).isAttached() ? "隐藏悬浮窗" : "显示悬浮窗");
        }
        Button startBtn = (Button) findViewById(R.id.btnStartSvc);
        if (startBtn != null) {
            startBtn.setText(AutoPilot.isRunning() ? "服务运行中" : "手动启动服务");
        }

    }

    /** 给所有按钮加“按下去缩一下、松开弹回来”的动效 */
    private void bindPressAnim() {
        int[] ids = {R.id.btnStartSvc, R.id.btnFloat, R.id.btnLaunchRed, R.id.btnShizuku,
                R.id.btnOpenSettings, R.id.btnOverlayPerm, R.id.btnDiag};
        for (int id : ids) {
            View v = findViewById(id);
            if (v == null) continue;
            v.setOnTouchListener(new View.OnTouchListener() {
                @Override
                public boolean onTouch(View view, MotionEvent e) {
                    switch (e.getActionMasked()) {
                        case MotionEvent.ACTION_DOWN:
                            view.animate().scaleX(0.94f).scaleY(0.94f)
                                    .setDuration(80).start();
                            break;
                        case MotionEvent.ACTION_UP:
                        case MotionEvent.ACTION_CANCEL:
                            view.animate().scaleX(1f).scaleY(1f)
                                    .setDuration(180)
                                    .setInterpolator(new OvershootInterpolator(2.4f))
                                    .start();
                            break;
                    }
                    return false; // 不消费事件，点击照常
                }
            });
        }
    }

    /** 一键打开红果短剧 */
    private void launchRed() {
        Intent i = getPackageManager().getLaunchIntentForPackage(RED_PKG);
        if (i == null) {
            Toast.makeText(this, "没找到红果短剧，请先安装", Toast.LENGTH_LONG).show();
            LogBus.e("启动果果失败：未安装 " + RED_PKG);
            return;
        }
        i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        try {
            startActivity(i);
            LogBus.i("已启动红果短剧");
        } catch (Throwable t) {
            LogBus.e("启动红果失败", t);
            Toast.makeText(this, "启动红果失败：" + t, Toast.LENGTH_LONG).show();
        }
    }

    /** 把红果的图标取出来当快捷方式图标 */
    /** 添加到桌面：桌面图标直接进红果，不用每次先开果果 */
    private void addToDesktop() {
        try {
            if (android.os.Build.VERSION.SDK_INT >= 26) {
                android.content.pm.ShortcutManager sm =
                        (android.content.pm.ShortcutManager) getSystemService(SHORTCUT_SERVICE);
                if (sm == null || !sm.isRequestPinShortcutSupported()) {
                    Toast.makeText(this, "这台手机不支持自动添加，请长按桌面手动添加快捷方式",
                            Toast.LENGTH_LONG).show();
                    return;
                }
                Intent target = new Intent(this, LaunchProxyActivity.class);
                target.setAction(Intent.ACTION_VIEW);
                android.content.pm.ShortcutInfo si =
                        new android.content.pm.ShortcutInfo.Builder(this, "gugu_launch")
                                .setShortLabel("果果无广")
                                .setLongLabel("果果无广 · 直接看剧")
                                .setIcon(android.graphics.drawable.Icon.createWithResource(
                                        this, R.mipmap.ic_red_launcher))
                                .setIntent(target)
                                .build();
                sm.requestPinShortcut(si, null);
                LogBus.i("[桌面] 已请求添加桌面快捷方式");
                Toast.makeText(this, "已发送到桌面，点「添加」就行", Toast.LENGTH_SHORT).show();
            } else {
                Intent i = new Intent("com.android.launcher.action.INSTALL_SHORTCUT");
                i.putExtra(Intent.EXTRA_SHORTCUT_NAME, "果果无广");
                i.putExtra(Intent.EXTRA_SHORTCUT_INTENT, new Intent(this, LaunchProxyActivity.class));
                i.putExtra(Intent.EXTRA_SHORTCUT_ICON_RESOURCE,
                        Intent.ShortcutIconResource.fromContext(this, R.mipmap.ic_red_launcher));
                sendBroadcast(i);
                Toast.makeText(this, "已添加到桌面", Toast.LENGTH_SHORT).show();
            }
        } catch (Throwable t) {
            LogBus.e("[桌面] 添加失败", t);
            Toast.makeText(this, "添加失败：" + t, Toast.LENGTH_LONG).show();
        }
    }

    private void openA11ySettings() {
        // 记一笔"用户是去开开关了"，回到本页自动确认，省得他自己判断有没有开成功
        RunState.markOpenRequest(this);
        LogBus.i("跳转无障碍开关页（按机型逐个试，尽量直达本应用）");
        if (A11yLauncher.open(this)) return;
        try {
            startActivity(new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
        } catch (Throwable t) {
            LogBus.e("打开无障碍设置失败", t);
            try {
                startActivity(new Intent(Settings.ACTION_SETTINGS));
            } catch (Throwable ignore) {
            }
        }
    }

    private void requestOverlay() {
        if (Build.VERSION.SDK_INT < 23) {
            Toast.makeText(this, "该版本无需授予", Toast.LENGTH_SHORT).show();
            return;
        }
        if (FloatingPanel.canOverlay(this)) {
            Toast.makeText(this, "已有悬浮窗权限", Toast.LENGTH_SHORT).show();
            return;
        }
        try {
            LogBus.i("申请悬浮窗权限");
            Intent i = new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                    Uri.parse("package:" + getPackageName()));
            startActivity(i);
        } catch (Throwable t) {
            LogBus.e("打开悬浮窗权限页失败", t);
        }
    }

    private void requestIgnoreBattery() {
        if (Build.VERSION.SDK_INT < 23) return;
        PowerManager pm = (PowerManager) getSystemService(Context.POWER_SERVICE);
        if (pm != null && pm.isIgnoringBatteryOptimizations(getPackageName())) {
            Toast.makeText(this, "已在白名单中", Toast.LENGTH_SHORT).show();
            LogBus.i("已忽略电池优化，无需重复申请");
            return;
        }
        try {
            LogBus.i("申请忽略电池优化");
            Intent i = new Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
                    Uri.parse("package:" + getPackageName()));
            startActivity(i);
        } catch (Throwable t) {
            LogBus.e("直接申请失败，改为打开电池优化列表", t);
            try {
                startActivity(new Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS));
            } catch (Throwable ignore) {
            }
        }
    }

    /** 供悬浮面板/调试使用：点击屏幕中心 */
    public void clickCenter() {
        ClickService s = ClickService.get();
        if (s == null) {
            LogBus.e("点击失败：服务未连接");
            return;
        }
        DisplayMetrics dm = getResources().getDisplayMetrics();
        s.clickAt(dm.widthPixels / 2f, dm.heightPixels / 2f);
    }
}
