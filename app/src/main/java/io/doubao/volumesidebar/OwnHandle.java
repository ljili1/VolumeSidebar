package io.doubao.volumesidebar;

import android.content.BroadcastReceiver;
import android.content.ComponentCallbacks;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.content.res.Configuration;
import android.graphics.PixelFormat;
import android.graphics.drawable.GradientDrawable;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.WindowManager;
import android.widget.FrameLayout;

/**
 * 模块自绘侧边条。
 * 系统设为「侧滑停顿」模式时原生侧边条窗口不创建，
 * 因此模块开启时自行在手机管家进程添加一根边缘小条：
 * 点击 → 呼出媒体音量面板；可拖动（松手自动贴边）；横屏自动隐藏；
 * 位置持久化，重启不重置；模块关闭 / 隐藏开关关闭 → 小条消失，系统交互零影响。
 */
public final class OwnHandle {
    public static final String ACTION_CONFIG = "io.doubao.volumesidebar.SET_CONFIG";

    // 位置持久化：存宿主进程私有 prefs，记「贴边侧 + 高度比例」，
    // 宿主重启 / 手机重启 / 分辨率变化均不丢失、不乱飘
    private static final String PREFS = "volume_sidebar_handle";
    private static final String KEY_RIGHT = "edge_right";
    private static final String KEY_YFRAC = "y_fraction";

    private static Context appCtx;
    private static WindowManager wm;
    private static FrameLayout root;
    private static WindowManager.LayoutParams lp;
    private static boolean added = false;
    private static float density;
    private static final Handler MAIN = new Handler(Looper.getMainLooper());

    private OwnHandle() {}

    /** 只在手机管家主进程调用一次 */
    public static void init(Context ctx) {
        if (appCtx != null) return;
        appCtx = ctx.getApplicationContext();
        registerConfigReceiver();
        // 横竖屏切换时自动显隐（横屏隐藏，默认行为，无开关）
        appCtx.registerComponentCallbacks(new ComponentCallbacks() {
            @Override
            public void onConfigurationChanged(Configuration newConfig) {
                update();
            }

            @Override
            public void onLowMemory() {}
        });
        update();
    }

    /** 接收设置页开关广播，即时生效 */
    private static void registerConfigReceiver() {
        BroadcastReceiver receiver = new BroadcastReceiver() {
            @Override
            public void onReceive(Context context, Intent intent) {
                if (intent.hasExtra("enabled")) {
                    Config.enabled = intent.getBooleanExtra("enabled", true);
                }
                if (intent.hasExtra("show_handle")) {
                    Config.showHandle = intent.getBooleanExtra("show_handle", true);
                }
                Log.i("配置已即时更新: enabled=" + Config.enabled
                        + " showHandle=" + Config.showHandle);
                update();
            }
        };
        // minSdk 33：跨应用接收必须显式 EXPORTED
        appCtx.registerReceiver(receiver, new IntentFilter(ACTION_CONFIG),
                Context.RECEIVER_EXPORTED);
        Log.i("配置广播已注册");
    }

    /** 按当前配置显示/隐藏自绘侧边条；横屏时始终隐藏 */
    public static void update() {
        if (appCtx == null) return;
        MAIN.post(() -> {
            boolean portrait = appCtx.getResources().getConfiguration().orientation
                    == Configuration.ORIENTATION_PORTRAIT;
            boolean want = Config.enabled && Config.showHandle && portrait;
            if (want) {
                ensureAdded();
                if (root != null) {
                    root.setVisibility(View.VISIBLE);
                    // 回到竖屏 / 分辨率变化后重新贴边限位，防止漂移出屏
                    if (added) snapToEdge();
                }
            } else if (root != null) {
                root.setVisibility(View.GONE);
            }
        });
    }

    private static void ensureAdded() {
        if (added) return;
        try {
            Context c = appCtx;
            density = c.getResources().getDisplayMetrics().density;
            int winW = (int) (14 * density), winH = (int) (96 * density);
            int barW = (int) (5 * density), barH = (int) (88 * density);

            root = new FrameLayout(c);
            View bar = new View(c);
            GradientDrawable gd = new GradientDrawable();
            gd.setColor(0x99888888); // 半透明灰，深浅背景都可见
            gd.setCornerRadius(3 * density);
            bar.setBackground(gd);
            root.addView(bar, new FrameLayout.LayoutParams(barW, barH, Gravity.CENTER));

            wm = (WindowManager) c.getSystemService(Context.WINDOW_SERVICE);
            lp = new WindowManager.LayoutParams(winW, winH,
                    WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                    WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                            | WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
                    PixelFormat.TRANSLUCENT);
            lp.gravity = Gravity.TOP | Gravity.START;
            int sw = c.getResources().getDisplayMetrics().widthPixels;
            int sh = c.getResources().getDisplayMetrics().heightPixels;
            lp.x = sw - winW;          // 默认右缘
            lp.y = sh / 2 - winH / 2;  // 垂直居中
            // 恢复上次保存的位置（贴边侧 + 高度比例，适配任意分辨率）
            try {
                SharedPreferences sp = c.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
                if (sp.contains(KEY_YFRAC)) {
                    boolean right = sp.getBoolean(KEY_RIGHT, true);
                    float frac = Math.max(0f, Math.min(1f, sp.getFloat(KEY_YFRAC, 0.5f)));
                    lp.x = right ? sw - winW : 0;
                    lp.y = Math.round(frac * (sh - winH));
                    Log.i("已恢复侧边条位置: " + (right ? "右缘" : "左缘") + " 高度比例=" + frac);
                }
            } catch (Throwable t) {
                Log.e("恢复侧边条位置失败，使用默认位置", t);
            }
            lp.setTitle("VolumeSidebarHandle");

            attachTouch();
            wm.addView(root, lp);
            added = true;
            Log.i("已添加模块自绘侧边条（可拖动，点击呼出媒体音量面板，位置持久化）");
        } catch (Throwable t) {
            Log.e("添加自绘侧边条失败", t);
        }
    }

    private static void attachTouch() {
        root.setOnTouchListener(new View.OnTouchListener() {
            float downX, downY;
            int initX, initY;
            boolean dragging;

            @Override
            public boolean onTouch(View v, MotionEvent e) {
                switch (e.getActionMasked()) {
                    case MotionEvent.ACTION_DOWN:
                        downX = e.getRawX();
                        downY = e.getRawY();
                        initX = lp.x;
                        initY = lp.y;
                        dragging = false;
                        return true;
                    case MotionEvent.ACTION_MOVE:
                        float dx = e.getRawX() - downX;
                        float dy = e.getRawY() - downY;
                        if (!dragging && Math.hypot(dx, dy) > 10 * density) dragging = true;
                        if (dragging) {
                            lp.x = initX + (int) dx;
                            lp.y = initY + (int) dy;
                            try { wm.updateViewLayout(root, lp); } catch (Throwable ignored) {}
                        }
                        return true;
                    case MotionEvent.ACTION_UP:
                        if (!dragging) {
                            Log.i("自绘侧边条被点击");
                            VolumePanel.show(appCtx);
                        } else {
                            snapToEdge();
                        }
                        return true;
                    case MotionEvent.ACTION_CANCEL:
                        snapToEdge();
                        return true;
                    default:
                        return true;
                }
            }
        });
    }

    /** 贴最近的左/右边缘并限制在屏幕内，同时持久化位置 */
    private static void snapToEdge() {
        try {
            int sw = appCtx.getResources().getDisplayMetrics().widthPixels;
            int sh = appCtx.getResources().getDisplayMetrics().heightPixels;
            boolean right = lp.x + lp.width / 2 >= sw / 2;
            lp.x = right ? sw - lp.width : 0;
            lp.y = Math.max(0, Math.min(lp.y, sh - lp.height));
            wm.updateViewLayout(root, lp);
            // 记录位置：贴边侧 + 高度比例（0~1），换分辨率也能等比还原
            float frac = (sh > lp.height) ? (float) lp.y / (sh - lp.height) : 0.5f;
            appCtx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
                    .putBoolean(KEY_RIGHT, right)
                    .putFloat(KEY_YFRAC, Math.max(0f, Math.min(1f, frac)))
                    .apply();
        } catch (Throwable t) {
            Log.e("侧边条贴边失败", t);
        }
    }
}
