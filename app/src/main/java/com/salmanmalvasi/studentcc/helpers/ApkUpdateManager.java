package com.salmanmalvasi.studentcc.helpers;

import android.app.Activity;
import android.app.DownloadManager;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.content.pm.Signature;
import android.content.pm.SigningInfo;
import android.database.Cursor;
import android.net.Uri;
import android.os.Build;
import android.os.Environment;
import android.provider.Settings;
import android.widget.Toast;

import androidx.core.content.FileProvider;

import com.salmanmalvasi.studentcc.BuildConfig;
import com.salmanmalvasi.studentcc.R;

import java.io.File;
import java.io.FileInputStream;
import java.lang.ref.WeakReference;
import java.security.MessageDigest;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;

/** Downloads an update once and resumes its installer handoff when the app is visible. */
public final class ApkUpdateManager {
    public enum UpdateState {
        IDLE,
        DOWNLOADING,
        VERIFYING,
        PERMISSION_REQUIRED,
        READY_TO_INSTALL,
        INSTALLER_LAUNCHED,
        FAILED
    }

    public interface StatusListener {
        void onUpdateStatus(UpdateState state, String message);
    }

    private static final String ID = "apk_update_download_id";
    private static final String URL = "apk_update_download_url";
    private static final String PATH = "apk_update_download_path";
    private static final String HASH = "apk_update_sha256";
    private static final String LAUNCHED = "apk_update_installer_launched";
    private static final String PERMISSION = "apk_update_permission_pending";
    private static final AtomicBoolean checking = new AtomicBoolean();
    private static volatile WeakReference<StatusListener> statusListenerRef = new WeakReference<>(null);

    private ApkUpdateManager() {}

    public static void setStatusListener(StatusListener listener) {
        statusListenerRef = new WeakReference<>(listener);
    }

    public static void clearStatusListener(StatusListener listener) {
        StatusListener current = statusListenerRef.get();
        if (current == null || current == listener) {
            statusListenerRef = new WeakReference<>(null);
        }
    }

    private static void notifyStatus(Activity activity, UpdateState state, String message) {
        StatusListener listener = statusListenerRef.get();
        if (listener == null) return;
        if (activity != null && !activity.isFinishing() && !activity.isDestroyed()) {
            activity.runOnUiThread(() -> {
                StatusListener active = statusListenerRef.get();
                if (active != null) active.onUpdateStatus(state, message);
            });
        } else {
            listener.onUpdateStatus(state, message);
        }
    }

    public static BroadcastReceiver receiver(Activity activity) {
        return new BroadcastReceiver() {
            @Override public void onReceive(Context context, Intent intent) {
                long id = SettingsRepository.getSharedPreferences(context).getLong(ID, -1);
                if (DownloadManager.ACTION_DOWNLOAD_COMPLETE.equals(intent.getAction())
                        && id > 0 && id == intent.getLongExtra(DownloadManager.EXTRA_DOWNLOAD_ID, -2)) {
                    resume(activity, true);
                }
            }
        };
    }

    public static synchronized void download(Context context, String url, String hash) {
        Activity activity = context instanceof Activity ? (Activity) context : null;
        if (!GitHubReleaseMetadata.isTrustedApkUrl(url)) {
            String message = context.getString(R.string.update_download_failed);
            Toast.makeText(context, message, Toast.LENGTH_LONG).show();
            notifyStatus(activity, UpdateState.FAILED, message);
            return;
        }
        SharedPreferences prefs = SettingsRepository.getSharedPreferences(context);
        DownloadManager manager = (DownloadManager) context.getSystemService(Context.DOWNLOAD_SERVICE);
        if (manager == null) {
            String message = context.getString(R.string.update_download_failed);
            Toast.makeText(context, message, Toast.LENGTH_LONG).show();
            notifyStatus(activity, UpdateState.FAILED, message);
            return;
        }
        if (prefs.getLong(ID, -1) > 0 && url.equals(prefs.getString(URL, ""))) {
            if (activity != null) {
                resume(activity, true);
            } else {
                Toast.makeText(context, R.string.downloading_update, Toast.LENGTH_SHORT).show();
            }
            return;
        }
        File directory = context.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS);
        if (directory == null) {
            String message = context.getString(R.string.update_download_failed);
            Toast.makeText(context, message, Toast.LENGTH_LONG).show();
            notifyStatus(activity, UpdateState.FAILED, message);
            return;
        }
        try {
            long oldId = prefs.getLong(ID, -1);
            if (oldId > 0) manager.remove(oldId);
            String relativePath = "updates/StudentCC-" + System.currentTimeMillis() + ".apk";
            DownloadManager.Request request = new DownloadManager.Request(Uri.parse(url));
            request.setTitle(context.getString(R.string.app_name));
            request.setDescription(context.getString(R.string.downloading_update));
            request.setMimeType("application/vnd.android.package-archive");
            request.setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED);
            request.setDestinationInExternalFilesDir(context, Environment.DIRECTORY_DOWNLOADS, relativePath);
            long id = manager.enqueue(request);
            prefs.edit().putLong(ID, id).putString(URL, url)
                    .putString(PATH, new File(directory, relativePath).getAbsolutePath())
                    .putString(HASH, hash != null && hash.matches("[a-fA-F0-9]{64}") ? hash : "")
                    .putBoolean(LAUNCHED, false).putBoolean(PERMISSION, false).apply();
            Toast.makeText(context, R.string.downloading_update, Toast.LENGTH_SHORT).show();
            notifyStatus(activity, UpdateState.DOWNLOADING, context.getString(R.string.update_downloading_status));
        } catch (Exception failure) {
            String message = context.getString(R.string.update_download_failed);
            Toast.makeText(context, message, Toast.LENGTH_LONG).show();
            notifyStatus(activity, UpdateState.FAILED, message);
        }
    }

    public static void resume(Activity activity, boolean userInitiated) {
        SharedPreferences prefs = SettingsRepository.getSharedPreferences(activity);
        long id = prefs.getLong(ID, -1);
        if (id <= 0 || (!userInitiated && prefs.getBoolean(LAUNCHED, false))
                || !checking.compareAndSet(false, true)) return;
        new Thread(() -> {
            try {
                DownloadManager manager = (DownloadManager) activity.getSystemService(Context.DOWNLOAD_SERVICE);
                if (manager == null) return;
                int status;
                try (Cursor cursor = manager.query(new DownloadManager.Query().setFilterById(id))) {
                    if (cursor == null || !cursor.moveToFirst()) {
                        clear(prefs);
                        notifyStatus(activity, UpdateState.FAILED, activity.getString(R.string.update_download_failed));
                        return;
                    }
                    status = cursor.getInt(cursor.getColumnIndexOrThrow(DownloadManager.COLUMN_STATUS));
                }
                if (status == DownloadManager.STATUS_FAILED) {
                    clear(prefs);
                    String message = activity.getString(R.string.update_download_failed);
                    activity.runOnUiThread(() -> Toast.makeText(activity, message, Toast.LENGTH_LONG).show());
                    notifyStatus(activity, UpdateState.FAILED, message);
                    return;
                }
                if (status != DownloadManager.STATUS_SUCCESSFUL) {
                    if (userInitiated) {
                        activity.runOnUiThread(() -> Toast.makeText(activity, R.string.downloading_update, Toast.LENGTH_SHORT).show());
                    }
                    notifyStatus(activity, UpdateState.DOWNLOADING, activity.getString(R.string.update_downloading_status));
                    return;
                }
                notifyStatus(activity, UpdateState.VERIFYING, activity.getString(R.string.update_verifying_status));
                File apk = new File(prefs.getString(PATH, ""));
                if (!apk.isFile()) {
                    manager.remove(id);
                    clear(prefs);
                    String message = activity.getString(R.string.update_download_failed);
                    activity.runOnUiThread(() -> Toast.makeText(activity, message, Toast.LENGTH_LONG).show());
                    notifyStatus(activity, UpdateState.FAILED, message);
                    return;
                }
                PackageManager packageManager = activity.getPackageManager();
                int flags = Build.VERSION.SDK_INT >= 28
                        ? PackageManager.GET_SIGNING_CERTIFICATES
                        : PackageManager.GET_SIGNATURES;
                PackageInfo info = packageManager.getPackageArchiveInfo(apk.getAbsolutePath(), flags);
                if (info == null) {
                    info = packageManager.getPackageArchiveInfo(apk.getAbsolutePath(), 0);
                }
                long version = info == null ? 0 : (Build.VERSION.SDK_INT >= 28 ? info.getLongVersionCode() : info.versionCode);
                if (info != null && BuildConfig.APPLICATION_ID.equals(info.packageName) && version <= BuildConfig.VERSION_CODE) {
                    manager.remove(id);
                    clear(prefs);
                    notifyStatus(activity, UpdateState.IDLE, activity.getString(R.string.update_already_up_to_date));
                    return;
                }
                if (!isCandidatePackageValid(info == null ? null : info.packageName, BuildConfig.APPLICATION_ID, version, BuildConfig.VERSION_CODE)) {
                    manager.remove(id);
                    clear(prefs);
                    String message = activity.getString(R.string.update_invalid_apk);
                    activity.runOnUiThread(() -> Toast.makeText(activity, message, Toast.LENGTH_LONG).show());
                    notifyStatus(activity, UpdateState.FAILED, message);
                    return;
                }
                String hash = prefs.getString(HASH, "");
                if (!hash.isEmpty() && !hash.equalsIgnoreCase(sha256(apk))) {
                    manager.remove(id);
                    clear(prefs);
                    String message = activity.getString(R.string.update_invalid_apk);
                    activity.runOnUiThread(() -> Toast.makeText(activity, message, Toast.LENGTH_LONG).show());
                    notifyStatus(activity, UpdateState.FAILED, message);
                    return;
                }
                Set<String> installedCerts = extractInstalledCertSha256s(activity);
                Set<String> candidateCerts = extractCertSha256s(info);
                if (!haveCompatibleSigningCerts(installedCerts, candidateCerts)) {
                    manager.remove(id);
                    clear(prefs);
                    String message = activity.getString(R.string.update_incompatible_signature);
                    activity.runOnUiThread(() -> Toast.makeText(activity, message, Toast.LENGTH_LONG).show());
                    notifyStatus(activity, UpdateState.FAILED, message);
                    return;
                }
                activity.runOnUiThread(() -> {
                    if (activity.isFinishing() || activity.isDestroyed() || prefs.getLong(ID, -1) != id) return;
                    if (!userInitiated && prefs.getBoolean(LAUNCHED, false)) return;
                    try {
                        if (Build.VERSION.SDK_INT >= 26 && !activity.getPackageManager().canRequestPackageInstalls()) {
                            // Returning from Settings retries only when permission was granted.
                            if (prefs.getBoolean(PERMISSION, false) && !userInitiated) {
                                prefs.edit().putBoolean(PERMISSION, false).putBoolean(LAUNCHED, true).apply();
                                notifyStatus(activity, UpdateState.PERMISSION_REQUIRED, activity.getString(R.string.update_allow_install));
                                return;
                            }
                            prefs.edit().putBoolean(PERMISSION, true).apply();
                            Toast.makeText(activity, R.string.update_allow_install, Toast.LENGTH_LONG).show();
                            notifyStatus(activity, UpdateState.PERMISSION_REQUIRED, activity.getString(R.string.update_allow_install));
                            activity.startActivity(new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                                    Uri.parse("package:" + BuildConfig.APPLICATION_ID)));
                            return;
                        }
                        Uri uri = FileProvider.getUriForFile(activity, BuildConfig.APPLICATION_ID + ".fileprovider", apk);
                        Intent install = new Intent(Intent.ACTION_VIEW)
                                .setDataAndType(uri, "application/vnd.android.package-archive")
                                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
                        activity.startActivity(install);
                        prefs.edit().putBoolean(LAUNCHED, true).putBoolean(PERMISSION, false).apply();
                        notifyStatus(activity, UpdateState.INSTALLER_LAUNCHED, activity.getString(R.string.update_ready_status));
                    } catch (Exception failure) {
                        String message = activity.getString(R.string.update_install_failed);
                        Toast.makeText(activity, message, Toast.LENGTH_LONG).show();
                        notifyStatus(activity, UpdateState.READY_TO_INSTALL, message);
                    }
                });
            } catch (Exception failure) {
                String message = activity.getString(R.string.update_download_failed);
                activity.runOnUiThread(() -> Toast.makeText(activity, message, Toast.LENGTH_LONG).show());
                notifyStatus(activity, UpdateState.FAILED, message);
            } finally {
                checking.set(false);
            }
        }, "StudentCC-update-check").start();
    }

    public static boolean isCandidatePackageValid(
            String candidatePackageName,
            String expectedPackageName,
            long candidateVersionCode,
            long installedVersionCode) {
        return expectedPackageName != null
                && expectedPackageName.equals(candidatePackageName)
                && candidateVersionCode > installedVersionCode;
    }

    public static boolean haveCompatibleSigningCerts(Set<String> installedCerts, Set<String> candidateCerts) {
        if (installedCerts == null || installedCerts.isEmpty() || candidateCerts == null || candidateCerts.isEmpty()) {
            return false;
        }
        for (String cert : candidateCerts) {
            if (cert != null && installedCerts.contains(cert.toLowerCase(Locale.ROOT))) {
                return true;
            }
        }
        return false;
    }

    private static Set<String> extractInstalledCertSha256s(Context context) {
        try {
            PackageManager pm = context.getPackageManager();
            int flags = Build.VERSION.SDK_INT >= 28
                    ? PackageManager.GET_SIGNING_CERTIFICATES
                    : PackageManager.GET_SIGNATURES;
            PackageInfo installed = pm.getPackageInfo(BuildConfig.APPLICATION_ID, flags);
            return extractCertSha256s(installed);
        } catch (Exception ignored) {
            return Collections.emptySet();
        }
    }

    private static Set<String> extractCertSha256s(PackageInfo info) {
        if (info == null) return Collections.emptySet();
        Set<String> hashes = new LinkedHashSet<>();
        if (Build.VERSION.SDK_INT >= 28 && info.signingInfo != null) {
            SigningInfo signingInfo = info.signingInfo;
            addSignatures(hashes, signingInfo.getApkContentsSigners());
            addSignatures(hashes, signingInfo.getSigningCertificateHistory());
        } else if (info.signatures != null) {
            addSignatures(hashes, info.signatures);
        }
        return hashes;
    }

    private static void addSignatures(Set<String> target, Signature[] signatures) {
        if (signatures == null) return;
        for (Signature signature : signatures) {
            if (signature == null) continue;
            try {
                byte[] digest = MessageDigest.getInstance("SHA-256").digest(signature.toByteArray());
                target.add(toHex(digest));
            } catch (Exception ignored) {
            }
        }
    }

    private static String toHex(byte[] bytes) {
        StringBuilder hash = new StringBuilder();
        for (byte value : bytes) hash.append(String.format(Locale.ROOT, "%02x", value & 255));
        return hash.toString();
    }

    private static String sha256(File file) throws Exception {
        MessageDigest digest = MessageDigest.getInstance("SHA-256");
        try (FileInputStream input = new FileInputStream(file)) {
            byte[] buffer = new byte[16384];
            int read;
            while ((read = input.read(buffer)) != -1) digest.update(buffer, 0, read);
        }
        return toHex(digest.digest());
    }

    private static void clear(SharedPreferences prefs) {
        prefs.edit().remove(ID).remove(URL).remove(PATH).remove(HASH).remove(LAUNCHED).remove(PERMISSION).apply();
    }
}
