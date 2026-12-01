package net.sourceforge.opencamera.x200pro;

import android.content.Context;
import android.hardware.camera2.CameraCharacteristics;
import android.hardware.camera2.CameraManager;
import android.hardware.camera2.CameraMetadata;
import android.hardware.camera2.CaptureRequest;
import android.hardware.camera2.params.StreamConfigurationMap;
import android.media.CamcorderProfile;
import android.media.MediaRecorder;
import android.os.Build;
import android.util.Log;
import android.util.Range;
import android.util.Size;
import android.util.SizeF;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * Enumerates logical and physical Camera2 HAL capabilities on Vivo X200 Pro (Dimensity 9400)
 * and other Android devices, focusing on high-speed video, standard high-FPS AE ranges,
 * CamcorderProfile high-speed availability, and Vivo/MediaTek vendor keys.
 */
public final class HalCapabilityProbe {
    private static final String TAG = "HalCapabilityProbe";

    private static final String[] VENDOR_KEY_FILTERS = new String[]{
            "vivo", "mediatek", "mtk", "highspeed", "high_speed", "hfr", "fps", "smvr", "slowmo", "slow_mo"
    };

    private HalCapabilityProbe() {
    }

    public static final class LensInfo {
        public final int logicalIndex;
        public final String logicalCameraId;
        public final String physicalCameraId; // null if logical
        public final int facing;
        public final float focalLengthMm;
        public final float horizontalFovDeg;
        public final String label;
        public final int maxHighSpeedFps;
        public final int maxStandardFps;
        public final boolean supports1080p240;
        public final boolean supports1080p120;
        public final boolean supports4k120;
        public final boolean supports4k60;

        public LensInfo(int logicalIndex, String logicalCameraId, String physicalCameraId, int facing,
                        float focalLengthMm, float horizontalFovDeg, String label,
                        int maxHighSpeedFps, int maxStandardFps,
                        boolean supports1080p240, boolean supports1080p120,
                        boolean supports4k120, boolean supports4k60) {
            this.logicalIndex = logicalIndex;
            this.logicalCameraId = logicalCameraId;
            this.physicalCameraId = physicalCameraId;
            this.facing = facing;
            this.focalLengthMm = focalLengthMm;
            this.horizontalFovDeg = horizontalFovDeg;
            this.label = label;
            this.maxHighSpeedFps = maxHighSpeedFps;
            this.maxStandardFps = maxStandardFps;
            this.supports1080p240 = supports1080p240;
            this.supports1080p120 = supports1080p120;
            this.supports4k120 = supports4k120;
            this.supports4k60 = supports4k60;
        }

        public int getMaxEffectiveFps() {
            return Math.max(maxHighSpeedFps, maxStandardFps);
        }
    }

    public static final class ProbeReport {
        public final String jsonReport;
        public final String humanSummary;

        public ProbeReport(String jsonReport, String humanSummary) {
            this.jsonReport = jsonReport;
            this.humanSummary = humanSummary;
        }
    }

    public static ProbeReport runProbe(Context context) {
        JSONObject root = new JSONObject();
        StringBuilder summary = new StringBuilder();
        try {
            JSONObject device = new JSONObject();
            device.put("manufacturer", Build.MANUFACTURER);
            device.put("brand", Build.BRAND);
            device.put("model", Build.MODEL);
            device.put("device", Build.DEVICE);
            device.put("hardware", Build.HARDWARE);
            device.put("socModel", Build.VERSION.SDK_INT >= Build.VERSION_CODES.S ? Build.SOC_MODEL : "unknown");
            device.put("androidRelease", Build.VERSION.RELEASE);
            device.put("sdkInt", Build.VERSION.SDK_INT);
            device.put("fingerprint", Build.FINGERPRINT);
            root.put("device", device);

            summary.append("Device: ").append(Build.MANUFACTURER).append(" ").append(Build.MODEL)
                    .append(" (Android ").append(Build.VERSION.RELEASE).append(" / API ").append(Build.VERSION.SDK_INT).append(")\n");
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                summary.append("SoC: ").append(Build.SOC_MODEL).append("\n");
            }
            summary.append("\n");

            CameraManager manager = (CameraManager) context.getSystemService(Context.CAMERA_SERVICE);
            JSONArray camerasArray = new JSONArray();
            if (manager != null) {
                String[] logicalIds = manager.getCameraIdList();
                Set<String> allIds = new LinkedHashSet<>();
                for (String id : logicalIds) {
                    allIds.add(id);
                    try {
                        CameraCharacteristics ch = manager.getCameraCharacteristics(id);
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                            Set<String> physIds = ch.getPhysicalCameraIds();
                            if (physIds != null) {
                                allIds.addAll(physIds);
                            }
                        }
                    } catch (Throwable t) {
                        Log.w(TAG, "Failed to inspect physical IDs for camera " + id, t);
                    }
                }

                Set<String> logicalSet = new LinkedHashSet<>();
                Collections.addAll(logicalSet, logicalIds);

                for (String cameraId : allIds) {
                    boolean isLogical = logicalSet.contains(cameraId);
                    JSONObject camObj = probeSingleCamera(manager, cameraId, isLogical, summary);
                    camerasArray.put(camObj);
                }
            }
            root.put("cameras", camerasArray);
        } catch (Throwable t) {
            Log.e(TAG, "Error running HAL probe", t);
            summary.append("Probe error: ").append(t.getMessage()).append("\n");
        }

        String prettyJson;
        try {
            prettyJson = root.toString(2);
        } catch (JSONException e) {
            prettyJson = root.toString();
        }
        return new ProbeReport(prettyJson, summary.toString());
    }

    private static JSONObject probeSingleCamera(CameraManager manager, String cameraId, boolean isLogical, StringBuilder summary) throws JSONException {
        JSONObject camObj = new JSONObject();
        camObj.put("cameraId", cameraId);
        camObj.put("isLogical", isLogical);

        try {
            CameraCharacteristics ch = manager.getCameraCharacteristics(cameraId);
            Integer facing = ch.get(CameraCharacteristics.LENS_FACING);
            String facingStr = facingToString(facing);
            camObj.put("facing", facingStr);

            Integer hwLevel = ch.get(CameraCharacteristics.INFO_SUPPORTED_HARDWARE_LEVEL);
            camObj.put("hardwareLevel", hardwareLevelToString(hwLevel));

            float[] focalLengths = ch.get(CameraCharacteristics.LENS_INFO_AVAILABLE_FOCAL_LENGTHS);
            JSONArray focalArr = new JSONArray();
            if (focalLengths != null) {
                for (float f : focalLengths) {
                    focalArr.put(f);
                }
            }
            camObj.put("focalLengthsMm", focalArr);

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                Set<String> physIds = ch.getPhysicalCameraIds();
                JSONArray physArr = new JSONArray();
                if (physIds != null) {
                    for (String pid : physIds) {
                        physArr.put(pid);
                    }
                }
                camObj.put("physicalCameraIds", physArr);
            }

            boolean hasConstrainedHighSpeedCap = false;
            int[] caps = ch.get(CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES);
            JSONArray capsArr = new JSONArray();
            if (caps != null) {
                for (int c : caps) {
                    capsArr.put(c);
                    if (c == CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES_CONSTRAINED_HIGH_SPEED_VIDEO) {
                        hasConstrainedHighSpeedCap = true;
                    }
                }
            }
            camObj.put("capabilities", capsArr);
            camObj.put("hasConstrainedHighSpeedCapability", hasConstrainedHighSpeedCap);

            // Standard AE FPS ranges
            Range<Integer>[] aeRanges = ch.get(CameraCharacteristics.CONTROL_AE_AVAILABLE_TARGET_FPS_RANGES);
            JSONArray aeArr = new JSONArray();
            int maxAeFps = 0;
            if (aeRanges != null) {
                for (Range<Integer> r : aeRanges) {
                    aeArr.put("[" + r.getLower() + "," + r.getUpper() + "]");
                    if (r.getUpper() > maxAeFps) {
                        maxAeFps = r.getUpper();
                    }
                }
            }
            camObj.put("aeAvailableTargetFpsRanges", aeArr);

            // StreamConfigurationMap
            StreamConfigurationMap map = ch.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP);
            JSONArray hsModesArr = new JSONArray();
            JSONArray hsRangesAllArr = new JSONArray();
            JSONArray stdMediaRecorderSizesArr = new JSONArray();
            int maxHsFps = 0;

            if (map != null) {
                try {
                    Range<Integer>[] hsRanges = map.getHighSpeedVideoFpsRanges();
                    if (hsRanges != null) {
                        for (Range<Integer> r : hsRanges) {
                            hsRangesAllArr.put("[" + r.getLower() + "," + r.getUpper() + "]");
                            if (r.getUpper() > maxHsFps) {
                                maxHsFps = r.getUpper();
                            }
                        }
                    }
                } catch (Throwable ignored) {
                }

                try {
                    Size[] hsSizes = map.getHighSpeedVideoSizes();
                    if (hsSizes != null) {
                        for (Size s : hsSizes) {
                            JSONObject modeObj = new JSONObject();
                            modeObj.put("size", s.getWidth() + "x" + s.getHeight());
                            JSONArray rangesForSize = new JSONArray();
                            try {
                                Range<Integer>[] rs = map.getHighSpeedVideoFpsRangesFor(s);
                                if (rs != null) {
                                    for (Range<Integer> r : rs) {
                                        rangesForSize.put("[" + r.getLower() + "," + r.getUpper() + "]");
                                        if (r.getUpper() > maxHsFps) {
                                            maxHsFps = r.getUpper();
                                        }
                                    }
                                }
                            } catch (Throwable ignored) {
                            }
                            modeObj.put("fpsRanges", rangesForSize);
                            hsModesArr.put(modeObj);
                        }
                    }
                } catch (Throwable ignored) {
                }

                try {
                    Size[] mrSizes = map.getOutputSizes(MediaRecorder.class);
                    if (mrSizes != null) {
                        for (Size s : mrSizes) {
                            long minDurNs = map.getOutputMinFrameDuration(MediaRecorder.class, s);
                            int approxMaxFps = minDurNs > 0 ? (int) Math.round(1_000_000_000.0 / minDurNs) : 0;
                            JSONObject sObj = new JSONObject();
                            sObj.put("size", s.getWidth() + "x" + s.getHeight());
                            sObj.put("minFrameDurationNs", minDurNs);
                            sObj.put("approxMaxFps", approxMaxFps);
                            stdMediaRecorderSizesArr.put(sObj);
                        }
                    }
                } catch (Throwable ignored) {
                }
            }
            camObj.put("highSpeedVideoFpsRangesAll", hsRangesAllArr);
            camObj.put("highSpeedVideoModes", hsModesArr);
            camObj.put("mediaRecorderOutputSizes", stdMediaRecorderSizesArr);

            // CamcorderProfile high-speed checks
            JSONObject profilesObj = new JSONObject();
            try {
                int numericId = Integer.parseInt(cameraId);
                profilesObj.put("QUALITY_HIGH_SPEED_720P", CamcorderProfile.hasProfile(numericId, CamcorderProfile.QUALITY_HIGH_SPEED_720P));
                profilesObj.put("QUALITY_HIGH_SPEED_1080P", CamcorderProfile.hasProfile(numericId, CamcorderProfile.QUALITY_HIGH_SPEED_1080P));
                profilesObj.put("QUALITY_HIGH_SPEED_2160P", CamcorderProfile.hasProfile(numericId, CamcorderProfile.QUALITY_HIGH_SPEED_2160P));
                profilesObj.put("QUALITY_HIGH_SPEED_HIGH", CamcorderProfile.hasProfile(numericId, CamcorderProfile.QUALITY_HIGH_SPEED_HIGH));
            } catch (NumberFormatException e) {
                profilesObj.put("note", "non-numeric cameraId");
            } catch (Throwable t) {
                profilesObj.put("error", String.valueOf(t.getMessage()));
            }
            camObj.put("camcorderHighSpeedProfiles", profilesObj);

            // Vendor keys (characteristics & session keys)
            JSONArray vendorCharKeys = new JSONArray();
            List<CameraCharacteristics.Key<?>> charKeys = ch.getKeys();
            if (charKeys != null) {
                for (CameraCharacteristics.Key<?> k : charKeys) {
                    if (matchesVendorFilter(k.getName())) {
                        vendorCharKeys.put(k.getName());
                    }
                }
            }
            camObj.put("vendorCharacteristicKeys", vendorCharKeys);

            JSONArray vendorSessionKeys = new JSONArray();
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                List<CaptureRequest.Key<?>> sessionKeys = ch.getAvailableSessionKeys();
                if (sessionKeys != null) {
                    for (CaptureRequest.Key<?> k : sessionKeys) {
                        if (matchesVendorFilter(k.getName())) {
                            vendorSessionKeys.put(k.getName());
                        }
                    }
                }
            }
            camObj.put("vendorSessionKeys", vendorSessionKeys);

            JSONArray vendorRequestKeys = new JSONArray();
            List<CaptureRequest.Key<?>> reqKeys = ch.getAvailableCaptureRequestKeys();
            if (reqKeys != null) {
                for (CaptureRequest.Key<?> k : reqKeys) {
                    if (matchesVendorFilter(k.getName())) {
                        vendorRequestKeys.put(k.getName());
                    }
                }
            }
            camObj.put("vendorRequestKeys", vendorRequestKeys);

            // Human-readable summary line
            String focalStr = (focalLengths != null && focalLengths.length > 0)
                    ? String.format(Locale.US, "%.2fmm", focalLengths[0]) : "?mm";
            summary.append(String.format(Locale.US, "Cam %s (%s, %s, %s)\n",
                    cameraId, isLogical ? "Logical" : "Physical", facingStr, focalStr));
            summary.append("  Constrained HS Cap: ").append(hasConstrainedHighSpeedCap)
                    .append(" | Max HS FPS: ").append(maxHsFps)
                    .append(" | Max AE FPS: ").append(maxAeFps).append("\n");
            if (hsModesArr.length() > 0) {
                summary.append("  High-Speed Sizes: ");
                for (int i = 0; i < hsModesArr.length(); i++) {
                    JSONObject m = hsModesArr.getJSONObject(i);
                    if (i > 0) summary.append(", ");
                    summary.append(m.getString("size")).append(m.getJSONArray("fpsRanges").toString());
                }
                summary.append("\n");
            }
            summary.append("  CamcorderProfile HS 1080p=").append(profilesObj.optBoolean("QUALITY_HIGH_SPEED_1080P"))
                    .append(", 2160p=").append(profilesObj.optBoolean("QUALITY_HIGH_SPEED_2160P")).append("\n");
            summary.append("  Vendor Keys: char=").append(vendorCharKeys.length())
                    .append(", session=").append(vendorSessionKeys.length())
                    .append(", req=").append(vendorRequestKeys.length()).append("\n\n");

        } catch (Throwable t) {
            camObj.put("error", String.valueOf(t.getMessage()));
            summary.append("Cam ").append(cameraId).append(": error ").append(t.getMessage()).append("\n\n");
        }
        return camObj;
    }

    /**
     * Checks whether a given Camera2 ID supports the requested resolution and FPS either via
     * Constrained High-Speed Video or via Standard High-FPS AE ranges + MediaRecorder output sizes.
     */
    public static boolean isComboSupported(Context context, String cameraId, int width, int height, int targetFps) {
        if (cameraId == null) {
            return false;
        }
        try {
            CameraManager manager = (CameraManager) context.getSystemService(Context.CAMERA_SERVICE);
            if (manager == null) {
                return false;
            }
            CameraCharacteristics ch = manager.getCameraCharacteristics(cameraId);
            StreamConfigurationMap map = ch.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP);
            if (map == null) {
                return false;
            }
            Size targetSize = new Size(width, height);

            // 1. Check Constrained High-Speed ranges
            if (targetFps >= 120) {
                try {
                    Size[] hsSizes = map.getHighSpeedVideoSizes();
                    if (hsSizes != null) {
                        for (Size s : hsSizes) {
                            if (s.equals(targetSize)) {
                                Range<Integer>[] ranges = map.getHighSpeedVideoFpsRangesFor(s);
                                if (ranges != null) {
                                    for (Range<Integer> r : ranges) {
                                        if (r.getUpper() >= targetFps && r.getLower() <= targetFps) {
                                            return true;
                                        }
                                    }
                                }
                            }
                        }
                    }
                } catch (Throwable ignored) {
                }
            }

            // 2. Check standard MediaRecorder output size + minFrameDuration + AE FPS ranges
            Size[] mrSizes = map.getOutputSizes(MediaRecorder.class);
            boolean sizeSupported = false;
            int maxSizeFps = 0;
            if (mrSizes != null) {
                for (Size s : mrSizes) {
                    if (s.equals(targetSize)) {
                        sizeSupported = true;
                        long minDurNs = map.getOutputMinFrameDuration(MediaRecorder.class, s);
                        if (minDurNs > 0) {
                            maxSizeFps = (int) Math.round(1_000_000_000.0 / minDurNs);
                        } else {
                            maxSizeFps = 60;
                        }
                        break;
                    }
                }
            }
            if (!sizeSupported) {
                return false;
            }
            if (targetFps <= 60) {
                return maxSizeFps >= targetFps - 1;
            }
            // For >= 120 fps in standard mode, verify AE target FPS range also exposes targetFps
            Range<Integer>[] aeRanges = ch.get(CameraCharacteristics.CONTROL_AE_AVAILABLE_TARGET_FPS_RANGES);
            if (aeRanges != null) {
                for (Range<Integer> r : aeRanges) {
                    if (r.getUpper() >= targetFps && maxSizeFps >= targetFps - 2) {
                        return true;
                    }
                }
            }
        } catch (Throwable t) {
            Log.w(TAG, "isComboSupported failed for cam " + cameraId, t);
        }
        return false;
    }

    /**
     * Checks specifically whether Constrained High-Speed Video supports the requested size & FPS.
     */
    public static boolean isConstrainedHighSpeedSupported(Context context, String cameraId, int width, int height, int targetFps) {
        if (cameraId == null) {
            return false;
        }
        try {
            CameraManager manager = (CameraManager) context.getSystemService(Context.CAMERA_SERVICE);
            if (manager == null) {
                return false;
            }
            CameraCharacteristics ch = manager.getCameraCharacteristics(cameraId);
            StreamConfigurationMap map = ch.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP);
            if (map == null) {
                return false;
            }
            Size targetSize = new Size(width, height);
            Size[] hsSizes = map.getHighSpeedVideoSizes();
            if (hsSizes != null) {
                for (Size s : hsSizes) {
                    if (s.equals(targetSize)) {
                        Range<Integer>[] ranges = map.getHighSpeedVideoFpsRangesFor(s);
                        if (ranges != null) {
                            for (Range<Integer> r : ranges) {
                                if (r.getUpper() >= targetFps && r.getLower() <= targetFps) {
                                    return true;
                                }
                            }
                        }
                    }
                }
            }
        } catch (Throwable ignored) {
        }
        return false;
    }

    /**
     * Enumerates back-facing lenses (logical and underlying physical cameras) sorted from
     * widest (Ultra-wide) to narrowest (Telephoto) with per-lens 120/240 fps capability flags.
     */
    public static List<LensInfo> enumerateBackLenses(Context context) {
        List<LensInfo> result = new ArrayList<>();
        try {
            CameraManager manager = (CameraManager) context.getSystemService(Context.CAMERA_SERVICE);
            if (manager == null) {
                return result;
            }
            String[] logicalIds = manager.getCameraIdList();
            Set<String> seenLensKeys = new LinkedHashSet<>();

            for (int i = 0; i < logicalIds.length; i++) {
                String logicalId = logicalIds[i];
                CameraCharacteristics ch = manager.getCameraCharacteristics(logicalId);
                Integer facing = ch.get(CameraCharacteristics.LENS_FACING);
                if (facing == null || facing != CameraMetadata.LENS_FACING_BACK) {
                    continue;
                }
                LensInfo logicalInfo = buildLensInfo(context, manager, i, logicalId, null, ch);
                if (seenLensKeys.add("L:" + logicalId)) {
                    result.add(logicalInfo);
                }

                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                    Set<String> physIds = ch.getPhysicalCameraIds();
                    if (physIds != null && physIds.size() > 1) {
                        for (String physId : physIds) {
                            if (seenLensKeys.add("P:" + physId)) {
                                try {
                                    CameraCharacteristics pch = manager.getCameraCharacteristics(physId);
                                    result.add(buildLensInfo(context, manager, i, logicalId, physId, pch));
                                } catch (Throwable ignored) {
                                }
                            }
                        }
                    }
                }
            }

            // Sort from widest horizontal FOV (Ultra-wide) to narrowest (Telephoto)
            Collections.sort(result, new Comparator<LensInfo>() {
                @Override
                public int compare(LensInfo a, LensInfo b) {
                    return Float.compare(b.horizontalFovDeg, a.horizontalFovDeg);
                }
            });
        } catch (Throwable t) {
            Log.w(TAG, "enumerateBackLenses failed", t);
        }
        return result;
    }

    private static LensInfo buildLensInfo(Context context, CameraManager manager,
                                          int logicalIndex, String logicalId, String physicalId,
                                          CameraCharacteristics ch) {
        String effectiveId = physicalId != null ? physicalId : logicalId;
        float[] focals = ch.get(CameraCharacteristics.LENS_INFO_AVAILABLE_FOCAL_LENGTHS);
        float focalMm = (focals != null && focals.length > 0) ? focals[0] : 0f;
        SizeF sensorSize = ch.get(CameraCharacteristics.SENSOR_INFO_PHYSICAL_SIZE);
        float hFov = 65f;
        if (sensorSize != null && focalMm > 0f && sensorSize.getWidth() > 0f) {
            hFov = (float) Math.toDegrees(2.0 * Math.atan(sensorSize.getWidth() / (2.0 * focalMm)));
        }

        String label;
        if (physicalId == null) {
            label = "1x Auto";
        } else if (hFov >= 90f) {
            label = "0.6x UW";
        } else if (hFov <= 40f) {
            label = "3.7x Tele";
        } else {
            label = "1x Main";
        }

        int maxHsFps = 0;
        int maxStdFps = 0;
        StreamConfigurationMap map = ch.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP);
        if (map != null) {
            try {
                Range<Integer>[] hsRanges = map.getHighSpeedVideoFpsRanges();
                if (hsRanges != null) {
                    for (Range<Integer> r : hsRanges) {
                        if (r.getUpper() > maxHsFps) maxHsFps = r.getUpper();
                    }
                }
            } catch (Throwable ignored) {
            }
        }
        Range<Integer>[] aeRanges = ch.get(CameraCharacteristics.CONTROL_AE_AVAILABLE_TARGET_FPS_RANGES);
        if (aeRanges != null) {
            for (Range<Integer> r : aeRanges) {
                if (r.getUpper() > maxStdFps) maxStdFps = r.getUpper();
            }
        }

        boolean s1080_240 = isComboSupported(context, effectiveId, 1920, 1080, 240);
        boolean s1080_120 = isComboSupported(context, effectiveId, 1920, 1080, 120);
        boolean s4k_120 = isComboSupported(context, effectiveId, 3840, 2160, 120);
        boolean s4k_60 = isComboSupported(context, effectiveId, 3840, 2160, 60);

        return new LensInfo(logicalIndex, logicalId, physicalId, CameraMetadata.LENS_FACING_BACK,
                focalMm, hFov, label, maxHsFps, maxStdFps, s1080_240, s1080_120, s4k_120, s4k_60);
    }

    private static boolean matchesVendorFilter(String keyName) {
        if (keyName == null) return false;
        String lower = keyName.toLowerCase(Locale.US);
        for (String filter : VENDOR_KEY_FILTERS) {
            if (lower.contains(filter)) {
                return true;
            }
        }
        return false;
    }

    private static String facingToString(Integer facing) {
        if (facing == null) return "UNKNOWN";
        switch (facing) {
            case CameraMetadata.LENS_FACING_FRONT:
                return "FRONT";
            case CameraMetadata.LENS_FACING_BACK:
                return "BACK";
            case CameraMetadata.LENS_FACING_EXTERNAL:
                return "EXTERNAL";
            default:
                return "UNKNOWN(" + facing + ")";
        }
    }

    private static String hardwareLevelToString(Integer level) {
        if (level == null) return "UNKNOWN";
        switch (level) {
            case CameraCharacteristics.INFO_SUPPORTED_HARDWARE_LEVEL_LEGACY:
                return "LEGACY";
            case CameraCharacteristics.INFO_SUPPORTED_HARDWARE_LEVEL_LIMITED:
                return "LIMITED";
            case CameraCharacteristics.INFO_SUPPORTED_HARDWARE_LEVEL_FULL:
                return "FULL";
            case CameraCharacteristics.INFO_SUPPORTED_HARDWARE_LEVEL_3:
                return "LEVEL_3";
            case CameraCharacteristics.INFO_SUPPORTED_HARDWARE_LEVEL_EXTERNAL:
                return "EXTERNAL";
            default:
                return "LEVEL(" + level + ")";
        }
    }
}
