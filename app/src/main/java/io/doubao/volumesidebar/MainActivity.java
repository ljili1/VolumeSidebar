package io.doubao.volumesidebar;

import android.app.Activity;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Color;
import android.graphics.Typeface;
import android.os.Bundle;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Switch;
import android.widget.TextView;

/**
 * 模块设置页（极简实现，纯代码布局）。
 * 设置保存在 settings prefs 中，供 XSharedPreferences 读取；
 * 修改后需在 LSPosed 中重启「手机管家」作用域生效。
 */
public class MainActivity extends Activity {

    /** 被 Xposed Hook：模块生效时返回 true */
    private boolean moduleActive() {
        return false;
    }

    @SuppressWarnings("deprecation")
    private SharedPreferences openPrefs() {
        try {
            return getSharedPreferences("settings", MODE_WORLD_READABLE);
        } catch (SecurityException e) {
            return getSharedPreferences("settings", MODE_PRIVATE);
        }
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        SharedPreferences prefs = openPrefs();

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        int pad = (int) (20 * getResources().getDisplayMetrics().density);
        root.setPadding(pad, pad, pad, pad);

        TextView title = new TextView(this);
        title.setText("VolumeSidebar");
        title.setTextSize(22);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        root.addView(title);

        TextView status = new TextView(this);
        boolean active = moduleActive();
        status.setText(active ? "● 模块已激活" : "○ 模块未激活：请在 LSPosed 中启用本模块并重启作用域");
        status.setTextColor(active ? Color.parseColor("#2E7D32") : Color.parseColor("#C62828"));
        status.setPadding(0, pad / 2, 0, pad);
        root.addView(status);

        root.addView(makeSwitch("替换侧边栏面板为音量面板（总开关）", prefs, "enabled", true));
        root.addView(makeSwitch("双模式共存：侧边条→音量面板，侧滑停顿→原侧边栏", prefs, "coexist", true));
        root.addView(makeHandleSwitch(prefs));
        root.addView(makeSwitch("记录悬浮窗日志（校准关键字用）", prefs, "log_windows", true));
        root.addView(makeSwitch("备用策略：替换侧边栏类 show 方法（主策略失效再开）", prefs, "hook_show_methods", false));

        // 启动时同步一次侧边条显隐状态（宿主进程重启后恢复开关状态）
        sendHandleState(prefs.getBoolean("show_handle", true));

        TextView help = new TextView(this);
        help.setText("\n使用说明\n" +
                "1. LSPosed 启用模块，作用域勾选「手机管家」「系统桌面」和本应用，重启前两者。\n" +
                "2. 系统设置中开启「全局侧边栏」（侧边工具箱）。\n" +
                "3. 双模式共存（默认开）：\n" +
                "   · 滑动屏幕边缘的侧边条 → 弹出系统原声音量面板\n" +
                "   · 侧滑停顿手势 → 照常弹出原侧边栏工具箱\n" +
                "   关闭共存开关则所有呼出都替换为音量面板。\n\n" +
                "如果触发判定不准（手势也弹音量 / 侧边条没反应）：\n" +
                "用 adb logcat 过滤 VolumeSidebar 查看日志，\n" +
                "校准 block_keywords / allow_keywords，或调整 trigger_window_ms\n" +
                "（侧边条触摸后多少毫秒内的面板算侧边条触发，默认 2000）。\n" +
                "详见项目 README。");
        help.setTextSize(13);
        root.addView(help);

        ScrollView scroll = new ScrollView(this);
        scroll.addView(root);
        setContentView(scroll);
    }

    private Switch makeSwitch(String label, SharedPreferences prefs, String key, boolean def) {
        Switch s = new Switch(this);
        s.setText(label);
        s.setTextSize(15);
        s.setChecked(prefs.getBoolean(key, def));
        int vpad = (int) (10 * getResources().getDisplayMetrics().density);
        s.setPadding(0, vpad, 0, vpad);
        s.setOnCheckedChangeListener((v, checked) -> prefs.edit().putBoolean(key, checked).apply());
        return s;
    }

    /** 侧边条显隐开关：保存 + 广播即时生效（无需重启宿主） */
    private Switch makeHandleSwitch(SharedPreferences prefs) {
        Switch s = new Switch(this);
        s.setText("显示侧边条（即时生效）");
        s.setTextSize(15);
        s.setChecked(prefs.getBoolean("show_handle", true));
        int vpad = (int) (10 * getResources().getDisplayMetrics().density);
        s.setPadding(0, vpad, 0, vpad);
        s.setOnCheckedChangeListener((v, checked) -> {
            prefs.edit().putBoolean("show_handle", checked).apply();
            sendHandleState(checked);
        });
        return s;
    }

    private void sendHandleState(boolean show) {
        for (String pkg : new String[]{"com.miui.securitycenter", "com.miui.home"}) {
            try {
                Intent i = new Intent(HandleManager.ACTION);
                i.setPackage(pkg);
                i.putExtra(HandleManager.EXTRA_SHOW, show);
                sendBroadcast(i);
            } catch (Throwable ignored) {}
        }
    }
}
