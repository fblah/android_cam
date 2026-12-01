package net.sourceforge.opencamera.x200pro;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.content.DialogInterface;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageInfo;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.preference.PreferenceManager;
import android.util.Log;
import android.widget.Toast;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URL;

/**
 * Checks GitHub Releases for newer versions of android_cam and prompts the user to
 * download and install the latest signed release build in place.
 */
public final class AppUpdateChecker {
    private static final String TAG = "AppUpdateChecker";
    private static final String REPO_OWNER = "fblah";
    private static final String REPO_NAME = "android_cam";
    private static final String PREF_LAST_CHECK_MS = "x200_updater_last_check_ms";
    private static final String PREF_SKIPPED_TAG = "x200_updater_skipped_tag";
    private static final long CHECK_INTERVAL_MS = 6L * 60L * 60L * 1000L;

    private AppUpdateChecker() {
    }

    public static void checkForUpdates(final Activity activity, final boolean userInitiated) {
        if (activity == null || activity.isFinishing()) {
            return;
        }
        final SharedPreferences prefs = PreferenceManager.getDefaultSharedPreferences(activity);
        if (!userInitiated) {
            long lastCheck = prefs.getLong(PREF_LAST_CHECK_MS, 0L);
            if (System.currentTimeMillis() - lastCheck < CHECK_INTERVAL_MS) {
                return;
            }
        }
        prefs.edit().putLong(PREF_LAST_CHECK_MS, System.currentTimeMillis()).apply();

        final Handler mainHandler = new Handler(Looper.getMainLooper());
        new Thread(new Runnable() {
            @Override
            public void run() {
                HttpURLConnection conn = null;
                try {
                    String apiEndpoint = "https://api.github.com/repos/" + REPO_OWNER + "/" + REPO_NAME + "/releases/latest";
                    URL url = new URL(apiEndpoint);
                    conn = (HttpURLConnection) url.openConnection();
                    conn.setRequestMethod("GET");
                    conn.setConnectTimeout(10_000);
                    conn.setReadTimeout(10_000);
                    conn.setRequestProperty("Accept", "application/vnd.github+json");
                    conn.setRequestProperty("User-Agent", REPO_NAME + "-updater");

                    int code = conn.getResponseCode();
                    if (code != HttpURLConnection.HTTP_OK) {
                        if (userInitiated) {
                            postToast(mainHandler, activity, "Update check failed (HTTP " + code + ")");
                        }
                        return;
                    }

                    StringBuilder sb = new StringBuilder();
                    try (BufferedReader br = new BufferedReader(new InputStreamReader(conn.getInputStream()))) {
                        String line;
                        while ((line = br.readLine()) != null) {
                            sb.append(line);
                        }
                    }

                    JSONObject release = new JSONObject(sb.toString());
                    final String tagName = release.optString("tag_name", "");
                    final String releaseName = release.optString("name", tagName);
                    final String releaseNotes = release.optString("body", "");
                    final String htmlUrl = release.optString("html_url", "https://github.com/" + REPO_OWNER + "/" + REPO_NAME + "/releases");
                    final String assetUrl = findReleaseAssetUrl(release.optJSONArray("assets"));

                    String currentVersion = getCurrentVersionName(activity);
                    if (!isNewerVersion(tagName, currentVersion)) {
                        if (userInitiated) {
                            postToast(mainHandler, activity, "Up to date (" + currentVersion + ")");
                        }
                        return;
                    }

                    if (!userInitiated && tagName.equals(prefs.getString(PREF_SKIPPED_TAG, ""))) {
                        return;
                    }

                    mainHandler.post(new Runnable() {
                        @Override
                        public void run() {
                            if (!activity.isFinishing()) {
                                showUpdateDialog(activity, tagName, releaseName, releaseNotes, assetUrl, htmlUrl, prefs);
                            }
                        }
                    });
                } catch (Throwable t) {
                    Log.w(TAG, "Update check failed", t);
                    if (userInitiated) {
                        postToast(mainHandler, activity, "Unable to check updates: " + t.getMessage());
                    }
                } finally {
                    if (conn != null) {
                        conn.disconnect();
                    }
                }
            }
        }, "AppUpdateCheck").start();
    }

    private static void showUpdateDialog(
            final Activity activity,
            final String tagName,
            final String releaseName,
            final String releaseNotes,
            final String assetUrl,
            final String htmlUrl,
            final SharedPreferences prefs) {
        String message = "New version " + releaseName + " is available.\n\n"
                + (releaseNotes != null && !releaseNotes.trim().isEmpty()
                ? releaseNotes.trim()
                : "Download the latest signed release build to update in place.");

        final String targetUrl = (assetUrl != null && !assetUrl.isEmpty()) ? assetUrl : htmlUrl;
        new AlertDialog.Builder(activity)
                .setTitle("Update Available (" + tagName + ")")
                .setMessage(message)
                .setPositiveButton(assetUrl != null ? "Download Update" : "Open Releases", new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface dialog, int which) {
                        try {
                            activity.startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(targetUrl)));
                        } catch (Throwable t) {
                            Toast.makeText(activity, "Cannot open URL: " + t.getMessage(), Toast.LENGTH_LONG).show();
                        }
                    }
                })
                .setNeutralButton("Skip", new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface dialog, int which) {
                        prefs.edit().putString(PREF_SKIPPED_TAG, tagName).apply();
                    }
                })
                .setNegativeButton("Later", null)
                .show();
    }

    private static String findReleaseAssetUrl(JSONArray assets) {
        if (assets == null) return null;
        String fallback = null;
        for (int i = 0; i < assets.length(); i++) {
            JSONObject asset = assets.optJSONObject(i);
            if (asset == null) continue;
            String name = asset.optString("name", "");
            String url = asset.optString("browser_download_url", "");
            if (name.endsWith("-release.apk") && !url.isEmpty()) {
                return url;
            }
            if (name.endsWith(".apk") && !url.isEmpty() && fallback == null) {
                fallback = url;
            }
        }
        return fallback;
    }

    private static String getCurrentVersionName(Context context) {
        try {
            PackageInfo pi = context.getPackageManager().getPackageInfo(context.getPackageName(), 0);
            return pi.versionName != null ? pi.versionName : "0.0.0";
        } catch (Throwable t) {
            return "0.0.0";
        }
    }

    static boolean isNewerVersion(String remoteTag, String localVersion) {
        if (remoteTag == null || remoteTag.trim().isEmpty()) {
            return false;
        }
        int[] r = parseSemver(remoteTag);
        int[] l = parseSemver(localVersion);
        for (int i = 0; i < 3; i++) {
            if (r[i] != l[i]) {
                return r[i] > l[i];
            }
        }
        return false;
    }

    private static int[] parseSemver(String raw) {
        int[] parts = new int[]{0, 0, 0};
        if (raw == null) return parts;
        String cleaned = raw.trim();
        if (cleaned.startsWith("v") || cleaned.startsWith("V")) {
            cleaned = cleaned.substring(1);
        }
        int dashIdx = cleaned.indexOf('-');
        if (dashIdx >= 0) {
            cleaned = cleaned.substring(0, dashIdx);
        }
        String[] tokens = cleaned.split("\\.");
        for (int i = 0; i < Math.min(3, tokens.length); i++) {
            try {
                parts[i] = Integer.parseInt(tokens[i].replaceAll("[^0-9]", ""));
            } catch (NumberFormatException ignored) {
            }
        }
        return parts;
    }

    private static void postToast(Handler handler, final Context context, final String message) {
        handler.post(new Runnable() {
            @Override
            public void run() {
                Toast.makeText(context, message, Toast.LENGTH_SHORT).show();
            }
        });
    }
}
