package com.salmanmalvasi.studentcc.models;

import java.text.ParseException;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

/**
 * Represents a single student biometric punch entry returned by VTOP's
 * {@code /vtop/getStudViewBioList} endpoint.
 */
public class BiometricRecord {
    public final int slNo;
    public final String venue;
    public final String punchTime;
    public final String status;
    public final String dateKey;

    public BiometricRecord(int slNo, String venue, String punchTime, String status, String dateKey) {
        this.slNo = slNo;
        this.venue = venue != null ? venue.trim() : "";
        this.punchTime = punchTime != null ? punchTime.trim() : "";
        this.status = status != null ? status.trim() : "";
        this.dateKey = dateKey != null ? dateKey.trim() : "";
    }

    /**
     * Formats {@link #punchTime} (e.g. "04-Dec-2026 15:02:43") into a concise
     * 12-hour clock string (e.g. "3:02 PM"). Falls back to raw {@link #punchTime}.
     */
    public String getFormattedTime() {
        if (punchTime.isEmpty()) {
            return "--:--";
        }
        try {
            SimpleDateFormat in = new SimpleDateFormat("dd-MMM-yyyy HH:mm:ss", Locale.US);
            Date parsed = in.parse(punchTime);
            if (parsed != null) {
                return new SimpleDateFormat("h:mm a", Locale.US).format(parsed);
            }
        } catch (ParseException ignored) {
        }
        // Fallback: if punchTime has space, return time portion
        int sp = punchTime.indexOf(' ');
        return sp > 0 && sp + 1 < punchTime.length() ? punchTime.substring(sp + 1) : punchTime;
    }
}
