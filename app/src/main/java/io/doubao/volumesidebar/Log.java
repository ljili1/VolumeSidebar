package io.doubao.volumesidebar;

import android.content.Context;
import android.content.Intent;

import de.robv.android.xposed.XposedBridge;

/**
 * 统一日志：写入 LSPosed 日志（adb 可查），
 * 同时广播回模块 App 内置日志页，无需 adb 即可校准。
 */
public final class Log {
    public static final String TAG = "VolumeSidebar";
    public static final String ACTION_LOG = "io.doubao.volumesidebar.LOG";
    public static final String EXTRA_LINE = "line";

    private static volatile Context ctx;

    private Log() {}

    public static void setContext(Context c) {
        ctx = c;
    }

    public static void i(String msg) {
        write("[" + TAG + "] " + msg);
    }

    public static void e(String msg, Throwable t) {
        write("[" + TAG + "] ERROR: " + msg + (t != null ? " : " + t : ""));
        if (t != null) XposedBridge.log(t);
    }

    private static void write(String line) {
        XposedBridge.log(line);
        Context c = ctx;
        if (c == null) return;
        try {
            Intent i = new Intent(ACTION_LOG);
            i.setPackage(Config.MODULE_PKG);
            i.putExtra(EXTRA_LINE, line);
            c.sendBroadcast(i);
        } catch (Throwable ignored) {}
    }
}
