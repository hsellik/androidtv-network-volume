package com.hendrig.networkvolume;

import android.os.Handler;
import android.os.Looper;
import android.util.Log;

import org.json.JSONObject;

import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.nio.charset.StandardCharsets;

/**
 * Receives the receiver's UDP event stream. The receiver sends a small JSON on every change
 * to the port named in our HTTP requests; that registration expires after 10 minutes, so it is
 * renewed periodically. Events are delivered on the main thread.
 */
final class YamahaEventListener {
    private static final long REGISTRATION_RENEW_INTERVAL_MS = 4 * 60 * 1000;
    private static final long SOCKET_RETRY_DELAY_MS = 3000;
    private static final int RECEIVE_BUFFER_BYTES = 2048;             // receiver events are a few hundred bytes

    /** Fields are null when the event did not contain them. */
    interface ReceiverEventCallback {
        void onReceiverEvent(Integer volumeUnits, Boolean isMuted, Boolean isPoweredOn);
    }

    private final YamahaReceiverClient receiverClient;
    private final ReceiverEventCallback eventCallback;
    private final Handler mainThreadHandler = new Handler(Looper.getMainLooper());
    private final Runnable renewRegistrationTask = new Runnable() {
        @Override public void run() {
            receiverClient.renewEventRegistration();
            mainThreadHandler.postDelayed(this, REGISTRATION_RENEW_INTERVAL_MS);
        }
    };
    private volatile boolean isListening;
    private volatile DatagramSocket udpSocket;

    YamahaEventListener(YamahaReceiverClient receiverClient, ReceiverEventCallback eventCallback) {
        this.receiverClient = receiverClient;
        this.eventCallback = eventCallback;
    }

    void startListening() {
        isListening = true;
        new Thread(this::receiveEventsUntilStopped, "receiver-udp").start();
        mainThreadHandler.post(renewRegistrationTask);
    }

    void stopListening() {
        isListening = false;
        mainThreadHandler.removeCallbacks(renewRegistrationTask);
        DatagramSocket openSocket = udpSocket;
        if (openSocket != null) openSocket.close(); // unblocks receive()
    }

    private void receiveEventsUntilStopped() {
        byte[] receiveBuffer = new byte[RECEIVE_BUFFER_BYTES];
        while (isListening) {
            try (DatagramSocket boundSocket = new DatagramSocket(YamahaReceiverClient.UDP_EVENT_PORT)) {
                udpSocket = boundSocket;
                Log.i(Logging.TAG, "Listening for receiver events on UDP " + YamahaReceiverClient.UDP_EVENT_PORT);
                while (isListening) {
                    DatagramPacket packet = new DatagramPacket(receiveBuffer, receiveBuffer.length);
                    boundSocket.receive(packet);
                    parseAndDispatchEvent(new String(packet.getData(), 0, packet.getLength(), StandardCharsets.UTF_8));
                }
            } catch (Exception socketException) {
                if (!isListening) break;
                Log.w(Logging.TAG, "UDP listener error, retrying: " + socketException.getMessage());
                try {
                    Thread.sleep(SOCKET_RETRY_DELAY_MS);
                } catch (InterruptedException interrupted) {
                    Thread.currentThread().interrupt();
                    break;
                }
            } finally {
                udpSocket = null;
            }
        }
    }

    private void parseAndDispatchEvent(String eventJson) {
        try {
            JSONObject mainZoneJson = new JSONObject(eventJson).optJSONObject("main");
            if (mainZoneJson == null) return;
            Integer volumeUnits = mainZoneJson.has("volume") ? mainZoneJson.getInt("volume") : null;
            Boolean isMuted = mainZoneJson.has("mute") ? mainZoneJson.getBoolean("mute") : null;
            Boolean isPoweredOn = mainZoneJson.has("power") ? "on".equals(mainZoneJson.getString("power")) : null;
            if (volumeUnits == null && isMuted == null && isPoweredOn == null) return;
            mainThreadHandler.post(() -> eventCallback.onReceiverEvent(volumeUnits, isMuted, isPoweredOn));
        } catch (Exception parseException) {
            Log.w(Logging.TAG, "Unreadable receiver event: " + parseException.getMessage());
        }
    }
}
