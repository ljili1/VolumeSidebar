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
 * 侧边条跟踪：
 * 1) 点击判定（双模式核心）：短按且无位移 = 点击 → 音量面板；
 *    侧滑停顿 / 拖动 → 放行原侧边栏；
 * 2) 显隐与配置广播：模块 App 开关即时生效，无需重启宿主。
 */
public final class HandleManager {
    public static final String ACTION = "io.doubao.volumesidebar.SET_HANDLE";
    public static final String ACTION_CONFIG = "io.doubao.volumesidebar.SET_CONFIG";
    public static final String EXTRA_SHOW = "show";

    private static final CopyOnWriteArrayList<WeakReference<View>> HANDLES =
            new CopyOnWriteArrayList<>();
    private static volatile boolean registered = false;

    // ---- 点击判定 ----
    private static volatile long lastTapTime = 0;
    private static float downX, downY;
    private static long downTime;
    private static final Set<String> TOUCH_HOOKED = ConcurrentHashMap.newKeySet();

    /** 面板弹出前是否在窗口期内“点击”过侧边条 */
    public static boolean recentTap() {
        return SystemClock.uptimeMillis() - lastTapTime < Config.triggerWindowMs;
    }

    private HandleManager() {}

    /** 主策略放行触发条时调用 */
    public static void onHandleAdded(View v) {
        HANDLES.add(new WeakReference<>(v));
        // 模块关闭时不干预侧边条显隐，完全保持系统原状
        if (Config.enabled) applyTo(v, Config.showHandle);
        trackTouch(v);
        Log.i("已跟踪侧边条 View: " + v.getClass().getName()
                + " enabled=" + Config.enabled + " showHandle=" + Config.showHandle);
    }

    /** 触摸事件分类：DOWN 记起点，UP 判点击 */
    private static void onTouch(View v, MotionEvent ev) {
        switch (ev.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                downX = ev.getRawX();
                downY = ev.getRawY();
                downTime = SystemClock.uptimeMillis();
                break;
            case MotionEvent.ACTION_UP:
                long dur = SystemClock.uptimeMillis() - downTime;
                float dx = ev.getRawX() - downX;
                float dy = ev.getRawY() - downY;
                float dist = (float) Math.hypot(dx, dy);
                float slop = 24 * v.getResources().getDisplayMetrics().density;
                if (dur < 350 && dist < slop) {
                    lastTapTime = SystemClock.uptimeMillis();
                    Log.i("侧边条判定为点击（dur=" + dur + "ms dist=" + (int) dist + "px）");
                }
                break;
            default:
        }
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
                                        && param.args[0] instanceof MotionEvent
                                        && param.thisObject instanceof View) {
                                    onTouch((View) param.thisObject, (MotionEvent) param.args[0]);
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
                onTouch(view, ev);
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
                if (ACTION.equals(intent.getAction())) {
                    applyAll(intent.getBooleanExtra(EXTRA_SHOW, true));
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
