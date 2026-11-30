package com.hendrig.networkvolume;

import android.content.Context;
import android.graphics.PixelFormat;
import android.graphics.drawable.GradientDrawable;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.view.animation.DecelerateInterpolator;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.util.Locale;

/**
 * The on-screen level badge. Bottom-left while the receiver plays; bottom-right for the "Off"
 * notice, so it reads as a message rather than a level. An accessibility overlay, so no permission
 * is needed.
 */
final class ReceiverLevelOverlay {
    private static final long HIDE_DELAY_MS = 1800;
    private static final long SHOW_ANIMATION_MS = 170;
    private static final long HIDE_ANIMATION_MS = 220;
    private static final float DIMMED_ALPHA = 0.8f;
    private static final int BAR_WIDTH_DP = 82;
    private static final int BAR_MIN_FILL_DP = 2;
    private static final int WRAP_CONTENT = ViewGroup.LayoutParams.WRAP_CONTENT;
    private static final int MATCH_PARENT = ViewGroup.LayoutParams.MATCH_PARENT;
    private static final double BAR_MIN_DB = YamahaReceiverClient.convertUnitsToDecibels(0);
    private static final double BAR_SPAN_DB =
            YamahaReceiverClient.convertUnitsToDecibels(YamahaReceiverClient.MAX_LEVEL_UNITS) - BAR_MIN_DB;

    private final Context context;
    private final WindowManager windowManager;
    private final Handler mainThreadHandler = new Handler(Looper.getMainLooper());
    private final Runnable hideTask = this::fadeOut;
    private View rootFrame;
    private View badgeLayout;
    private View barFillView;
    private TextView levelTextView;
    private TextView unitTextView;
    private ImageView volumeIconView;
    private boolean isHideAnimationRunning;
    private boolean isShownAtBottomRight;

    ReceiverLevelOverlay(Context context) {
        this.context = context;
        this.windowManager = (WindowManager) context.getSystemService(Context.WINDOW_SERVICE);
    }

    void showReceiverLevel(int volumeUnits, boolean isMuted) {
        double levelDb = YamahaReceiverClient.convertUnitsToDecibels(volumeUnits);
        String levelText = isMuted ? context.getString(R.string.overlay_muted)
                : (levelDb < 0 ? "−" : "") + String.format(Locale.US, "%.1f", Math.abs(levelDb));
        showBadge(levelText, isMuted ? "" : context.getString(R.string.overlay_unit_db), levelDb, isMuted, false);
    }

    void showReceiverOff(int lastKnownVolumeUnits) {
        double levelDb = YamahaReceiverClient.convertUnitsToDecibels(Math.max(0, lastKnownVolumeUnits));
        showBadge(context.getString(R.string.overlay_receiver_off), "", levelDb, true, true);
    }

    void fadeOut() {
        mainThreadHandler.removeCallbacks(hideTask);
        final View rootAtHideStart = rootFrame;
        if (rootAtHideStart == null || isHideAnimationRunning) return;
        isHideAnimationRunning = true;
        badgeLayout.animate().alpha(0f).translationY(toPixels(4)).setDuration(HIDE_ANIMATION_MS).withEndAction(() -> {
            if (!isHideAnimationRunning || rootFrame != rootAtHideStart) return; // shown again meanwhile
            removeWindow();
        }).start();
    }

    /** Removes the badge immediately; for service teardown. */
    void detachNow() {
        mainThreadHandler.removeCallbacks(hideTask);
        if (rootFrame == null) return;
        badgeLayout.animate().cancel();
        removeWindow();
    }

    private void removeWindow() {
        try {
            windowManager.removeView(rootFrame);
        } catch (Exception windowAlreadyGone) {
            // The system removes accessibility overlays itself when the service stops.
        }
        rootFrame = null;
        isHideAnimationRunning = false;
    }

    private void showBadge(String levelText, String unitText, double levelDb, boolean isDimmed, boolean showAtBottomRight) {
        boolean isNewlyAttached = rootFrame == null;
        if (isNewlyAttached && !attachBadgeToWindow()) return;
        if (showAtBottomRight != isShownAtBottomRight) {
            isShownAtBottomRight = showAtBottomRight;
            try {
                windowManager.updateViewLayout(rootFrame, createWindowLayoutParams());
            } catch (Exception windowGone) {
                Log.w(Logging.TAG, "Could not move the badge: " + windowGone.getMessage());
                return;
            }
        }
        if (isHideAnimationRunning) {
            isHideAnimationRunning = false;
            badgeLayout.animate().cancel();
            badgeLayout.setTranslationY(0f);
        }
        levelTextView.setText(levelText);
        unitTextView.setText(unitText);
        volumeIconView.setImageResource(isDimmed ? R.drawable.ic_volume_off : R.drawable.ic_volume);
        float badgeAlpha = isDimmed ? DIMMED_ALPHA : 1f;
        double barFillFraction = Math.max(0, Math.min(1, (levelDb - BAR_MIN_DB) / BAR_SPAN_DB));
        barFillView.getLayoutParams().width = Math.max(toPixels(BAR_MIN_FILL_DP), (int) Math.round(toPixels(BAR_WIDTH_DP) * barFillFraction));
        barFillView.requestLayout();
        if (isNewlyAttached) {
            badgeLayout.setAlpha(0f);
            badgeLayout.setTranslationY(toPixels(6));
            badgeLayout.setScaleX(0.97f);
            badgeLayout.setScaleY(0.97f);
            badgeLayout.animate().alpha(badgeAlpha).translationY(0f).scaleX(1f).scaleY(1f)
                    .setDuration(SHOW_ANIMATION_MS).setInterpolator(new DecelerateInterpolator()).start();
        } else {
            badgeLayout.setAlpha(badgeAlpha);
        }
        mainThreadHandler.removeCallbacks(hideTask);
        mainThreadHandler.postDelayed(hideTask, HIDE_DELAY_MS);
    }

    /** Builds the badge views and adds them to the window; false if the window token is no longer valid. */
    private boolean attachBadgeToWindow() {
        int primaryTextColor = context.getColor(R.color.overlay_text_primary);
        int secondaryTextColor = context.getColor(R.color.overlay_text_secondary);

        LinearLayout badge = new LinearLayout(context);
        badge.setOrientation(LinearLayout.HORIZONTAL);
        badge.setGravity(Gravity.CENTER_VERTICAL);
        badge.setPadding(toPixels(12), toPixels(8), toPixels(14), toPixels(8));

        volumeIconView = new ImageView(context);
        volumeIconView.setImageResource(R.drawable.ic_volume);
        volumeIconView.setAlpha(0.9f);
        LinearLayout.LayoutParams iconLayoutParams = new LinearLayout.LayoutParams(toPixels(16), toPixels(16));
        iconLayoutParams.rightMargin = toPixels(8);
        badge.addView(volumeIconView, iconLayoutParams);

        LinearLayout textColumn = new LinearLayout(context);
        textColumn.setOrientation(LinearLayout.VERTICAL);
        TextView captionTextView = createTextView(context.getString(R.string.overlay_caption), R.font.inter_semibold, 6, secondaryTextColor);
        captionTextView.setLetterSpacing(0.16f);
        textColumn.addView(captionTextView);

        LinearLayout levelRow = new LinearLayout(context);
        levelRow.setOrientation(LinearLayout.HORIZONTAL);
        levelRow.setGravity(Gravity.BOTTOM);
        levelTextView = createTextView("", R.font.inter_display_semibold, 20, primaryTextColor);
        levelTextView.setFontFeatureSettings("tnum"); // tabular digits: the number does not jitter in width
        levelRow.addView(levelTextView);
        unitTextView = createTextView("", R.font.inter_medium, 9, secondaryTextColor);
        LinearLayout.LayoutParams unitLayoutParams = new LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT);
        unitLayoutParams.leftMargin = toPixels(3);
        unitLayoutParams.bottomMargin = toPixels(3);
        levelRow.addView(unitTextView, unitLayoutParams);
        LinearLayout.LayoutParams levelRowLayoutParams = new LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT);
        levelRowLayoutParams.topMargin = -toPixels(1);
        textColumn.addView(levelRow, levelRowLayoutParams);

        FrameLayout barTrack = new FrameLayout(context);
        barTrack.setBackground(createRoundedDrawable(context.getColor(R.color.overlay_bar_track)));
        barFillView = new View(context);
        barFillView.setBackground(createRoundedDrawable(context.getColor(R.color.overlay_bar_fill)));
        barTrack.addView(barFillView, new FrameLayout.LayoutParams(0, MATCH_PARENT));
        LinearLayout.LayoutParams barTrackLayoutParams = new LinearLayout.LayoutParams(toPixels(BAR_WIDTH_DP), toPixels(2));
        barTrackLayoutParams.topMargin = toPixels(5);
        textColumn.addView(barTrack, barTrackLayoutParams);
        badge.addView(textColumn);
        badgeLayout = badge;

        FrameLayout frame = new FrameLayout(context);
        int framePaddingPx = toPixels(13); // room for the text shadow to draw outside the badge
        frame.setPadding(framePaddingPx, framePaddingPx, framePaddingPx, framePaddingPx);
        frame.setClipToPadding(false);
        frame.setClipChildren(false);
        frame.addView(badge, new FrameLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT));
        try {
            windowManager.addView(frame, createWindowLayoutParams());
        } catch (Exception windowGone) {
            // Happens when an event arrives while the service is shutting down.
            Log.w(Logging.TAG, "Could not show the badge: " + windowGone.getMessage());
            return false;
        }
        rootFrame = frame;
        return true;
    }

    private WindowManager.LayoutParams createWindowLayoutParams() {
        WindowManager.LayoutParams windowLayoutParams = new WindowManager.LayoutParams(WRAP_CONTENT, WRAP_CONTENT,
                WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE | WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
                        | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                PixelFormat.TRANSLUCENT);
        windowLayoutParams.gravity = Gravity.BOTTOM | (isShownAtBottomRight ? Gravity.END : Gravity.START);
        windowLayoutParams.x = toPixels(15);
        windowLayoutParams.y = toPixels(11);
        return windowLayoutParams;
    }

    private TextView createTextView(String initialText, int fontResourceId, int textSizeSp, int textColor) {
        TextView textView = new TextView(context);
        textView.setText(initialText);
        textView.setTypeface(context.getResources().getFont(fontResourceId));
        textView.setTextSize(TypedValue.COMPLEX_UNIT_SP, textSizeSp);
        textView.setTextColor(textColor);
        textView.setIncludeFontPadding(false);
        textView.setShadowLayer(toPixels(3), 0, toPixels(1), context.getColor(R.color.overlay_text_shadow));
        return textView;
    }

    private GradientDrawable createRoundedDrawable(int fillColor) {
        GradientDrawable drawable = new GradientDrawable();
        drawable.setColor(fillColor);
        drawable.setCornerRadius(toPixels(2));
        return drawable;
    }

    private int toPixels(float densityIndependentPixels) {
        return Math.round(densityIndependentPixels * context.getResources().getDisplayMetrics().density);
    }
}
