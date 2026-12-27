package io.doubao.volumesidebar;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.os.SystemClock;
import android.view.MotionEvent;
import android.view.View;

import java.lang.ref.WeakReference;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;

import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedBridge;
import de.robv.android.xposed.XposedHelpers;

/**
 * 侧边条显隐控制。
 * addView Hook 放行触发条时记录其 View；
 * 模块 App 通过广播（SET_HANDLE）即时控制侧边条显示/隐藏，无需重启进程。
 */
public final class HandleManager {
    public static final String ACTION = "io.doubao.volumesidebar.SET_HANDLE";
    public static final String EXTRA_SHOW = "show";

    private static final CopyOnWriteArrayList<WeakReference<View>> HANDLES =
            new CopyOnWriteArrayList<>();
    private static volatile boolean registered = false;

    // ---- 触发源判定：记录侧边条最近一次触摸时间 ----
    private static volatile long lastHandleTouch = 0;
    private static final Set<String> TOUCH_HOOKED = ConcurrentHashMap.newKeySet();

    /** 面板弹出前是否在窗口期内触摸过侧边条 */
    public static boolean recentHandleTouch() {
        return SystemClock.uptimeMillis() - lastHandleTouch < Config.triggerWindowMs;
    }

    private HandleManager() {}

    /** 主策略放行触发条时调用 */
    public static void onHandleAdded(View v) {
        HANDLES.add(new WeakReference<>(v));
        applyTo(v, Config.showHandle);
        trackTouch(v);
        Log.i("已跟踪侧边条 View: " + v.getClass().getName()
                + " showHandle=" + Config.showHandle);
    }

    /** 记录侧边条触摸：自定义类 Hook dispatchTouchEvent；framework 类包装实例监听器 */
    private static void trackTouch(View v) {
        String cls = v.getClass().getName();
        if (!cls.startsWith("android.") && TOUCH_HOOKED.add(cls)) {
            try {
                XposedBridge.hookAllMethods(v.getClass(), "dispatchTouchEvent",
                        new XC_MethodHook() {
                            @Override
                            protected void beforeHookedMethod(MethodHookParam param) {
                                if (param.args.length > 0
                                        && param.args[0] instanceof MotionEvent) {
                                    MotionEvent ev = (MotionEvent) param.args[0];
                                    if (ev.getActionMasked() == MotionEvent.ACTION_DOWN) {
                                        lastHandleTouch = SystemClock.uptimeMillis();
                                    }
                                }
                            }
                        });
                Log.i("侧边条触摸 Hook: " + cls + "#dispatchTouchEvent");
                return;
            } catch (Throwable t) {
                Log.e("触摸 Hook 失败，改用监听器包装: " + cls, t);
            }
        }
        wrapTouchListener(v);
    }

    /** 包装已有 OnTouchListener：只记录、不消费，原逻辑不受影响 */
    @SuppressWarnings("deprecation")
    private static void wrapTouchListener(View v) {
        try {
            View.OnTouchListener prev = null;
            try {
                Object li = XposedHelpers.getObjectField(v, "mListenerInfo");
                if (li != null) {
                    prev = (View.OnTouchListener)
                            XposedHelpers.getObjectField(li, "mOnTouchListener");
                }
            } catch (Throwable ignored) {}
            final View.OnTouchListener old = prev;
            v.setOnTouchListener((view, ev) -> {
                if (ev.getActionMasked() == MotionEvent.ACTION_DOWN) {
                    lastHandleTouch = SystemClock.uptimeMillis();
                }
                return old != null && old.onTouch(view, ev);
            });
        } catch (Throwable t) {
            Log.e("包装侧边条触摸监听失败", t);
        }
    }

    /** 在宿主进程注册控制广播（只注册一次） */
    public static void register(Context ctx) {
        if (registered || ctx == null) return;
        registered = true;
        BroadcastReceiver receiver = new BroadcastReceiver() {
            @Override
            public void onReceive(Context context, Intent intent) {
                boolean show = intent.getBooleanExtra(EXTRA_SHOW, true);
                applyAll(show);
            }
        };
        IntentFilter filter = new IntentFilter(ACTION);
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
