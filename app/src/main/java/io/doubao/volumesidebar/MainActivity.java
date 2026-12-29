package io.doubao.volumesidebar;

import android.app.Activity;
import android.content.ComponentName;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.graphics.Typeface;
import android.os.Bundle;
import android.widget.LinearLayout;
import android.widget.Switch;
import android.widget.TextView;

import io.github.libxposed.service.XposedService;

/**
 * 模块设置页（极简）：状态 + 四个开关。
 * 默认无桌面图标，从 LSPosed 模块列表进入。
 * 激活状态与配置读写均通过框架服务（XposedService）远程配置完成。
 */
public class MainActivity extends Activity implements App.ServiceStateListener {
    private static final String ALIAS = "io.doubao.volumesidebar.Launcher";

    private TextView status;
    private Switch swEnabled;
    private Switch swHandle;
    private Switch swExpand;
    private SharedPreferences prefs;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        int pad = (int) (24 * getResources().getDisplayMetrics().density);
        root.setPadding(pad, pad, pad, pad);

        TextView title = new TextView(this);
        title.setText("VolumeSidebar");
        title.setTextSize(22);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        root.addView(title);

        status = new TextView(this);
        status.setPadding(0, pad / 2, 0, pad);
        root.addView(status);

        swEnabled = makeSwitch("模块总开关");
        swHandle = makeSwitch("显示侧边条");
        swExpand = makeSwitch("直接展开音量面板");
        root.addView(swEnabled);
        root.addView(swHandle);
        root.addView(swExpand);
        root.addView(makeIconSwitch());

        setContentView(root);
        showState(null);
    }

    @Override
    protected void onStart() {
        super.onStart();
        App.addServiceStateListener(this, true);
    }

    @Override
    protected void onStop() {
        App.removeServiceStateListener(this);
        super.onStop();
    }

    @Override
    public void onServiceStateChanged(XposedService service) {
        runOnUiThread(() -> showState(service));
    }

    /** 框架服务已连接 = 模块已激活；配置经远程 prefs 读写，自动同步到宿主 */
    private void showState(XposedService service) {
        boolean active = service != null;
        status.setText(active ? "● 模块已激活" : "○ 模块未激活");
        status.setTextColor(active ? Color.parseColor("#2E7D32") : Color.parseColor("#C62828"));

        prefs = active ? service.getRemotePreferences("settings") : null;
        swEnabled.setOnCheckedChangeListener(null);
        swHandle.setOnCheckedChangeListener(null);
        swExpand.setOnCheckedChangeListener(null);
        swEnabled.setEnabled(active);
        swHandle.setEnabled(active);
        swExpand.setEnabled(active);
        if (active) {
            swEnabled.setChecked(prefs.getBoolean("enabled", true));
            swHandle.setChecked(prefs.getBoolean("show_handle", true));
            swExpand.setChecked(prefs.getBoolean("expand_panel", false));
            swEnabled.setOnCheckedChangeListener((v, c) ->
                    prefs.edit().putBoolean("enabled", c).apply());
            swHandle.setOnCheckedChangeListener((v, c) ->
                    prefs.edit().putBoolean("show_handle", c).apply());
            swExpand.setOnCheckedChangeListener((v, c) ->
                    prefs.edit().putBoolean("expand_panel", c).apply());
        }
    }

    private Switch makeSwitch(String label) {
        Switch s = new Switch(this);
        s.setText(label);
        s.setTextSize(16);
        int vpad = (int) (12 * getResources().getDisplayMetrics().density);
        s.setPadding(0, vpad, 0, vpad);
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
}
