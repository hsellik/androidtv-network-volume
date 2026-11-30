package com.hendrig.networkvolume;

import android.os.Handler;
import android.os.Looper;
import android.util.Log;

import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.Consumer;
import java.util.function.Supplier;

/**
 * HTTP client for the Yamaha Extended Control API (MusicCast receivers), main zone only.
 * Requests run on one background thread; all callbacks are delivered on the main thread.
 * Every request also registers this device for the receiver's UDP events (see {@link YamahaEventListener}).
 */
final class YamahaReceiverClient {
    /** Volume is counted in 0.5 dB units starting at {@link #MIN_LEVEL_DB}. The RX-V685 reports 0..161. */
    static final int MAX_LEVEL_UNITS = 161;
    static final int UDP_EVENT_PORT = 41124;
    static final int RESPONSE_CODE_OK = 0;
    /** Returned when the receiver did not answer at all (network problem), as opposed to a refusal. */
    static final int RESPONSE_CODE_NO_ANSWER = -1;

    private static final double MIN_LEVEL_DB = -80.5;
    private static final String API_BASE_PATH = "/YamahaExtendedControl/v1";
    private static final int REQUEST_TIMEOUT_MS = 300; // LAN; the receiver answers in ~15 ms
    private static final ExecutorService HTTP_EXECUTOR =
            Executors.newSingleThreadExecutor(runnable -> new Thread(runnable, "receiver-http"));
    private static final Handler MAIN_THREAD_HANDLER = new Handler(Looper.getMainLooper());

    private final Supplier<String> receiverIpSupplier;

    YamahaReceiverClient(Supplier<String> receiverIpSupplier) {
        this.receiverIpSupplier = receiverIpSupplier;
    }

    static double convertUnitsToDecibels(int volumeUnits) {
        return MIN_LEVEL_DB + volumeUnits * 0.5;
    }

    void setVolumeUnits(int volumeUnits, Consumer<Integer> responseCodeCallback) {
        HTTP_EXECUTOR.execute(() -> {
            int responseCode = parseResponseCode(sendHttpGet("/main/setVolume?volume=" + volumeUnits));
            MAIN_THREAD_HANDLER.post(() -> responseCodeCallback.accept(responseCode));
        });
    }

    void setMuted(boolean isMuted) {
        HTTP_EXECUTOR.execute(() -> sendHttpGet("/main/setMute?enable=" + isMuted));
    }

    /** Fetches the main-zone status; the callback receives null when the receiver did not answer. */
    void fetchStatus(Consumer<ReceiverStatus> statusCallback) {
        HTTP_EXECUTOR.execute(() -> {
            ReceiverStatus status = parseStatus(sendHttpGet("/main/getStatus"));
            MAIN_THREAD_HANDLER.post(() -> statusCallback.accept(status));
        });
    }

    /** Any request renews the UDP event registration; this one has no other effect. */
    void renewEventRegistration() {
        HTTP_EXECUTOR.execute(() -> sendHttpGet("/system/getDeviceInfo"));
    }

    private static ReceiverStatus parseStatus(String responseBody) {
        if (responseBody == null) return null;
        try {
            JSONObject statusJson = new JSONObject(responseBody);
            return new ReceiverStatus(
                    statusJson.optInt("volume", -1),
                    statusJson.optBoolean("mute", false),
                    "on".equals(statusJson.optString("power", "on")));
        } catch (Exception parseException) {
            Log.w(Logging.TAG, "Unreadable status reply: " + parseException.getMessage());
            return null;
        }
    }

    private static int parseResponseCode(String responseBody) {
        if (responseBody == null) return RESPONSE_CODE_NO_ANSWER;
        try {
            return new JSONObject(responseBody).optInt("response_code", RESPONSE_CODE_NO_ANSWER);
        } catch (Exception parseException) {
            return RESPONSE_CODE_NO_ANSWER;
        }
    }

    /** Returns the response body, or null if the receiver did not answer with HTTP 200. */
    private String sendHttpGet(String apiPath) {
        String receiverIp = receiverIpSupplier.get();
        if (receiverIp.isEmpty()) return null;
        HttpURLConnection connection = null;
        try {
            connection = (HttpURLConnection) new URL("http://" + receiverIp + API_BASE_PATH + apiPath).openConnection();
            connection.setConnectTimeout(REQUEST_TIMEOUT_MS);
            connection.setReadTimeout(REQUEST_TIMEOUT_MS);
            connection.setRequestProperty("X-AppName", "MusicCast/1.0(networkvolume)");
            connection.setRequestProperty("X-AppPort", String.valueOf(UDP_EVENT_PORT));
            int httpStatus = connection.getResponseCode();
            if (httpStatus != HttpURLConnection.HTTP_OK) {
                Log.w(Logging.TAG, "HTTP " + httpStatus + " for " + apiPath);
                return null;
            }
            StringBuilder responseBody = new StringBuilder();
            try (BufferedReader reader = new BufferedReader(
                    new InputStreamReader(connection.getInputStream(), StandardCharsets.UTF_8))) {
                String line;
                while ((line = reader.readLine()) != null) responseBody.append(line);
            }
            return responseBody.toString();
        } catch (Exception requestException) {
            Log.w(Logging.TAG, "Request failed " + apiPath + ": " + requestException.getMessage());
            return null;
        } finally {
            if (connection != null) connection.disconnect();
        }
    }
}
