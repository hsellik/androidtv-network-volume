package com.hendrig.networkvolume;

import android.accessibilityservice.AccessibilityServiceInfo;
import android.app.Activity;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.os.Bundle;
import android.provider.Settings;
import android.view.accessibility.AccessibilityManager;
import android.widget.Button;
import android.widget.EditText;
import android.widget.TextView;

import java.util.Locale;

public class SettingsActivity extends Activity {
    // Hidden Settings.Global key: HDMI_CONTROL_VOLUME_CONTROL_ENABLED. 0 = TV sends no volume over CEC.
    private static final String CEC_VOLUME_CONTROL_SETTING_KEY = "hdmi_control_volume_control_enabled";

    private int latestStatusRequestNumber;

    @Override protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_settings);
        EditText receiverIpField = findViewById(R.id.receiver_ip_field);
        receiverIpField.setText(NetworkVolumePreferences.readReceiverIp(this));
        Button saveButton = findViewById(R.id.save_receiver_ip_button);
        saveButton.setOnClickListener(clickedView -> {
            NetworkVolumePreferences.saveReceiverIp(this, receiverIpField.getText().toString());
            fetchAndRenderReceiverStatus();
        });
        receiverIpField.setOnEditorActionListener((textView, actionId, keyEvent) -> { saveButton.performClick(); return false; });
        findViewById(R.id.open_accessibility_settings_button).setOnClickListener(
                clickedView -> startActivity(new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)));
    }

    @Override protected void onResume() {
        super.onResume();
        renderCecVolumeControlBanner();
        renderServiceStatusRow();
        fetchAndRenderReceiverStatus();
    }

    private void renderCecVolumeControlBanner() {
        TextView bannerView = findViewById(R.id.cec_volume_control_banner);
        boolean isCecVolumeControlOff = Settings.Global.getInt(getContentResolver(), CEC_VOLUME_CONTROL_SETTING_KEY, 1) == 0;
        bannerView.setText(isCecVolumeControlOff ? R.string.banner_cec_off : R.string.banner_cec_on);
        bannerView.setBackgroundColor(getColor(isCecVolumeControlOff ? R.color.banner_ok : R.color.banner_problem));
    }

    private void renderServiceStatusRow() {
        boolean isServiceEnabled = isAccessibilityServiceEnabled();
        renderStatusRow(R.id.service_status_row, isServiceEnabled,
                getString(isServiceEnabled ? R.string.status_service_on : R.string.status_service_off));
    }

    private void fetchAndRenderReceiverStatus() {
        final int requestNumber = ++latestStatusRequestNumber; // only the newest request may write the row
        final String receiverIp = NetworkVolumePreferences.readReceiverIp(this);
        if (receiverIp.isEmpty()) {
            renderStatusRow(R.id.receiver_status_row, false, getString(R.string.status_receiver_not_set));
            return;
        }
        renderStatusRow(R.id.receiver_status_row, null, getString(R.string.status_receiver_checking, receiverIp));
        new YamahaReceiverClient(() -> receiverIp).fetchStatus(status -> {
            if (isFinishing() || requestNumber != latestStatusRequestNumber) return;
            if (status == null) {
                renderStatusRow(R.id.receiver_status_row, false, getString(R.string.status_receiver_unreachable, receiverIp));
            } else if (!status.isPoweredOn) {
                renderStatusRow(R.id.receiver_status_row, true, getString(R.string.status_receiver_standby, receiverIp));
            } else {
                String levelText = String.format(Locale.US, "%.1f dB", YamahaReceiverClient.convertUnitsToDecibels(status.volumeUnits))
                        + (status.isMuted ? getString(R.string.status_receiver_muted_suffix) : "");
                renderStatusRow(R.id.receiver_status_row, true, getString(R.string.status_receiver_on, receiverIp, levelText));
            }
        });
    }

    /** isOk null = still checking: no mark, neutral colour. */
    private void renderStatusRow(int rowViewId, Boolean isOk, String rowText) {
        TextView rowView = findViewById(rowViewId);
        String mark = isOk == null ? "" : isOk ? "  ✓" : "  ✗";
        rowView.setText(rowText + mark);
        rowView.setTextColor(getColor(Boolean.FALSE.equals(isOk) ? R.color.text_problem : R.color.text_primary));
    }

    private boolean isAccessibilityServiceEnabled() {
        AccessibilityManager accessibilityManager = (AccessibilityManager) getSystemService(Context.ACCESSIBILITY_SERVICE);
        ComponentName ownService = new ComponentName(this, NetworkVolumeAccessibilityService.class);
        for (AccessibilityServiceInfo serviceInfo : accessibilityManager.getEnabledAccessibilityServiceList(AccessibilityServiceInfo.FEEDBACK_ALL_MASK)) {
            if (ownService.equals(ComponentName.unflattenFromString(serviceInfo.getId()))) return true;
        }
        return false;
    }
}
