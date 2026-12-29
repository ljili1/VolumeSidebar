package io.doubao.volumesidebar;

import android.content.Context;
import android.media.AudioManager;

/**
 * 呼出系统原声音量面板。
 * ADJUST_SAME + FLAG_SHOW_UI：只弹面板、不改变当前音量，
 * 效果与按一次物理音量键完全一致（由 SystemUI 渲染原生音量条）。
 * 实验 A：优先直开控制中心实例（首帧展开、零过渡），不可用再回退原生呼出。
 */
public final class VolumePanel {
    private static long lastShown = 0;
    /** 最近一次由侧边条唤出面板的时间戳（供「直接展开」判断来源） */
    public static volatile long lastSidebarRequest = 0;

    private VolumePanel() {}

    public static void show(Context ctx) {
        if (ctx == null) {
            Log.i("show(): context 为空，跳过");
            return;
        }
        // 300ms 防抖，避免一次手势触发多个窗口导致重复弹出
        long now = System.currentTimeMillis();
        if (now - lastShown < 300) return;
        lastShown = now;

        try {
            lastSidebarRequest = System.currentTimeMillis();
            // 卡死缓解：先清掉上一次残留的半展开坏窗
            ExpandPanelHook.unstickIfStuck();
            // 实验 A：直开控制中心实例（首帧即展开）；失败回退原生呼出+poll 展开
            if (ExpandPanelHook.tryCcDirect()) {
                Log.i("已直开控制中心展开面板(A)");
                return;
            }
            AudioManager am = (AudioManager) ctx.getSystemService(Context.AUDIO_SERVICE);
            if (am == null) return;
            // 固定媒体音量通道
            int stream = AudioManager.STREAM_MUSIC;
            am.adjustStreamVolume(stream, AudioManager.ADJUST_SAME, AudioManager.FLAG_SHOW_UI);
            Log.i("已呼出原生媒体音量面板");
        } catch (Throwable t) {
            Log.e("呼出音量面板失败", t);
        }
    }
}
