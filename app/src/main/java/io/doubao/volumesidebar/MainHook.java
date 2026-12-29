package io.doubao.volumesidebar;

import android.app.Application;
import android.app.Instrumentation;

import java.lang.reflect.Method;

import io.github.libxposed.api.XposedModule;

/**
 * VolumeSidebar 入口（libxposed API 102）。
 * 仅注入 SystemUI（系统界面）——系统常驻进程，清后台不会被杀，
 * 侧边条常驻显示：点击呼出原生媒体音量面板。
 * 不拦截任何系统窗口，不改任何系统手势。
 */
public class MainHook extends XposedModule {
    private static final String TARGET_PKG = "com.android.systemui";

    private String processName;

    @Override
    public void onModuleLoaded(ModuleLoadedParam param) {
        processName = param.getProcessName();
        Log.init(this);
        Log.i("模块已加载: " + processName + "，框架 " + getFrameworkName()
                + " API " + getApiVersion());
    }

    @Override
    public void onPackageReady(PackageReadyParam param) {
        // 只在 SystemUI 主进程工作（常驻进程，清后台不受影响）
        if (!TARGET_PKG.equals(param.getPackageName())
                || !TARGET_PKG.equals(processName)) return;
        try {
            Method m = Instrumentation.class.getDeclaredMethod(
                    "callApplicationOnCreate", Application.class);
            hook(m).intercept(chain -> {
                Object result = chain.proceed();
                try {
                    Application app = (Application) chain.getArg(0);
                    Config.init(getRemotePreferences("settings"));
                    OwnHandle.init(app.getApplicationContext());
                } catch (Throwable t) {
                    Log.e("初始化侧边条失败", t);
                }
                return result;
            });
            Log.i("已 Hook SystemUI Application 创建");
            // 「直接展开音量面板」：经插件工厂 Hook 音量面板
            ExpandPanelHook.install(this, param.getClassLoader());
        } catch (Throwable t) {
            Log.e("Hook 失败", t);
        }
    }
}
