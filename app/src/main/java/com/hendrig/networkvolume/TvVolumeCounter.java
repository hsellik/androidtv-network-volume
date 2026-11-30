package com.hendrig.networkvolume;

import android.media.AudioManager;
import android.util.Log;

import java.lang.reflect.Method;

/**
 * The TV's own music-stream volume counter (0..100). With HDMI-CEC volume control switched off
 * the volume keys only move this counter, which is what this app listens to.
 */
final class TvVolumeCounter {
    // AudioSystem output-device bits for HDMI ARC / eARC (hidden platform constants).
    private static final int DEVICE_OUT_HDMI_ARC = 0x40000;
    private static final int DEVICE_OUT_HDMI_EARC = 0x40000000;

    private final AudioManager audioManager;
    private final Method getDevicesForStreamMethod; // hidden API; null when the platform blocks it

    TvVolumeCounter(AudioManager audioManager) {
        this.audioManager = audioManager;
        Method resolvedMethod = null;
        try {
            resolvedMethod = AudioManager.class.getMethod("getDevicesForStream", int.class);
        } catch (Exception reflectionException) {
            Log.w(Logging.TAG, "getDevicesForStream unavailable; assuming sound goes to the receiver");
        }
        getDevicesForStreamMethod = resolvedMethod;
    }

    int readCounterValue() {
        return audioManager.getStreamVolume(AudioManager.STREAM_MUSIC);
    }

    boolean isMusicStreamMuted() {
        return audioManager.isStreamMute(AudioManager.STREAM_MUSIC);
    }

    /** Writes the counter without showing the TV's volume UI. Throws if the TV refuses (e.g. volume policy). */
    void writeCounterValue(int counterValue) {
        audioManager.setStreamVolume(AudioManager.STREAM_MUSIC, counterValue, 0);
    }

    /** True when the TV routes sound to an HDMI ARC/eARC device, i.e. its speaker setting is "Audio system". */
    boolean isMusicStreamRoutedToHdmiReceiver() {
        if (getDevicesForStreamMethod == null) return true;
        try {
            int outputDeviceMask = (Integer) getDevicesForStreamMethod.invoke(audioManager, AudioManager.STREAM_MUSIC);
            return (outputDeviceMask & (DEVICE_OUT_HDMI_ARC | DEVICE_OUT_HDMI_EARC)) != 0;
        } catch (Exception reflectionException) {
            return true;
        }
    }
}
