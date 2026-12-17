package com.tapstudio.tapa11y;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.content.DialogInterface;
import android.content.SharedPreferences;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowInsetsController;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;

/**
 * 主题皮肤（6 套）：浅蓝 / 樱花粉 / 香槟金 / 月光白 / 宣纸黄 / 松烟墨
 *
 * 主界面与悬浮窗都从这里取色，切换主题后立刻生效，不改 XML 里的 @color 默认值。
 */
public final class Skin {

    public static final String PREFS = "gugu_skin";
    public static final String KEY_ID = "skin_id";

    // ============================ 主题数据 ============================

    public static final class T {
        public final String id, label, desc;
        // 页面
        public final int pageTop, pageMid, pageBottom;
        // 状态大卡
        public final int heroTop, heroBottom, heroStroke, heroText;
        // 主按钮
        public final int primaryTop, primaryBottom, primaryStroke, primaryText;
        // 次按钮
        public final int secondaryBg, secondaryStroke, secondaryText;
        // 卡片
        public final int cardBg, cardStroke, bodyText, hintColor;
        // 品牌色
        public final int brand, brandDeep;
        // 标题
        public final int titleStroke, titleTop, titleBottom;
        // 小胶囊
        public final int chipBg, chipStroke, chipText;
        // 底部栏
        public final int barBg;
        public final boolean lightBars;

        T(String id, String label, String desc, int[] c) {
            this.id = id;
            this.label = label;
            this.desc = desc;
            pageTop = c[0]; pageMid = c[1]; pageBottom = c[2];
            heroTop = c[3]; heroBottom = c[4]; heroStroke = c[5]; heroText = c[6];
            primaryTop = c[7]; primaryBottom = c[8]; primaryStroke = c[9]; primaryText = c[10];
            secondaryBg = c[11]; secondaryStroke = c[12]; secondaryText = c[13];
            cardBg = c[14]; cardStroke = c[15]; bodyText = c[16]; hintColor = c[17];
            brand = c[18]; brandDeep = c[19];
            titleStroke = c[20]; titleTop = c[21]; titleBottom = c[22];
            chipBg = c[23]; chipStroke = c[24]; chipText = c[25];
            barBg = c[26];
            lightBars = c[27] == 1;
        }
    }

    /** 浅蓝：原版默认 */
    public static final T BLUE = new T("blue", "浅蓝", "清爽蓝白，默认皮肤", new int[]{
            0xFFF7FBFF, 0xFFEFF6FF, 0xFFE4EFFF,             // page
            0xFF6E9DF7, 0xFF3A72E4, 0xFF2C5CBF, 0xFFFFFFFF, // hero
            0xFF5E96FA, 0xFF2E6ADF, 0xFF2556BE, 0xFFFFFFFF, // primary
            0xFFFFFFFF, 0xFFA9C8F6, 0xFF16326B,             // secondary
            0xFFFFFFFF, 0xFFD9E8FC, 0xFF33456B, 0xFF7A8FB8, // card / text / hint
            0xFF3E7BF0, 0xFF1B3B8F,                         // brand
            0xFFFFFFFF, 0xFF8FC0FF, 0xFF2E66DA,             // title
            0xFFEAF3FF, 0xFFB9D5F8, 0xFF2F6BD8,             // chip
            0xFFE9F2FF, 1                                   // bar / lightBars
    });

    /** 樱花粉：萌妹 */
    public static final T PINK = new T("pink", "樱花粉", "软萌糖果，圆润可爱", new int[]{
            0xFFFFF7FB, 0xFFFFEAF3, 0xFFFFDCEB,
            0xFFFF9AC6, 0xFFEE4E92, 0xFFB03B6E, 0xFFFFFFFF,
            0xFFFF86B8, 0xFFEE4E92, 0xFFB03B6E, 0xFFFFFFFF,
            0xFFFFFFFF, 0xFFF4B6CF, 0xFF7A3350,
            0xFFFFFEFF, 0xFFF7D5E3, 0xFF5B3746, 0xFFA98594,
            0xFFEE5E9B, 0xFFA8325F,
            0xFFFFFFFF, 0xFFFFC6DE, 0xFFE8457F,
            0xFFFFEDF4, 0xFFF7C6DA, 0xFFC9406E,
            0xFFFFE4EF, 1
    });

    /** 香槟金：御姐 */
    public static final T GOLD = new T("gold", "香槟金", "酒红与金，冷静高级", new int[]{
            0xFF2A1A20, 0xFF1C1116, 0xFF120B0E,
            0xFF3A222B, 0xFF1F1218, 0xFFD8B26A, 0xFFF4E9DF,
            0xFF2E1C22, 0xFF1D1116, 0xFFC29A55, 0xFFE8C98E,
            0xFF26161C, 0xFF8A6E44, 0xFFE8C98E,
            0xFF241419, 0xFF6E5734, 0xFFE4D6C8, 0xFFB79A78,
            0xFFD8B26A, 0xFFE8C98E,
            0xFF0E090B, 0xFFF6E7C8, 0xFFC29A55,
            0xFF2C1B22, 0xFF7A6038, 0xFFE8C98E,
            0xFF1C1116, 0
    });

    /** 月光白：简约 */
    public static final T WHITE = new T("white", "月光白", "留白极简，只用线条", new int[]{
            0xFFF8F7F4, 0xFFF4F3EF, 0xFFEFEEEA,
            0xFFFFFFFF, 0xFFF6F5F1, 0xFFE4E1DA, 0xFF15171C,
            0xFF2A2C31, 0xFF15171C, 0xFF15171C, 0xFFFFFFFF,
            0xFFFFFFFF, 0xFFE0DDD5, 0xFF15171C,
            0xFFFFFFFF, 0xFFE7E4DD, 0xFF4A4E55, 0xFF8A8F98,
            0xFF15171C, 0xFF15171C,
            0xFFFFFFFF, 0xFF3A3D44, 0xFF15171C,
            0xFFF2F1EC, 0xFFE4E1DA, 0xFF6E737B,
            0xFFF1F0EC, 1
    });

    /** 宣纸黄：武侠 */
    public static final T PAPER = new T("paper", "宣纸黄", "宣纸朱砂，木刻手感", new int[]{
            0xFFF3E9D5, 0xFFEADCBF, 0xFFDFCFAE,
            0xFFFDF6E6, 0xFFEBD9B8, 0xFF2B2118, 0xFF2B2118,
            0xFF3A2C1F, 0xFF241A12, 0xFF241A12, 0xFFF7EFDD,
            0xFFFBF3E2, 0xFF2B2118, 0xFF2B2118,
            0xFFF7EFDD, 0xFFC9B489, 0xFF4A3B2B, 0xFF6E5C48,
            0xFF2B2118, 0xFFB33A2B,
            0xFFF3E9D5, 0xFF3A2C1F, 0xFF7A5A3C,
            0xFFF6ECD8, 0xFFC2AC85, 0xFF6E5C48,
            0xFFEBDCBE, 1
    });

    /** 松烟墨：水墨 */
    public static final T INK = new T("ink", "松烟墨", "浓淡墨色，留白落款", new int[]{
            0xFFFAF9F6, 0xFFF3F2EE, 0xFFE9E7E1,
            0xFFFFFFFF, 0xFFF2F1EC, 0xFF1C1C1C, 0xFF1C1C1C,
            0xFF2A2A2A, 0xFF111111, 0xFF111111, 0xFFFAF9F6,
            0xFFFFFFFF, 0xFFBDB9B0, 0xFF1C1C1C,
            0xFFFFFFFF, 0xFFD9D5CC, 0xFF333333, 0xFF6E6E6E,
            0xFF1C1C1C, 0xFFA8322D,
            0xFFFFFFFF, 0xFF101010, 0xFF4A4A4A,
            0xFFF2F1EC, 0xFFCFCBC2, 0xFF6E6E6E,
            0xFFEFEEE9, 1
    });

    public static final T[] ALL = {BLUE, PINK, GOLD, WHITE, PAPER, INK};

    // ============================ 存取 ============================

    private static SharedPreferences prefs(Context c) {
        return c.getApplicationContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    public static String curId(Context c) {
        return prefs(c).getString(KEY_ID, "blue");
    }

    public static T cur(Context c) {
        return byId(curId(c));
    }

    public static T byId(String id) {
        for (T t : ALL) if (t.id.equals(id)) return t;
        return BLUE;
    }

    public static void setId(Context c, String id) {
        prefs(c).edit().putString(KEY_ID, id).apply();
    }

    // ============================ 形状工具 ============================

    static int dp(Context c, float v) {
        return (int) (v * c.getResources().getDisplayMetrics().density + 0.5f);
    }

    static GradientDrawable round(Context c, int color, float radiusDp, float strokeDp, int strokeColor) {
        GradientDrawable g = new GradientDrawable();
        g.setShape(GradientDrawable.RECTANGLE);
        g.setColor(color);
        g.setCornerRadius(dp(c, radiusDp));
        if (strokeDp > 0) g.setStroke(Math.max(1, dp(c, strokeDp)), strokeColor);
        return g;
    }

    static GradientDrawable grad(Context c, int top, int bottom, float radiusDp, float strokeDp, int strokeColor) {
        GradientDrawable g = new GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM, new int[]{top, bottom});
        g.setShape(GradientDrawable.RECTANGLE);
        g.setCornerRadius(dp(c, radiusDp));
        if (strokeDp > 0) g.setStroke(dp(c, strokeDp), strokeColor);
        return g;
    }

    public static Drawable pageBg(Context c, T t) {
        GradientDrawable g = new GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM, new int[]{t.pageTop, t.pageMid, t.pageBottom});
        g.setShape(GradientDrawable.RECTANGLE);
        return g;
    }

    public static Drawable heroBg(Context c, T t) {
        return grad(c, t.heroTop, t.heroBottom, 24, 1.5f, t.heroStroke);
    }

    public static Drawable cardBg(Context c, T t) {
        return round(c, t.cardBg, 20, 1.2f, t.cardStroke);
    }

    public static Drawable primaryBg(Context c, T t) {
        return grad(c, t.primaryTop, t.primaryBottom, 18, 1.2f, t.primaryStroke);
    }

    public static Drawable secondaryBg(Context c, T t) {
        return round(c, t.secondaryBg, 18, 1.5f, t.secondaryStroke);
    }

    public static Drawable chipBg(Context c, T t) {
        return round(c, t.chipBg, 999, 1f, t.chipStroke);
    }

    // ============================ 应用到主界面 ============================

    public static void applyMain(Activity a) {
        final T t = cur(a);

        // 状态栏 / 导航栏
        try {
            Window w = a.getWindow();
            w.setStatusBarColor(t.pageTop);
            w.setNavigationBarColor(t.barBg);
            if (Build.VERSION.SDK_INT >= 30) {
                WindowInsetsController c = w.getInsetsController();
                if (c != null) {
                    int light = WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS
                            | WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS;
                    c.setSystemBarsAppearance(t.lightBars ? light : 0, light);
                }
            } else {
                a.getWindow().getDecorView().setSystemUiVisibility(
                        t.lightBars ? View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR : 0);
            }
        } catch (Throwable ignore) {
        }

        View page = a.findViewById(R.id.pageScroll);
        if (page != null) page.setBackground(pageBg(a, t));

        View logo = a.findViewById(R.id.tvLogo);
        if (logo instanceof TextView) {
            logo.setBackground(grad(a, t.primaryTop, t.primaryBottom, 14, 1.4f, t.primaryStroke));
            ((TextView) logo).setTextColor(t.primaryText);
        }

        View title = a.findViewById(R.id.tvTitle);
        if (title instanceof StrokeTextView) {
            ((StrokeTextView) title).setStroke(1.1f, t.titleStroke);
            ((StrokeTextView) title).setGradient(t.titleTop, t.titleBottom);
        }

        View chip = a.findViewById(R.id.tvChip);
        if (chip != null) {
            chip.setBackground(chipBg(a, t));
            ((TextView) chip).setTextColor(t.chipText);
        }

        View hero = a.findViewById(R.id.cardHero);
        if (hero != null) hero.setBackground(heroBg(a, t));
        tint(a, R.id.tvStatus, t.heroText);

        skinBtn(a, R.id.btnStartSvc, t, true);
        skinBtn(a, R.id.btnLaunchRed, t, true);
        skinBtn(a, R.id.btnFloat, t, false);
        skinBtn(a, R.id.btnShizuku, t, false);
        skinBtn(a, R.id.btnOpenSettings, t, false);
        skinBtn(a, R.id.btnOverlayPerm, t, false);
        skinBtn(a, R.id.btnDiag, t, false);
        skinBtn(a, R.id.btnTheme, t, false);
        skinBtn(a, R.id.btnShortcut, t, false);
        skinBtn(a, R.id.btnLogToggle, t, false);

        Button theme = (Button) a.findViewById(R.id.btnTheme);
        if (theme != null) theme.setText("主题 · " + t.label);

        View logCard = a.findViewById(R.id.cardLog);
        if (logCard != null) logCard.setBackground(cardBg(a, t));
        tint(a, R.id.tvLogTitle, t.brandDeep);
        tint(a, R.id.tvLogCopy, t.chipText);
        tint(a, R.id.tvLogClear, t.hintColor);
        tint(a, R.id.tvLog, t.bodyText);
        tint(a, R.id.tvSummary, t.hintColor);

        // 关于卡片：跟其它卡片一样随皮肤换色（以前是写死 XML 的蓝色）
        View about = a.findViewById(R.id.cardAbout);
        if (about != null) about.setBackground(cardBg(a, t));
        tint(a, R.id.tvAboutTitle, t.brandDeep);
        tint(a, R.id.tvAboutVersion, t.bodyText);
        tint(a, R.id.tvAboutAuthor, t.bodyText);
        tint(a, R.id.tvAboutRepo, t.chipText);
        tint(a, R.id.tvAboutPrivacy, t.hintColor);

        // 广告版式库卡片：跟着换色，行内的备注/删除小胶囊由 refreshLearned 自己取当前主题
        tint(a, R.id.tvLearnedTitle, t.brandDeep);
        tint(a, R.id.tvLearnedCount, t.hintColor);
        tint(a, R.id.tvLearnedTip, t.hintColor);
        if (a instanceof MainActivity) ((MainActivity) a).refreshLearned();
    }

    private static void tint(Activity a, int id, int color) {
        View v = a.findViewById(id);
        if (v instanceof TextView) ((TextView) v).setTextColor(color);
    }

    private static void skinBtn(Activity a, int id, T t, boolean primary) {
        View v = a.findViewById(id);
        if (!(v instanceof Button)) return;
        Button b = (Button) v;
        b.setBackground(primary ? primaryBg(a, t) : secondaryBg(a, t));
        b.setTextColor(primary ? t.primaryText : t.secondaryText);
    }

    // ============================ 主题选择弹窗 ============================

    public static void showPicker(final Activity a) {
        final T curT = cur(a);
        LinearLayout box = new LinearLayout(a);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(a, 6), dp(a, 6), dp(a, 6), dp(a, 6));

        final AlertDialog[] holder = new AlertDialog[1];

        for (final T t : ALL) {
            LinearLayout row = new LinearLayout(a);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(dp(a, 12), dp(a, 11), dp(a, 12), dp(a, 11));
            row.setBackground(round(a, t.id.equals(curT.id) ? t.chipBg : 0x00000000, 14,
                    t.id.equals(curT.id) ? 1.2f : 0f, t.chipStroke));

            View dot = new View(a);
            GradientDrawable d = new GradientDrawable();
            d.setShape(GradientDrawable.OVAL);
            d.setColor(t.primaryBottom);
            d.setStroke(dp(a, 1.5f), t.brandDeep);
            LinearLayout.LayoutParams dlp = new LinearLayout.LayoutParams(dp(a, 20), dp(a, 20));
            dlp.rightMargin = dp(a, 12);
            row.addView(dot, dlp);

            LinearLayout texts = new LinearLayout(a);
            texts.setOrientation(LinearLayout.VERTICAL);
            LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(0,
                    LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
            row.addView(texts, tlp);

            TextView name = new TextView(a);
            name.setText(t.label);
            name.setTextSize(15);
            name.setTextColor(t.brandDeep);
            name.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
            texts.addView(name);

            TextView desc = new TextView(a);
            desc.setText(t.desc);
            desc.setTextSize(11.5f);
            desc.setTextColor(t.hintColor);
            LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            clp.topMargin = dp(a, 2);
            texts.addView(desc, clp);

            if (t.id.equals(curT.id)) {
                TextView ok = new TextView(a);
                ok.setText("✓");
                ok.setTextSize(16);
                ok.setTextColor(t.brandDeep);
                row.addView(ok);
            }

            final T target = t;
            row.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    setId(a, target.id);
                    applyMain(a);
                    FloatingPanel.get(a).reskin();
                    if (holder[0] != null) holder[0].dismiss();
                    android.widget.Toast.makeText(a, "已切换：" + target.label,
                            android.widget.Toast.LENGTH_SHORT).show();
                }
            });
            box.addView(row);
        }

        AlertDialog dlg = new AlertDialog.Builder(a)
                .setTitle("选择主题")
                .setView(box)
                .setNegativeButton("取消", new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface dialog, int which) {
                        dialog.dismiss();
                    }
                })
                .create();
        holder[0] = dlg;
        dlg.show();
    }

    private Skin() {
    }
}
