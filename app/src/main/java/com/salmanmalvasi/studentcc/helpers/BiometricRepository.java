package com.salmanmalvasi.studentcc.helpers;

import android.content.Context;
import android.content.SharedPreferences;
import android.util.Log;

import com.salmanmalvasi.studentcc.models.BiometricRecord;

import org.json.JSONArray;
import org.json.JSONObject;
import org.jsoup.Jsoup;
import org.jsoup.nodes.Document;
import org.jsoup.nodes.Element;
import org.jsoup.select.Elements;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.Collections;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TimeZone;
import java.util.concurrent.TimeUnit;

import okhttp3.MediaType;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.RequestBody;
import okhttp3.Response;

/**
 * Fetches, parses, and caches Student Biometric punch logs from VTOP's
 * {@code /vtop/getStudViewBioList} endpoint.
 */
public final class BiometricRepository {
    private static final String TAG = "BiometricRepository";
    private static final String PREFS_NAME = "biometric_cache_v1";
    private static final String KEY_RECORDS_JSON = "records_by_date";
    private static final String KEY_LAST_SYNCED = "last_synced_at";
    public static final int DEFAULT_DAYS_TO_FETCH = 7;

    private static final MediaType FORM_MEDIA_TYPE =
            MediaType.parse("application/x-www-form-urlencoded; charset=UTF-8");

    private static final OkHttpClient HTTP_CLIENT = new OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(20, TimeUnit.SECONDS)
            .retryOnConnectionFailure(true)
            .build();

    private BiometricRepository() {
    }

    /**
     * Formats a calendar date in VTOP's required {@code dd-MMM-yyyy} format (e.g. "13-Dec-2026").
     */
    public static String formatVtopDate(Calendar cal) {
        return new SimpleDateFormat("dd-MMM-yyyy", Locale.US).format(cal.getTime());
    }

    /**
     * Formats a timestamp in VTOP's required GMT header/form format (e.g. "Sun, 13 Dec 2026 06:48:21 GMT").
     */
    public static String formatGmtTimestamp(Date date) {
        SimpleDateFormat fmt = new SimpleDateFormat("EEE, dd MMM yyyy HH:mm:ss 'GMT'", Locale.US);
        fmt.setTimeZone(TimeZone.getTimeZone("GMT"));
        return fmt.format(date);
    }

    /**
     * Parses the HTML fragment returned by {@code POST /vtop/getStudViewBioList}.
     * Pure Java (Jsoup) so it can be unit-tested on the JVM without Android dependencies.
     */
    public static List<BiometricRecord> parseBiometricHtml(String html, String dateKey) {
        if (html == null || html.trim().isEmpty()) {
            return Collections.emptyList();
        }
        String lower = html.toLowerCase(Locale.US);
        if (lower.contains("no record(s) found") || lower.contains("no records found")) {
            return Collections.emptyList();
        }

        List<BiometricRecord> records = new ArrayList<>();
        try {
            Document doc = Jsoup.parse(html);
            Elements tables = doc.select("table");
            for (Element table : tables) {
                Elements rows = table.select("tr");
                for (Element row : rows) {
                    Elements cells = row.select("td, th");
                    if (cells.size() < 3) {
                        continue;
                    }
                    String col0 = cells.get(0).text().trim();
                    String col1 = cells.get(1).text().trim();
                    String col2 = cells.get(2).text().trim();
                    String col3 = cells.size() >= 4 ? cells.get(3).text().trim() : "";

                    // Skip header row ("Sl.No", "Venue", "Punch Time", "Status")
                    if (col0.equalsIgnoreCase("Sl.No")
                            || col0.equalsIgnoreCase("Sl. No")
                            || col1.equalsIgnoreCase("Venue")
                            || col2.equalsIgnoreCase("Punch Time")) {
                        continue;
                    }

                    int slNo;
                    try {
                        slNo = Integer.parseInt(col0.replaceAll("[^0-9]", ""));
                    } catch (NumberFormatException e) {
                        slNo = records.size() + 1;
                    }

                    if (!col1.isEmpty() || !col2.isEmpty()) {
                        records.add(new BiometricRecord(slNo, col1, col2, col3, dateKey));
                    }
                }
                if (!records.isEmpty()) {
                    break;
                }
            }
        } catch (Exception e) {
            Log.w(TAG, "Failed to parse biometric HTML: " + e.getMessage());
        }
        return records;
    }

    /**
     * Fetches biometric logs for today and the past {@code daysBack - 1} days from VTOP
     * and persists them in SharedPreferences. Safe to call on a background thread during
     * both full sync and quick sync.
     *
     * @return total number of biometric records fetched across the window, or -1 if skipped/failed.
     */
    public static int fetchAndCacheRecentDays(
            Context context,
            String baseUrl,
            String csrfToken,
            String authorizedId,
            String cookieHeader,
            String userAgent,
            int daysBack) {
        if (context == null || csrfToken == null || csrfToken.isEmpty()
                || authorizedId == null || authorizedId.isEmpty()
                || cookieHeader == null || cookieHeader.isEmpty()) {
            return -1;
        }

        String normalizedBase = (baseUrl != null && !baseUrl.trim().isEmpty())
                ? baseUrl.trim()
                : SettingsRepository.VTOP_BASE_URL;
        if (normalizedBase.endsWith("/")) {
            normalizedBase = normalizedBase.substring(0, normalizedBase.length() - 1);
        }
        if (!normalizedBase.endsWith("/vtop")) {
            normalizedBase = normalizedBase + "/vtop";
        }
        String endpointUrl = normalizedBase + "/getStudViewBioList";
        String refererUrl = normalizedBase + "/content";
        String originUrl = normalizedBase.replace("/vtop", "");

        int countDays = Math.max(1, Math.min(daysBack, 14));
        Map<String, List<BiometricRecord>> fetchedByDate = new LinkedHashMap<>();
        int totalRecords = 0;
        int successfulDays = 0;

        Calendar cal = Calendar.getInstance();
        for (int i = 0; i < countDays; i++) {
            String dateKey = formatVtopDate(cal);
            try {
                String bodyStr = "_csrf=" + URLEncoder.encode(csrfToken, StandardCharsets.UTF_8.name())
                        + "&fromDate=" + URLEncoder.encode(dateKey, StandardCharsets.UTF_8.name())
                        + "&authorizedID=" + URLEncoder.encode(authorizedId, StandardCharsets.UTF_8.name())
                        + "&x=" + URLEncoder.encode(formatGmtTimestamp(new Date()), StandardCharsets.UTF_8.name());

                Request.Builder reqBuilder = new Request.Builder()
                        .url(endpointUrl)
                        .post(RequestBody.create(FORM_MEDIA_TYPE, bodyStr))
                        .header("Cookie", cookieHeader)
                        .header("X-Requested-With", "XMLHttpRequest")
                        .header("Referer", refererUrl)
                        .header("Origin", originUrl);
                if (userAgent != null && !userAgent.isEmpty()) {
                    reqBuilder.header("User-Agent", userAgent);
                }

                try (Response response = HTTP_CLIENT.newCall(reqBuilder.build()).execute()) {
                    if (response.isSuccessful() && response.body() != null) {
                        String html = response.body().string();
                        if (!html.contains("vtopLoginForm") && !html.contains("captchaBlock")) {
                            List<BiometricRecord> dayRecords = parseBiometricHtml(html, dateKey);
                            fetchedByDate.put(dateKey, dayRecords);
                            totalRecords += dayRecords.size();
                            successfulDays++;
                        }
                    }
                }
            } catch (Exception e) {
                Log.w(TAG, "Error fetching biometric for " + dateKey + ": " + e.getMessage());
            }
            cal.add(Calendar.DAY_OF_YEAR, -1);
        }

        if (successfulDays > 0) {
            saveCache(context.getApplicationContext(), fetchedByDate);
            Log.i(TAG, "Cached biometric logs: " + totalRecords + " records across " + successfulDays + " days");
            return totalRecords;
        }
        return -1;
    }

    public static void saveCache(Context context, Map<String, List<BiometricRecord>> recordsByDate) {
        try {
            JSONObject root = new JSONObject();
            for (Map.Entry<String, List<BiometricRecord>> entry : recordsByDate.entrySet()) {
                JSONArray arr = new JSONArray();
                for (BiometricRecord rec : entry.getValue()) {
                    JSONObject obj = new JSONObject();
                    obj.put("slNo", rec.slNo);
                    obj.put("venue", rec.venue);
                    obj.put("punchTime", rec.punchTime);
                    obj.put("status", rec.status);
                    arr.put(obj);
                }
                root.put(entry.getKey(), arr);
            }
            SharedPreferences prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
            prefs.edit()
                    .putString(KEY_RECORDS_JSON, root.toString())
                    .putLong(KEY_LAST_SYNCED, System.currentTimeMillis())
                    .apply();
        } catch (Exception e) {
            Log.w(TAG, "Failed to save biometric cache: " + e.getMessage());
        }
    }

    public static List<BiometricRecord> getRecordsForDate(Context context, String dateKey) {
        if (context == null || dateKey == null) {
            return Collections.emptyList();
        }
        try {
            SharedPreferences prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
            String json = prefs.getString(KEY_RECORDS_JSON, null);
            if (json == null || json.isEmpty()) {
                return Collections.emptyList();
            }
            JSONObject root = new JSONObject(json);
            JSONArray arr = root.optJSONArray(dateKey);
            if (arr == null) {
                return Collections.emptyList();
            }
            List<BiometricRecord> list = new ArrayList<>(arr.length());
            for (int i = 0; i < arr.length(); i++) {
                JSONObject obj = arr.optJSONObject(i);
                if (obj != null) {
                    list.add(new BiometricRecord(
                            obj.optInt("slNo", i + 1),
                            obj.optString("venue", ""),
                            obj.optString("punchTime", ""),
                            obj.optString("status", ""),
                            dateKey));
                }
            }
            return list;
        } catch (Exception e) {
            Log.w(TAG, "Failed to read biometric cache: " + e.getMessage());
            return Collections.emptyList();
        }
    }

    public static long getLastSyncedAt(Context context) {
        if (context == null) return 0L;
        return context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .getLong(KEY_LAST_SYNCED, 0L);
    }
}
