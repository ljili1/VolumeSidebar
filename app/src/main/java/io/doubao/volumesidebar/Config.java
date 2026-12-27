package io.doubao.volumesidebar;

import de.robv.android.xposed.XSharedPreferences;

/** 配置：仅两个开关，默认开启；宿主重启后由设置页广播同步 */
public final class Config {
    public static final String MODULE_PKG = "io.doubao.volumesidebar";

    // 总开关：关闭 = 模块完全不起作用
    public static boolean enabled = true;
    // 侧边条显隐
    public static boolean showHandle = true;

    private Config() {}

    public static void load() {
        try {
            XSharedPreferences p = new XSharedPreferences(MODULE_PKG, "settings");
            if (!p.getFile().canRead()) return;
            p.reload();
            enabled = p.getBoolean("enabled", enabled);
            showHandle = p.getBoolean("show_handle", showHandle);
            Log.i("已读取模块设置: enabled=" + enabled + " showHandle=" + showHandle);
        } catch (Throwable t) {
            Log.e("读取配置失败，使用默认配置", t);
        }
    }
}
