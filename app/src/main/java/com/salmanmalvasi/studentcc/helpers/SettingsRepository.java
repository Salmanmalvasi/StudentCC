package com.salmanmalvasi.studentcc.helpers;

import static android.content.Context.DOWNLOAD_SERVICE;

import android.Manifest;
import android.annotation.SuppressLint;
import android.app.Activity;
import android.app.AlarmManager;
import android.app.DownloadManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.content.res.Configuration;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.drawable.Drawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Environment;
import android.text.Html;
import android.text.format.DateFormat;
import android.widget.Toast;

import androidx.core.content.ContextCompat;
import androidx.fragment.app.FragmentActivity;
import androidx.security.crypto.EncryptedSharedPreferences;
import androidx.security.crypto.MasterKey;

import com.google.android.material.color.DynamicColors;
import com.google.android.material.color.DynamicColorsOptions;

import org.json.JSONObject;

import java.io.InputStream;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URL;
import java.security.SecureRandom;
import java.security.cert.X509Certificate;
import java.text.ParseException;
import java.text.SimpleDateFormat;
import java.util.Calendar;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.Objects;

import javax.net.ssl.SSLContext;
import javax.net.ssl.TrustManager;
import javax.net.ssl.X509TrustManager;

import io.reactivex.rxjava3.android.schedulers.AndroidSchedulers;
import io.reactivex.rxjava3.core.Observable;
import io.reactivex.rxjava3.schedulers.Schedulers;
import okhttp3.OkHttpClient;
import com.salmanmalvasi.studentcc.BuildConfig;
import com.salmanmalvasi.studentcc.R;
import com.salmanmalvasi.studentcc.activities.WebViewActivity;
import com.salmanmalvasi.studentcc.fragments.RecyclerViewFragment;
import com.salmanmalvasi.studentcc.fragments.ViewPagerFragment;
import com.salmanmalvasi.studentcc.models.Exam;
import com.salmanmalvasi.studentcc.models.Timetable;
import com.salmanmalvasi.studentcc.receivers.ExamNotificationReceiver;
import com.salmanmalvasi.studentcc.receivers.TimetableNotificationReceiver;

public class SettingsRepository {
    public static final String APP_BASE_URL = "https://salmanmalvasi.github.io";
    public static final String APP_ABOUT_URL = APP_BASE_URL + "/studentcc-landing.html";
    public static final String APP_PRIVACY_URL = "https://salmanmalvasi.github.io/privacy-policy.html";

    public static final String DEVELOPER_BASE_URL = "https://github.com/Salmanmalvasi";

    public static final String GITHUB_BASE_URL = "https://github.com/Salmanmalvasi/StudentCC";
    public static final String GITHUB_FEATURE_URL = GITHUB_BASE_URL + "/issues";
    public static final String GITHUB_ISSUE_URL = GITHUB_BASE_URL + "/issues";
    public static final String ABOUT_JSON_URL = GITHUB_BASE_URL + "/releases/latest/download/about.json";
    public static final String GITHUB_LATEST_RELEASE_URL = "https://api.github.com/repos/Salmanmalvasi/StudentCC/releases/latest";
    public static final String DEFAULT_APK_URL = GITHUB_BASE_URL + "/releases/latest/download/StudentCC.apk";
    private static final String DEFAULT_USER_AGENT = "Mozilla/5.0 (Linux; Android 13; Pixel 7) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0.0.0 Mobile Safari/537.36";

    public static final String VTOP_BASE_URL = "https://vtopcc.vit.ac.in/vtop";
    public static final String VTOP_API_BASE_URL = "https://vtopcc5.vit.ac.in";
    public static final String VTOP_API_KEY = "S@fe@VITCC123$#%";
    public static final String HEADER_API_KEY = "S-API-KEY";

    public static final int THEME_DAY = 1;
    public static final int THEME_NIGHT = 2;
    public static final int THEME_SYSTEM_DAY = 3;
    public static final int THEME_SYSTEM_NIGHT = 4;

    public static final int NOTIFICATION_ID_EXAMS = 1;
    public static final int NOTIFICATION_ID_TIMETABLE = 2;
    public static final int NOTIFICATION_ID_VTOP_DOWNLOAD = 3;

    public static int getTheme(Context context) {
        String appearance = getSharedPreferences(context).getString("appearance", "system");

        if (appearance.equals("dark")) {
            return THEME_NIGHT;
        } else if (appearance.equals("light")) {
            return THEME_DAY;
        }

        return getSystemTheme(context);
    }

    public static int getSystemTheme(Context context) {
        int currentNightMode = context.getApplicationContext().getResources().getConfiguration().uiMode
                & Configuration.UI_MODE_NIGHT_MASK;

        if (currentNightMode == Configuration.UI_MODE_NIGHT_YES) {
            return THEME_SYSTEM_NIGHT;
        } else {
            return THEME_SYSTEM_DAY;
        }
    }

    public static void applyDynamicColors(Activity activity, boolean amoledMode) {
        DynamicColorsOptions.Builder dynamicColorsOptions = new DynamicColorsOptions.Builder();
        if (amoledMode)
            dynamicColorsOptions.setThemeOverlay(R.style.ThemeOverlay_VTOP_Amoled);
        DynamicColors.applyToActivityIfAvailable(activity, dynamicColorsOptions.build());
    }

    public static float getCGPA(Context context) {
        return getSharedPreferences(context).getFloat("cgpa", 0);
    }

    public static boolean isRefreshRequired(Context context) {
        Calendar c = Calendar.getInstance();
        c.add(Calendar.DATE, -7);

        Date now = c.getTime();
        Date lastRefreshed = new Date(getSharedPreferences(context).getLong("lastRefreshed", 0));

        return !lastRefreshed.after(now);
    }

    public static boolean isSignedIn(Context context) {
        return getSharedPreferences(context).getBoolean("isVTOPSignedIn", false);
    }

    public static final String PREF_KEY_NATIVE_SYNC_ENABLED = "developer_native_sync_engine_enabled";

    public static boolean isNativeSyncEngineEnabled(Context context) {
        if (context == null)
            return false;
        return getSharedPreferences(context).getBoolean(PREF_KEY_NATIVE_SYNC_ENABLED, false);
    }

    public static void setNativeSyncEngineEnabled(Context context, boolean enabled) {
        if (context == null)
            return;
        getSharedPreferences(context).edit().putBoolean(PREF_KEY_NATIVE_SYNC_ENABLED, enabled).apply();
    }

    public static void signOut(Context context) {
        if (context == null)
            return;
        Context appContext = context.getApplicationContext();

        // Stop running sync / monitor services and cancel scheduled sync work first so
        // they cannot
        // write stale results back after the database and preferences are wiped.
        for (Class<?> serviceClass : new Class<?>[] {
                com.salmanmalvasi.studentcc.services.VTOPService.class,
                com.salmanmalvasi.studentcc.services.QuickSyncService.class,
                com.salmanmalvasi.studentcc.services.ClassTimeMonitorService.class
        }) {
            try {
                appContext.stopService(new Intent(appContext, serviceClass));
            } catch (Throwable ignored) {
            }
        }
        try {
            androidx.work.WorkManager.getInstance(appContext).cancelAllWork();
        } catch (Throwable ignored) {
        }
        try {
            clearNotificationPendingIntents(appContext);
        } catch (Throwable ignored) {
        }

        AppDatabase.deleteDatabase(appContext);

        // Reset in-memory repository/helper singletons before clearing preferences.
        HostelDataHelper.resetInstance();
        OfficialOdRepository.resetInstance();
        try {
            com.salmanmalvasi.studentcc.sync.DataFreshnessManager.getInstance().invalidateAll(appContext);
        } catch (Throwable ignored) {
        }
        com.salmanmalvasi.studentcc.integrations.studentcc.StudentCCStatisticsRepository.resetInstance();
        com.salmanmalvasi.studentcc.integrations.unicc.UniCCStatisticsRepository.resetInstance();
        com.salmanmalvasi.studentcc.integrations.studentcc.StudentCCSharingManager.resetInstance();

        // Synchronously commit wipes across all account-scoped preference stores so
        // that an
        // immediate re-login with a different account never observes leftover state.
        for (String prefName : new String[] {
                "com.salmanmalvasi.studentcc",
                "academic_snapshot_scope",
                "dataset_freshness_prefs",
                "attendance_planning_policy",
                "attendance_local_plans",
                "dated_schedule_overrides",
                "multi_semester_analytics_pref",
                "studentcc_sharing_outbox_v1",
                "studentcc_class_statistics_v1",
                "unicc_class_statistics_v1",
                "MessTrackerPrefs"
        }) {
            try {
                appContext.getSharedPreferences(prefName, Context.MODE_PRIVATE)
                        .edit().clear().commit();
            } catch (Throwable ignored) {
            }
        }

        SharedPreferences encryptedSharedPreferences = getEncryptedSharedPreferences(appContext);
        if (encryptedSharedPreferences != null) {
            encryptedSharedPreferences.edit().clear().commit();
        }

        // Drop WebView session cookies and storage so VTOP cannot auto-resume the
        // previous user.
        try {
            android.webkit.CookieManager cookieManager = android.webkit.CookieManager.getInstance();
            if (cookieManager != null) {
                cookieManager.removeAllCookies(null);
                cookieManager.flush();
            }
            android.webkit.WebStorage storage = android.webkit.WebStorage.getInstance();
            if (storage != null) {
                storage.deleteAllData();
            }
        } catch (Throwable ignored) {
        }

        try {
            com.salmanmalvasi.studentcc.widgets.TodayTimetableWidget.updateAllWidgets(appContext);
            com.salmanmalvasi.studentcc.widgets.AttendanceWidget.updateAllWidgets(appContext);
        } catch (Throwable ignored) {
        }
    }

    /**
     * Switches the selected semester synchronously in preferences, resets stale aggregate
     * attendance counters from the previous semester, invalidates freshness/snapshot scope, and
     * queues clearing active-semester Room tables on Schedulers.single().
     */
    public static boolean switchSemester(Context context, String selectedSemester) {
        if (context == null || selectedSemester == null) return false;
        Context appContext = context.getApplicationContext();
        String trimmed = selectedSemester.trim();
        if (trimmed.isEmpty()) return false;

        SharedPreferences prefs = getSharedPreferences(appContext);
        String current = prefs.getString("semester", "");
        String currentTrimmed = current == null ? "" : current.trim();
        String resolvedSemesterId = "";
        String resolvedKey = trimmed;

        String semMapJson = prefs.getString("semestersMapJson", "");
        if (semMapJson != null && !semMapJson.trim().isEmpty()) {
            try {
                JSONObject map = new JSONObject(semMapJson);
                if (map.has(trimmed)) {
                    resolvedSemesterId = map.optString(trimmed, "").trim();
                } else {
                    java.util.Iterator<String> keys = map.keys();
                    while (keys.hasNext()) {
                        String key = keys.next();
                        if (key != null && key.trim().equalsIgnoreCase(trimmed)) {
                            resolvedKey = key.trim();
                            resolvedSemesterId = map.optString(key, "").trim();
                            break;
                        }
                    }
                }
            } catch (Exception ignored) {
            }
        }

        if (resolvedKey.equals(currentTrimmed)
                && (resolvedSemesterId.isEmpty()
                        || resolvedSemesterId.equals(prefs.getString("semesterID", "")))) {
            return false;
        }

        SharedPreferences.Editor editor = prefs.edit()
                .putString("semester", resolvedKey)
                .putFloat("overallAttendance", 0f)
                .putInt("attendedClasses", 0)
                .putInt("totalClasses", 0);
        if (!resolvedSemesterId.isEmpty()) {
            editor.putString("semesterID", resolvedSemesterId)
                    .putString("semesterSubId", resolvedSemesterId)
                    .putString("last_vtop_semester_id", resolvedSemesterId)
                    .putString("last_vtop_semester_owner", getAuthorizedUsername(appContext));
        } else {
            editor.remove("semesterID")
                    .remove("semesterSubId")
                    .remove("last_vtop_semester_id");
        }
        editor.commit();

        try {
            appContext.getSharedPreferences("academic_snapshot_scope", Context.MODE_PRIVATE)
                    .edit().clear().commit();
        } catch (Throwable ignored) {
        }
        try {
            com.salmanmalvasi.studentcc.sync.DataFreshnessManager.getInstance().invalidateAll(appContext);
        } catch (Throwable ignored) {
        }

        io.reactivex.rxjava3.core.Completable.fromAction(() ->
                AppDatabase.getInstance(appContext).clearActiveSemesterAcademicData())
                .subscribeOn(Schedulers.single())
                .observeOn(AndroidSchedulers.mainThread())
                .subscribe(() -> {
                    try {
                        appContext.sendBroadcast(new Intent("DATA_UPDATED").setPackage(appContext.getPackageName()));
                        com.salmanmalvasi.studentcc.widgets.TodayTimetableWidget.updateAllWidgets(appContext);
                        com.salmanmalvasi.studentcc.widgets.AttendanceWidget.updateAllWidgets(appContext);
                    } catch (Throwable ignored) {
                    }
                }, error -> {});

        return true;
    }

    public static SharedPreferences getSharedPreferences(Context context) {
        return context.getSharedPreferences("com.salmanmalvasi.studentcc", Context.MODE_PRIVATE);
    }

    private static volatile SharedPreferences cachedEncryptedSharedPreferences;

    public static SharedPreferences getEncryptedSharedPreferences(Context context) {
        if (context == null) {
            return null;
        }
        SharedPreferences cached = cachedEncryptedSharedPreferences;
        if (cached != null) {
            return cached;
        }
        synchronized (SettingsRepository.class) {
            if (cachedEncryptedSharedPreferences != null) {
                return cachedEncryptedSharedPreferences;
            }
            try {
                Context appContext = context.getApplicationContext();
                MasterKey masterKey = new MasterKey.Builder(appContext, MasterKey.DEFAULT_MASTER_KEY_ALIAS)
                        .setKeyScheme(MasterKey.KeyScheme.AES256_GCM)
                        .build();

                cachedEncryptedSharedPreferences = EncryptedSharedPreferences.create(
                        appContext,
                        "credentials",
                        masterKey,
                        EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
                        EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM);
                return cachedEncryptedSharedPreferences;
            } catch (Exception e) {
                return null;
            }
        }
    }

    public static String getAuthorizedUsername(Context context) {
        if (context == null)
            return "";
        try {
            SharedPreferences enc = getEncryptedSharedPreferences(context);
            if (enc != null) {
                String verified = enc.getString("verified_username", "");
                if (verified != null && !verified.trim().isEmpty()) {
                    return verified.trim().toUpperCase(Locale.US);
                }
                // Migrate an existing signed-in installation without changing its participant
                // ID.
                String u = enc.getString("username", "");
                if (isSignedIn(context) && u != null && !u.trim().isEmpty()) {
                    String clean = u.trim().toUpperCase(Locale.US);
                    enc.edit().putString("verified_username", clean).commit();
                    getSharedPreferences(context).edit().putString("verified_username", clean).apply();
                    return clean;
                }
            }
        } catch (Exception ignored) {
        }

        try {
            String u = getSharedPreferences(context).getString("verified_username", "");
            if ((u == null || u.trim().isEmpty()) && isSignedIn(context)) {
                u = getSharedPreferences(context).getString("username", "");
            }
            return u != null ? u.trim().toUpperCase(Locale.US) : "";
        } catch (Exception ignored) {
            return "";
        }
    }

    /**
     * Called after VTOP authentication succeeds, never when credentials are merely
     * entered.
     */
    public static void recordAuthenticatedUsername(Context context, String username) {
        if (context == null || username == null || username.trim().isEmpty())
            return;
        String account = username.trim().toUpperCase(Locale.US);
        SharedPreferences encrypted = getEncryptedSharedPreferences(context);
        if (encrypted == null || !encrypted.edit().putString("verified_username", account).commit()) {
            throw new IllegalStateException("Authenticated account could not be saved");
        }
        getSharedPreferences(context).edit().putString("verified_username", account)
                .putString("username", account).commit();
    }

    public static boolean hasPermission(Context context, String permission) {
        return ContextCompat.checkSelfPermission(context, permission) == PackageManager.PERMISSION_GRANTED;
    }

    public static boolean hasFileReadPermission(Context context) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            return true;
        }

        return hasPermission(context, Manifest.permission.READ_EXTERNAL_STORAGE);
    }

    public static boolean hasFileWritePermission(Context context) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            return true;
        }

        return hasPermission(context, Manifest.permission.WRITE_EXTERNAL_STORAGE);
    }

    public static boolean hasNotificationPermission(Context context) {
        // On android version 32 and below, notifications are always allowed
        if (Build.VERSION.SDK_INT <= Build.VERSION_CODES.S_V2) {
            return true;
        }
        return hasPermission(context, Manifest.permission.POST_NOTIFICATIONS);
    }

    public static boolean isNotificationPermissionGranted(Context context) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            return hasPermission(context, Manifest.permission.POST_NOTIFICATIONS);
        }
        return true; // For Android 12 and below, notifications are enabled by default
    }

    private static final String UPDATE_STATE_PREFS = "app_update_state_prefs";
    private static final String KEY_CACHED_RELEASE_JSON = "cached_release_json";
    private static final String KEY_NOTIF_PROMPT_COUNT = "notif_permission_prompt_count";
    private static final String KEY_NOTIF_LAST_PROMPT_MS = "notif_permission_last_prompt_ms";
    private static final String KEY_NOTIF_DONT_ASK = "notif_permission_dont_ask";

    public static Observable<JSONObject> fetchAboutJson(boolean useVersion) {
        return Observable.fromCallable(() -> {
            try {
                return fetchAboutJsonOrThrow(useVersion);
            } catch (Exception ignored) {
                return new JSONObject();
            }
        })
                .subscribeOn(Schedulers.io())
                .observeOn(AndroidSchedulers.mainThread());
    }

    public static Observable<JSONObject> fetchLatestReleaseStrict() {
        return Observable.fromCallable(() -> fetchAboutJsonOrThrow(true))
                .subscribeOn(Schedulers.io())
                .observeOn(AndroidSchedulers.mainThread());
    }

    private static JSONObject fetchAboutJsonOrThrow(boolean useVersion) throws Exception {
        JSONObject about;
        if (useVersion) {
            try {
                JSONObject release = downloadJson(GITHUB_LATEST_RELEASE_URL);
                String metadataUrl = GitHubReleaseMetadata.aboutAssetUrl(release);
                JSONObject metadata = null;
                if (!metadataUrl.isEmpty()) {
                    try {
                        metadata = downloadJson(metadataUrl);
                    } catch (Exception ignored) {
                    }
                }
                about = GitHubReleaseMetadata.fromRelease(release, metadata);
            } catch (Exception unavailable) {
                // Keep older releases and GitHub API rate limiting compatible.
                about = downloadJson(ABOUT_JSON_URL);
            }
        } else {
            about = downloadJson(ABOUT_JSON_URL);
        }
        if (!about.has("authorisedUserAgent"))
            about.put("authorisedUserAgent", DEFAULT_USER_AGENT);
        cacheAboutJson(about);
        return about;
    }

    private static JSONObject downloadJson(String urlString) throws Exception {
        HttpURLConnection connection = (HttpURLConnection) new URL(urlString).openConnection();
        connection.setConnectTimeout(10000);
        connection.setReadTimeout(10000);
        connection.setRequestProperty("Accept", "application/json");
        connection.setRequestProperty("User-Agent", "StudentCC/" + BuildConfig.VERSION_NAME);
        connection.setRequestProperty("Cache-Control", "no-cache");
        connection.setUseCaches(false);
        connection.setInstanceFollowRedirects(true);

        try (InputStream inputStream = connection.getInputStream();
                InputStreamReader reader = new InputStreamReader(inputStream)) {
            StringBuilder response = new StringBuilder();
            char[] buffer = new char[1024];
            int read;
            while ((read = reader.read(buffer)) != -1) {
                response.append(buffer, 0, read);
            }

            return new JSONObject(response.toString());
        } finally {
            connection.disconnect();
        }
    }

    private static void cacheAboutJson(JSONObject about) {
        Context context = AppContextProvider.getContext();
        if (context == null) {
            return;
        }

        SharedPreferences prefs = getSharedPreferences(context);
        SharedPreferences.Editor editor = prefs.edit()
                .putString("about_authorised_user_agent", about.optString("authorisedUserAgent", DEFAULT_USER_AGENT));
        if (GitHubReleaseMetadata.isTrustedApkUrl(about.optString("downloadUrl"))) {
            editor.putString("about_download_url", about.optString("downloadUrl"))
                    .putString("about_apk_sha256", about.optString("sha256", ""));
            getUpdateStatePreferences(context).edit()
                    .putString(KEY_CACHED_RELEASE_JSON, about.toString())
                    .apply();
        }
        editor.apply();
    }

    public static SharedPreferences getUpdateStatePreferences(Context context) {
        return context.getApplicationContext().getSharedPreferences(UPDATE_STATE_PREFS, Context.MODE_PRIVATE);
    }

    public static JSONObject getCachedReleaseFallback(Context context) {
        if (context == null) return null;
        String raw = getUpdateStatePreferences(context).getString(KEY_CACHED_RELEASE_JSON, "");
        if (raw == null || raw.trim().isEmpty()) return null;
        try {
            JSONObject cached = new JSONObject(raw);
            if (GitHubReleaseMetadata.isNewer(cached, BuildConfig.VERSION_CODE, BuildConfig.VERSION_NAME)) {
                return cached;
            }
            getUpdateStatePreferences(context).edit().remove(KEY_CACHED_RELEASE_JSON).apply();
        } catch (Exception ignored) {
        }
        return null;
    }

    public static boolean shouldRequestNotificationPermissionOnLaunch(
            boolean isTiramisuOrAbove,
            boolean alreadyGranted,
            boolean mandatoryUpdateBlocking,
            int promptCount,
            long lastPromptMs,
            boolean dontAskAgain,
            long nowMs) {
        if (!isTiramisuOrAbove || alreadyGranted || mandatoryUpdateBlocking || dontAskAgain) {
            return false;
        }
        if (promptCount <= 0) {
            return true;
        }
        // Ask at most once more automatically after at least 7 days unless user declined permanently.
        long sevenDaysMs = 7L * 24L * 60L * 60L * 1000L;
        return promptCount < 2 && (nowMs - lastPromptMs) >= sevenDaysMs;
    }

    public static boolean shouldPromptForNotificationPermission(Context context, boolean mandatoryUpdateBlocking) {
        if (context == null) return false;
        boolean tiramisuOrAbove = Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU;
        boolean granted = hasNotificationPermission(context);
        SharedPreferences prefs = getUpdateStatePreferences(context);
        return shouldRequestNotificationPermissionOnLaunch(
                tiramisuOrAbove,
                granted,
                mandatoryUpdateBlocking,
                prefs.getInt(KEY_NOTIF_PROMPT_COUNT, 0),
                prefs.getLong(KEY_NOTIF_LAST_PROMPT_MS, 0L),
                prefs.getBoolean(KEY_NOTIF_DONT_ASK, false),
                System.currentTimeMillis()
        );
    }

    public static void recordNotificationPermissionPrompt(Context context, boolean suppressedByUser) {
        if (context == null) return;
        SharedPreferences prefs = getUpdateStatePreferences(context);
        int count = prefs.getInt(KEY_NOTIF_PROMPT_COUNT, 0);
        SharedPreferences.Editor editor = prefs.edit()
                .putInt(KEY_NOTIF_PROMPT_COUNT, count + 1)
                .putLong(KEY_NOTIF_LAST_PROMPT_MS, System.currentTimeMillis());
        if (suppressedByUser) {
            editor.putBoolean(KEY_NOTIF_DONT_ASK, true);
        }
        editor.apply();
    }

    public static void openDownloadPage(Context context) {
        SharedPreferences prefs = getSharedPreferences(context);
        String downloadUrl = prefs.getString("about_download_url", DEFAULT_APK_URL);
        downloadApkUpdate(context, downloadUrl);
    }

    public static void downloadApkUpdate(Context context, String url) {
        ApkUpdateManager.download(context, url, getSharedPreferences(context).getString("about_apk_sha256", ""));
    }

    public static void openRecyclerViewFragment(FragmentActivity fragmentActivity, int titleId, int contentType) {
        RecyclerViewFragment recyclerViewFragment = new RecyclerViewFragment();
        Bundle bundle = new Bundle();

        bundle.putInt("title_id", titleId);
        bundle.putInt("content_type", contentType);

        recyclerViewFragment.setArguments(bundle);

        fragmentActivity.getSupportFragmentManager().beginTransaction()
                .setCustomAnimations(R.anim.slide_in_right, 0, 0, R.anim.slide_out_right)
                .add(android.R.id.content, recyclerViewFragment)
                .addToBackStack(null)
                .commit();
    }

    public static void openViewPagerFragment(FragmentActivity fragmentActivity, int titleId, int contentType) {
        ViewPagerFragment viewPagerFragment = new ViewPagerFragment();
        Bundle bundle = new Bundle();

        bundle.putInt("title_id", titleId);
        bundle.putInt("content_type", contentType);

        viewPagerFragment.setArguments(bundle);

        fragmentActivity.getSupportFragmentManager().beginTransaction()
                .setCustomAnimations(R.anim.slide_in_right, 0, 0, R.anim.slide_out_right)
                .add(android.R.id.content, viewPagerFragment)
                .addToBackStack(null)
                .commit();
    }

    public static void openWebViewActivity(Context context, String title, String url) {
        Intent intent = new Intent(context, WebViewActivity.class)
                .putExtra("url", url)
                .putExtra("title", title);
        context.startActivity(intent);
    }

    public static void openBrowser(Context context, String url) {
        Intent intent = new Intent(Intent.ACTION_VIEW, Uri.parse(url));
        context.startActivity(intent);
    }

    public static void downloadFile(Context context, String filePath, String fileName, String mimetype, Uri uri,
            String cookie) {
        Toast.makeText(context,
                Html.fromHtml(context.getString(R.string.downloading_file, fileName), Html.FROM_HTML_MODE_LEGACY),
                Toast.LENGTH_SHORT).show();

        DownloadManager.Request request = new DownloadManager.Request(uri);
        String encodedFilePath = Uri.encode("StudentCC/" + filePath + "/" + fileName);
        request.addRequestHeader("cookie", cookie);
        request.allowScanningByMediaScanner();
        request.setDestinationInExternalPublicDir(Environment.DIRECTORY_DOWNLOADS, encodedFilePath);
        request.setMimeType(mimetype);
        request.setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE
                | DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED);
        request.setTitle(fileName);

        DownloadManager downloadManager = (DownloadManager) context.getSystemService(DOWNLOAD_SERVICE);
        downloadManager.enqueue(request);
    }

    public static String getSystemFormattedTime(Context context, String time) throws ParseException {
        if (DateFormat.is24HourFormat(context)) {
            return time;
        } else {
            SimpleDateFormat hour12 = new SimpleDateFormat("h:mm a", Locale.ENGLISH);
            SimpleDateFormat hour24 = new SimpleDateFormat("HH:mm", Locale.ENGLISH);

            return hour12.format(Objects.requireNonNull(hour24.parse(time)));
        }
    }

    public static Bitmap getBitmapFromVectorDrawable(Drawable drawable) {
        if (drawable == null) {
            return null;
        }

        Bitmap bitmap = Bitmap.createBitmap(
                drawable.getIntrinsicWidth(),
                drawable.getIntrinsicHeight(),
                Bitmap.Config.ARGB_8888);

        Canvas canvas = new Canvas(bitmap);
        drawable.setBounds(0, 0, canvas.getWidth(), canvas.getHeight());
        drawable.draw(canvas);

        return bitmap;
    }

    public static void clearNotificationPendingIntents(Context context) {
        com.salmanmalvasi.studentcc.planning.TimetableReminderScheduler.cancel(context);
        AlarmManager alarmManager = (AlarmManager) context.getSystemService(Context.ALARM_SERVICE);
        SharedPreferences sharedPreferences = getSharedPreferences(context);
        Intent notificationIntent = new Intent(context, TimetableNotificationReceiver.class);

        int alarmCount = sharedPreferences.getInt("alarmCount", 0);
        while (alarmCount >= 0) {
            PendingIntent pendingIntent = PendingIntent.getBroadcast(context, --alarmCount, notificationIntent,
                    PendingIntent.FLAG_IMMUTABLE);
            alarmManager.cancel(pendingIntent);
        }

        sharedPreferences.edit().remove("alarmCount").apply();
    }

    public static void setTimetableNotifications(Context context, Timetable timetable) throws ParseException {
        com.salmanmalvasi.studentcc.planning.TimetableReminderScheduler.request(context);
    }

    public static void setExamNotifications(Context context, List<Exam> exams) {
        AlarmManager alarmManager = (AlarmManager) context.getSystemService(Context.ALARM_SERVICE);
        Calendar calendar = Calendar.getInstance();
        Intent notificationIntent = new Intent(context, ExamNotificationReceiver.class);
        SharedPreferences sharedPreferences = getSharedPreferences(context);

        int alarmCount = sharedPreferences.getInt("alarmCount", 0);

        Date now = calendar.getTime();

        for (int i = 0; i < exams.size(); ++i) {
            Exam exam = exams.get(i);

            if (exam.startTime == null || now.after(new Date(exam.startTime))) {
                continue;
            }

            Calendar alarm = Calendar.getInstance();
            alarm.setTime(new Date(exam.startTime));
            alarm.add(Calendar.MINUTE, -30);

            PendingIntent pendingIntent = PendingIntent.getBroadcast(context, alarmCount++, notificationIntent,
                    PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
            alarmManager.setExact(AlarmManager.RTC_WAKEUP, alarm.getTimeInMillis(), pendingIntent);
        }

        sharedPreferences.edit().putInt("alarmCount", alarmCount).apply();
    }

    /**
     * WARNING: This function is to be used ONLY for the purpose of testing and not
     * in production.
     * This function returns a naive OkHttpClient that accepts any and all
     * certificates,
     * and hence can lead to attacks.
     */
    @Deprecated
    @SuppressLint({ "BadHostnameVerifier", "CustomX509TrustManager", "TrustAllX509TrustManager" })
    public static OkHttpClient getNaiveOkHttpClient() {
        try {
            TrustManager[] trustAllCertificates = new TrustManager[] {
                    new X509TrustManager() {
                        @Override
                        public void checkClientTrusted(java.security.cert.X509Certificate[] x509Certificates,
                                String s) {
                        }

                        @Override
                        public void checkServerTrusted(java.security.cert.X509Certificate[] x509Certificates,
                                String s) {
                        }

                        public X509Certificate[] getAcceptedIssuers() {
                            return new X509Certificate[0];
                        }
                    }
            };

            SSLContext sslContext = SSLContext.getInstance("SSL");
            sslContext.init(null, trustAllCertificates, new SecureRandom());

            return new OkHttpClient.Builder()
                    .sslSocketFactory(sslContext.getSocketFactory(), (X509TrustManager) trustAllCertificates[0])
                    .hostnameVerifier((s, sslSession) -> true)
                    .build();
        } catch (Exception e) {
            throw new RuntimeException(e);
        }
    }
}
