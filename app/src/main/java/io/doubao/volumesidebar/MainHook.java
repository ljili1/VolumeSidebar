package io.doubao.volumesidebar;

import android.app.Application;
import android.content.Context;
import android.view.View;
import android.view.WindowManager;

import java.lang.reflect.Method;
import java.util.Enumeration;
import java.util.Locale;

import dalvik.system.DexFile;
import de.robv.android.xposed.IXposedHookLoadPackage;
import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedBridge;
import de.robv.android.xposed.XposedHelpers;
import de.robv.android.xposed.callbacks.XC_LoadPackage;

/**
 * VolumeSidebar 入口。
 *
 * 主路径（v1.3）：手机管家主进程自绘侧边条（OwnHandle），
 * 点击直接呼出原生媒体音量面板，不依赖原生侧边条窗口。
 *
 * 补充路径：Hook 宿主进程的 WindowManagerGlobal#addView，
 * 放行侧边栏“触发条”窗口，拦截“面板”窗口并换成音量面板。
 *
 * 备用策略（默认关闭）：扫描 dex 中类名含 sidebar 的类，替换 show 系列方法。
 */
public class MainHook implements IXposedHookLoadPackage {
    private static final String TARGET_PKG = "com.miui.securitycenter";
    // HyperOS 4 侧边栏手势由系统桌面处理，面板窗口可能归手机管家 / SystemUI / SystemUI 插件；
    // 全部注入，兜底覆盖面板窗口宿主变化的情况
    private static final String[] HOST_PKGS = {
            "com.miui.securitycenter",
            "com.miui.home",
            "com.android.systemui",
            "miui.systemui.plugin"
    };
    private static volatile Context appContext;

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

        boolean isHost = false;
        for (String p : HOST_PKGS) {
            if (p.equals(lpparam.packageName)) { isHost = true; break; }
        }
        if (!isHost) return;
        Log.i("已注入宿主进程: " + lpparam.packageName + "/" + lpparam.processName);

        // 拿到 Application Context 后再初始化
        XposedHelpers.findAndHookMethod(
                android.app.Instrumentation.class,
                "callApplicationOnCreate",
                Application.class,
                new XC_MethodHook() {
                    @Override
                    protected void afterHookedMethod(MethodHookParam param) {
                        Application app = (Application) param.args[0];
                        appContext = app.getApplicationContext();
                        Log.setContext(appContext);
                        Config.load();
                        HandleManager.register(appContext);
                        // 手机管家主进程：自绘侧边条（不依赖原生侧边条窗口）
                        if (TARGET_PKG.equals(lpparam.packageName)
                                && lpparam.packageName.equals(lpparam.processName)) {
                            OwnHandle.init(appContext);
                        }
                        hookWindowAdd(lpparam.classLoader);
                        if (Config.hookShowMethods) {
                            scanAndHookSidebarClasses(app, lpparam.classLoader);
                        } else {
                            // 即使不开备用策略，也收集控制器实例用于状态复位
                            scanAndTrackOnly(app, lpparam.classLoader);
                        }
                    }
                });
    }

    /* ---------------- 补充路径：窗口拦截 ---------------- */

    private void hookWindowAdd(ClassLoader cl) {
        try {
            Class<?> wmg = XposedHelpers.findClass("android.view.WindowManagerGlobal", cl);
            int hooked = 0;
            for (Method m : wmg.getDeclaredMethods()) {
                if (!m.getName().equals("addView")) continue;
                if (m.getParameterCount() < 2) continue;
                XposedBridge.hookMethod(m, new XC_MethodHook() {
                    @Override
                    protected void beforeHookedMethod(MethodHookParam param) {
                        try {
                            onWindowAdd(param);
                        } catch (Throwable t) {
                            Log.e("onWindowAdd 异常", t);
                        }
                    }
                });
                hooked++;
            }
            Log.i("WindowManagerGlobal#addView 已 Hook " + hooked + " 个重载");
        } catch (Throwable t) {
            Log.e("Hook addView 失败", t);
        }
    }

    private void onWindowAdd(XC_MethodHook.MethodHookParam param) {
        if (!(param.args[0] instanceof View)) return;
        if (!(param.args[1] instanceof WindowManager.LayoutParams)) return;

        View view = (View) param.args[0];
        WindowManager.LayoutParams lp = (WindowManager.LayoutParams) param.args[1];
        String title = lp.getTitle() == null ? "" : lp.getTitle().toString().toLowerCase(Locale.ROOT);
        String cls = view.getClass().getName().toLowerCase(Locale.ROOT);

        if (Config.logWindows) {
            Log.i("addView title=" + title + " view=" + cls + " w=" + lp.width + " h=" + lp.height);
        }
        if (!Config.enabled) return;

        boolean isSidebar = Config.containsAny(title, Config.blockKeywords)
                || Config.containsAny(cls, Config.blockKeywords);
        if (!isSidebar) return;

        // 触发条 / 手势指示条：放行并跟踪（显隐开关 + 点击记录）
        if (Config.containsAny(title, Config.allowKeywords)
                || Config.containsAny(cls, Config.allowKeywords)) {
            HandleManager.onHandleAdded(view);
            return;
        }
        // 窄条窗口按触发条处理（宽度小于阈值的固定宽度窗口）
        float density = view.getResources().getDisplayMetrics().density;
        if (lp.width > 0 && lp.width < Config.handleMaxDp * density) {
            HandleManager.onHandleAdded(view);
            return;
        }

        // 双模式共存：只有“刚点击过侧边条”才替换为音量面板；
        // 侧滑停顿手势 / 拖动触发（无点击记录）→ 放行原侧边栏
        if (Config.coexist && !HandleManager.recentTap()) {
            Log.i("放行原侧边栏（非侧边条点击触发）: title=" + title);
            return;
        }

        Log.i("拦截侧边栏面板（判定为侧边条点击）: title=" + title + " view=" + cls);
        Context ctx = appContext != null ? appContext : view.getContext();
        VolumePanel.show(ctx);
        SidebarControl.tryDismiss();
        param.setResult(null); // 阻止面板窗口加入
    }

    /* ---------------- dex 扫描：实例收集 / 备用策略 ---------------- */

    private void scanAndTrackOnly(Application app, ClassLoader cl) {
        scanSidebar(app, cl, false);
    }

    private void scanAndHookSidebarClasses(Application app, ClassLoader cl) {
        scanSidebar(app, cl, true);
    }

    private void scanSidebar(Application app, ClassLoader cl, boolean hookShow) {
        new Thread(() -> {
            int found = 0;
            try {
                String[] dexPaths = buildDexPaths(app);
                for (String path : dexPaths) {
                    DexFile dex = null;
                    try {
                        dex = new DexFile(path);
                        Enumeration<String> entries = dex.entries();
                        while (entries.hasMoreElements() && found < 60) {
                            String name = entries.nextElement();
                            String lower = name.toLowerCase(Locale.ROOT);
                            if (!lower.contains("sidebar") && !lower.contains("side_bar")) continue;
                            // 触发条相关类不做 show 替换
                            boolean isHandle = lower.contains("handle")
                                    || lower.contains("indicator") || lower.contains("gesture");
                            Class<?> clazz = XposedHelpers.findClassIfExists(name, cl);
                            if (clazz == null) continue;
                            found++;
                            SidebarControl.trackClass(clazz);
                            if (hookShow && !isHandle) hookShowMethods(clazz);
                        }
                    } finally {
                        if (dex != null) try { dex.close(); } catch (Throwable ignored) {}
                    }
                }
                Log.i("dex 扫描完成，侧边栏相关类 " + found + " 个，hookShow=" + hookShow);
            } catch (Throwable t) {
                Log.e("dex 扫描失败（主策略不受影响）", t);
            }
        }, "VolumeSidebar-Scan").start();
    }

    private String[] buildDexPaths(Application app) {
        String source = app.getApplicationInfo().sourceDir;
        String[] splits = app.getApplicationInfo().splitSourceDirs;
        if (splits == null || splits.length == 0) return new String[]{source};
        String[] all = new String[splits.length + 1];
        all[0] = source;
        System.arraycopy(splits, 0, all, 1, splits.length);
        return all;
    }

    private void hookShowMethods(Class<?> clazz) {
        String[] names = {"show", "showsidebar", "expand", "showpanel", "showtoolbar"};
        for (Method m : clazz.getDeclaredMethods()) {
            String lower = m.getName().toLowerCase(Locale.ROOT);
            boolean hit = false;
            for (String n : names) if (lower.equals(n)) { hit = true; break; }
            if (!hit || m.getParameterCount() > 1) continue;
            XposedBridge.hookMethod(m, new XC_MethodHook() {
                @Override
                protected void beforeHookedMethod(MethodHookParam param) {
                    if (!Config.enabled) return;
                    Log.i("show 方法替换: " + clazz.getName() + "#" + m.getName());
                    VolumePanel.show(appContext);
                    param.setResult(null);
                }
            });
            Log.i("已 Hook show: " + clazz.getName() + "#" + m.getName());
        }
    }
}
