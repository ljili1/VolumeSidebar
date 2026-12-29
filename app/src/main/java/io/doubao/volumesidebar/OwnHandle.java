package io.doubao.volumesidebar;

import android.content.ComponentCallbacks;
import android.content.Context;
import android.content.SharedPreferences;
import android.content.res.Configuration;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.drawable.GradientDrawable;
import android.hardware.display.DisplayManager;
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
 * 因此模块开启时自行在 SystemUI（常驻进程，清后台不杀）添加一根边缘小条：
 * 点击 → 呼出媒体音量面板；长按 → 强制收起卡死/半展开音量窗（缓解）；
 * 可拖动（松手自动贴边）；横屏自动隐藏；
 * 模块关闭 / 隐藏开关关闭 → 窗口整体移除（不残留不可见但可触摸的窗口），系统交互零影响。
 */
public final class OwnHandle {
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

    /** 只在 SystemUI 主进程调用一次 */
    public static void init(Context ctx) {
        if (appCtx != null) return;
        appCtx = ctx.getApplicationContext();
        // 横竖屏切换时自动显隐（横屏隐藏，默认行为，无开关）。
        // SystemUI 的应用上下文配置不一定随旋转更新，
        // 因此用显示旋转监听 + 窗口实际宽高判断，双保险。
        appCtx.registerComponentCallbacks(new ComponentCallbacks() {
            @Override
            public void onConfigurationChanged(Configuration newConfig) {
                update();
            }

            @Override
            public void onLowMemory() {}
        });
        DisplayManager dm = (DisplayManager) appCtx.getSystemService(Context.DISPLAY_SERVICE);
        if (dm != null) {
            dm.registerDisplayListener(new DisplayManager.DisplayListener() {
                @Override
                public void onDisplayAdded(int displayId) {}

                @Override
                public void onDisplayRemoved(int displayId) {}

                @Override
                public void onDisplayChanged(int displayId) {
                    update();
                }
            }, MAIN);
        }
        update();
    }

    /** 当前屏幕实际宽高（窗口度量，比 resources 更可靠） */
    private static int[] screenSize() {
        try {
            WindowManager w = (WindowManager) appCtx.getSystemService(Context.WINDOW_SERVICE);
            Rect b = w.getCurrentWindowMetrics().getBounds();
            return new int[]{b.width(), b.height()};
        } catch (Throwable t) {
            return new int[]{appCtx.getResources().getDisplayMetrics().widthPixels,
                    appCtx.getResources().getDisplayMetrics().heightPixels};
        }
    }

    /** 以当前窗口实际宽高判断竖屏 */
    private static boolean isPortrait() {
        int[] s = screenSize();
        return s[1] >= s[0];
    }

    /** 按当前配置显示/隐藏自绘侧边条；横屏时始终隐藏 */
    public static void update() {
        if (appCtx == null) return;
        MAIN.post(() -> {
            boolean want = Config.enabled && Config.showHandle && isPortrait();
            if (want) {
                ensureAdded();
                if (root != null) {
                    root.setVisibility(View.VISIBLE);
                    // 回到竖屏 / 分辨率变化后重新贴边限位，防止漂移出屏
                    if (added) snapToEdge();
                }
            } else {
                // 隐藏 = 整体移除窗口，避免不可见窗口仍吞掉边缘手势
                removeIfAdded();
            }
        });
    }

    /** 移除侧边条窗口（关闭/横屏时），不残留触摸区域 */
    private static void removeIfAdded() {
        if (!added || root == null) return;
        try {
            wm.removeView(root);
        } catch (Throwable ignored) {}
        added = false;
        root = null;
        Log.i("侧边条窗口已移除（关闭/横屏），不占用触摸");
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
            int[] s = screenSize();
            int sw = s[0], sh = s[1];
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
            Log.i("已添加模块自绘侧边条（右缘中部，可拖动，点击呼出媒体音量面板）");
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
                            if (e.getEventTime() - e.getDownTime() > 600) {
                                // 长按 = 手动缓解：强制收起卡死/半展开的音量窗
                                Log.i("侧边条长按：强制清除卡死音量窗");
                                ExpandPanelHook.forceDismiss();
                            } else {
                                Log.i("自绘侧边条被点击");
                                VolumePanel.show(appCtx);
                            }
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
            int[] s = screenSize();
            int sw = s[0], sh = s[1];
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
