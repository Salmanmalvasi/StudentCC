package com.salmanmalvasi.studentcc.models;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/** VTOP's allowance count and approval details; the count is never derived from these rows. */
public final class OfficialOdSummary {
    public final int totalCount;
    public final String countExplanation;
    public final long fetchedAtMillis;
    public final List<Entry> entries;

    public OfficialOdSummary(int totalCount, String explanation, long fetchedAtMillis, List<Entry> entries) {
        if (totalCount < 0 || fetchedAtMillis <= 0 || entries == null) throw new IllegalArgumentException("Invalid OD summary");
        this.totalCount = totalCount;
        this.countExplanation = explanation == null ? "" : explanation;
        this.fetchedAtMillis = fetchedAtMillis;
        this.entries = Collections.unmodifiableList(new ArrayList<>(entries));
    }

    public static final class Entry {
        public final String type, reason, basis, dates, times, remarks;
        public Entry(String type, String reason, String basis, String dates, String times, String remarks) {
            this.type = clean(type); this.reason = clean(reason); this.basis = clean(basis);
            this.dates = clean(dates); this.times = clean(times); this.remarks = clean(remarks);
        }
        private static String clean(String value) { return value == null ? "" : value.trim(); }
    }
}
