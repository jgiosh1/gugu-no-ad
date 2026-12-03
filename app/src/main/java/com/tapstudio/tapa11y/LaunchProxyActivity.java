package com.tapstudio.tapa11y;

import android.app.Activity;
import android.content.Intent;
import android.os.Bundle;

/**
 * 桌面快捷方式的中转页（透明、无界面）。
 *
 * 只做一件事：把主界面拉起来，并告诉它“进来后自动去红果”。
 * 真正跳红果由 MainActivity 在“自己可见”的状态下执行 —— 从后台 Activity 直接起别的 App
 * 会被系统（Android 10+ 后台启动限制）拦掉，红果只会起来但不显示。
 */
public class LaunchProxyActivity extends Activity {

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        LogBus.init(this);
        LogBus.i("快捷方式：先打开果果无广主界面");

        try {
            Intent main = new Intent(this, MainActivity.class);
            main.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP);
            main.putExtra(MainActivity.EXTRA_AUTO_RED, true);
            startActivity(main);
        } catch (Throwable t) {
            LogBus.e("快捷方式：拉起主界面失败", t);
        }
        finish();
    }
}
