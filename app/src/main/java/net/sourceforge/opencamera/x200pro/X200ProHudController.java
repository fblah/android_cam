package net.sourceforge.opencamera.x200pro;

import android.app.AlertDialog;
import android.content.Context;
import android.content.DialogInterface;
import android.content.SharedPreferences;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.hardware.camera2.CameraManager;
import android.preference.PreferenceManager;
import android.util.Log;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import net.sourceforge.opencamera.MainActivity;
import net.sourceforge.opencamera.MyDebug;
import net.sourceforge.opencamera.PreferenceKeys;
import net.sourceforge.opencamera.cameracontroller.CameraController;
import net.sourceforge.opencamera.preview.Preview;
import net.sourceforge.opencamera.preview.VideoProfile;
import net.sourceforge.opencamera.preview.VideoQualityHandler;

import java.util.List;

/**
 * Vivo X200 Pro viewfinder HUD pill bar (shown in Video Mode):
 * - Resolution (1080p / 4K) & FPS (30 / 60 / 120 / 240) pills with live HAL compatibility validation
 * - Quick Shutter Speed lock (Auto / 1/240s / 1/480s / 1/1000s)
 * - Quick Anti-Banding toggle (Auto / 50Hz / 60Hz)
 * - Lens switcher across back sensors (UW / Main 1x / Telephoto 3.7x) with 120/240 fps badges
 */
public class X200ProHudController {
    private static final String TAG = "X200ProHudController";

    private static final int[] FPS_OPTIONS = new int[]{30, 60, 120, 240};
    private static final String[] SHUTTER_LABELS = new String[]{"Auto", "1/240s", "1/480s", "1/1000s"};
    private static final long[] SHUTTER_NS = new long[]{
            0L,
            1_000_000_000L / 240L,
            1_000_000_000L / 480L,
            1_000_000_000L / 1000L
    };
    private static final String[] ANTIBANDING_VALUES = new String[]{"auto", "50hz", "60hz"};
    private static final String[] ANTIBANDING_LABELS = new String[]{"AB:Auto", "AB:50Hz", "AB:60Hz"};

    private final MainActivity mainActivity;
    private final LinearLayout rootContainer;
    private final LinearLayout topRow;
    private final LinearLayout lensRow;

    private TextView resPill;
    private TextView fpsPill;
    private TextView shutterPill;
    private TextView antibandingPill;

    private int currentShutterIdx = 0;
    private List<HalCapabilityProbe.LensInfo> cachedBackLenses;

    public X200ProHudController(MainActivity mainActivity, ViewGroup container) {
        this.mainActivity = mainActivity;

        rootContainer = new LinearLayout(mainActivity);
        rootContainer.setOrientation(LinearLayout.VERTICAL);
        rootContainer.setGravity(Gravity.CENTER_HORIZONTAL);
        rootContainer.setVisibility(View.GONE);

        HorizontalScrollView topScroll = new HorizontalScrollView(mainActivity);
        topScroll.setHorizontalScrollBarEnabled(false);
        topRow = new LinearLayout(mainActivity);
        topRow.setOrientation(LinearLayout.HORIZONTAL);
        topRow.setGravity(Gravity.CENTER_VERTICAL);
        topScroll.addView(topRow);
        rootContainer.addView(topScroll);

        HorizontalScrollView lensScroll = new HorizontalScrollView(mainActivity);
        lensScroll.setHorizontalScrollBarEnabled(false);
        lensRow = new LinearLayout(mainActivity);
        lensRow.setOrientation(LinearLayout.HORIZONTAL);
        lensRow.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams lensScrollLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lensScrollLp.topMargin = dp(4);
        lensScroll.setLayoutParams(lensScrollLp);
        lensScroll.addView(lensRow);
        rootContainer.addView(lensScroll);

        buildPrimaryPills();
        container.addView(rootContainer);
    }

    private void buildPrimaryPills() {
        resPill = createPill("1080p", true, false);
        resPill.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                showResolutionPicker();
            }
        });

        fpsPill = createPill("30fps", true, false);
        fpsPill.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                showFpsPicker();
            }
        });

        shutterPill = createPill("S:Auto", true, false);
        shutterPill.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                cycleShutterLock();
            }
        });

        antibandingPill = createPill("AB:Auto", true, false);
        antibandingPill.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                cycleAntiBanding();
            }
        });

        topRow.addView(resPill);
        topRow.addView(fpsPill);
        topRow.addView(shutterPill);
        topRow.addView(antibandingPill);
    }

    public void updateVisibilityAndState() {
        Preview preview = mainActivity.getPreview();
        if (preview == null || preview.getCameraController() == null || !preview.isVideo() || preview.isVideoRecording()) {
            rootContainer.setVisibility(View.GONE);
            return;
        }
        rootContainer.setVisibility(View.VISIBLE);

        VideoProfile profile = preview.getVideoProfile();
        boolean is4k = profile != null && profile.videoFrameWidth >= 3840;
        int currentFps = getCurrentConfiguredFps(preview, profile);

        resPill.setText(is4k ? "4K" : "1080p");
        stylePill(resPill, true, is4k);

        String fpsText = currentFps + "fps";
        if (currentFps >= 120) {
            fpsText += " 1x";
        }
        fpsPill.setText(fpsText);
        stylePill(fpsPill, true, currentFps >= 120);

        shutterPill.setText("S:" + SHUTTER_LABELS[currentShutterIdx]);
        stylePill(shutterPill, true, currentShutterIdx > 0);

        SharedPreferences prefs = PreferenceManager.getDefaultSharedPreferences(mainActivity);
        String ab = prefs.getString(PreferenceKeys.AntiBandingPreferenceKey, "auto");
        int abIdx = 0;
        for (int i = 0; i < ANTIBANDING_VALUES.length; i++) {
            if (ANTIBANDING_VALUES[i].equals(ab)) {
                abIdx = i;
                break;
            }
        }
        antibandingPill.setText(ANTIBANDING_LABELS[abIdx]);
        stylePill(antibandingPill, true, abIdx > 0);

        rebuildLensPills(preview);
    }

    private void rebuildLensPills(final Preview preview) {
        if (cachedBackLenses == null) {
            cachedBackLenses = HalCapabilityProbe.enumerateBackLenses(mainActivity);
        }
        lensRow.removeAllViews();
        if (cachedBackLenses == null || cachedBackLenses.size() <= 1) {
            lensRow.setVisibility(View.GONE);
            return;
        }
        lensRow.setVisibility(View.VISIBLE);

        int activeLogicalIdx = preview.getCameraId();
        String activePhysicalId = mainActivity.getApplicationInterface().getCameraIdSPhysicalPref();

        for (final HalCapabilityProbe.LensInfo lens : cachedBackLenses) {
            boolean isSelected = (lens.logicalIndex == activeLogicalIdx)
                    && ((lens.physicalCameraId == null && activePhysicalId == null)
                    || (lens.physicalCameraId != null && lens.physicalCameraId.equals(activePhysicalId)));

            StringBuilder label = new StringBuilder(lens.label);
            if (lens.supports1080p240) {
                label.append(" [240]");
            } else if (lens.supports4k120 || lens.supports1080p120) {
                label.append(" [120]");
            } else if (lens.maxStandardFps >= 60) {
                label.append(" [60]");
            }

            TextView pill = createPill(label.toString(), true, isSelected);
            pill.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    if (preview.isVideoRecording()) {
                        return;
                    }
                    mainActivity.getApplicationInterface().setCameraIdPref(lens.logicalIndex, lens.physicalCameraId);
                    preview.reopenCamera();
                }
            });
            lensRow.addView(pill);
        }
    }

    private void showResolutionPicker() {
        final Preview preview = mainActivity.getPreview();
        if (preview == null) return;
        final String effectiveCamId = getActiveCamera2Id(preview);
        final int currentFps = getCurrentConfiguredFps(preview, preview.getVideoProfile());

        final boolean support1080 = HalCapabilityProbe.isComboSupported(mainActivity, effectiveCamId, 1920, 1080, currentFps);
        final boolean support4k = HalCapabilityProbe.isComboSupported(mainActivity, effectiveCamId, 3840, 2160, currentFps);

        LinearLayout layout = new LinearLayout(mainActivity);
        layout.setOrientation(LinearLayout.VERTICAL);
        int pad = dp(16);
        layout.setPadding(pad, dp(8), pad, dp(8));

        final AlertDialog dialog = new AlertDialog.Builder(mainActivity)
                .setTitle("Resolution (at " + currentFps + " fps)")
                .setView(layout)
                .setNegativeButton(android.R.string.cancel, null)
                .create();

        addValidatedOptionRow(layout, "1080p (1920x1080)", support1080, new Runnable() {
            @Override
            public void run() {
                dialog.dismiss();
                applyResolutionAndFps(preview, 1920, 1080, currentFps);
            }
        });
        addValidatedOptionRow(layout, "4K UHD (3840x2160)", support4k, new Runnable() {
            @Override
            public void run() {
                dialog.dismiss();
                applyResolutionAndFps(preview, 3840, 2160, currentFps);
            }
        });
        dialog.show();
    }

    private void showFpsPicker() {
        final Preview preview = mainActivity.getPreview();
        if (preview == null) return;
        final String effectiveCamId = getActiveCamera2Id(preview);
        VideoProfile profile = preview.getVideoProfile();
        final int width = (profile != null && profile.videoFrameWidth >= 3840) ? 3840 : 1920;
        final int height = (width == 3840) ? 2160 : 1080;

        LinearLayout layout = new LinearLayout(mainActivity);
        layout.setOrientation(LinearLayout.VERTICAL);
        int pad = dp(16);
        layout.setPadding(pad, dp(8), pad, dp(8));

        final AlertDialog dialog = new AlertDialog.Builder(mainActivity)
                .setTitle("Frame Rate (" + (width == 3840 ? "4K" : "1080p") + " 1x Real-Time)")
                .setView(layout)
                .setNegativeButton(android.R.string.cancel, null)
                .create();

        for (final int fps : FPS_OPTIONS) {
            boolean supported = HalCapabilityProbe.isComboSupported(mainActivity, effectiveCamId, width, height, fps);
            String title = fps + " fps" + (fps >= 120 ? " (Real-Time 1x HEVC)" : "");
            if (!supported) {
                title += " — Unsupported on this lens/res";
            }
            addValidatedOptionRow(layout, title, supported, new Runnable() {
                @Override
                public void run() {
                    dialog.dismiss();
                    applyResolutionAndFps(preview, width, height, fps);
                }
            });
        }
        dialog.show();
    }

    private void addValidatedOptionRow(LinearLayout parent, String label, boolean enabled, final Runnable onSelect) {
        TextView tv = new TextView(mainActivity);
        tv.setText(label);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
        tv.setPadding(dp(12), dp(12), dp(12), dp(12));
        tv.setEnabled(enabled);
        tv.setTextColor(enabled ? Color.WHITE : Color.GRAY);
        tv.setAlpha(enabled ? 1.0f : 0.45f);
        if (enabled) {
            tv.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    onSelect.run();
                }
            });
        }
        parent.addView(tv);
    }

    private void applyResolutionAndFps(Preview preview, int targetWidth, int targetHeight, int targetFps) {
        SharedPreferences prefs = PreferenceManager.getDefaultSharedPreferences(mainActivity);
        SharedPreferences.Editor editor = prefs.edit();

        int cameraId = preview.getCameraId();
        String physicalId = mainActivity.getApplicationInterface().getCameraIdSPhysicalPref();

        // Ensure real-time 1x capture rate factor (no slow-motion time stretching)
        editor.putFloat(PreferenceKeys.getVideoCaptureRatePreferenceKey(cameraId, physicalId), 1.0f);
        editor.putString(PreferenceKeys.getVideoFPSPreferenceKey(cameraId, physicalId), String.valueOf(targetFps));

        // Match matching VideoQuality string in VideoQualityHandler; fall back to explicit
        // QUALITY_HIGH resolution override (e.g. "1_r3840x2160") when QUALITY_HIGH_SPEED_2160P is false
        boolean isHighSpeed = targetFps >= 120;
        String matchedQuality = findQualityString(preview, targetWidth, targetHeight);
        if (matchedQuality == null) {
            matchedQuality = android.media.CamcorderProfile.QUALITY_HIGH + "_r" + targetWidth + "x" + targetHeight;
        }
        editor.putString(PreferenceKeys.getVideoQualityPreferenceKey(cameraId, physicalId, isHighSpeed), matchedQuality);
        editor.putString(PreferenceKeys.getVideoQualityPreferenceKey(cameraId, physicalId, !isHighSpeed), matchedQuality);
        editor.apply();

        mainActivity.updateForSettings(true, (targetWidth == 3840 ? "4K" : "1080p") + " @ " + targetFps + " fps (1x)");
        updateVisibilityAndState();
    }

    private String findQualityString(Preview preview, int targetWidth, int targetHeight) {
        VideoQualityHandler handler = preview.getVideoQualityHander();
        if (handler == null || handler.getSupportedVideoQuality() == null) {
            return null;
        }
        for (String q : handler.getSupportedVideoQuality()) {
            try {
                android.media.CamcorderProfile cp = preview.getCamcorderProfile(q);
                if (cp != null && cp.videoFrameWidth == targetWidth && cp.videoFrameHeight == targetHeight) {
                    return q;
                }
            } catch (Throwable ignored) {
            }
        }
        return null;
    }

    private void cycleShutterLock() {
        Preview preview = mainActivity.getPreview();
        if (preview == null || preview.getCameraController() == null) return;
        CameraController cc = preview.getCameraController();

        currentShutterIdx = (currentShutterIdx + 1) % SHUTTER_LABELS.length;
        long exposureNs = SHUTTER_NS[currentShutterIdx];
        if (exposureNs == 0L) {
            cc.setManualISO(false, 0);
            Toast.makeText(mainActivity, "Shutter: Auto", Toast.LENGTH_SHORT).show();
        } else {
            int iso = cc.isManualISO() && cc.getISO() > 0 ? cc.getISO() : 400;
            cc.setManualISO(true, iso);
            cc.setExposureTime(exposureNs);
            Toast.makeText(mainActivity, "Shutter locked: " + SHUTTER_LABELS[currentShutterIdx], Toast.LENGTH_SHORT).show();
        }
        updateVisibilityAndState();
    }

    private void cycleAntiBanding() {
        Preview preview = mainActivity.getPreview();
        if (preview == null || preview.getCameraController() == null) return;

        SharedPreferences prefs = PreferenceManager.getDefaultSharedPreferences(mainActivity);
        String current = prefs.getString(PreferenceKeys.AntiBandingPreferenceKey, "auto");
        int nextIdx = 0;
        for (int i = 0; i < ANTIBANDING_VALUES.length; i++) {
            if (ANTIBANDING_VALUES[i].equals(current)) {
                nextIdx = (i + 1) % ANTIBANDING_VALUES.length;
                break;
            }
        }
        String nextVal = ANTIBANDING_VALUES[nextIdx];
        prefs.edit().putString(PreferenceKeys.AntiBandingPreferenceKey, nextVal).apply();
        preview.getCameraController().setAntiBanding(nextVal);
        Toast.makeText(mainActivity, "Anti-Banding: " + ANTIBANDING_LABELS[nextIdx], Toast.LENGTH_SHORT).show();
        updateVisibilityAndState();
    }

    private int getCurrentConfiguredFps(Preview preview, VideoProfile profile) {
        String fpsPref = mainActivity.getApplicationInterface().getVideoFPSPref();
        if (fpsPref != null && !"default".equals(fpsPref)) {
            try {
                return Integer.parseInt(fpsPref);
            } catch (NumberFormatException ignored) {
            }
        }
        return profile != null && profile.videoFrameRate > 0 ? profile.videoFrameRate : 30;
    }

    private String getActiveCamera2Id(Preview preview) {
        String physicalId = mainActivity.getApplicationInterface().getCameraIdSPhysicalPref();
        if (physicalId != null) {
            return physicalId;
        }
        try {
            CameraManager manager = (CameraManager) mainActivity.getSystemService(Context.CAMERA_SERVICE);
            if (manager != null) {
                String[] ids = manager.getCameraIdList();
                int idx = preview.getCameraId();
                if (idx >= 0 && idx < ids.length) {
                    return ids[idx];
                }
            }
        } catch (Throwable t) {
            if (MyDebug.LOG) Log.w(TAG, "Failed to resolve active Camera2 ID", t);
        }
        return "0";
    }

    private TextView createPill(String text, boolean enabled, boolean highlighted) {
        TextView tv = new TextView(mainActivity);
        tv.setText(text);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
        tv.setPadding(dp(9), dp(4), dp(9), dp(4));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.setMargins(dp(3), 0, dp(3), 0);
        tv.setLayoutParams(lp);
        stylePill(tv, enabled, highlighted);
        return tv;
    }

    private void stylePill(TextView tv, boolean enabled, boolean highlighted) {
        GradientDrawable bg = new GradientDrawable();
        bg.setCornerRadius(dp(12));
        if (!enabled) {
            bg.setColor(0x66333333);
            tv.setTextColor(0x88CCCCCC);
        } else if (highlighted) {
            bg.setColor(0xCCFF6F00);
            tv.setTextColor(Color.WHITE);
        } else {
            bg.setColor(0x99111111);
            tv.setTextColor(Color.WHITE);
        }
        bg.setStroke(dp(1), highlighted ? 0xFFFFB300 : 0x55FFFFFF);
        tv.setBackground(bg);
    }

    private int dp(int value) {
        return (int) (value * mainActivity.getResources().getDisplayMetrics().density);
    }
}
