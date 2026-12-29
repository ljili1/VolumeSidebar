package io.doubao.volumesidebar;

import android.content.ComponentName;

import java.lang.reflect.Field;
import java.lang.reflect.Method;

import io.github.libxposed.api.XposedModule;

/**
 * 「直接展开音量面板」选项。
 * HyperOS 的音量面板在 SystemUI 插件（miui.systemui.plugin）里：
 * 先 Hook 插件工厂 createPlugin 拿到插件类加载器，
 * 再 Hook MiuiVolumeDialogImpl.showH——仅当本次面板由侧边条唤出
 * （1.5 秒内）且开关开启时，直接展开完整面板；物理按键不受影响。
 */
public final class ExpandPanelHook {
    private static boolean installed = false;

    private ExpandPanelHook() {}

    public static void install(XposedModule module, ClassLoader hostLoader) {
        String[] factories = {
                "com.android.systemui.shared.plugins.PluginInstance$PluginFactory",
                "com.android.systemui.shared.plugins.PluginInstance$Factory"
        };
        for (String name : factories) {
            try {
                Class<?> fc = Class.forName(name, false, hostLoader);
                for (Method m : fc.getDeclaredMethods()) {
                    if (!"createPlugin".equals(m.getName())) continue;
                    module.hook(m).intercept(chain -> {
                        try {
                            hookPluginLoader(module, chain.getThisObject());
                        } catch (Throwable t) {
                            Log.e("获取插件类加载器失败", t);
                        }
                        return chain.proceed();
                    });
                }
                Log.i("已 Hook 插件工厂: " + name);
                return;
            } catch (Throwable ignored) {}
        }
        Log.i("未找到插件工厂类，直接展开功能不可用");
    }

    private static void hookPluginLoader(XposedModule module, Object factory) throws Throwable {
        if (installed || factory == null) return;
        ComponentName cn = (ComponentName) getField(factory, "mComponentName");
        if (cn == null || !"miui.systemui.plugin".equals(cn.getPackageName())) return;
        Object clf = getField(factory, "mClassLoaderFactory");
        Method get = clf.getClass().getMethod("get");
        get.setAccessible(true);
        ClassLoader loader = (ClassLoader) get.invoke(clf);
        if (loader == null) return;

        Class<?> dialog = Class.forName(
                "com.android.systemui.miui.volume.MiuiVolumeDialogImpl", false, loader);
        Method showH = dialog.getDeclaredMethod("showH", int.class);
        Method upd = dialog.getDeclaredMethod("updateExpandedH",
                boolean.class, boolean.class, boolean.class);
        upd.setAccessible(true);

        module.hook(showH).intercept(chain -> {
            Object result = chain.proceed();
            try {
                boolean fromSidebar = System.currentTimeMillis()
                        - VolumePanel.lastSidebarRequest < 1500;
                if (Config.expandPanel && fromSidebar) {
                    Object d = chain.getThisObject();
                    Field f = d.getClass().getField("mExpanded");
                    if (!f.getBoolean(d)) {
                        upd.invoke(d, true, false, true);
                        Log.i("已直接展开完整音量面板");
                    }
                }
            } catch (Throwable t) {
                Log.e("展开音量面板失败", t);
            }
            return result;
        });
        installed = true;
        Log.i("已 Hook 音量面板 showH（直接展开就绪）");
    }

    /** 沿继承链读字段 */
    private static Object getField(Object obj, String name) throws Throwable {
        for (Class<?> c = obj.getClass(); c != null; c = c.getSuperclass()) {
            try {
                Field f = c.getDeclaredField(name);
                f.setAccessible(true);
                return f.get(obj);
            } catch (NoSuchFieldException ignored) {}
        }
        return null;
    }
}
