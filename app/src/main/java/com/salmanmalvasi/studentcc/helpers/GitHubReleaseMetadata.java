package com.salmanmalvasi.studentcc.helpers;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.net.URI;
import java.util.Locale;

/** Keeps a release's description and APK tied to the same immutable GitHub tag. */
public final class GitHubReleaseMetadata {
    private GitHubReleaseMetadata() {}

    public static JSONObject apkAsset(JSONObject release) throws JSONException {
        if (release.optBoolean("draft") || release.optBoolean("prerelease")) {
            throw new JSONException("Only published stable releases can update the app");
        }
        JSONArray assets = release.optJSONArray("assets");
        JSONObject onlyApk = null;
        int apkCount = 0;
        if (assets != null) for (int i = 0; i < assets.length(); i++) {
            JSONObject asset = assets.optJSONObject(i);
            if (asset == null || !asset.optString("name").toLowerCase(Locale.ROOT).endsWith(".apk")) continue;
            if (!isTrustedApkUrl(asset.optString("browser_download_url"))) continue;
            if ("StudentCC.apk".equalsIgnoreCase(asset.optString("name"))) return asset;
            onlyApk = asset;
            apkCount++;
        }
        if (apkCount == 1) return onlyApk;
        throw new JSONException("Release needs an unambiguous StudentCC APK");
    }

    public static String aboutAssetUrl(JSONObject release) {
        JSONArray assets = release.optJSONArray("assets");
        if (assets != null) for (int i = 0; i < assets.length(); i++) {
            JSONObject asset = assets.optJSONObject(i);
            if (asset != null && "about.json".equals(asset.optString("name"))) {
                String url = asset.optString("browser_download_url");
                if (trustedAssetUrl(url, ".json")) return url;
            }
        }
        return "";
    }

    public static JSONObject fromRelease(JSONObject release, JSONObject about) throws JSONException {
        JSONObject apk = apkAsset(release);
        String tag = release.optString("tag_name").trim();
        if (tag.isEmpty()) throw new JSONException("Release tag is missing");
        JSONObject result = about == null ? new JSONObject() : new JSONObject(about.toString());
        if (result.has("tagName") && !tag.equals(result.optString("tagName"))) {
            throw new JSONException("Release metadata belongs to a different tag");
        }
        result.put("tagName", tag);
        result.put("versionName", result.optString("versionName", tag.replaceFirst("^[vV]", "")));
        result.put("downloadUrl", apk.getString("browser_download_url"));
        int minSupported = minimumSupportedVersionCode(result);
        result.put("minimumSupportedVersionCode", minSupported);
        String notes = release.optString("body").trim();
        if (!notes.isEmpty()) result.put("releaseNotes", notes);
        else if (!result.has("releaseNotes")) result.put("releaseNotes", "StudentCC " + tag);
        String digest = apk.optString("digest");
        if (digest.matches("sha256:[a-fA-F0-9]{64}")) result.put("sha256", digest.substring(7));
        return result;
    }

    public static int minimumSupportedVersionCode(JSONObject about) {
        if (about == null) return 0;
        long raw = about.optLong("minimumSupportedVersionCode", 0L);
        if (raw <= 0L) return 0;
        return raw > Integer.MAX_VALUE ? Integer.MAX_VALUE : (int) raw;
    }

    public static int effectiveMinimumSupportedVersionCode(JSONObject about, long remoteConfigMinVersionCode) {
        int aboutMin = minimumSupportedVersionCode(about);
        int remoteMin = remoteConfigMinVersionCode <= 0L
                ? 0
                : (remoteConfigMinVersionCode > Integer.MAX_VALUE ? Integer.MAX_VALUE : (int) remoteConfigMinVersionCode);
        return Math.max(aboutMin, remoteMin);
    }

    public static boolean isMandatoryUpdate(
            JSONObject about,
            int installedCode,
            String installedVersion,
            long remoteConfigMinVersionCode) {
        if (installedCode <= 0) return false;
        int minSupported = effectiveMinimumSupportedVersionCode(about, remoteConfigMinVersionCode);
        if (minSupported <= 0 || installedCode >= minSupported) return false;

        if (about != null && isTrustedApkUrl(about.optString("downloadUrl"))) {
            int remoteCode = about.optInt("versionCode", 0);
            if (remoteCode > 0 && remoteCode < minSupported && remoteCode <= installedCode) {
                // Avoid locking out users when remote config is ahead of the published release.
                return false;
            }
            return isNewer(about, installedCode, installedVersion);
        }

        // Only enforce without a fetched release URL if Remote Config itself requires a higher version.
        return remoteConfigMinVersionCode > installedCode;
    }

    public static boolean isNewer(JSONObject about, int installedCode, String installedVersion) {
        if (!isTrustedApkUrl(about.optString("downloadUrl"))) return false;
        int code = about.optInt("versionCode", 0);
        if (code > 0) return code > installedCode;
        // Manually uploaded APKs can omit about.json. Check their stable numeric tag,
        // then verify the actual APK version before handing it to Android's installer.
        String version = about.optString("versionName", about.optString("tagName"));
        String[] remote = parts(version), local = parts(installedVersion);
        if (remote == null || local == null) return false;
        for (int i = 0; i < Math.max(remote.length, local.length); i++) {
            long a = i < remote.length ? Long.parseLong(remote[i]) : 0;
            long b = i < local.length ? Long.parseLong(local[i]) : 0;
            if (a != b) return a > b;
        }
        return false;
    }

    private static String[] parts(String version) {
        String numeric = version.replaceFirst("^[vV]", "").trim();
        if (!numeric.matches("[0-9]{1,9}(\\.[0-9]{1,9}){1,3}")) return null;
        return numeric.split("\\.");
    }

    public static boolean isTrustedApkUrl(String url) { return trustedAssetUrl(url, ".apk"); }

    private static boolean trustedAssetUrl(String url, String extension) {
        try {
            URI uri = new URI(url);
            String path = uri.getPath().toLowerCase(Locale.ROOT);
            return "https".equalsIgnoreCase(uri.getScheme()) && "github.com".equalsIgnoreCase(uri.getHost())
                    && uri.getUserInfo() == null && uri.getPort() == -1 && uri.getQuery() == null && uri.getFragment() == null
                    && (path.startsWith("/salmanmalvasi/studentcc/releases/download/")
                    || path.startsWith("/salmanmalvasi/studentcc/releases/latest/download/"))
                    && path.endsWith(extension) && !path.contains("/../");
        } catch (Exception ignored) { return false; }
    }
}
