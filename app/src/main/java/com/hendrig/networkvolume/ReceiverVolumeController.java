package com.hendrig.networkvolume;

import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.util.Log;

/**
 * Turns TV volume-key presses into absolute receiver levels and keeps the TV counter aligned.
 * Invariant: TV counter == ceil(receiver units / 2). See README, "How it works".
 * All methods run on the main thread.
 */
final class ReceiverVolumeController {
    private static final long KEY_REPEAT_MAX_GAP_MS = 150;      // counter events closer than this are key repeats
    private static final long HOLD_MIN_SEND_INTERVAL_MS = 70;   // TV repeats every ~50 ms; every 2nd repeat sends
    private static final long VERIFY_DELAY_MS = 700;            // delayed read-back of the receiver's real status once activity settles
    private static final long SELF_WRITE_ECHO_WINDOW_MS = 1500; // our counter writes come back as events
    private static final long EXTERNAL_CHANGE_AFTER_MS = 1000;  // receiver changes later than this are not ours
    private static final int COUNTER_MIN = 2;  // never 0 or 100, where the TV stops emitting events
    private static final int COUNTER_MAX = 98;
    private static final int LEVEL_UNKNOWN = -1;
    private static final int UNITS_PER_PRESS = 2;                // 1 dB; the whole-dB snap and the re-sync check assume 2 units per press

    private final TvVolumeCounter tvCounter;
    private final YamahaReceiverClient receiverClient;
    private final ReceiverLevelOverlay levelOverlay;
    private final Handler mainThreadHandler = new Handler(Looper.getMainLooper());
    private final Runnable verifyReceiverStatusTask = this::verifyReceiverStatus;

    private int knownLevelUnits = LEVEL_UNKNOWN;
    private boolean isReceiverMuted;
    private boolean isReceiverOn = true;
    private long lastCounterEventAtMs = -KEY_REPEAT_MAX_GAP_MS;
    private long lastVolumeSendAtMs = -EXTERNAL_CHANGE_AFTER_MS;
    private int heldKeyDirection;
    private int selfWrittenCounterValue = -1;
    private long selfWrittenCounterAtMs;
    private int stateGeneration; // bumps on every press and receiver event so stale async replies are dropped

    ReceiverVolumeController(TvVolumeCounter tvCounter, YamahaReceiverClient receiverClient, ReceiverLevelOverlay levelOverlay) {
        this.tvCounter = tvCounter;
        this.receiverClient = receiverClient;
        this.levelOverlay = levelOverlay;
    }

    void fetchInitialReceiverStatus() {
        receiverClient.fetchStatus(this::applyReceiverStatus);
    }

    void stopPendingWork() {
        mainThreadHandler.removeCallbacks(verifyReceiverStatusTask);
    }

    void onTvCounterChanged(int previousCounter, int newCounter) {
        long nowMs = SystemClock.elapsedRealtime();
        int counterDelta = newCounter - previousCounter;
        String eventDescription = "tv " + previousCounter + "->" + newCounter;
        if (newCounter == selfWrittenCounterValue && nowMs - selfWrittenCounterAtMs < SELF_WRITE_ECHO_WINDOW_MS) {
            logIgnoredEvent(eventDescription, "echo of our own counter write");
            return;
        }
        if (counterDelta == 0) return; // the TV re-announces an unchanged counter after every change
        if (counterDelta != 1 && counterDelta != -1) {
            logIgnoredEvent(eventDescription, "jump");
            return;
        }
        if (!isReceiverOn) {
            // Receiver in standby. If the TV still routes sound to it, tell the user why nothing
            // happens; if the TV is on its own speakers, stay out entirely.
            boolean isRoutedToReceiver = tvCounter.isMusicStreamRoutedToHdmiReceiver();
            logIgnoredEvent(eventDescription, isRoutedToReceiver ? "receiver off, showing Off" : "receiver off, TV speakers");
            if (isRoutedToReceiver) levelOverlay.showReceiverOff(knownLevelUnits);
            return;
        }
        boolean isKeyRepeat = nowMs - lastCounterEventAtMs < KEY_REPEAT_MAX_GAP_MS;
        lastCounterEventAtMs = nowMs;
        if (knownLevelUnits == LEVEL_UNKNOWN) {
            logIgnoredEvent(eventDescription, "receiver level unknown yet");
            scheduleReceiverStatusVerification();
            return;
        }
        // The TV rewrites its counter from the receiver's HDMI status reports; that always lands on
        // the canonical value and can slip in between key repeats.
        if (newCounter == canonicalCounterValue() && previousCounter != canonicalCounterValue()) {
            logIgnoredEvent(eventDescription, "TV re-synced its counter");
            return;
        }
        // While the key is held, a step against the hold direction cannot be a press.
        if (isKeyRepeat && heldKeyDirection != 0 && counterDelta != heldKeyDirection) {
            logIgnoredEvent(eventDescription, "against hold direction");
            return;
        }
        heldKeyDirection = counterDelta;
        if (isKeyRepeat && nowMs - lastVolumeSendAtMs < HOLD_MIN_SEND_INTERVAL_MS) {
            writeTvCounter(canonicalCounterValue(), "brake");
            return;
        }

        int targetLevelUnits = knownLevelUnits + counterDelta * UNITS_PER_PRESS;
        // Steps should land on whole dB, which are the odd unit counts (0 units = -80.5 dB).
        // From a half-dB level, snap to the nearest whole dB in the press direction.
        boolean isSnappedToWholeDb = targetLevelUnits % 2 == 0;
        if (isSnappedToWholeDb) targetLevelUnits -= counterDelta;
        targetLevelUnits = Math.max(0, Math.min(YamahaReceiverClient.MAX_LEVEL_UNITS, targetLevelUnits));
        if (targetLevelUnits == knownLevelUnits) { writeTvCounter(previousCounter, "limit"); return; }
        // A snap moves the receiver one unit while the counter moved one step; re-align the counter
        // now so the TV's later rewrite from its status report is a no-op, not a "press".
        if (isSnappedToWholeDb) writeTvCounter(counterValueForLevelUnits(targetLevelUnits), "snap");

        final int levelToSend = targetLevelUnits;
        knownLevelUnits = levelToSend;
        lastVolumeSendAtMs = nowMs;
        final int generationAtSend = ++stateGeneration;
        Log.d(Logging.TAG, eventDescription + (isKeyRepeat ? " repeat" : "") + (isSnappedToWholeDb ? " snap" : "") + " -> set " + levelToSend);
        showKnownLevelOnOverlay();
        receiverClient.setVolumeUnits(levelToSend, responseCode -> {
            if (responseCode == YamahaReceiverClient.RESPONSE_CODE_OK) return;
            Log.w(Logging.TAG, "setVolume " + levelToSend + (responseCode == YamahaReceiverClient.RESPONSE_CODE_NO_ANSWER
                    ? " got no answer" : " refused, code " + responseCode));
            if (generationAtSend == stateGeneration) scheduleReceiverStatusVerification();
        });
        scheduleReceiverStatusVerification();
    }

    void onTvStreamMuteChanged(boolean isTvStreamMuted) {
        if (!isReceiverOn) return;
        receiverClient.setMuted(isTvStreamMuted);
        scheduleReceiverStatusVerification();
    }

    void onReceiverEvent(Integer volumeUnits, Boolean isMuted, Boolean isPoweredOn) {
        if (isPoweredOn != null && isPoweredOn != isReceiverOn) {
            isReceiverOn = isPoweredOn;
            Log.i(Logging.TAG, isReceiverOn ? "Receiver on, resuming" : "Receiver off, standing back");
            if (isReceiverOn) receiverClient.fetchStatus(this::applyReceiverStatus);
            else { levelOverlay.fadeOut(); stopPendingWork(); }
            return;
        }
        if (!isReceiverOn) return;
        if (isMuted != null) isReceiverMuted = isMuted;
        if (volumeUnits != null && volumeUnits != knownLevelUnits) {
            // An older report while our own steps are still landing; verification settles it.
            if (SystemClock.elapsedRealtime() - lastVolumeSendAtMs <= EXTERNAL_CHANGE_AFTER_MS) return;
            knownLevelUnits = volumeUnits; // changed elsewhere, e.g. the receiver's own remote
            writeCanonicalCounterValue();
        }
        stateGeneration++;
        showKnownLevelOnOverlay();
        scheduleReceiverStatusVerification();
    }

    private void applyReceiverStatus(ReceiverStatus status) {
        if (status == null) return;
        knownLevelUnits = status.volumeUnits;
        isReceiverMuted = status.isMuted;
        isReceiverOn = status.isPoweredOn;
        if (isReceiverOn) writeCanonicalCounterValue();
        Log.i(Logging.TAG, "Receiver at " + status.volumeUnits + " units, on=" + status.isPoweredOn + ", muted=" + status.isMuted);
    }

    private void verifyReceiverStatus() {
        final int generationAtVerify = stateGeneration;
        receiverClient.fetchStatus(status -> {
            if (status == null || generationAtVerify != stateGeneration) return;
            boolean hasReceiverStateChanged = status.volumeUnits != knownLevelUnits
                    || status.isMuted != isReceiverMuted || status.isPoweredOn != isReceiverOn;
            knownLevelUnits = status.volumeUnits;
            isReceiverMuted = status.isMuted;
            isReceiverOn = status.isPoweredOn;
            if (!isReceiverOn) { levelOverlay.fadeOut(); return; }
            if (hasReceiverStateChanged) showKnownLevelOnOverlay();
            writeCanonicalCounterValue();
        });
    }

    private void scheduleReceiverStatusVerification() {
        mainThreadHandler.removeCallbacks(verifyReceiverStatusTask);
        mainThreadHandler.postDelayed(verifyReceiverStatusTask, VERIFY_DELAY_MS);
    }

    private void showKnownLevelOnOverlay() {
        levelOverlay.showReceiverLevel(Math.max(0, knownLevelUnits), isReceiverMuted);
    }

    private static void logIgnoredEvent(String eventDescription, String reason) {
        Log.d(Logging.TAG, eventDescription + " ignored: " + reason);
    }

    private static int counterValueForLevelUnits(int levelUnits) {
        return Math.max(COUNTER_MIN, Math.min(COUNTER_MAX, (levelUnits + 1) / 2));
    }

    private int canonicalCounterValue() {
        return counterValueForLevelUnits(knownLevelUnits);
    }

    private void writeCanonicalCounterValue() {
        if (knownLevelUnits != LEVEL_UNKNOWN) writeTvCounter(canonicalCounterValue(), "sync");
    }

    private void writeTvCounter(int counterValue, String reason) {
        // Any counter write un-mutes the stream on Android, which would cancel the user's mute.
        if (tvCounter.isMusicStreamMuted()) {
            Log.d(Logging.TAG, "counter write skipped while muted");
            return;
        }
        if (tvCounter.readCounterValue() == counterValue) return;
        selfWrittenCounterValue = counterValue;
        selfWrittenCounterAtMs = SystemClock.elapsedRealtime();
        try {
            tvCounter.writeCounterValue(counterValue);
            Log.d(Logging.TAG, "counter -> " + counterValue + " (" + reason + ")");
        } catch (Exception writeException) {
            Log.w(Logging.TAG, "Counter write refused: " + writeException.getMessage());
        }
    }
}
