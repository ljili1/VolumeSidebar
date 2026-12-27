package io.doubao.volumesidebar;

import android.content.Context;
import android.media.AudioManager;

/**
 * 呼出系统原声音量面板。
 * ADJUST_SAME + FLAG_SHOW_UI：只弹面板、不改变当前音量，
 * 效果与按一次物理音量键完全一致（由 SystemUI 渲染原生音量条）。
 */
public final class VolumePanel {
    private static long lastShown = 0;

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
            AudioManager am = (AudioManager) ctx.getSystemService(Context.AUDIO_SERVICE);
            if (am == null) return;
            int stream = am.isMusicActive()
                    ? AudioManager.STREAM_MUSIC
                    : AudioManager.STREAM_RING;
            am.adjustStreamVolume(stream, AudioManager.ADJUST_SAME, AudioManager.FLAG_SHOW_UI);
            Log.i("已呼出原生音量面板 stream=" + stream);
        } catch (Throwable t) {
            Log.e("呼出音量面板失败", t);
        }
    }
}
