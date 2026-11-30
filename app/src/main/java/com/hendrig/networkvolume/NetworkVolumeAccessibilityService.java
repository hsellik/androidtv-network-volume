package com.hendrig.networkvolume;

import android.accessibilityservice.AccessibilityService;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.media.AudioManager;
import android.view.accessibility.AccessibilityEvent;

/**
 * Host process for the controller. An accessibility service is the only app component Android
 * keeps alive across TV usage without a visible notification; it filters no keys and reads no
 * screen content.
 */
public class NetworkVolumeAccessibilityService extends AccessibilityService {
    // Hidden AudioManager broadcast constants; both actions are protected system broadcasts,
    // so registering without an export flag is allowed on every Android version.
    private static final String VOLUME_CHANGED_ACTION = "android.media.VOLUME_CHANGED_ACTION";
    private static final String STREAM_MUTE_CHANGED_ACTION = "android.media.STREAM_MUTE_CHANGED_ACTION";
    private static final String EXTRA_VOLUME_STREAM_TYPE = "android.media.EXTRA_VOLUME_STREAM_TYPE";
    private static final String EXTRA_VOLUME_STREAM_VALUE = "android.media.EXTRA_VOLUME_STREAM_VALUE";
    private static final String EXTRA_PREV_VOLUME_STREAM_VALUE = "android.media.EXTRA_PREV_VOLUME_STREAM_VALUE";
    private static final String EXTRA_STREAM_VOLUME_MUTED = "android.media.EXTRA_STREAM_VOLUME_MUTED";

    private final BroadcastReceiver counterChangedBroadcastReceiver = new BroadcastReceiver() {
        @Override public void onReceive(Context context, Intent intent) {
            if (intent.getIntExtra(EXTRA_VOLUME_STREAM_TYPE, -1) != AudioManager.STREAM_MUSIC) return;
            int newCounter = intent.getIntExtra(EXTRA_VOLUME_STREAM_VALUE, -1);
            int previousCounter = intent.getIntExtra(EXTRA_PREV_VOLUME_STREAM_VALUE, -1);
            if (newCounter >= 0 && previousCounter >= 0) volumeController.onTvCounterChanged(previousCounter, newCounter);
        }
    };

    private final BroadcastReceiver streamMuteChangedBroadcastReceiver = new BroadcastReceiver() {
        @Override public void onReceive(Context context, Intent intent) {
            if (intent.getIntExtra(EXTRA_VOLUME_STREAM_TYPE, -1) != AudioManager.STREAM_MUSIC) return;
            volumeController.onTvStreamMuteChanged(intent.getBooleanExtra(EXTRA_STREAM_VOLUME_MUTED, false));
        }
    };

    private ReceiverVolumeController volumeController;
    private YamahaEventListener receiverEventListener;
    private ReceiverLevelOverlay levelOverlay;
    private boolean isRunning;

    @Override protected void onServiceConnected() {
        YamahaReceiverClient receiverClient = new YamahaReceiverClient(() -> NetworkVolumePreferences.readReceiverIp(this));
        levelOverlay = new ReceiverLevelOverlay(this);
        volumeController = new ReceiverVolumeController(
                new TvVolumeCounter((AudioManager) getSystemService(Context.AUDIO_SERVICE)), receiverClient, levelOverlay);
        receiverEventListener = new YamahaEventListener(receiverClient, volumeController::onReceiverEvent);
        receiverEventListener.startListening();
        registerReceiver(counterChangedBroadcastReceiver, new IntentFilter(VOLUME_CHANGED_ACTION));
        registerReceiver(streamMuteChangedBroadcastReceiver, new IntentFilter(STREAM_MUTE_CHANGED_ACTION));
        volumeController.fetchInitialReceiverStatus();
        isRunning = true;
    }

    @Override public boolean onUnbind(Intent intent) {
        releaseResources();
        return super.onUnbind(intent);
    }

    @Override public void onDestroy() {
        releaseResources();
        super.onDestroy();
    }

    @Override public void onAccessibilityEvent(AccessibilityEvent event) { }

    @Override public void onInterrupt() { }

    private void releaseResources() {
        if (!isRunning) return;
        isRunning = false;
        unregisterReceiver(counterChangedBroadcastReceiver);
        unregisterReceiver(streamMuteChangedBroadcastReceiver);
        receiverEventListener.stopListening();
        volumeController.stopPendingWork();
        levelOverlay.detachNow();
    }
}
