package io.doubao.volumesidebar;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.os.SystemClock;
import android.view.View;

import java.lang.ref.WeakReference;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;

import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedBridge;
import de.robv.android.xposed.XposedHelpers;

/**
 * 侧边条跟踪：
 * 1) 原生点击判定（双模式核心）：Hook 侧边条的原生 click 事件，
 *    点击由系统自身逻辑判定，模块不自定义手势；
 *    侧滑停顿 / 拖动不产生 click → 放行原侧边栏；
 * 2) 显隐与配置广播：模块 App 开关即时生效，无需重启宿主；
 *    同步驱动自绘侧边条（OwnHandle）显隐。
 */
public final class HandleManager {
    public static final String ACTION = "io.doubao.volumesidebar.SET_HANDLE";
    public static final String ACTION_CONFIG = "io.doubao.volumesidebar.SET_CONFIG";
    public static final String EXTRA_SHOW = "show";

    private static final CopyOnWriteArrayList<WeakReference<View>> HANDLES =
            new CopyOnWriteArrayList<>();
    private static volatile boolean registered = false;

    // ---- 原生点击记录 ----
    private static volatile long lastTapTime = 0;
    private static final Set<String> CLICK_HOOKED = ConcurrentHashMap.newKeySet();

    /** 面板弹出前是否在窗口期内发生过侧边条“原生点击” */
    public static boolean recentTap() {
        return SystemClock.uptimeMillis() - lastTapTime < Config.triggerWindowMs;
    }

    private HandleManager() {}

    /** 主策略放行触发条时调用 */
    public static void onHandleAdded(View v) {
        HANDLES.add(new WeakReference<>(v));
        // 模块关闭时不干预侧边条显隐，完全保持系统原状
        if (Config.enabled) applyTo(v, Config.showHandle);
        trackClick(v);
        Log.i("已跟踪侧边条 View: " + v.getClass().getName()
                + " enabled=" + Config.enabled + " showHandle=" + Config.showHandle);
    }

    /** 记录原生点击：自定义类 Hook performClick；framework 类包装实例 OnClickListener */
    private static void trackClick(View v) {
        String cls = v.getClass().getName();
        if (!cls.startsWith("android.") && CLICK_HOOKED.add(cls)) {
            try {
                XposedBridge.hookAllMethods(v.getClass(), "performClick",
                        new XC_MethodHook() {
                            @Override
                            protected void afterHookedMethod(MethodHookParam param) {
                                lastTapTime = SystemClock.uptimeMillis();
                                Log.i("侧边条原生点击: " + cls + "#performClick");
                            }
                        });
                Log.i("侧边条点击 Hook: " + cls + "#performClick");
            } catch (Throwable t) {
                Log.e("点击 Hook 失败，改用监听器包装: " + cls, t);
            }
        }
        wrapClickListener(v);
    }

    /** 包装已有 OnClickListener：只记录、原逻辑照常执行 */
    private static void wrapClickListener(View v) {
        try {
            View.OnClickListener prev = null;
            try {
                Object li = XposedHelpers.getObjectField(v, "mListenerInfo");
                if (li != null) {
                    prev = (View.OnClickListener)
                            XposedHelpers.getObjectField(li, "mOnClickListener");
                }
            } catch (Throwable ignored) {}
            final View.OnClickListener old = prev;
            v.setOnClickListener(view -> {
                lastTapTime = SystemClock.uptimeMillis();
                Log.i("侧边条原生点击（OnClickListener）");
                if (old != null) old.onClick(view);
            });
        } catch (Throwable t) {
            Log.e("包装侧边条点击监听失败", t);
        }
    }

    /** 在宿主进程注册控制广播（只注册一次） */
    public static void register(Context ctx) {
        if (registered || ctx == null) return;
        registered = true;
        BroadcastReceiver receiver = new BroadcastReceiver() {
            @Override
            public void onReceive(Context context, Intent intent) {
                if (ACTION.equals(intent.getAction())) {
                    applyAll(intent.getBooleanExtra(EXTRA_SHOW, true));
                    OwnHandle.update();
                    return;
                }
                // SET_CONFIG：开关即时生效
                if (intent.hasExtra("enabled")) {
                    Config.enabled = intent.getBooleanExtra("enabled", true);
                }
                if (intent.hasExtra("coexist")) {
                    Config.coexist = intent.getBooleanExtra("coexist", true);
                }
                if (intent.hasExtra("show_handle")) {
                    applyAll(intent.getBooleanExtra("show_handle", true));
                }
                Log.i("配置已即时更新: enabled=" + Config.enabled
                        + " coexist=" + Config.coexist + " showHandle=" + Config.showHandle);
                OwnHandle.update();
            }
        };
        IntentFilter filter = new IntentFilter(ACTION);
        filter.addAction(ACTION_CONFIG);
        // minSdk 33：跨应用接收必须显式 EXPORTED
        ctx.registerReceiver(receiver, filter, Context.RECEIVER_EXPORTED);
        Log.i("侧边条控制广播已注册");
    }

    private static void applyAll(boolean show) {
        Config.showHandle = show;
        int n = 0;
        for (WeakReference<View> ref : HANDLES) {
            View v = ref.get();
            if (v == null) {
                HANDLES.remove(ref);
                continue;
            }
            v.post(() -> applyTo(v, show));
            n++;
        }
        Log.i("侧边条 " + (show ? "显示" : "隐藏") + "，作用于 " + n + " 个 View");
    }

    private static void applyTo(View v, boolean show) {
        try {
            v.setVisibility(show ? View.VISIBLE : View.GONE);
        } catch (Throwable t) {
            Log.e("设置侧边条可见性失败", t);
        }
    }
}
