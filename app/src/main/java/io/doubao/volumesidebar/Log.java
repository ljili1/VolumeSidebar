package io.doubao.volumesidebar;

import de.robv.android.xposed.XposedBridge;

/** 统一日志，方便用 adb logcat 过滤校准 */
public final class Log {
    public static final String TAG = "VolumeSidebar";

    private Log() {}

    public static void i(String msg) {
        XposedBridge.log("[" + TAG + "] " + msg);
    }

    public static void e(String msg, Throwable t) {
        XposedBridge.log("[" + TAG + "] ERROR: " + msg);
        if (t != null) XposedBridge.log(t);
    }
}
