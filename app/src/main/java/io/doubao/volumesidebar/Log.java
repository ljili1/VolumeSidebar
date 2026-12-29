package io.doubao.volumesidebar;

import io.github.libxposed.api.XposedModule;

/** 统一日志（写入框架日志，LSPosed 可查） */
public final class Log {
    public static final String TAG = "VolumeSidebar";

    private static XposedModule module;

    private Log() {}

    public static void init(XposedModule m) {
        module = m;
    }

    public static void i(String msg) {
        if (module != null) module.log(android.util.Log.INFO, TAG, msg);
        else android.util.Log.i(TAG, msg);
    }

    public static void e(String msg, Throwable t) {
        if (module != null) module.log(android.util.Log.ERROR, TAG, msg, t);
        else android.util.Log.e(TAG, msg, t);
    }
}
