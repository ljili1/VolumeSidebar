package io.doubao.volumesidebar;

import android.app.Activity;
import android.content.ComponentName;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.graphics.Typeface;
import android.os.Bundle;
import android.widget.LinearLayout;
import android.widget.Switch;
import android.widget.TextView;

/**
 * 模块设置页（极简）：状态 + 三个开关。
 * 默认无桌面图标，从 LSPosed 模块列表进入。
 */
public class MainActivity extends Activity {
    private static final String ALIAS = "io.doubao.volumesidebar.Launcher";
    private static final String HOST = "com.miui.securitycenter";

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
        int pad = (int) (24 * getResources().getDisplayMetrics().density);
        root.setPadding(pad, pad, pad, pad);

        TextView title = new TextView(this);
        title.setText("VolumeSidebar");
        title.setTextSize(22);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        root.addView(title);

        TextView status = new TextView(this);
        boolean active = moduleActive();
        status.setText(active ? "● 模块已激活" : "○ 模块未激活");
        status.setTextColor(active ? Color.parseColor("#2E7D32") : Color.parseColor("#C62828"));
        status.setPadding(0, pad / 2, 0, pad);
        root.addView(status);

        root.addView(makeConfigSwitch("模块总开关", prefs, "enabled", true));
        root.addView(makeConfigSwitch("显示侧边条", prefs, "show_handle", true));
        root.addView(makeIconSwitch());

        setContentView(root);

        // 打开页面即同步开关状态到宿主（宿主重启后恢复配置）
        sendConfig(prefs);
    }

    private Switch makeConfigSwitch(String label, SharedPreferences prefs,
                                    String key, boolean def) {
        Switch s = new Switch(this);
        s.setText(label);
        s.setTextSize(16);
        s.setChecked(prefs.getBoolean(key, def));
        int vpad = (int) (12 * getResources().getDisplayMetrics().density);
        s.setPadding(0, vpad, 0, vpad);
        s.setOnCheckedChangeListener((v, checked) -> {
            prefs.edit().putBoolean(key, checked).apply();
            sendConfig(prefs);
        });
        return s;
    }

    /** 桌面图标开关：启用/禁用 Launcher 别名 */
    private Switch makeIconSwitch() {
        Switch s = new Switch(this);
        s.setText("显示桌面图标");
        s.setTextSize(16);
        PackageManager pm = getPackageManager();
        ComponentName alias = new ComponentName(this, ALIAS);
        s.setChecked(pm.getComponentEnabledSetting(alias)
                == PackageManager.COMPONENT_ENABLED_STATE_ENABLED);
        int vpad = (int) (12 * getResources().getDisplayMetrics().density);
        s.setPadding(0, vpad, 0, vpad);
        s.setOnCheckedChangeListener((v, checked) -> pm.setComponentEnabledSetting(
                alias,
                checked ? PackageManager.COMPONENT_ENABLED_STATE_ENABLED
                        : PackageManager.COMPONENT_ENABLED_STATE_DISABLED,
                PackageManager.DONT_KILL_APP));
        return s;
    }

    /** 把当前配置广播给宿主进程，即时生效 */
    private void sendConfig(SharedPreferences prefs) {
        try {
            Intent i = new Intent(OwnHandle.ACTION_CONFIG);
            i.setPackage(HOST);
            i.putExtra("enabled", prefs.getBoolean("enabled", true));
            i.putExtra("show_handle", prefs.getBoolean("show_handle", true));
            sendBroadcast(i);
        } catch (Throwable ignored) {}
    }
}
