package io.doubao.volumesidebar;

import android.content.SharedPreferences;

/**
 * 配置：三个开关。
 * 使用框架远程配置（模块 App 经 XposedService 写入，宿主只读、自动同步），
 * 变更监听即时生效，无需广播、无需重启宿主。
 */
public final class Config {
    // 总开关：关闭 = 模块完全不起作用
    public static boolean enabled = true;
    // 侧边条显隐
    public static boolean showHandle = true;
    // 点击侧边条时直接展开完整音量面板（默认关）
    public static boolean expandPanel = false;

    private Config() {}

    public static void init(SharedPreferences remotePrefs) {
        reload(remotePrefs);
        remotePrefs.registerOnSharedPreferenceChangeListener((p, key) -> {
            reload(p);
            OwnHandle.update();
        });
    }

    private static void reload(SharedPreferences p) {
        enabled = p.getBoolean("enabled", true);
        showHandle = p.getBoolean("show_handle", true);
        expandPanel = p.getBoolean("expand_panel", false);
        Log.i("配置已更新: enabled=" + enabled + " showHandle=" + showHandle
                + " expandPanel=" + expandPanel);
    }
}
