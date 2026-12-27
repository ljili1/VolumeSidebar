package io.doubao.volumesidebar;

import java.lang.ref.WeakReference;
import java.lang.reflect.Method;
import java.util.concurrent.CopyOnWriteArrayList;

import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedBridge;

/**
 * 跟踪侧边栏控制器实例（通过构造器 Hook 收集），
 * 在拦截面板后尝试调用其 hide/dismiss/close 方法复位内部状态，
 * 避免“面板没弹出来但控制器以为自己还开着，导致下次手势失灵”。
 */
public final class SidebarControl {
    private static final CopyOnWriteArrayList<WeakReference<Object>> INSTANCES =
            new CopyOnWriteArrayList<>();

    private static final String[] DISMISS_NAMES = {
            "hide", "dismiss", "close", "collapse",
            "hidesidebar", "dismisspanel", "closepanel", "hidesidepanel"
    };

    private SidebarControl() {}

    /** 对某个侧边栏相关类挂构造器收集 */
    public static void trackClass(Class<?> clazz) {
        try {
            XposedBridge.hookAllConstructors(clazz, new XC_MethodHook() {
                @Override
                protected void afterHookedMethod(MethodHookParam param) {
                    INSTANCES.add(new WeakReference<>(param.thisObject));
                }
            });
        } catch (Throwable t) {
            Log.e("trackClass 失败: " + clazz.getName(), t);
        }
    }

    /** 尝试复位所有已收集的侧边栏控制器 */
    public static void tryDismiss() {
        for (WeakReference<Object> ref : INSTANCES) {
            Object obj = ref.get();
            if (obj == null) {
                INSTANCES.remove(ref);
                continue;
            }
            for (Method m : obj.getClass().getDeclaredMethods()) {
                String name = m.getName().toLowerCase();
                if (m.getParameterCount() != 0) continue;
                boolean hit = false;
                for (String n : DISMISS_NAMES) {
                    if (name.equals(n)) { hit = true; break; }
                }
                if (!hit) continue;
                try {
                    m.setAccessible(true);
                    m.invoke(obj);
                    Log.i("已复位侧边栏状态: " + obj.getClass().getName() + "#" + m.getName());
                } catch (Throwable ignored) {
                    // 尽力而为，失败不影响音量面板
                }
            }
        }
    }
}
