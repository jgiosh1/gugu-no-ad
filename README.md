# 果果无广 · 源码说明（v9.7.0 / versionCode 970）

纯无障碍 Android 工具：识别红果短剧的广告页并自动上滑一次，把用户带回正片。不截屏、不 OCR、不联网、不注入、不改目标应用。

- 包名：`com.tapstudio.tapa11y`
- 最低系统：Android 7.0（API 24），targetSdk 34
- 界面语言：简体中文；已适配跟随系统深色模式 + 6 套主题皮肤

---

## 一、判定逻辑（核心只有一条）

```
读得到「第N集」类文字  →  正片，不动
读不到               →  广告，上滑一次
```

**横屏走另一套判据。** 红果横屏播放页（`ShortSeriesLandActivity`）在无障碍树里一条文字都没有（实测 文字=0），文字判据全部失效，所以按页面版式 id 判。真机抓到的两套指纹：

| | 横屏正片 | 横屏广告 |
|---|---|---|
| 页面容器 | `#dzx` → `#i3y` | `#i5s` → `#ayh` |
| 大画面 | `SurfaceView 1920x1080` | 无 |
| 直播间播放器 | 无 | `ttlive_player_render_view 608x1080` |
| 可见可点节点 | 0 个 | 1 个（`#gh4 144x144`） |

两套版式都不像时保守放过，只记一条指纹日志，宁可漏跳也不误划。

### 广告版式库（v9.2.0 起）

红果会不断换新的广告版式，写死的判据永远慢半拍，所以判广告改成了"可以自己攒的库"：

- 遇到没认出的广告页，在那个页面点悬浮窗「识别屏幕」，这一屏的结构特征就收进库（`LearnedAds.java`，存私有文件 `files/learned_ads.txt`）
- 下次遇到同样结构，日志写「命中已收录的广告版式（广告库）」，直接上滑
- 主界面「广告版式库」卡片列出全部条目：内置 5 种 + 自收录 N 种；自收录的可改备注、可删除
- 横屏竖屏都支持收录与判定
- 收录时拒绝正片：出现「第N集」、倍速、备案号、大画面的一律不收
- 签名只记结构性特征（可见 ≥400x400 节点的 id + 画面类节点尺寸），不记广告主文案；版式 id 换了也能靠尺寸认出来（特征 ≥3 项时命中 2 项且 ≥60% 算命中）

内置的 5 种（写在 `LearnedAds.BUILTIN`，跟版本走、不能删）：

| # | 版式 | 判据 |
|---|---|---|
| 1 | 直播带货版式 | 容器 `#i5s` / `#ayh` + 播放器 `ttlive_player_render_view` |
| 2 | 竖屏素材版式 | 容器 `#dqs` + `608x1080` 小画面（竖屏素材嵌在横屏里） |
| 3 | 「广告」角标版式 | 屏幕出现「广告」小角标（≤6 字、以「广告」开头） |
| 4 | 落地页版式 | 页面出现 WebView |
| 5 | 倒计时 / 广告位 | 读到 6s 倒计时或「立即下载 / 了解更多」类按钮 |

细化规则（`AutoPilot.java`）：

| 参数 | 值 | 含义 |
|---|---|---|
| `TICK_MS` | 1000 | 轮询间隔 |
| `CONFIRM_TICKS` | 2 | 连续两次读不到才判广告（命中倒计时/广告位时不等） |
| `ARM_TICKS` | 2 | 回到正片需连续两次读到才重置 |
| `ACTION_COOLDOWN` | 1000 | 两次上滑最小间隔 |
| `MAX_SWIPE_PER_AD` | 6 | 单个广告最多滑 6 次，防误判连滑 |

上滑手势：`x = 屏宽/2`，从 `0.60H` 到 `0.22H`，时长 300ms。

另有几条硬保护，专治误判：

| 保护 | 判据 | 原因 |
|---|---|---|
| 横屏按结构判 | 见上表：`#i3y`/`#dzx` 或 1920 宽 SurfaceView = 正片；`#i5s`/`#ayh`/`#dqs`、直播播放器、608 小画面、「广告」角标 = 广告 | 横屏树里没有任何文字，只能靠版式 id 区分 |
| 广告库排在正片之后 | 正片判据（第N集/倍速/备案号/横屏正片容器）先 return，命中广告库也要过这关 | 收录误伤时也不会把正片划走 |
| 可见性用 bounds 兜底 | `isVisibleToUser()` 说不可见时，再看节点屏幕坐标，宽高都 >0 才算“被盖住” | Android 17 / OriginOS 上 `isVisibleToUser()` 对真实可见的 TextView 也返回 false，只用它会把「第N集」判成被盖住 |
| 只读当前窗口 | 节点 `getWindowId()` 必须等于根节点 | vivo 会把状态栏（时间/电量）挂进这棵树，混进来污染判定 |

另外把短剧备案号「微短剧备字」也作为正片证据（横屏、标题自动隐藏时兜底）。

优化点：走 `onAccessibilityEvent` 事件驱动（TYPE_WINDOW_STATE_CHANGED / CONTENT_CHANGED），屏幕内容一变就立即判定，静止时退回 1 秒心跳；用户手指按住屏幕或系统手势进行中时让位，不抢手势；熄屏自动暂停。

---

## 二、构建（不需要 Gradle / Android Studio）

```bash
cd TapA11y
./build.sh            # 产物：TapA11y-debug.apk
```

脚本是手工链路：`aapt2 compile` → `aapt2 link` → `javac(JDK17)` → `d8` → 塞 `classes.dex` 进 zip → `zipalign` → `apksigner`（`debug.keystore`，密码 `android`，alias `androiddebugkey`）。

依赖路径在 `build.sh` 顶部可改：
`/home/user/android-sdk/build-tools/34.0.0/`、`platforms/android-34/android.jar`、`/home/user/android-dev/jdk17/bin/javac`。

改版本号要同时改两处：`app/src/main/AndroidManifest.xml` 的 `versionCode/versionName`，以及 `build.sh` 里的 `--version-code/--version-name`（以 manifest 为准，脚本参数仅作占位）。

---

## 三、目录结构与类职责

```
app/
├── libs/                      Shizuku 4 个 jar（aidl/api/provider/shared）
└── src/main/
    ├── AndroidManifest.xml    服务声明、Shizuku provider、versionCode
    ├── res/xml/accessibility_service_config.xml   无障碍能力声明
    ├── res/layout/activity_main.xml               主界面
    ├── res/values/、values-night/                 颜色与样式（浅色 / 深色）
    └── java/com/tapstudio/tapa11y/
        ├── MainActivity.java     主界面：状态卡、按钮、日志、主题入口、Shizuku 授权、建议反馈
        ├── ClickService.java     无障碍服务本体：生命周期、事件分发、手势 API
        ├── AutoPilot.java        判定与上滑调度（第N集判定、去抖、让位、次数上限）
        ├── TextScanner.java      遍历节点树取文字与可点区域
        ├── PlayerProbe.java      播放器探测（viewId + 文字双依据、横屏版式、结构签名）
        ├── LearnedAds.java       广告版式库：收录 / 备注 / 删除 / 匹配（内置 5 种 + 自收录）
        ├── ServiceNotif.java     通知栏常驻前台服务（v9.1.0）
        ├── FloatingPanel.java    悬浮窗：圆点 / 展开卡、运行统计、跟随主题、展开跟随圆点
        ├── Skin.java             主题中枢：6 套配色、控件上色、换肤弹窗
        ├── RunState.java         运行标记：ever_ok / boot_flag / pending / reconnecting
        ├── A11yLauncher.java     无障碍页分级跳转（已下载服务页→详情页→列表→设置首页）
        ├── StrokeTextView.java   描边 + 渐变标题控件
        ├── ShizukuGrant.java     Shizuku 授权流程（newProcess 方案）
        ├── ShizukuShell.java     Shizuku shell 通道
        ├── SelfHeal.java         强开权限（WRITE_SECURE_SETTINGS）读写判断
        ├── HealReceiver.java     开机 / 包变化后拉起守护
        ├── RevokeWatch.java      授权被撤销的现场取证（屏幕 / 锁屏 / 省电 / 前台）
        ├── DailyCounters.java    今日判定次数、上滑次数，按自然日归零
        ├── LogBus.java           日志总线：内存环形缓冲 + 落盘 + Logcat
        ├── Diag.java             运行自检：逐项检查并产出分级结论
        ├── Caps.java             API 24~34 手势能力兼容层
        ├── UsageStats.java       今日运行时长统计
        └── LaunchProxyActivity.java  跳转红果的中转页（绕过后台启动限制）
```

---

## 四、主题系统（v8.3 起）

`Skin.java` 用 `T` 数据类 + 28 个 int 颜色值描述一套皮肤，顺序固定：

```
page(3) / hero(top,bottom,stroke,text) / primary(top,bottom,stroke,text)
/ secondary(bg,stroke,text) / card(bg,stroke,bodyText,hint)
/ brand,brandDeep / title(stroke,top,bottom) / chip(bg,stroke,text)
/ barBg / lightBars
```

六套：`blue` 浅蓝（默认）、`pink` 樱花粉、`gold` 香槟金、`white` 月光白、`paper` 宣纸黄、`ink` 松烟墨。

- 选择存 `SharedPreferences`：`gugu_skin` / `skin_id`
- `Skin.applyMain(Activity)` 运行时逐控件覆盖背景与文字色（不走 XML `@color`），切换即时生效、不重建 Activity
- `Skin.showPicker(Activity)` 是代码构建的 6 行色点列表
- 切换后调 `FloatingPanel.get(a).reskin()`，按当前展开状态 hide→show 重建悬浮窗
- `lightBars` 用于深色页面（香槟金）把状态栏图标翻成浅色

标题是 `StrokeTextView`：先按 `STROKE` 画一遍描边层，再叠渐变填充层，描边宽度以 dp 计（当前 1.1dp），渐变按 View 高度做竖向 `LinearGradient`。

---

## 五、运行状态与快捷方式

`RunState` 里四个标记决定"现在该干什么"：

| 标记 | 置真时机 | 用途 |
|---|---|---|
| `ever_ok` | 服务第一次 `onServiceConnected` | 这台机器开过 |
| `boot_flag` | 收到 `BOOT_COMPLETED` | 本次开机还没开过 |
| `pending_enable` | 点「无障碍设置」前 | 回来时确认是否开成功 |
| `reconnecting` | 快捷方式判定掉线时（内存） | 文案显示「重连中」 |

桌面快捷方式走 `LaunchProxyActivity` → `MainActivity(EXTRA_AUTO_RED)`，三条分支：

1. 服务在 → 1 秒进红果，0.5 秒后挂悬浮窗
2. 开过但掉线（`ever_ok && !boot_flag`）→ 显示重连中 → `SelfHeal.heal()` → 0.8 秒进红果
3. 本次开机没开过 → 停在首页，0.3 秒后提示

直接点 App 图标不会自动进红果，只有从无障碍设置页开完开关回跳（`from_a11y`）才进。

## 六、悬浮窗为什么不用悬浮窗权限

服务连上时走 `TYPE_ACCESSIBILITY_OVERLAY`（服务自己的窗口层，系统不查悬浮窗权限）；没有服务时才退回 `TYPE_APPLICATION_OVERLAY`。服务被解绑时调 `resetOnServiceGone()` 拆窗，避免留下点不动的僵尸圆点；`show()` 里还会检查 `isAttachedToWindow()`，发现窗口已被系统摘掉就重建。

## 七、Shizuku 授权

- provider authorities：`com.tapstudio.tapa11y.shizuku`
- 走 `newProcess` 方案拉起 Shizuku 进程，成功后才发 `requestPermission`
- 已知坑：binder 未就绪时 `requestPermission` 会被静默丢弃，首次安装需先打开 Shizuku 再用；部分机型需切后台再回来才弹授权框

---

## 八、版本线

| 版本 | code | 内容 |
|---|---|---|
| 9.7.0 | 970 | 新增「建议反馈」卡片：反馈邮箱 li2473198458@126.com，可一键复制、可调起邮件应用，跟随 6 套主题 |
| 9.6.0 | 960 | 悬浮窗：展开位置跟随圆点（左/右贴边、纵向对齐），转屏后按真实横屏尺寸重摆，修复横屏显示不全 |
| 9.5.5 | 955 | 忽略自己上滑手势产生的触摸事件；按住状态 4.5 秒自动恢复；上滑提交失败重试 |
| 9.5.4 | 954 | 悬浮窗内补发触摸结束通知，修复点过悬浮窗后自动判定让位卡住 |
| 9.5.3 | 953 | 非 ShortSeries 页面命中广告结构也判定；点识别屏幕后立即判定一次 |
| 9.5.2 | 952 | 广告版式库改文件存储并落盘校验；卡片加「刷新」 |
| 9.5.1 | 951 | 取窗口按应用窗口列表，悬浮窗被点后不再被当成前台 |
| 9.5.0 | 950 | 广告版式库支持竖屏收录与判定；签名加媒体类尺寸；宽松匹配 |
| 9.4.1 | 941 | 库卡片列出内置 5 种版式 |
| 9.4.0 | 940 | 新增「广告版式库」卡片：逐条列出、可备注、可删除、跟随主题 |
| 9.3.0 | 930 | 「识别屏幕」收录当前版式进广告库（先只支持横屏） |
| 9.2.0 | 920 | 识别新版横屏广告：`#dqs` 容器 / 608 小画面 / 「广告」角标 |
| 9.1.0 | 910 | 通知栏常驻前台服务；关于链接单击复制、长按打开 |
| 9.0.1 | 901 | 关于卡片跟随 6 套主题换色 |
| 9.0.0 | 900 | 重定版本号；发布源码与首个 Release |
| 8.4.5 | 87 | 修横屏误判：横屏页无文字 → 按正片不判定；可见性改 bounds 兜底；只读当前窗口 |
| 8.4.4 | 86 | 可见性 bounds 兜底 + windowId 过滤（修竖屏正片被滑走） |
| 8.4.3 | 85 | 加横屏保护（vivo Android 17 实测：横屏树里 0 条文字） |
| 8.4.2 | 84 | 运行日志默认收起，新增「展开运行日志」按钮 |
| 8.4.1 | 83 | 修掉权限实测每秒触发一次（结果缓存 60 秒） |
| 8.4.0 | 82 | 接入运行规则：快捷方式三分支、ever_ok/boot_flag、30 秒巡检、重连文案 |
| 8.3.8 | 81 | 无障碍开完自动回跳 App 再进红果 |
| 8.3.7 | 80 | 悬浮窗改用无障碍叠加层（免权限）、无障碍分级跳转、桌面快捷方式 |
| 8.3.6 | 79 | 修长按倍速被误判成广告 |
| 9.x | — | 通用跳过所有 App 开屏广告（已整块删除，仅留历史包） |

---

## 九、已知限制

- 只能读控件文字，视频画面里烧死的字幕 / Canvas 绘制文字读不到
- 无障碍服务可能被 ROM 策略性关闭，需在 i管家 / 电池白名单里放行
- 安卓 13+ 侧载应用需在应用信息里开「允许受限设置」，否则开关点不动
- 云主机无 adb，界面效果只能靠真机截图验证

---

## 十、版本号规则（v9.0.0 起）

以前从 8.3.x 一路修到 8.5.2，攒了九十多个 versionCode，看着很乱。现在定死三条：

- **改判定、加功能** → 中间位 +1，例如 `9.1.0`
- **只修 bug、调文案** → 末位 +1，例如 `9.0.1`
- **versionCode = 主版本 ×100 + 次版本 ×10 + 修订**，`9.0.0` 就是 `900`，只增不减（否则无法覆盖安装）
- 起新大版本号（`10.0.0`）只留给推倒重来的改动

## 十一、隐私

- 全程离线，没有任何网络权限，不联网
- 不统计、不打点、不上传；日志只写本机 `/Android/data/com.tapstudio.tapa11y/files/tapa11y.log`
- 只读取无障碍节点结构做判定，不截屏、不 OCR、不模拟点击目标应用里的按钮

## 十二、作者与许可

- 作者：个人开发者 · jgiosh1
- 开源地址：https://github.com/jgiosh1/gugu-no-ad
- 反馈邮箱：li2473198458@126.com
- 源码公开，可自行查看、编译、修改；如需分发请保留出处
