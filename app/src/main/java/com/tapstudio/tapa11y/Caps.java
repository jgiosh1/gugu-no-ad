package com.tapstudio.tapa11y;

import android.accessibilityservice.AccessibilityServiceInfo;
import android.os.Build;

import java.lang.reflect.Field;

/**
 * 能力探测兼容层。
 * "能不能模拟点击"在两个地方表达：
 *   API 30+ : info.getCapabilities() & CAPABILITY_CAN_PERFORM_GESTURES
 *   API 24~29: 字段 info.canPerformGestures
 * 直接读字段在新 SDK 里已经编译不过，所以这里做兼容。
 */
public final class Caps {

    private Caps() {
    }

    public static boolean canPerformGestures(AccessibilityServiceInfo info) {
        if (info == null) return false;
        if (Build.VERSION.SDK_INT >= 30) {
            return (info.getCapabilities()
                    & AccessibilityServiceInfo.CAPABILITY_CAN_PERFORM_GESTURES) != 0;
        }
        try {
            Field f = AccessibilityServiceInfo.class.getField("canPerformGestures");
            return f.getBoolean(info);
        } catch (Throwable t) {
            // 拿不到就当可用：xml 里已经声明 canPerformGestures="true"
            return true;
        }
    }
}
