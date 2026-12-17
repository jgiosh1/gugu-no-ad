package com.tapstudio.tapa11y;

import android.content.Context;
import android.content.res.Configuration;
import android.graphics.Rect;
import android.view.accessibility.AccessibilityNodeInfo;
import android.view.accessibility.AccessibilityWindowInfo;

import java.util.ArrayList;
import java.util.List;
import java.util.TreeSet;
import java.util.regex.Pattern;

/**
 * 播放页结构探测（纯无障碍，不截屏、不 OCR）。
 *
 * 实测结论（红果短剧 com.phoenix.read）：
 *   正片页：读到 30~40 条文字（含"第59集""选集""1.25x"），
 *           并且节点树里有播放器标志 viewId：
 *             - ttlive_player_render_view（播放器渲染层）
 *             - fw0（播放器容器）
 *   广告页：广告画面是视频/图片像素，文字一条都读不到（只有金币挂件"立即领取"），
 *           而且上面两个播放器 viewId 都不存在。
 *
 * 修正（实测）：直播间类广告仍然带有 fw0 / ttlive_player_render_view，
 * 因此播放器 viewId 不能作为"正片"依据，唯一稳定判据是"第N集"这行文字：
 *   正片 → 有"第N集"；广告页（猜歌、直播间带货等）→ 没有"第N集"。
 * 所以"是不是广告页"= 曾经是正片，现在读不到"第N集"。
 */
public final class PlayerProbe {

    /** "第59集""第 12 集" */
    private static final Pattern EPISODE = Pattern.compile("第\\s*\\d+\\s*集");

    /** 长按倍速时的角标：2X / 3X / 2.0X（排除选集面板里 1.25x 这类小倍速选项） */
    private static final Pattern SPEED_X =
            Pattern.compile("(?:^|[^0-9.])[2-9](?:\\.0+)?\\s*[xX](?:$|[^0-9a-zA-Z])");

    /** 广告倒计时：6s / 6秒 / 剩余 6 秒 */
    private static final Pattern COUNTDOWN =
            Pattern.compile("(\\d{1,2})\\s*(?:s|S|秒|秒钟)");

    /** 长按加速的文案 */
    private static final String[] SPEED_WORDS = {
            "加速播放", "长按加速", "快进中", "倍速播放", "倍速中", "2倍速", "三倍速"};

    /** 广告倒计时角标：6s / 5 S / 剩余3秒 / 6 */

    /** 广告落地页的 CTA，正片里不会出现（"立即领取"是金币挂件，正片也有，不能算） */
    private static final String[] AD_CTA = {
            "了解更多", "立即下载", "去下载", "立即安装", "查看详情", "打开应用", "点击安装"};

    /**
     * 只有正片才有的许可证/备案号：「（番茄）微短剧备字（2026）第346316号」，实测广告页不带。
     * v8.4.7 扩到多种写法——横屏剧场不同片源挂的号不一样，只认一种会漏，漏了就会被当成广告滑走。
     */
    private static final String[] LICENSE_WORDS = {
            "备字", "审字", "许可证", "网络剧审", "网络视听"
    };

    /** 正片页才有的播放器节点 id（后缀匹配，兼容不同前缀） */
    private static final String[] PLAYER_IDS = {
            "ttlive_player_render_view",
            "fw0"
    };

    public static class Result {
        public int nodeCount;
        /** 当前活跃窗口 id */
        public int windowId = -1;
        public int textCount;
        /** 命中的播放器标志 id，null = 没有（疑似广告页） */
        public String playerId;
        /** 是否读到并**真的显示在屏幕上**的"第N集" */
        public boolean episodeText;
        /** 树里还有"第N集"但被广告盖住/不可见（广告页的典型特征） */
        public boolean episodeHidden;
        /** 屏幕上出现倍速提示：说明在正片里长按加速，不是广告 */
        public boolean speedHint;
        /** 屏幕上出现短剧备案号：正片的强证据（横屏/标题隐藏时兜底） */
        public boolean licenseText;
        /** 广告倒计时秒数，-1 表示没读到 */
        public int countdown = -1;
        /** 命中的广告 CTA 文案，null 表示没有 */
        public String adCta;
        /** 屏幕上可点击的节点数：广告页一定有按钮（跳过/安装/了解更多），正片一般 0~1 */
        public int clicks;
        /** 树里是否有 WebView：横屏正片是原生播放器，出现 WebView 基本只有广告落地页 */
        public boolean hasWeb;
        /** 结构指纹（类名+尺寸），横屏没有文字时靠它在日志里留下证据 */
        public String structure = "";
        /** 横屏广告页的页面容器（实测 #i5s / #ayh，新版 #dqs） */
        public boolean adLayout;
        /** 横屏正片的页面容器（实测 #dzx / #i3y） */
        public boolean playLayout;
        /** 可见的大尺寸 SurfaceView（正片 1920x1080） */
        public boolean bigSurface;
        /** 可见的直播间播放器（横屏广告是直播带货页） */
        public boolean livePlayer;
        /** 屏幕上可见的「广告」角标文字（新版横屏广告右上角挂着） */
        public boolean adLabel;
        /** 可见的小尺寸 SurfaceView（608x1080 竖屏素材嵌在横屏广告里；正片是 1920x1080 全屏画面） */
        public boolean smallSurface;
        /** 可见的可点节点数（正片 0，广告 1） */
        public int visibleClicks;
        /** 前几条文字，便于日志核对 */
        public String firstTexts = "";
        /** 核心结构签名（可见大节点 id + 大画面尺寸），用于学习新广告版式 */
        public String adSig = "";
        /** 构建 adSig 用（包内可见） */
        final TreeSet<String> sigSet = new TreeSet<>();

        /** 跨页面通用的骨架 id，不参与签名，避免换容器层级就失效 */
        private static final String[] COMMON_IDS = {
                "action_bar_root", "content", "fragment_container", "mp", "hct", "fc3", "fi"};

        /** 有明确的广告特征（倒计时角标 / 落地页 CTA）：可以直接判广告，不用再等几百毫秒 */
    public boolean hasAdSignal() {
        return countdown >= 0 || adCta != null;
    }

    /** 只认"第N集"和倍速：广告页也会挂着播放器 viewId，靠 id 判会把广告当成正片 */
        public boolean isPlayback() {
            return episodeText || speedHint;
        }

        public String summary() {
            return "节点 " + nodeCount + " / 文字 " + textCount
                    + " / 播放器标志 " + (playerId == null ? "无" : playerId)
                    + " / 第N集 " + (episodeText ? "有" : (episodeHidden ? "被盖住" : "无"))
                    + " / 倍速 " + (speedHint ? "有" : "无")
                    + " / 备案号 " + (licenseText ? "有" : "无")
                    + (countdown >= 0 ? " / 倒计时 " + countdown + "s" : "")
                    + (adCta != null ? " / 广告位 " + adCta : "")
                    + " / 按钮 " + clicks
                    + (hasWeb ? " / WebView" : "")
                    + (adLayout ? " / 广告容器" : "")
                    + (adLabel ? " / 广告标" : "")
                    + (smallSurface ? " / 小画面" : "")
                    + (playLayout ? " / 正片容器" : "")
                    + (bigSurface ? " / 大画面" : "");
        }
    }

    private PlayerProbe() {
    }

    public static Result scan(AccessibilityNodeInfo root) {
        Result r = new Result();
        if (root == null) return r;
        List<String> texts = new ArrayList<>();
        int wid = -1;
        try {
            wid = root.getWindowId();
        } catch (Throwable ignore) {
        }
        r.windowId = wid;
        List<String> shape = new ArrayList<>();
        walk(root, 0, r, texts, wid, shape);
        StringBuilder fp = new StringBuilder();
        for (int i = 0; i < shape.size(); i++) {
            if (i > 0) fp.append(", ");
            fp.append(shape.get(i));
        }
        r.structure = fp.length() > 240 ? fp.substring(0, 240) : fp.toString();
        StringBuilder sg = new StringBuilder();
        for (String t : r.sigSet) {
            if (sg.length() > 0) sg.append('|');
            sg.append(t);
        }
        r.adSig = sg.toString();
        r.textCount = texts.size();
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < texts.size() && i < 6; i++) {
            if (i > 0) sb.append(" | ");
            sb.append(texts.get(i));
        }
        r.firstTexts = sb.toString();
        return r;
    }

    private static void walk(AccessibilityNodeInfo n, int depth, Result r, List<String> texts, int wid,
                             List<String> shape) {
        if (n == null || depth > 40) return;
        // 只认当前活跃窗口里的节点：vivo 会把自己的状态栏（时间/电量）也挂进这棵树，
        // 混进来会让日志和判定都变脏
        if (wid >= 0 && depth > 0) {
            try {
                if (n.getWindowId() != wid) return;
            } catch (Throwable ignore) {
            }
        }
        r.nodeCount++;
        String cn = null;
        try {
            CharSequence c = n.getClassName();
            if (c != null) cn = c.toString();
        } catch (Throwable ignore) {
        }
        if (cn != null && cn.contains("WebView")) r.hasWeb = true;

        // 横屏判据：只看"真的画在屏幕上"的节点。邻居页的播放器控件尺寸是 0，混进来会误判
        String vid = null;
        try {
            String id = n.getViewIdResourceName();
            if (id != null) vid = id.substring(id.lastIndexOf('/') + 1);
        } catch (Throwable ignore) {
        }
        boolean onScreen = false;
        Rect bnd = new Rect();
        try {
            n.getBoundsInScreen(bnd);
            onScreen = bnd.width() > 0 && bnd.height() > 0
                    && bnd.bottom > 0 && bnd.top < 2400 && bnd.right > 0 && bnd.left < 2400;
        } catch (Throwable ignore) {
        }
        if (onScreen && vid != null) {
            if ("i5s".equals(vid) || "ayh".equals(vid) || "dqs".equals(vid)) r.adLayout = true;
            if ("i3y".equals(vid) || "dzx".equals(vid)) r.playLayout = true;
            if ("ttlive_player_render_view".equals(vid)) r.livePlayer = true;
        }
        if (onScreen && cn != null && cn.contains("SurfaceView")) {
            if (bnd.width() >= 1000) r.bigSurface = true;
            else if (bnd.width() >= 400 && bnd.height() >= 400) r.smallSurface = true;
        }
        // 核心结构签名：只记"大块头"的 id 和画面尺寸，广告主名字/倒计时/进度圈这些会变的不记
        if (onScreen && bnd.width() >= 400 && bnd.height() >= 400) {
            if (vid != null) {
                boolean common = false;
                for (String c : Result.COMMON_IDS) if (c.equals(vid)) { common = true; break; }
                if (!common) r.sigSet.add("id:" + vid);
            }
            if (cn != null) {
                String simple = cn.substring(cn.lastIndexOf('.') + 1);
                // 画面类节点：尺寸就是版式的"长相"，换广告素材时也不会变
                if (simple.equals("SurfaceView") || simple.equals("TextureView")
                        || simple.equals("ImageView") || simple.equals("WebView")
                        || simple.equals("VideoView")) {
                    r.sigSet.add(simple + bnd.width() + "x" + bnd.height());
                }
            }
        }
        if (onScreen) {
            try {
                if (n.isClickable()) r.visibleClicks++;
            } catch (Throwable ignore) {
            }
        }
        // 横屏没有文字时，只有结构能当证据：记下前几层带尺寸的类名
        if (shape != null && shape.size() < 10 && (depth <= 2 || cn == null || n.isClickable())) {
            try {
                Rect b = new Rect();
                n.getBoundsInScreen(b);
                String simple = cn == null ? "?" : cn.substring(cn.lastIndexOf('.') + 1);
                if (b.width() > 0 && b.height() > 0) {
                    shape.add(simple + b.width() + "x" + b.height());
                }
            } catch (Throwable ignore) {
            }
        }

        if (r.playerId == null && vid != null) {
            for (String p : PLAYER_IDS) {
                if (vid.endsWith(p)) {
                    r.playerId = p;
                    break;
                }
            }
        }

        try {
            if (n.isClickable() && r.clicks < 20) r.clicks++;
        } catch (Throwable ignore) {
        }

        CharSequence t = null;
        try {
            t = n.getText();
        } catch (Throwable ignore) {
        }
        if (t == null || t.length() == 0) {
            try {
                t = n.getContentDescription();
            } catch (Throwable ignore) {
            }
        }
        if (t != null && t.length() > 0) {
            String s = t.toString().trim();
            if (!s.isEmpty()) {
                if (texts.size() < 40) texts.add(s);
                // 横屏广告右上角的「广告」小角标：正片页面没有这个字
                if (onScreen && !r.adLabel && s.startsWith("广告") && s.length() <= 6) r.adLabel = true;
                if (!r.speedHint && isSpeedHint(s) && isVisibleToUser(n)) r.speedHint = true;
                if (!r.licenseText && isVisibleToUser(n)) {
                    for (String w : LICENSE_WORDS) {
                        if (s.contains(w)) { r.licenseText = true; break; }
                    }
                }
                if (r.adCta == null) {
                    for (String w : AD_CTA) {
                        if (s.contains(w)) { r.adCta = w; break; }
                    }
                }
                if (r.countdown < 0) {
                    int cd = countdownOf(s);
                    if (cd >= 0) r.countdown = cd;
                }
                if (!r.episodeText && EPISODE.matcher(s).find()) {
                    // 只承认"用户真的看得见"的集数文字：广告盖在播放器上时，
                    // 底下的"第N集"还留在无障碍树里但 isVisibleToUser=false
                    if (isVisibleToUser(n)) r.episodeText = true;
                    else r.episodeHidden = true;
                }
            }
        }

        int c = 0;
        try {
            c = n.getChildCount();
        } catch (Throwable ignore) {
        }
        for (int i = 0; i < c; i++) {
            AccessibilityNodeInfo child = null;
            try {
                child = n.getChild(i);
            } catch (Throwable ignore) {
            }
            if (child != null) walk(child, depth + 1, r, texts, wid, shape);
        }
    }

    /**
     * 从一段文字里读倒计时。只认"短、独立"的数字角标：
     *   6s / 5 S / 剩余3秒 / 6
     * 排除 "第6集""1.25x""2160P""22:10" 这类正片文字。
     */
    private static int countdownOf(String s) {
        if (s.length() > 10) return -1;
        if (s.contains("集") || s.contains("x") || s.contains("X")
                || s.contains(":") || s.contains("第")) return -1;
        java.util.regex.Matcher m = COUNTDOWN.matcher(s);
        if (!m.find()) return -1;
        try {
            int v = Integer.parseInt(m.group(1));
            return (v >= 1 && v <= 30) ? v : -1;
        } catch (Throwable t) {
            return -1;
        }
    }

    /** 这行文字是不是"长按二倍速"的提示 */
    private static boolean isSpeedHint(String s) {
        for (String w : SPEED_WORDS) {
            if (s.contains(w)) return true;
        }
        try {
            return SPEED_X.matcher(s).find();
        } catch (Throwable t) {
            return false;
        }
    }

    private static boolean isVisibleToUser(AccessibilityNodeInfo n) {
        try {
            if (n.isVisibleToUser()) return true;
        } catch (Throwable ignore) {
        }
        // 兜底：Android 17 / OriginOS 上 isVisibleToUser() 对屏幕上真实可见的 TextView 也会返回 false，
        // 只用它会把正在看的「第N集」判成“被盖住”，进而把正片当广告。用真实 bounds 兜一层。
        try {
            Rect b = new Rect();
            n.getBoundsInScreen(b);
            return b.width() > 0 && b.height() > 0 && b.right > 0 && b.bottom > 0;
        } catch (Throwable t) {
            return true;
        }
    }

    /** 打到日志：给用户/开发者看这一轮到底判成了什么 */
    public static void dumpToLog(Result r, String tag) {
        LogBus.i("结构探测[" + tag + "]: " + r.summary());
        if (r.firstTexts != null && !r.firstTexts.isEmpty()) {
            LogBus.i("  读到: " + r.firstTexts);
        }
    }

    // ===================== 手动识别屏幕（悬浮窗按钮触发） =====================

    /**
     * 把当前屏幕上所有可访问窗口的完整节点树打进日志，供人工核对。
     * 横屏播放页一条文字都读不到，只能靠结构对比来找出"广告页和正片页的差别"。
     */
    public static void dumpAll(String tag) {
        ClickService s = ClickService.get();
        LogBus.i("========== 识别屏幕（" + tag + "）==========");
        if (s == null) {
            LogBus.w("识别失败：无障碍服务未连接");
            return;
        }
        try {
            Configuration c = s.getResources().getConfiguration();
            LogBus.i("方向=" + (c.orientation == Configuration.ORIENTATION_LANDSCAPE ? "横屏" : "竖屏")
                    + " 屏宽dp=" + c.screenWidthDp + " 屏高dp=" + c.screenHeightDp
                    + " 密度=" + c.densityDpi);
        } catch (Throwable ignore) {
        }
        try {
            String cls = s.currentWindowClass();
            LogBus.i("活跃窗口类=" + (cls == null ? "?" : cls));
        } catch (Throwable ignore) {
        }

        List<AccessibilityWindowInfo> ws = null;
        try {
            ws = s.getWindows();
        } catch (Throwable ignore) {
        }

        if (ws != null && !ws.isEmpty()) {
            LogBus.i("窗口数=" + ws.size());
            for (AccessibilityWindowInfo w : ws) {
                if (w == null) continue;
                AccessibilityNodeInfo r = null;
                try {
                    r = w.getRoot();
                } catch (Throwable ignore) {
                }
                if (r == null) continue;
                int[] cnt = new int[2];
                countOnly(r, cnt);
                LogBus.i("--- 窗口 id=" + w.getId() + " 层=" + w.getLayer()
                        + " 类型=" + windowType(w.getType())
                        + " 节点=" + cnt[0] + " 文字=" + cnt[1]
                        + " 根类=" + simple(r.getClassName()));
                dumpNode(r, 0, new int[]{0}, 220);
            }
        } else {
            AccessibilityNodeInfo r = null;
            try {
                r = s.getRootInActiveWindow();
            } catch (Throwable ignore) {
            }
            if (r == null) {
                LogBus.w("识别失败：拿不到根节点");
                return;
            }
            dumpNode(r, 0, new int[]{0}, 220);
        }
        LogBus.i("========== 识别结束 ==========");
    }

    private static String windowType(int t) {
        switch (t) {
            case AccessibilityWindowInfo.TYPE_APPLICATION: return "应用";
            case AccessibilityWindowInfo.TYPE_INPUT_METHOD: return "输入法";
            case AccessibilityWindowInfo.TYPE_SYSTEM: return "系统";
            case AccessibilityWindowInfo.TYPE_ACCESSIBILITY_OVERLAY: return "无障碍叠加层";
            case AccessibilityWindowInfo.TYPE_SPLIT_SCREEN_DIVIDER: return "分屏";
            default: return String.valueOf(t);
        }
    }

    private static void countOnly(AccessibilityNodeInfo n, int[] cnt) {
        if (n == null || cnt[0] > 500) return;
        cnt[0]++;
        String t = textOf(n);
        if (t != null && !t.isEmpty()) cnt[1]++;
        int c = 0;
        try {
            c = n.getChildCount();
        } catch (Throwable ignore) {
        }
        for (int i = 0; i < c; i++) {
            AccessibilityNodeInfo ch = null;
            try {
                ch = n.getChild(i);
            } catch (Throwable ignore) {
            }
            if (ch != null) countOnly(ch, cnt);
        }
    }

    /** 逐节点打一行：缩进 类名#id 尺寸@位置 [可点] "文字" */
    private static void dumpNode(AccessibilityNodeInfo n, int depth, int[] budget, int max) {
        if (n == null || budget[0] >= max || depth > 30) return;
        budget[0]++;
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < depth && i < 12; i++) sb.append(" ");
        sb.append(simple(n.getClassName()));
        try {
            String id = n.getViewIdResourceName();
            if (id != null) sb.append('#').append(id.substring(id.lastIndexOf('/') + 1));
        } catch (Throwable ignore) {
        }
        try {
            Rect b = new Rect();
            n.getBoundsInScreen(b);
            sb.append(' ').append(b.width()).append('x').append(b.height())
                    .append('@').append(b.left).append(',').append(b.top);
        } catch (Throwable ignore) {
        }
        try {
            if (n.isClickable()) sb.append(" [可点]");
        } catch (Throwable ignore) {
        }
        try {
            if (n.isEditable() || (n.getActions() & AccessibilityNodeInfo.ACTION_SET_TEXT) != 0) {
                sb.append(" [可编辑]");
            }
        } catch (Throwable ignore) {
        }
        String t = textOf(n);
        if (t != null && !t.isEmpty()) {
            sb.append(" \"").append(t.length() > 40 ? t.substring(0, 40) : t).append('"');
        }
        LogBus.i(sb.toString());
        int c = 0;
        try {
            c = n.getChildCount();
        } catch (Throwable ignore) {
        }
        for (int i = 0; i < c; i++) {
            AccessibilityNodeInfo ch = null;
            try {
                ch = n.getChild(i);
            } catch (Throwable ignore) {
            }
            if (ch != null) dumpNode(ch, depth + 1, budget, max);
        }
    }

    private static String textOf(AccessibilityNodeInfo n) {
        try {
            CharSequence t = n.getText();
            if (t != null && t.length() > 0) return t.toString().trim();
        } catch (Throwable ignore) {
        }
        try {
            CharSequence d = n.getContentDescription();
            if (d != null && d.length() > 0) return d.toString().trim();
        } catch (Throwable ignore) {
        }
        return null;
    }

    private static String simple(CharSequence cn) {
        if (cn == null) return "?";
        String s = cn.toString();
        return s.substring(s.lastIndexOf('.') + 1);
    }

    // ===================== 单行指纹（对比正片 / 广告用） =====================

    /**
     * 只取"真的显示在屏幕上"的节点（高>0、落在屏幕内），压成一行。
     * 横屏播放页是 RecyclerView 里竖排的三张整屏页（y=0 / 1080 / 2160），
     * 邻居页的播放器控件尺寸是 0，混进来会污染判定——所以这里先按可见性过滤。
     */
    public static void fingerprint(String tag) {
        ClickService s = ClickService.get();
        if (s == null) {
            LogBus.w("[指纹] 失败：无障碍服务未连接");
            return;
        }
        AccessibilityNodeInfo root = null;
        try {
            root = s.getRootInActiveWindow();
        } catch (Throwable ignore) {
        }
        if (root == null) {
            LogBus.w("[指纹] 失败：拿不到根节点");
            return;
        }
        int sw = 1080, sh = 2215;
        try {
            android.util.DisplayMetrics dm = s.getResources().getDisplayMetrics();
            sw = Math.max(dm.widthPixels, dm.heightPixels);
            sh = Math.min(dm.widthPixels, dm.heightPixels);
        } catch (Throwable ignore) {
        }
        List<String> sig = new ArrayList<>();
        int[] stat = new int[3];
        fpWalk(root, sig, stat, sw, sh);
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < sig.size(); i++) {
            if (i > 0) sb.append(" | ");
            sb.append(sig.get(i));
        }
        LogBus.i("[指纹] " + tag + " 类=" + clsShort(s) + " 可见节点=" + stat[0]
                + " 可点=" + stat[1] + " 文字=" + stat[2] + " ⇒ " + sb);
    }

    private static String clsShort(ClickService s) {
        try {
            String c = s.currentWindowClass();
            return c == null ? "?" : c.substring(c.lastIndexOf('.') + 1);
        } catch (Throwable t) {
            return "?";
        }
    }

    private static void fpWalk(AccessibilityNodeInfo n, List<String> sig, int[] stat, int sw, int sh) {
        if (n == null || stat[0] > 600) return;
        Rect b = new Rect();
        boolean vis = false;
        try {
            n.getBoundsInScreen(b);
            vis = b.width() > 0 && b.height() > 0
                    && b.bottom > 0 && b.top < sh && b.right > 0 && b.left < sw;
        } catch (Throwable ignore) {
        }
        if (vis) {
            stat[0]++;
            boolean click = false;
            try {
                click = n.isClickable();
            } catch (Throwable ignore) {
            }
            if (click) stat[1]++;
            String t = textOf(n);
            if (t != null && !t.isEmpty()) stat[2]++;
            StringBuilder sb = new StringBuilder(simple(n.getClassName()));
            try {
                String id = n.getViewIdResourceName();
                if (id != null) sb.append('#').append(id.substring(id.lastIndexOf('/') + 1));
            } catch (Throwable ignore) {
            }
            sb.append(b.width()).append('x').append(b.height())
                    .append('@').append(b.left).append(',').append(b.top);
            if (click) sb.append("·点");
            if (t != null && !t.isEmpty()) {
                sb.append('"').append(t.length() > 20 ? t.substring(0, 20) : t).append('"');
            }
            String one = sb.toString();
            if (!sig.contains(one) && sig.size() < 40) sig.add(one);
        }
        int c = 0;
        try {
            c = n.getChildCount();
        } catch (Throwable ignore) {
        }
        for (int i = 0; i < c; i++) {
            AccessibilityNodeInfo ch = null;
            try {
                ch = n.getChild(i);
            } catch (Throwable ignore) {
            }
            if (ch != null) fpWalk(ch, sig, stat, sw, sh);
        }
    }

    /**
     * 悬浮窗「识别屏幕」触发：把当前这一屏的核心结构收录进广告版式库。
     * 返回一句给用户看的短提示，同时写日志。
     */
    public static String learnCurrent(Context ctx) {
        ClickService s = ClickService.get();
        if (s == null) {
            LogBus.w("[收录] 失败：无障碍服务未连接");
            return "服务未连接";
        }
        if (ctx == null) ctx = s;
        boolean land = false;
        try {
            land = s.getResources().getConfiguration().orientation == Configuration.ORIENTATION_LANDSCAPE;
        } catch (Throwable ignore) {
        }
        String pkg = s.currentPackage();
        if (!"com.phoenix.read".equals(pkg)) {
            LogBus.i("[收录] 当前前台是 " + pkg + "，不是红果，不收录");
            return "不是红果，未收录";
        }
        Result p = scan(s.getRootInActiveWindow());
        boolean licenseOnly = p.licenseText && !p.hasAdSignal() && !p.episodeHidden;
        if (p.episodeText || p.speedHint || p.playLayout || p.bigSurface || licenseOnly || p.isPlayback()) {
            LogBus.w("[收录] 拒绝：这一屏是正片结构，收录了会误划。本屏: " + p.summary());
            return "这屏像正片，不能收录";
        }
        if (p.adLayout || p.livePlayer || p.adLabel || p.smallSurface) {
            LogBus.i("[收录] 这一屏本来就认得（" + p.summary() + "），不用收录");
            return "这屏已经认得";
        }
        int sigN = p.adSig == null || p.adSig.isEmpty() ? 0 : p.adSig.split("\\|").length;
        if (sigN < 2) {
            LogBus.w("[收录] 签名特征太少（" + sigN + " 项），收录了容易误判，先不收录。签名=" + p.adSig);
            return "结构特征太少，未收录";
        }
        if (LearnedAds.contains(ctx, p.adSig)) {
            LogBus.i("[收录] 这个版式已经在广告库里了。签名=" + p.adSig);
            return "库里已有这个版式";
        }
        LearnedAds.add(ctx, p.adSig, "手动收录");
        int n = LearnedAds.size(ctx);
        LogBus.i("[收录] 已收录新广告版式（" + (land ? "横屏" : "竖屏") + "，共 " + n + " 种）签名=" + p.adSig + " 本屏: " + p.summary());
        return "已收录（共 " + n + " 种）";
    }
}
