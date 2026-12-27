package io.doubao.volumesidebar;

import android.app.Application;

import de.robv.android.xposed.IXposedHookLoadPackage;
import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedHelpers;
import de.robv.android.xposed.callbacks.XC_LoadPackage;

/**
 * VolumeSidebar 入口（精简版）。
 * 仅注入手机管家主进程：自绘侧边条，点击呼出原生媒体音量面板。
 * 不拦截任何系统窗口，不改任何系统手势。
 */
public class MainHook implements IXposedHookLoadPackage {
    private static final String TARGET_PKG = "com.miui.securitycenter";

    @Override
    public void handleLoadPackage(XC_LoadPackage.LoadPackageParam lpparam) {
        // 模块 App 自身的激活状态自检
        if (Config.MODULE_PKG.equals(lpparam.packageName)) {
            try {
                XposedHelpers.findAndHookMethod(
                        Config.MODULE_PKG + ".MainActivity",
                        lpparam.classLoader,
                        "moduleActive",
                        new XC_MethodHook() {
                            @Override
                            protected void beforeHookedMethod(MethodHookParam param) {
                                param.setResult(true);
                            }
                        });
            } catch (Throwable t) {
                Log.e("自检 Hook 失败", t);
            }
            return;
        }

        // 只在手机管家主进程工作
        if (!TARGET_PKG.equals(lpparam.packageName)
                || !TARGET_PKG.equals(lpparam.processName)) return;
        Log.i("已注入宿主进程: " + lpparam.processName);

        XposedHelpers.findAndHookMethod(
                android.app.Instrumentation.class,
                "callApplicationOnCreate",
                Application.class,
                new XC_MethodHook() {
                    @Override
                    protected void afterHookedMethod(MethodHookParam param) {
                        Application app = (Application) param.args[0];
                        Config.load();
                        OwnHandle.init(app.getApplicationContext());
                    }
                });
    }
}
