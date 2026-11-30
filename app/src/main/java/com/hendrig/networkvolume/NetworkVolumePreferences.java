package com.hendrig.networkvolume;

import android.content.Context;
import android.content.SharedPreferences;

/** The one user setting: the receiver's IP address. */
final class NetworkVolumePreferences {
    private static final String PREFERENCES_FILE_NAME = "networkvolume";
    private static final String KEY_RECEIVER_IP = "ip";

    private NetworkVolumePreferences() {}

    /** Empty until the user has entered an address. */
    static String readReceiverIp(Context context) {
        return openPreferences(context).getString(KEY_RECEIVER_IP, "");
    }

    static void saveReceiverIp(Context context, String receiverIp) {
        openPreferences(context).edit().putString(KEY_RECEIVER_IP, receiverIp.trim()).apply();
    }

    private static SharedPreferences openPreferences(Context context) {
        return context.getSharedPreferences(PREFERENCES_FILE_NAME, Context.MODE_PRIVATE);
    }
}
