package io.doubao.volumesidebar;

import android.content.Context;
import android.media.AudioManager;

/**
 * 呼出系统原声音量面板。
 * ADJUST_SAME + FLAG_SHOW_UI：只弹面板、不改变当前音量，
 * 效果与按一次物理音量键完全一致（由 SystemUI 渲染原生音量条）。
 * 展开由 ExpandPanelHook 在 showH 首帧前置展开态完成（零过渡）；CC 实例独立呼出已证伪，不再尝试。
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
