package io.doubao.volumesidebar;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.view.View;
import android.view.ViewGroup;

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
 * 「直接展开面板」：复用「首帧即展开」消除收起→展开过渡。
 * A：尝试直开控制中心实例(showH)，仅当确认真正 showing+expanded 才算成功，否则回退原生呼出。
 * B：侧边实例 showH 布局前置展开态(mExpanded=true + updateExpandedH)，首帧即展开、零过渡；
 *    不再碰 setControlCenterPanel（CC 模式会破坏侧边展开）；仅列已就绪才前置，避免空转坏窗。
 * 回退 poll：轮询原生列 mColumns 就绪即展开（30ms 步、上限~500ms）。
 * 卡死缓解：看门狗自动收起半展开坏窗 + 长按侧边条强制收起 + 下次点击前 unstick。
 * 安全：异步；每次点击每实例仅一次；仅总开关开+展开开关开+mShowing 且未展开时动作。
 */
public final class ExpandPanelHook {

    /** 1=A 驱动 CC 实例直开；2=B 侧边实例首帧前置展开 */
    private static final int MODE = 2;

    private static final String TAG = "ExpandPanel";
    private static final String VOL_CLASS = "com.android.systemui.miui.volume.VolumePanelViewController";
    private static final String DIALOG_VIEW_CLASS = "com.android.systemui.miui.volume.MiuiVolumeDialogView";
    private static final String SEEK_BAR_CLASS = "com.android.systemui.miui.volume.MiuiVolumeSeekBar";
    private static final String COLUMN_CLASS = "com.android.systemui.miui.volume.VolumeColumn";
    private static final String EXPAND_BUTTON_ID = "volume_expand_button";
    private static final String FACTORY_CLASS = "com.android.systemui.shared.plugins.PluginInstance$PluginFactory";
    private static final int READY_POLL_MS = 30;
    private static final int READY_MAX_ATTEMPT = 16;
    /** 看门狗：展开后此时仍半展开/列空 => 判定坏窗，自动收起缓解卡死 */
    private static final int WATCHDOG_MS = 1200;

    private static volatile boolean sInstalled = false;
    private static XposedInterface sX;
    private static ClassLoader sHost;
    private static final List<ClassLoader> sLoaders = new ArrayList<>();
    private static final Map<Object, Long> sClaimed = new WeakHashMap<>();
    /** 控制中心控制器实例（isControlCenterPanel=true） */
    private static volatile WeakReference<Object> sCc = new WeakReference<>(null);
    /** 最近一次 showH 的控制器，供看门狗/强制收起定位坏窗 */
    private static volatile WeakReference<Object> sLast = new WeakReference<>(null);

    private ExpandPanelHook() {}

    public static synchronized void install(XposedInterface x, ClassLoader hostLoader) {
        if (sInstalled) return;
        sInstalled = true;
        sX = x;
        sHost = hostLoader;
        hookFactory(FACTORY_CLASS, "createPluginContext", true);
        hookFactory(FACTORY_CLASS, "createPlugin", false);
        hookProviderGet();
        Log.i(TAG + ": 已安装插件 loader 捕获 Hook MODE=" + MODE);
    }

    /** A：尝试直开控制中心实例；仅当确认真正 showing+expanded 才算成功，否则回退原生呼出 */
    public static boolean tryCcDirect() {
        if (!Config.enabled || !Config.expandPanel) return false;
        Object cc = sCc.get();
        if (cc == null) { Log.i(TAG + ": A 无 CC 实例，回退"); return false; }
        try {
            Method show = findDeclaredMethod(cc.getClass(), "showH", int.class);
            if (show == null) { Log.i(TAG + ": A CC 无 showH(int)，回退"); return false; }
            show.invoke(cc, 0);
            Boolean showing = asBool(getDeclaredField(cc, "mShowing"));
            Boolean expanded = asBool(getDeclaredField(cc, "mExpanded"));
            Log.i(TAG + ": A CC showH 后 showing=" + showing + " expanded=" + expanded);
            if (showing == null || !showing || expanded == null || !expanded) {
                Log.i(TAG + ": A CC 未真正显示展开，回退原生");
                return false;
            }
            scheduleWatchdog(cc, VolumePanel.lastSidebarRequest);
            return true;
        } catch (Throwable t) {
            Log.e(TAG + ": A 直开 CC 失败，回退", t);
            return false;
        }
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
                Object ctrl = chain.getThisObject();
                boolean pre = false;
                if (MODE == 2) pre = preExpandIfPending(ctrl);
                Object r = chain.proceed();
                try { afterShow(ctrl, pre); } catch (Throwable ignored) {}
                return r;
            });
            Log.i(TAG + ": 已 Hook showH 于 loader: " + cl);
            hookInitController(vol);
        } catch (Throwable t) {
            Log.e(TAG + ": Hook showH 失败", t);
        }
    }

    /** 捕获控制器实例并记录 isControlCenterPanel，供 A 直开 CC 实例 */
    private static void hookInitController(Class<?> vol) {
        try {
            Method init = null;
            for (Method m : vol.getDeclaredMethods())
                if (m.getName().equals("initController") && m.getParameterCount() == 1
                        && m.getParameterTypes()[0] == boolean.class) { init = m; break; }
            if (init == null) { Log.i(TAG + ": 未找到 initController(boolean)"); return; }
            sX.hook(init).intercept(chain -> {
                Object r = chain.proceed();
                try {
                    Object ctrl = chain.getThisObject();
                    Boolean cc = asBool(getDeclaredField(ctrl, "isControlCenterPanel"));
                    if (cc != null && cc) {
                        sCc = new WeakReference<>(ctrl);
                        Log.i(TAG + ": 捕获 CC 控制器实例");
                    }
                } catch (Throwable ignored) {}
                return r;
            });
            Log.i(TAG + ": 已 Hook initController");
        } catch (Throwable t) {
            Log.e(TAG + ": Hook initController 失败", t);
        }
    }

    private static boolean reqRecent() {
        long req = VolumePanel.lastSidebarRequest;
        return req > 0 && System.currentTimeMillis() - req <= 1500;
    }

    private static boolean claim(Object controller) {
        long req = VolumePanel.lastSidebarRequest;
        synchronized (sClaimed) {
            Long prev = sClaimed.get(controller);
            if (prev != null && prev == req) return false;
            sClaimed.put(controller, req);
            return true;
        }
    }

    /** B：showH 布局前置展开态（mExpanded=true + updateExpandedH），首帧即展开、零过渡。
     *  不再碰 setControlCenterPanel（CC 模式会破坏侧边展开）。仅列已就绪才前置，避免空转坏窗。 */
    private static boolean preExpandIfPending(Object controller) {
        if (!Config.enabled || !Config.expandPanel) return false;
        if (!reqRecent()) return false;
        if (!claim(controller)) return false;
        if (!columnsReady(controller)) { Log.i(TAG + ": B 列未就绪，跳过前置"); return false; }
        try {
            setField(controller, "mExpanded", Boolean.TRUE);
            Method m3 = findDeclaredMethod(controller.getClass(), "updateExpandedH",
                    boolean.class, boolean.class, boolean.class);
            if (m3 != null) m3.invoke(controller, true, false, false);
            Log.i(TAG + ": B 已首帧前置展开态(mExpanded+updateExpandedH)");
            return true;
        } catch (Throwable t) {
            Log.e(TAG + ": B 前置展开失败", t);
            return false;
        }
    }

    private static void setField(Object obj, String name, Object val) {
        for (Class<?> k = obj.getClass(); k != null && k != Object.class; k = k.getSuperclass())
            try { Field f = k.getDeclaredField(name); f.setAccessible(true); f.set(obj, val); return; }
            catch (Throwable ignored) {}
    }

    private static void afterShow(Object controller, boolean pre) {
        sLast = new WeakReference<>(controller);
        if (pre) {
            // 首帧前置后仍兜底 poll（若首帧未展开）
            scheduleReadyExpand(controller, VolumePanel.lastSidebarRequest, 0);
        } else {
            maybeExpand(controller);
        }
        if (reqRecent()) scheduleWatchdog(controller, VolumePanel.lastSidebarRequest);
    }

    /** 卡死缓解看门狗：此时仍 showing 但未展开/列空 => 半展开坏窗，自动收起清除 */
    private static void scheduleWatchdog(final Object controller, final long req) {
        new Handler(Looper.getMainLooper()).postDelayed(() -> {
            if (!Config.enabled || !Config.expandPanel) return;
            if (System.currentTimeMillis() - req > 2500) return;
            if (isStuck(controller)) {
                Log.i(TAG + ": 看门狗判定半展开坏窗，自动收起缓解卡死");
                dismiss(controller);
            }
        }, WATCHDOG_MS);
    }

    private static boolean isStuck(Object controller) {
        Boolean showing = asBool(getDeclaredField(controller, "mShowing"));
        Boolean expanded = asBool(getDeclaredField(controller, "mExpanded"));
        if (showing == null || !showing) return false;
        return (expanded == null || !expanded) && !columnsReady(controller);
    }

    /** 下次点击前自动清掉上一次残留的坏窗 */
    public static void unstickIfStuck() {
        Object c = sLast.get();
        if (c != null && isStuck(c)) {
            Log.i(TAG + ": 点击前清除残留坏窗");
            dismiss(c);
        }
    }

    /** 手动缓解：长按侧边条强制收起所有音量窗（含卡死坏窗） */
    public static void forceDismiss() {
        Object a = sLast.get();
        Object b = sCc.get();
        if (a != null) dismiss(a);
        if (b != null && b != a) dismiss(b);
        Log.i(TAG + ": 已强制收起音量窗(手动缓解)");
    }

    private static void dismiss(Object controller) {
        String[] names = {"dismissH", "hideH", "dismiss", "hide"};
        for (String n : names) {
            Method m = findDeclaredMethod(controller.getClass(), n);
            if (m != null) {
                try { m.invoke(controller); Log.i(TAG + ": 已收起 " + n); return; }
                catch (Throwable ignored) {}
            }
        }
        // 无无参收起入口时退而求其次：隐藏主视图，避免坏窗覆屏
        View v = asView(getDeclaredField(controller, "mVolumeView"));
        if (v != null) v.setVisibility(View.GONE);
    }

    private static void maybeExpand(final Object controller) {
        if (!Config.enabled || !Config.expandPanel) return;
        if (!reqRecent()) return;
        if (!claim(controller)) return;
        scheduleReadyExpand(controller, VolumePanel.lastSidebarRequest, 0);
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

            Method oc = findDeclaredMethod(controller.getClass(), "onExpandClicked");
            if (oc != null) {
                oc.invoke(controller);
                Log.i(TAG + ": 已直接展开(onExpandClicked)");
                return;
            }

            List<View> roots = collectRoots(controller);

            for (View r : roots) {
                View btn = findViewByResourceId(r, EXPAND_BUTTON_ID);
                if (btn != null) {
                    btn.performClick();
                    Log.i(TAG + ": 已直接展开(id:volume_expand_button)");
                    return;
                }
            }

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
