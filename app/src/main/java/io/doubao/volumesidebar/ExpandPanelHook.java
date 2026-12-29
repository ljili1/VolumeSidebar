package io.doubao.volumesidebar;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.view.View;
import android.view.ViewGroup;
import android.widget.RemoteViews;

import java.lang.ref.WeakReference;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.WeakHashMap;

import io.github.libxposed.api.XposedInterface;

/**
 * 「直接展开面板」：点击侧边条后，把原生音量面板直接置为展开态。
 *
 * HyperOS4 真实结构（参考 HyperStar/SoundMan 成熟实现）：
 *   - 控制器 com.android.systemui.miui.volume.VolumePanelViewController（插件 loader）；
 *   - 展开按钮 mExpandButton 在视图 MiuiVolumeDialogView 上（不在控制器上）；
 *   - 或走 MiuiVolumeSeekBar.mSeekBarOnclickListener.onClick() 触发原生展开。
 * 本类从控制器 mVolumeView 向下 BFS 找到上述视图再触发，避免在控制器上找错对象。
 *
 * 安全约束：异步 postDelayed 执行（不在 showH 内同步改窗口）；每次点击每实例仅一次；
 * 仅在 mShowing 且未展开时动作。
 */
public final class ExpandPanelHook {

    private static final String TAG = "ExpandPanel";
    private static final String VOL_CLASS = "com.android.systemui.miui.volume.VolumePanelViewController";
    private static final String DIALOG_VIEW_CLASS = "com.android.systemui.miui.volume.MiuiVolumeDialogView";
    private static final String SEEK_BAR_CLASS = "com.android.systemui.miui.volume.MiuiVolumeSeekBar";
    private static final String FACTORY_CLASS = "com.android.systemui.shared.plugins.PluginInstance$PluginFactory";

    private static volatile boolean sInstalled = false;
    private static final List<ClassLoader> sLoaders = new ArrayList<>();
    private static final Map<Object, Long> sClaimed = new WeakHashMap<>();

    private ExpandPanelHook() {}

    public static synchronized void install(XposedInterface x) {
        if (sInstalled) return;
        sInstalled = true;
        hookFactory(x, FACTORY_CLASS, "createPluginContext", true);
        hookFactory(x, FACTORY_CLASS, "createPlugin", false);
        hookProviderGet(x);
        Log.i(TAG, "已安装插件 loader 捕获 Hook");
    }

    private static void hookFactory(XposedInterface x, String className, String method, boolean after) {
        try {
            Class<?> clazz = Class.forName(className, false, ExpandPanelHook.class.getClassLoader());
            Method target = null;
            for (Method m : clazz.getDeclaredMethods())
                if (m.getName().equals(method)) { target = m; break; }
            if (target == null) { Log.i(TAG, "未找到方法 " + className + "." + method); return; }
            XposedInterface.Hooker hooker = chain -> {
                if (after) {
                    Object result = chain.proceed();
                    try {
                        if (result instanceof Context) considerLoader(((Context) result).getClassLoader());
                    } catch (Throwable ignored) {}
                    return result;
                } else {
                    try {
                        Object factory = chain.getThisObject();
                        Object comp = readField(factory, "mComponentName", "componentName");
                        Object clf = readField(factory, "mClassLoaderFactory", "classLoaderFactory");
                        if (comp != null && clf != null && comp.toString().contains("miui.systemui.plugin")) {
                            Class<?> fc = clf.getClass();
                            Method get = null;
                            for (Method m : fc.getDeclaredMethods())
                                if (m.getName().equals("get") && m.getParameterCount() == 0) { get = m; break; }
                            if (get != null) { get.setAccessible(true); considerLoader((ClassLoader) get.invoke(clf)); }
                        }
                    } catch (Throwable ignored) {}
                    return chain.proceed();
                }
            };
            x.hook(target).intercept(hooker);
            Log.i(TAG, "已 Hook 插件工厂 " + method);
        } catch (Throwable t) {
            Log.e(TAG, "Hook 插件工厂 " + method + " 失败", t);
        }
    }

    private static void hookProviderGet(XposedInterface x) {
        String[] candidates = {
                "com.android.systemui.shared.plugins.PluginInstance$Factory$$ExternalSyntheticLambda0",
                "com.android.systemui.shared.plugins.PluginInstance$Factory$$ExternalSyntheticLambda1",
                "com.android.systemui.shared.plugins.PluginInstance$Factory$1",
        };
        for (String cn : candidates) {
            try {
                Class<?> clazz = Class.forName(cn, false, ExpandPanelHook.class.getClassLoader());
                for (Method m : clazz.getDeclaredMethods()) {
                    if (!m.getName().equals("get") || m.getParameterCount() != 0) continue;
                    if (m.getReturnType() != ClassLoader.class) continue;
                    x.hook(m).intercept(chain -> {
                        Object r = chain.proceed();
                        if (r instanceof ClassLoader) considerLoader((ClassLoader) r);
                        return r;
                    });
                    Log.i(TAG, "已 Hook 供应商 get: " + cn);
                }
            } catch (Throwable ignored) {}
        }
    }

    private static Object readField(Object obj, String... names) {
        if (obj == null) return null;
        for (Class<?> k = obj.getClass(); k != null && k != Object.class; k = k.getSuperclass())
            for (String n : names)
                try { Field f = k.getDeclaredField(n); f.setAccessible(true); return f.get(obj); }
                catch (Throwable ignored) {}
        return null;
    }

    private static void considerLoader(ClassLoader cl) {
        if (cl == null) return;
        synchronized (sLoaders) {
            for (ClassLoader l : sLoaders) if (l == cl) return;
            try {
                Class.forName(VOL_CLASS, false, cl);
            } catch (Throwable t) {
                return;
            }
            sLoaders.add(cl);
        }
        Log.i(TAG, "捕获到含音量面板的插件 loader: " + cl);
        tryHookShow(cl);
    }

    private static void tryHookShow(ClassLoader cl) {
        try {
            Class<?> vol = Class.forName(VOL_CLASS, false, cl);
            Method show = null;
            for (Method m : vol.getDeclaredMethods())
                if (m.getName().equals("showH") && m.getParameterCount() == 1
                        && m.getParameterTypes()[0] == int.class) { show = m; break; }
            if (show == null) { Log.i(TAG, "loader 中未找到 showH(int)"); return; }
            App.xposed().hook(show).intercept(chain -> {
                Object r = chain.proceed();
                try { maybeExpand(chain.getThisObject()); } catch (Throwable ignored) {}
                return r;
            });
            Log.i(TAG, "已 Hook showH 于 loader: " + cl);
        } catch (Throwable t) {
            Log.e(TAG, "Hook showH 失败", t);
        }
    }

    private static void maybeExpand(final Object controller) {
        if (!Config.expandPanel) return;
        final long req = VolumePanel.lastSidebarRequest;
        if (req <= 0 || System.currentTimeMillis() - req > 1500) return;
        synchronized (sClaimed) {
            Long prev = sClaimed.get(controller);
            if (prev != null && prev == req) return;
            sClaimed.put(controller, req);
        }
        // 异步 + 延迟：等原生收起面板布局/列 reparent 完成后再展开，避免半展开坏窗口
        new Handler(Looper.getMainLooper()).postDelayed(() -> expand(controller), 400);
    }

    private static void expand(Object controller) {
        try {
            Boolean expanded = asBool(getDeclaredField(controller, "mExpanded"));
            Boolean showing = asBool(getDeclaredField(controller, "mShowing"));
            if (expanded != null && expanded) return;
            if (showing != null && !showing) return;

            View root = asView(getDeclaredField(controller, "mVolumeView"));
            if (root == null) root = findFieldView(controller);

            // 路径1：MiuiVolumeDialogView.mExpandButton.performClick()
            View dialogView = (root != null && root.getClass().getName().equals(DIALOG_VIEW_CLASS))
                    ? root : findViewByClass(root, DIALOG_VIEW_CLASS);
            if (dialogView != null) {
                View btn = asView(getDeclaredField(dialogView, "mExpandButton"));
                if (btn != null) {
                    btn.performClick();
                    Log.i(TAG, "已直接展开(dialogView.mExpandButton)");
                    return;
                }
            }

            // 路径2：MiuiVolumeSeekBar.mSeekBarOnclickListener.onClick()
            View seek = findViewByClass(root, SEEK_BAR_CLASS);
            if (seek == null) seek = findFieldViewOfClass(controller, SEEK_BAR_CLASS);
            if (seek != null) {
                Object listener = getDeclaredField(seek, "mSeekBarOnclickListener");
                if (listener != null && invokeOnClick(listener, seek)) {
                    Log.i(TAG, "已直接展开(seekBar.onclick)");
                    return;
                }
            }

            // 路径3：私有 3 参 updateExpandedH(true,false,false)
            Method m3 = findDeclaredMethod(controller.getClass(), "updateExpandedH",
                    boolean.class, boolean.class, boolean.class);
            if (m3 != null) {
                m3.invoke(controller, true, false, false);
                Log.i(TAG, "已直接展开(3参)");
                return;
            }
            Log.i(TAG, "无可用展开入口 root=" + (root == null ? "null" : root.getClass().getSimpleName())
                    + " dialog=" + (dialogView != null) + " seek=" + (seek != null));
        } catch (Throwable t) {
            Log.e(TAG, "展开音量面板失败", t);
        }
    }

    private static boolean invokeOnClick(Object listener, View arg) {
        try {
            Method m = findDeclaredMethod(listener.getClass(), "onClick", View.class);
            if (m != null) { m.invoke(listener, arg); return true; }
        } catch (Throwable ignored) {}
        try {
            Method m = findDeclaredMethod(listener.getClass(), "onClick");
            if (m != null) { m.invoke(listener); return true; }
        } catch (Throwable ignored) {}
        return false;
    }

    private static View findViewByClass(View root, String className) {
        if (root == null) return null;
        ArrayDeque<View> q = new ArrayDeque<>();
        q.add(root);
        while (!q.isEmpty()) {
            View v = q.poll();
            if (v.getClass().getName().equals(className)) return v;
            if (v instanceof ViewGroup) {
                ViewGroup g = (ViewGroup) v;
                for (int i = 0; i < g.getChildCount(); i++) q.add(g.getChildAt(i));
            }
        }
        return null;
    }

    private static View findFieldView(Object controller) {
        for (Class<?> k = controller.getClass(); k != null && k != Object.class; k = k.getSuperclass())
            for (Field f : k.getDeclaredFields())
                try {
                    f.setAccessible(true);
                    Object o = f.get(controller);
                    if (o instanceof View) return (View) o;
                } catch (Throwable ignored) {}
        return null;
    }

    private static View findFieldViewOfClass(Object controller, String className) {
        for (Class<?> k = controller.getClass(); k != null && k != Object.class; k = k.getSuperclass())
            for (Field f : k.getDeclaredFields())
                try {
                    f.setAccessible(true);
                    Object o = f.get(controller);
                    if (o instanceof View && o.getClass().getName().equals(className)) return (View) o;
                } catch (Throwable ignored) {}
        return null;
    }

    private static Method findDeclaredMethod(Class<?> c, String name, Class<?>... params) {
        for (Class<?> k = c; k != null && k != Object.class; k = k.getSuperclass())
            try { Method m = k.getDeclaredMethod(name, params); m.setAccessible(true); return m; }
            catch (NoSuchMethodException ignored) {}
        return null;
    }

    private static View asView(Object o) { return o instanceof View ? (View) o : null; }

    private static Object getDeclaredField(Object obj, String name) {
        if (obj == null) return null;
        for (Class<?> k = obj.getClass(); k != null && k != Object.class; k = k.getSuperclass())
            try { Field f = k.getDeclaredField(name); f.setAccessible(true); return f.get(obj); }
            catch (NoSuchFieldException ignored) {}
        return null;
    }

    private static Boolean asBool(Object o) { return o instanceof Boolean ? (Boolean) o : null; }
}
