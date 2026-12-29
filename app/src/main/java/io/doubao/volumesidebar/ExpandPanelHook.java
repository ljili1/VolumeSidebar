package io.doubao.volumesidebar;

import android.content.ComponentName;
import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.view.View;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.WeakHashMap;

import io.github.libxposed.api.XposedModule;

/**
 * 「直接展开音量面板」选项（适配 HyperOS 4 / Android 17）。
 *
 * 音量面板在 SystemUI 插件 miui.systemui.plugin 里，类名随版本变化：
 *   旧：com.android.systemui.miui.volume.MiuiVolumeDialogImpl
 *   新：com.android.systemui.miui.volume.VolumePanelViewController
 *
 * 展开优先模拟点击原生 mExpandButton；回退 2 参 / 3 参 updateExpandedH
 * （forceUpdate=false，与原生一致）。延迟 400ms 等列布局完成，避免半展开坏窗口。
 * 每个实例对同一次侧边条点击只展开一次，且面板已 dismiss 不再碰。
 */
public final class ExpandPanelHook {
    private static final String PLUGIN_PKG = "miui.systemui.plugin";
    private static final String FACTORY_CLASS =
            "com.android.systemui.shared.plugins.PluginInstance$PluginFactory";
    private static final String[] VOLUME_CLASSES = {
            "com.android.systemui.miui.volume.VolumePanelViewController",
            "com.android.systemui.miui.volume.MiuiVolumeDialogImpl"
    };
    private static final String[] SUPPLIER_CLASSES = {
            "com.android.systemui.shared.plugins.PluginInstance$Factory$$ExternalSyntheticLambda0",
            "com.android.systemui.shared.plugins.PluginInstance$PluginFactory$$ExternalSyntheticLambda0"
    };

    private static XposedModule mod;
    private static boolean installed = false;
    private static final Set<Class<?>> hookedSuppliers = new HashSet<>();

    private ExpandPanelHook() {}

    public static void install(XposedModule module, ClassLoader hostLoader) {
        mod = module;
        // 1) 插件工厂：createPlugin（前置读字段）/ createPluginContext（后置取 Context.loader）
        try {
            Class<?> fc = Class.forName(FACTORY_CLASS, false, hostLoader);
            for (Method m : fc.getDeclaredMethods()) {
                String n = m.getName();
                if ("createPlugin".equals(n)) {
                    module.hook(m).intercept(chain -> {
                        capture(chain.getThisObject(), null);
                        return chain.proceed();
                    });
                } else if ("createPluginContext".equals(n)) {
                    module.hook(m).intercept(chain -> {
                        Object r = chain.proceed();
                        ClassLoader cl = (r instanceof Context)
                                ? ((Context) r).getClassLoader() : null;
                        capture(chain.getThisObject(), cl);
                        return r;
                    });
                }
            }
            Log.i("已 Hook 插件工厂 createPlugin/createPluginContext");
        } catch (Throwable t) {
            Log.e("Hook 插件工厂失败", t);
        }
        // 2) 类加载器供应商 get()（时机兜底，类名随构建变化，多候选尝试）
        for (String name : SUPPLIER_CLASSES) {
            try {
                Class<?> sc = Class.forName(name, false, hostLoader);
                hookSupplierClass(sc);
            } catch (Throwable ignored) {}
        }
    }

    /** Hook 某个供应商类的所有 0 参 get()，返回 ClassLoader 时尝试捕获 */
    private static void hookSupplierClass(Class<?> sc) {
        if (sc == null || !hookedSuppliers.add(sc)) return;
        for (Method m : sc.getDeclaredMethods()) {
            if (!"get".equals(m.getName()) || m.getParameterCount() != 0) continue;
            mod.hook(m).intercept(chain -> {
                Object r = chain.proceed();
                if (r instanceof ClassLoader) capture(chain.getThisObject(), (ClassLoader) r);
                return r;
            });
        }
        Log.i("已 Hook 类加载器供应商: " + sc.getName());
    }

    /** 从工厂对象捕获插件 loader：优先已知 loader，否则读字段；并动态 Hook 其供应商 get() */
    private static void capture(Object factory, ClassLoader knownLoader) {
        if (installed) return;
        try {
            ClassLoader loader = knownLoader;
            Object clf = null;
            if (factory != null) {
                ComponentName cn = (ComponentName) getField(factory, "mComponentName");
                if (cn == null) cn = (ComponentName) getField(factory, "componentName");
                clf = getField(factory, "mClassLoaderFactory");
                if (clf == null) clf = getField(factory, "classLoaderFactory");
                if (loader == null && clf != null) {
                    if (clf instanceof ClassLoader) {
                        loader = (ClassLoader) clf;
                    } else {
                        Method get = clf.getClass().getMethod("get");
                        get.setAccessible(true);
                        Object r = get.invoke(clf);
                        if (r instanceof ClassLoader) loader = (ClassLoader) r;
                    }
                }
                boolean nameOk = cn != null && PLUGIN_PKG.equals(cn.getPackageName());
                // 动态 Hook 实际供应商类的 get()，覆盖任意 lambda 类名
                if (clf != null && !(clf instanceof ClassLoader)) hookSupplierClass(clf.getClass());
                if (!nameOk && knownLoader == null && clf == null) return;
            }
            tryHookLoader(loader);
        } catch (Throwable t) {
            Log.e("捕获插件类加载器失败", t);
        }
    }

    /** 探测 loader 是否含音量类，含则 Hook showH 触发展开（只装一次） */
    private static void tryHookLoader(ClassLoader loader) {
        if (installed || loader == null) return;
        Class<?> dialog = null;
        for (String name : VOLUME_CLASSES) {
            try {
                dialog = Class.forName(name, false, loader);
                break;
            } catch (Throwable ignored) {}
        }
        if (dialog == null) return;
        try {
            Method showH = dialog.getDeclaredMethod("showH", int.class);
            // 原生展开 = 点击 mExpandButton → updateExpandedH(true,false)（forceUpdate=false）
            Method upd2 = null;
            try {
                upd2 = dialog.getMethod("updateExpandedH", boolean.class, boolean.class);
            } catch (Throwable ignored) {}
            Method upd3 = null;
            try {
                upd3 = dialog.getDeclaredMethod("updateExpandedH",
                        boolean.class, boolean.class, boolean.class);
                upd3.setAccessible(true);
            } catch (Throwable ignored) {}
            Field expanded = findField(dialog, "mExpanded");
            Field btnField = findField(dialog, "mExpandButton");
            Field showingField = findField(dialog, "mShowing");
            Handler main = new Handler(Looper.getMainLooper());
            // 每个面板实例对同一次侧边条点击只展开一次，阻断 showH↔展开 的重入死循环
            Map<Object, Long> expandedForRequest = new WeakHashMap<>();
            final Method expand2 = upd2;
            final Method expand3 = upd3;
            mod.hook(showH).intercept(chain -> {
                Object result = chain.proceed();
                try {
                    long req = VolumePanel.lastSidebarRequest;
                    boolean fromSidebar = System.currentTimeMillis() - req < 1500;
                    if (Config.expandPanel && fromSidebar && req != 0) {
                        Object d = chain.getThisObject();
                        Long done = expandedForRequest.get(d);
                        if (done == null || done != req) {
                            expandedForRequest.put(d, req);
                            // 延迟到面板列布局完成后再展开，避免半展开坏窗口
                            main.postDelayed(() -> {
                                try {
                                    boolean already = expanded != null && expanded.getBoolean(d);
                                    boolean showing = showingField == null
                                            || showingField.getBoolean(d);
                                    View btn = btnField != null ? (View) btnField.get(d) : null;
                                    Log.i("展开检查 already=" + already + " showing=" + showing
                                            + " btn=" + (btn != null)
                                            + " expand2=" + (expand2 != null)
                                            + " expand3=" + (expand3 != null));
                                    if (already || !showing) return;
                                    if (btn != null && btn.performClick()) {
                                        Log.i("已点击原生展开按钮，展开完整音量面板");
                                    } else if (expand2 != null) {
                                        expand2.invoke(d, true, false);
                                        Log.i("已直接展开完整音量面板(2参)");
                                    } else if (expand3 != null) {
                                        expand3.invoke(d, true, false, false);
                                        Log.i("已直接展开完整音量面板(3参)");
                                    } else {
                                        Log.i("无可用展开入口");
                                    }
                                } catch (Throwable t) {
                                    Log.e("展开音量面板失败", t);
                                }
                            }, 400);
                        }
                    }
                } catch (Throwable t) {
                    Log.e("展开音量面板失败", t);
                }
                return result;
            });
            installed = true;
            Log.i("已 Hook 音量面板 showH（直接展开就绪）: " + dialog.getName());
        } catch (Throwable t) {
            Log.e("Hook 音量面板 showH 失败", t);
        }
    }

    /** 沿继承链查找字段（含私有），返回 Field 对象 */
    private static Field findField(Class<?> type, String name) {
        for (Class<?> c = type; c != null; c = c.getSuperclass()) {
            try {
                Field f = c.getDeclaredField(name);
                f.setAccessible(true);
                return f;
            } catch (NoSuchFieldException ignored) {
            } catch (Throwable ignored) {}
        }
        return null;
    }

    /** 沿继承链读字段 */
    private static Object getField(Object obj, String name) {
        for (Class<?> c = obj.getClass(); c != null; c = c.getSuperclass()) {
            try {
                Field f = c.getDeclaredField(name);
                f.setAccessible(true);
                return f.get(obj);
            } catch (NoSuchFieldException ignored) {
            } catch (Throwable ignored) {}
        }
        return null;
    }
}
