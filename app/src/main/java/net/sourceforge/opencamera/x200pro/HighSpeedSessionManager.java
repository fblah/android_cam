package net.sourceforge.opencamera.x200pro;

import android.content.Context;
import android.content.SharedPreferences;
import android.hardware.camera2.CameraAccessException;
import android.hardware.camera2.CameraCaptureSession;
import android.hardware.camera2.CameraConstrainedHighSpeedCaptureSession;
import android.hardware.camera2.CameraDevice;
import android.hardware.camera2.CameraMetadata;
import android.hardware.camera2.CaptureRequest;
import android.hardware.camera2.params.OutputConfiguration;
import android.hardware.camera2.params.SessionConfiguration;
import android.media.MediaRecorder;
import android.os.Build;
import android.os.Handler;
import android.preference.PreferenceManager;
import android.util.Log;
import android.util.Range;
import android.view.Surface;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import net.sourceforge.opencamera.MyDebug;
import net.sourceforge.opencamera.PreferenceKeys;
import net.sourceforge.opencamera.preview.VideoProfile;

import java.util.List;
import java.util.concurrent.Executor;

/**
 * Encapsulates Vivo X200 Pro (Dimensity 9400) high-frame-rate Camera2 capture session routing,
 * TEMPLATE_RECORD burst request sanitization, and real-time 1x MediaRecorder encoding setup.
 */
public final class HighSpeedSessionManager {
    private static final String TAG = "HighSpeedSessionMgr";

    public static final String SESSION_MODE_CONSTRAINED = "constrained_burst";
    public static final String SESSION_MODE_STANDARD = "standard_high_fps";

    public static final int BITRATE_80_MBPS = 80_000_000;
    public static final int BITRATE_120_MBPS = 120_000_000;
    public static final int BITRATE_160_MBPS = 160_000_000;

    private HighSpeedSessionManager() {
    }

    public static String getSessionModePref(Context context) {
        SharedPreferences prefs = PreferenceManager.getDefaultSharedPreferences(context);
        return prefs.getString(PreferenceKeys.X200HighSpeedSessionModePreferenceKey, SESSION_MODE_CONSTRAINED);
    }

    public static boolean isStandardHighFpsFallbackEnabled(Context context) {
        return SESSION_MODE_STANDARD.equals(getSessionModePref(context));
    }

    public static int getHighFpsBitratePref(Context context) {
        SharedPreferences prefs = PreferenceManager.getDefaultSharedPreferences(context);
        String val = prefs.getString(PreferenceKeys.X200HighFpsBitratePreferenceKey, String.valueOf(BITRATE_120_MBPS));
        try {
            return Integer.parseInt(val);
        } catch (NumberFormatException e) {
            return BITRATE_120_MBPS;
        }
    }

    /**
     * Determines whether we should create a CameraConstrainedHighSpeedCaptureSession vs.
     * falling back to a standard SESSION_REGULAR high-FPS capture session.
     */
    public static boolean shouldUseConstrainedSession(Context context, boolean wantVideoHighSpeed) {
        if (!wantVideoHighSpeed) {
            return false;
        }
        return !isStandardHighFpsFallbackEnabled(context);
    }

    /**
     * Creates a constrained high-speed capture session using SessionConfiguration.SESSION_HIGH_SPEED
     * on API 28+ with sessionParameters (so android.control.aeTargetFpsRange is passed at session
     * configuration time as required by MediaTek MT6991 HAL), falling back to legacy
     * CameraDevice.createConstrainedHighSpeedCaptureSession() on older APIs.
     */
    @SuppressWarnings("deprecation")
    public static void createConstrainedHighSpeedSession(
            @NonNull CameraDevice camera,
            @NonNull List<Surface> surfaces,
            @Nullable List<OutputConfiguration> outputConfigurations,
            @Nullable CaptureRequest sessionParameters,
            @NonNull CameraCaptureSession.StateCallback stateCallback,
            @NonNull Handler handler,
            @NonNull Executor executor,
            boolean preferSessionConfiguration) throws CameraAccessException {
        if (preferSessionConfiguration && outputConfigurations != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            if (MyDebug.LOG) {
                Log.d(TAG, "Creating SESSION_HIGH_SPEED via SessionConfiguration (with sessionParameters=" + (sessionParameters != null) + ")");
            }
            SessionConfiguration config = new SessionConfiguration(
                    SessionConfiguration.SESSION_HIGH_SPEED,
                    outputConfigurations,
                    executor,
                    stateCallback
            );
            if (sessionParameters != null) {
                config.setSessionParameters(sessionParameters);
            }
            camera.createCaptureSession(config);
        } else {
            if (MyDebug.LOG) {
                Log.d(TAG, "Creating constrained high-speed session via createConstrainedHighSpeedCaptureSession");
            }
            camera.createConstrainedHighSpeedCaptureSession(surfaces, stateCallback, handler);
        }
    }

    /**
     * Sanitizes a TEMPLATE_RECORD CaptureRequest.Builder for constrained high-speed or
     * high-FPS recording so conflicting EIS/HDR/post-processing keys do not trigger
     * IllegalArgumentException or frame drops on Dimensity 9400 HAL.
     */
    public static void sanitizeHighSpeedRequestBuilder(
            @NonNull CaptureRequest.Builder builder,
            @Nullable Range<Integer> targetFpsRange,
            boolean supportsOis,
            boolean isConstrainedHighSpeed) {
        if (targetFpsRange != null) {
            Range<Integer> clamped = isConstrainedHighSpeed
                    ? new Range<>(targetFpsRange.getUpper(), targetFpsRange.getUpper())
                    : targetFpsRange;
            builder.set(CaptureRequest.CONTROL_AE_TARGET_FPS_RANGE, clamped);
            if (MyDebug.LOG) {
                Log.d(TAG, "Locked CONTROL_AE_TARGET_FPS_RANGE to " + clamped);
            }
        }

        // Disable digital EIS which conflicts with constrained high-speed burst sessions
        builder.set(CaptureRequest.CONTROL_VIDEO_STABILIZATION_MODE, CaptureRequest.CONTROL_VIDEO_STABILIZATION_MODE_OFF);

        // Preserve hardware OIS if supported by the lens
        if (supportsOis) {
            builder.set(CaptureRequest.LENS_OPTICAL_STABILIZATION_MODE, CaptureRequest.LENS_OPTICAL_STABILIZATION_MODE_ON);
        }

        if (isConstrainedHighSpeed) {
            // Strip conflicting scene/HDR/post-processing modes in constrained high-speed sessions
            builder.set(CaptureRequest.CONTROL_MODE, CameraMetadata.CONTROL_MODE_AUTO);
            builder.set(CaptureRequest.CONTROL_SCENE_MODE, CameraMetadata.CONTROL_SCENE_MODE_DISABLED);
            builder.set(CaptureRequest.CONTROL_EFFECT_MODE, CameraMetadata.CONTROL_EFFECT_MODE_OFF);
            builder.set(CaptureRequest.EDGE_MODE, CameraMetadata.EDGE_MODE_FAST);
            builder.set(CaptureRequest.NOISE_REDUCTION_MODE, CameraMetadata.NOISE_REDUCTION_MODE_FAST);
        }
    }

    /**
     * Generates the high-speed request burst list via CameraConstrainedHighSpeedCaptureSession
     * and dispatches it via setRepeatingBurst().
     */
    public static void dispatchHighSpeedBurst(
            @NonNull CameraCaptureSession session,
            @NonNull CaptureRequest request,
            @Nullable CameraCaptureSession.CaptureCallback callback,
            @NonNull Handler handler) throws CameraAccessException {
        CameraConstrainedHighSpeedCaptureSession hsSession = (CameraConstrainedHighSpeedCaptureSession) session;
        List<CaptureRequest> burstList = hsSession.createHighSpeedRequestList(request);
        hsSession.setRepeatingBurst(burstList, callback, handler);
    }

    /**
     * Configures a VideoProfile for real-time 1x high-frame-rate recording (120 fps / 240 fps)
     * without slow-motion time-stretching:
     * - Forces explicit setVideoFrameRate(targetFps) AND setCaptureRate((double) targetFps)
     * - Defaults to HEVC (H.265) in MPEG_4 container with configurable 80 / 120 / 160 Mbps bitrate
     * - Keeps audio recording enabled and synced at 1x speed when capture_rate_factor == 1.0
     */
    public static void applyRealTime1xHighFpsProfile(
            @NonNull Context context,
            @NonNull VideoProfile profile,
            boolean hasCaptureRateFactor,
            String userBitratePref,
            String userOutputFormatPref) {
        if (profile.videoFrameRate < 100 || hasCaptureRateFactor) {
            // Standard 30/60 fps or intentional slow-mo/timelapse: leave untouched
            return;
        }

        int targetFps = profile.videoFrameRate;
        profile.videoFrameRate = targetFps;
        profile.videoCaptureRate = (double) targetFps;
        profile.forceExplicitCaptureRate = true;

        // Default to HEVC (H.265) when user hasn't forced another codec
        if ("preference_video_output_format_default".equals(userOutputFormatPref)
                && Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            profile.fileFormat = MediaRecorder.OutputFormat.MPEG_4;
            profile.videoCodec = MediaRecorder.VideoEncoder.HEVC;
            profile.audioCodec = MediaRecorder.AudioEncoder.AAC;
        }

        // Apply high-FPS bitrate (80 / 120 / 160 Mbps) when user left general bitrate on "default"
        if ("default".equals(userBitratePref)) {
            int highFpsBitrate = getHighFpsBitratePref(context);
            if (profile.videoBitRate < highFpsBitrate) {
                profile.videoBitRate = highFpsBitrate;
            }
        }

        if (MyDebug.LOG) {
            Log.d(TAG, "Applied real-time 1x high-FPS profile: "
                    + profile.videoFrameWidth + "x" + profile.videoFrameHeight
                    + " @ " + profile.videoFrameRate + "fps (captureRate=" + profile.videoCaptureRate
                    + ", bitrate=" + profile.videoBitRate + ", codec=" + profile.videoCodec
                    + ", audio=" + profile.record_audio + ")");
        }
    }
}
