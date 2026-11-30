package com.salmanmalvasi.studentcc.helpers;

import android.content.SharedPreferences;
import com.salmanmalvasi.studentcc.models.OfficialOdSummary;
import org.json.JSONArray;
import org.json.JSONObject;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/** One atomic snapshot per authenticated account and semester, in the app's existing local settings. */
public final class OfficialOdStore {
    public static final String KEY_PREFIX = "official_od_v1_";
    private final SharedPreferences preferences;
    public OfficialOdStore(SharedPreferences preferences) { this.preferences = preferences; }

    public synchronized OfficialOdSummary read(String account, String semester) {
        String key = key(account, semester); if (key.isEmpty()) return null;
        try {
            String json = preferences.getString(key, null); if (json == null) return null;
            JSONObject object = new JSONObject(json);
            if (object.getInt("schema") != 1) return null;
            List<OfficialOdSummary.Entry> entries = new ArrayList<>();
            JSONArray rows = object.getJSONArray("entries");
            for (int i = 0; i < rows.length(); i++) {
                JSONObject row = rows.getJSONObject(i);
                entries.add(new OfficialOdSummary.Entry(row.getString("type"), row.getString("reason"), row.getString("basis"),
                        row.getString("dates"), row.getString("times"), row.getString("remarks")));
            }
            return new OfficialOdSummary(object.getInt("total"), object.getString("explanation"), object.getLong("fetchedAt"), entries);
        } catch (Exception invalid) { return null; }
    }

    public synchronized boolean saveIfCurrent(String account, String semester, OfficialOdSummary summary,
                                               String currentAccount, String currentSemester) {
        if (!normalize(account).equals(normalize(currentAccount)) || !clean(semester).equals(clean(currentSemester))) return false;
        String key = key(account, semester); if (key.isEmpty() || summary == null) return false;
        try {
            JSONArray rows = new JSONArray();
            for (OfficialOdSummary.Entry entry : summary.entries) {
                rows.put(new JSONObject().put("type", entry.type).put("reason", entry.reason).put("basis", entry.basis)
                        .put("dates", entry.dates).put("times", entry.times).put("remarks", entry.remarks));
            }
            JSONObject object = new JSONObject().put("schema", 1).put("total", summary.totalCount)
                    .put("explanation", summary.countExplanation).put("fetchedAt", summary.fetchedAtMillis).put("entries", rows);
            return preferences.edit().putString(key, object.toString()).commit();
        } catch (Exception error) { return false; }
    }

    private static String key(String account, String semester) {
        if (normalize(account).isEmpty() || clean(semester).isEmpty()) return "";
        try {
            byte[] bytes = MessageDigest.getInstance("SHA-256").digest((normalize(account) + "\n" + clean(semester)).getBytes(StandardCharsets.UTF_8));
            StringBuilder hash = new StringBuilder(KEY_PREFIX);
            for (byte value : bytes) hash.append(String.format(Locale.ROOT, "%02x", value & 0xff));
            return hash.toString();
        } catch (java.security.NoSuchAlgorithmException impossible) { throw new IllegalStateException(impossible); }
    }
    private static String clean(String value) { return value == null ? "" : value.trim(); }
    private static String normalize(String value) { return clean(value).toUpperCase(Locale.US); }
}
