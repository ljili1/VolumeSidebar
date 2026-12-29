package io.doubao.volumesidebar;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.view.View;
import android.view.ViewGroup;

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
 * HyperOS4 原生展开入口：onExpandClicked() / volume_expand_button / mExpandButton /
 * VolumeColumn.onclick / 3 参 updateExpandedH 多路回退。
 * 时机：轮询「原生列 mColumns 已初始化」就绪即展开（30ms 一步，上限~500ms 兜底），
 * 避免过早展开导致空转半展开坏窗/卡死，又比固定 400ms 过渡更短。
 * 安全：异步；每次点击每实例仅一次；仅总开关开+展开开关开+mShowing 且未展开时动作。
 */
public final class ExpandPanelHook {

    private static final String TAG = "ExpandPanel";
    private static final String VOL_CLASS = "com.android.systemui.miui.volume.VolumePanelViewController";
    private static final String DIALOG_VIEW_CLASS = "com.android.systemui.miui.volume.MiuiVolumeDialogView";
    private static final String SEEK_BAR_CLASS = "com.android.systemui.miui.volume.MiuiVolumeSeekBar";
    private static final String COLUMN_CLASS = "com.android.systemui.miui.volume.VolumeColumn";
    private static final String EXPAND_BUTTON_ID = "volume_expand_button";
    private static final String FACTORY_CLASS = "com.android.systemui.shared.plugins.PluginInstance$PluginFactory";
    private static final int READY_POLL_MS = 30;
    private static final int READY_MAX_ATTEMPT = 16;

    private static volatile boolean sInstalled = false;
    private static XposedInterface sX;
    private static ClassLoader sHost;
    private static final List<ClassLoader> sLoaders = new ArrayList<>();
    private static final Map<Object, Long> sClaimed = new WeakHashMap<>();

    private ExpandPanelHook() {}

    public static synchronized void install(XposedInterface x, ClassLoader hostLoader) {
        if (sInstalled) return;
        sInstalled = true;
        sX = x;
        sHost = hostLoader;
        hookFactory(FACTORY_CLASS, "createPluginContext", true);
        hookFactory(FACTORY_CLASS, "createPlugin", false);
        hookProviderGet();
        Log.i(TAG + ": 已安装插件 loader 捕获 Hook");
    }

    private static void hookFactory(String className, String method, boolean after) {
        try {
            Class<?> clazz = Class.forName(className, false, sHost);
            Method target = null;
            for (Method m : clazz.getDeclaredMethods())
                if (m.getName().equals(method)) { target = m; break; }
            if (target == null) { Log.i(TAG + ": 未找到方法 " + className + "." + method); return; }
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
            sX.hook(target).intercept(hooker);
            Log.i(TAG + ": 已 Hook 插件工厂 " + method);
        } catch (Throwable t) {
            Log.e(TAG + ": Hook 插件工厂 " + method + " 失败", t);
        }
    }

    private static void hookProviderGet() {
        String[] candidates = {
                "com.android.systemui.shared.plugins.PluginInstance$Factory$$ExternalSyntheticLambda0",
                "com.android.systemui.shared.plugins.PluginInstance$Factory$$ExternalSyntheticLambda1",
                "com.android.systemui.shared.plugins.PluginInstance$Factory$1",
        };
        for (String cn : candidates) {
            try {
                Class<?> clazz = Class.forName(cn, false, sHost);
                for (Method m : clazz.getDeclaredMethods()) {
                    if (!m.getName().equals("get") || m.getParameterCount() != 0) continue;
                    if (m.getReturnType() != ClassLoader.class) continue;
                    sX.hook(m).intercept(chain -> {
                        Object r = chain.proceed();
                        if (r instanceof ClassLoader) considerLoader((ClassLoader) r);
                        return r;
                    });
                    Log.i(TAG + ": 已 Hook 供应商 get: " + cn);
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
        Log.i(TAG + ": 捕获到含音量面板的插件 loader: " + cl);
        tryHookShow(cl);
    }

    private static void tryHookShow(ClassLoader cl) {
        try {
            Class<?> vol = Class.forName(VOL_CLASS, false, cl);
            Method show = null;
            for (Method m : vol.getDeclaredMethods())
                if (m.getName().equals("showH") && m.getParameterCount() == 1
                        && m.getParameterTypes()[0] == int.class) { show = m; break; }
            if (show == null) { Log.i(TAG + ": loader 中未找到 showH(int)"); return; }
            sX.hook(show).intercept(chain -> {
                Object r = chain.proceed();
                try { maybeExpand(chain.getThisObject()); } catch (Throwable ignored) {}
                return r;
            });
            Log.i(TAG + ": 已 Hook showH 于 loader: " + cl);
        } catch (Throwable t) {
            Log.e(TAG + ": Hook showH 失败", t);
        }
    }

    private static void maybeExpand(final Object controller) {
        // 总开关关闭 = 完全不起作用（含展开路径）
        if (!Config.enabled || !Config.expandPanel) return;
        final long req = VolumePanel.lastSidebarRequest;
        if (req <= 0 || System.currentTimeMillis() - req > 1500) return;
        synchronized (sClaimed) {
            Long prev = sClaimed.get(controller);
            if (prev != null && prev == req) return;
            sClaimed.put(controller, req);
        }
        scheduleReadyExpand(controller, req, 0);
    }

    /** 轮询原生列就绪即展开；过早展开会空转坏窗，故等 mColumns 非空 */
    private static void scheduleReadyExpand(final Object controller, final long req, final int attempt) {
        new Handler(Looper.getMainLooper()).postDelayed(() -> {
            if (!Config.enabled || !Config.expandPanel) return;
            if (System.currentTimeMillis() - req > 1500) return;
            if (columnsReady(controller) || attempt >= READY_MAX_ATTEMPT) {
                Log.i(TAG + ": 列就绪/超时 attempt=" + attempt);
                expand(controller);
            } else {
                scheduleReadyExpand(controller, req, attempt + 1);
            }
        }, READY_POLL_MS);
    }

    private static boolean columnsReady(Object controller) {
        Object cols = getDeclaredField(controller, "mColumns");
        return cols instanceof List && !((List<?>) cols).isEmpty();
    }

    private static void expand(Object controller) {
        try {
            Boolean expanded = asBool(getDeclaredField(controller, "mExpanded"));
            Boolean showing = asBool(getDeclaredField(controller, "mShowing"));
            Log.i(TAG + ": 展开检查 expanded=" + expanded + " showing=" + showing
                    + " ctrl=" + controller.getClass().getSimpleName());
            if (expanded != null && expanded) return;
            if (showing != null && !showing) return;

            // 路径1：原生展开点击入口 onExpandClicked()
            Method oc = findDeclaredMethod(controller.getClass(), "onExpandClicked");
            if (oc != null) {
                oc.invoke(controller);
                Log.i(TAG + ": 已直接展开(onExpandClicked)");
                return;
            }

            List<View> roots = collectRoots(controller);

            // 路径2：资源 id volume_expand_button 的视图 performClick
            for (View r : roots) {
                View btn = findViewByResourceId(r, EXPAND_BUTTON_ID);
                if (btn != null) {
                    btn.performClick();
                    Log.i(TAG + ": 已直接展开(id:volume_expand_button)");
                    return;
                }
            }

            // 路径3：MiuiVolumeDialogView.mExpandButton performClick
            for (View r : roots) {
                View dv = r.getClass().getName().equals(DIALOG_VIEW_CLASS) ? r : findViewByClass(r, DIALOG_VIEW_CLASS);
                if (dv != null) {
                    View btn = asView(getDeclaredField(dv, "mExpandButton"));
                    if (btn != null) {
                        btn.performClick();
                        Log.i(TAG + ": 已直接展开(dialogView.mExpandButton)");
                        return;
                    }
                }
            }

            // 路径4：VolumeColumn/MiuiVolumeSeekBar 的 onclick listener
            for (View r : roots) {
                View seek = findViewByClass(r, COLUMN_CLASS);
                if (seek == null) seek = findViewByClass(r, SEEK_BAR_CLASS);
                if (seek != null) {
                    Object listener = getDeclaredField(seek, "mSeekBarOnclickListener");
                    if (listener != null && invokeOnClick(listener, seek)) {
                        Log.i(TAG + ": 已直接展开(column.onclick)");
                        return;
                    }
                }
            }

            // 路径5：私有 3 参 updateExpandedH(true,false,false)
            Method m3 = findDeclaredMethod(controller.getClass(), "updateExpandedH",
                    boolean.class, boolean.class, boolean.class);
            if (m3 != null) {
                m3.invoke(controller, true, false, false);
                Log.i(TAG + ": 已直接展开(3参)");
                return;
            }
            Log.i(TAG + ": 无可用展开入口 roots=" + roots.size() + " oc=null");
        } catch (Throwable t) {
            Log.e(TAG + ": 展开音量面板失败", t);
        }
    }

    /** 控制器的 mVolumeView + 所有 View 字段，作为 BFS 根 */
    private static List<View> collectRoots(Object controller) {
        List<View> out = new ArrayList<>();
        View main = asView(getDeclaredField(controller, "mVolumeView"));
        if (main != null) out.add(main);
        for (Class<?> k = controller.getClass(); k != null && k != Object.class; k = k.getSuperclass())
            for (Field f : k.getDeclaredFields())
                try {
                    f.setAccessible(true);
                    Object o = f.get(controller);
                    if (o instanceof View && !out.contains(o)) out.add((View) o);
                } catch (Throwable ignored) {}
        return out;
    }

    private static View findViewByResourceId(View root, String idName) {
        if (root == null) return null;
        ArrayDeque<View> q = new ArrayDeque<>();
        q.add(root);
        while (!q.isEmpty()) {
            View v = q.poll();
            try {
                if (v.getId() != View.NO_ID
                        && idName.equals(v.getResources().getResourceEntryName(v.getId()))) return v;
            } catch (Throwable ignored) {}
            if (v instanceof ViewGroup) {
                ViewGroup g = (ViewGroup) v;
                for (int i = 0; i < g.getChildCount(); i++) q.add(g.getChildAt(i));
            }
        }
        return null;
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

    private static Method findDeclaredMethod(Class<?> c, String name, Class<?>... params) {
        for (Class<?> k = c; k != null && k != Object.class; k = k.getSuperclass())
            try { Method m = k.getDeclaredMethod(name, params); m.setAccessible(true); return m; }
            catch (Throwable ignored) {}
        return null;
    }

    private static View asView(Object o) { return o instanceof View ? (View) o : null; }

    private static Object getDeclaredField(Object obj, String name) {
        if (obj == null) return null;
        for (Class<?> k = obj.getClass(); k != null && k != Object.class; k = k.getSuperclass())
            try { Field f = k.getDeclaredField(name); f.setAccessible(true); return f.get(obj); }
            catch (Throwable ignored) {}
        return null;
    }

    private static Boolean asBool(Object o) { return o instanceof Boolean ? (Boolean) o : null; }
}
