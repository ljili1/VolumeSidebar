package io.doubao.volumesidebar;

import de.robv.android.xposed.XSharedPreferences;

/**
 * 配置：默认值开箱即用；
 * 若 LSPosed 支持传统 XSharedPreferences（模块 App 内保存过设置），则读取覆盖。
 */
public final class Config {
    public static final String MODULE_PKG = "io.doubao.volumesidebar";

    // 总开关：拦截侧边栏面板并替换为音量面板
    public static boolean enabled = true;
    // 侧边条显隐（模块 App 开关实时控制，此处为初始值）
    public static boolean showHandle = true;
    // 双模式共存：侧边条触摸→音量面板；侧滑停顿手势→放行原侧边栏
    public static boolean coexist = true;
    // 侧边条触摸后多少毫秒内弹出的面板视为“侧边条触发”
    public static int triggerWindowMs = 2000;
    // 打印手机管家进程内所有悬浮窗的标题/类名，用于校准关键字
    public static boolean logWindows = true;
    // 备用策略：直接替换侧边栏类的 show 方法（默认关，主策略失效时再开）
    public static boolean hookShowMethods = false;

    // 命中即视为“侧边栏相关窗口”的关键字（小写包含匹配，逗号分隔）
    public static String blockKeywords = "sidebar,side_bar,toolbox";
    // 命中即放行的关键字：触发条/手势指示条等不能拦
    public static String allowKeywords = "handle,indicator,gesture,edge";
    // 宽度小于该 dp 值的窄条窗口视为触发条，放行
    public static int handleMaxDp = 80;

    private Config() {}

    public static void load() {
        try {
            XSharedPreferences p = new XSharedPreferences(MODULE_PKG, "settings");
            if (!p.getFile().canRead()) {
                Log.i("prefs 不可读（LSPosed 未开放传统 prefs），使用内置默认配置");
                return;
            }
            p.reload();
            enabled = p.getBoolean("enabled", enabled);
            showHandle = p.getBoolean("show_handle", showHandle);
            coexist = p.getBoolean("coexist", coexist);
            triggerWindowMs = p.getInt("trigger_window_ms", triggerWindowMs);
            logWindows = p.getBoolean("log_windows", logWindows);
            hookShowMethods = p.getBoolean("hook_show_methods", hookShowMethods);
            blockKeywords = p.getString("block_keywords", blockKeywords);
            allowKeywords = p.getString("allow_keywords", allowKeywords);
            handleMaxDp = p.getInt("handle_max_dp", handleMaxDp);
            Log.i("已读取模块设置: enabled=" + enabled
                    + " logWindows=" + logWindows
                    + " hookShowMethods=" + hookShowMethods);
        } catch (Throwable t) {
            Log.e("读取配置失败，使用默认配置", t);
        }
    }

    public static boolean containsAny(String s, String commaKeywords) {
        if (s == null || s.isEmpty()) return false;
        for (String k : commaKeywords.split(",")) {
            k = k.trim().toLowerCase();
            if (!k.isEmpty() && s.contains(k)) return true;
        }
        return false;
    }
}
