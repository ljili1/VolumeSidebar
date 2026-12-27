package io.doubao.volumesidebar;

import android.app.Activity;
import android.content.BroadcastReceiver;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.graphics.Typeface;
import android.media.AudioManager;
import android.os.Bundle;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.Toast;

/**
 * 模块设置页（纯代码布局）。
 * - 开关通过 SET_CONFIG 广播即时生效；
 * - 内置日志页接收宿主进程广播，无需 adb 校准；
 * - 默认隐藏桌面图标，从 LSPosed 模块列表进入，可在此恢复图标。
 */
public class MainActivity extends Activity {
    private static final String ALIAS = "io.doubao.volumesidebar.Launcher";
    private static final String[] HOSTS = {
            "com.miui.securitycenter", "com.miui.home",
            "com.android.systemui", "miui.systemui.plugin"
    };
    private static final int MAX_LOG_LINES = 300;

    private TextView logView;
    private int logLines = 0;
    private BroadcastReceiver logReceiver;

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

        root.addView(makeConfigSwitch("模块总开关（关闭=完全不起作用，即时生效）", prefs, "enabled", true));
        root.addView(makeConfigSwitch("双模式共存：点击侧边条→音量面板，侧滑停顿→原侧边栏", prefs, "coexist", true));
        root.addView(makeConfigSwitch("显示侧边条（即时生效）", prefs, "show_handle", true));
        root.addView(makeIconSwitch());
        root.addView(makeConfigSwitch("记录悬浮窗日志（校准用，重启宿主生效）", prefs, "log_windows", true));
        root.addView(makeConfigSwitch("备用策略：替换侧边栏类 show 方法（重启宿主生效）", prefs, "hook_show_methods", false));

        Button test = new Button(this);
        test.setText("测试呼出音量面板（不依赖模块激活）");
        test.setOnClickListener(v -> {
            try {
                AudioManager am = (AudioManager) getSystemService(Context.AUDIO_SERVICE);
                int stream = am.isMusicActive()
                        ? AudioManager.STREAM_MUSIC : AudioManager.STREAM_RING;
                am.adjustStreamVolume(stream, AudioManager.ADJUST_SAME,
                        AudioManager.FLAG_SHOW_UI);
                toast("已请求系统音量面板");
            } catch (Throwable t) {
                toast("调用失败: " + t);
            }
        });
        root.addView(test);

        Button clear = new Button(this);
        clear.setText("清空日志");
        clear.setOnClickListener(v -> {
            logView.setText("");
            logLines = 0;
        });
        root.addView(clear);

        TextView logTitle = new TextView(this);
        logTitle.setText("\n宿主日志（打开本页后实时接收；操作侧边条/侧滑后查看）");
        logTitle.setTypeface(Typeface.DEFAULT_BOLD);
        root.addView(logTitle);

        logView = new TextView(this);
        logView.setTextSize(11);
        logView.setTypeface(Typeface.MONOSPACE);
        logView.setTextIsSelectable(true);
        root.addView(logView);

        TextView help = new TextView(this);
        help.setText("\n使用说明\n" +
                "1. LSPosed 启用模块，作用域勾选：手机管家、系统桌面、系统界面、系统界面插件、本应用，然后重启这些作用域。\n" +
                "2. 系统侧边栏保持「侧滑停顿呼出」；模块开启时侧边条自动显示。\n" +
                "3. 点击侧边条 → 原声音量面板；侧滑停顿 → 原侧边栏工具箱。\n" +
                "4. 模块总开关关闭 → 完全恢复系统原逻辑（点击侧边条出工具箱）。\n\n" +
                "本页面默认无桌面图标，打开方式：\n" +
                "· LSPosed → 模块 → 点击 VolumeSidebar 进入\n" +
                "· adb shell am start -n io.doubao.volumesidebar/.MainActivity\n" +
                "· 或打开上方「显示桌面图标」开关\n\n" +
                "无反应时看下方日志：有「已注入宿主进程」说明模块已加载；\n" +
                "操作侧边条后按 addView 日志校准 block/allow 关键字（见 README）。");
        help.setTextSize(13);
        root.addView(help);

        ScrollView scroll = new ScrollView(this);
        scroll.addView(root);
        setContentView(scroll);

        // 接收宿主进程日志广播
        logReceiver = new BroadcastReceiver() {
            @Override
            public void onReceive(Context context, Intent intent) {
                String line = intent.getStringExtra(Log.EXTRA_LINE);
                if (line != null) appendLog(line);
            }
        };
        registerReceiver(logReceiver, new IntentFilter(Log.ACTION_LOG),
                Context.RECEIVER_EXPORTED);

        // 打开页面即同步一次全部开关状态到宿主（宿主重启后恢复配置）
        sendConfig(prefs);
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        if (logReceiver != null) {
            try { unregisterReceiver(logReceiver); } catch (Throwable ignored) {}
        }
    }

    private void appendLog(String line) {
        runOnUiThread(() -> {
            logView.append(line + "\n");
            logLines++;
            if (logLines > MAX_LOG_LINES) {
                String text = logView.getText().toString();
                int idx = text.indexOf('\n');
                if (idx >= 0) {
                    logView.setText(text.substring(idx + 1));
                    logLines--;
                }
            }
        });
    }

    private Switch makeConfigSwitch(String label, SharedPreferences prefs,
                                    String key, boolean def) {
        Switch s = new Switch(this);
        s.setText(label);
        s.setTextSize(15);
        s.setChecked(prefs.getBoolean(key, def));
        int vpad = (int) (10 * getResources().getDisplayMetrics().density);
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
        s.setTextSize(15);
        PackageManager pm = getPackageManager();
        ComponentName alias = new ComponentName(this, ALIAS);
        s.setChecked(pm.getComponentEnabledSetting(alias)
                == PackageManager.COMPONENT_ENABLED_STATE_ENABLED);
        int vpad = (int) (10 * getResources().getDisplayMetrics().density);
        s.setPadding(0, vpad, 0, vpad);
        s.setOnCheckedChangeListener((v, checked) -> pm.setComponentEnabledSetting(
                alias,
                checked ? PackageManager.COMPONENT_ENABLED_STATE_ENABLED
                        : PackageManager.COMPONENT_ENABLED_STATE_DISABLED,
                PackageManager.DONT_KILL_APP));
        return s;
    }

    /** 把当前配置广播给所有宿主进程，即时生效 */
    private void sendConfig(SharedPreferences prefs) {
        for (String pkg : HOSTS) {
            try {
                Intent i = new Intent(HandleManager.ACTION_CONFIG);
                i.setPackage(pkg);
                i.putExtra("enabled", prefs.getBoolean("enabled", true));
                i.putExtra("coexist", prefs.getBoolean("coexist", true));
                i.putExtra("show_handle", prefs.getBoolean("show_handle", true));
                sendBroadcast(i);
            } catch (Throwable ignored) {}
        }
    }

    private void toast(String msg) {
        Toast.makeText(this, msg, Toast.LENGTH_SHORT).show();
    }
}
