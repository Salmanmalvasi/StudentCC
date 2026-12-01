package com.salmanmalvasi.studentcc.sync;

import com.salmanmalvasi.studentcc.models.OfficialOdSummary;
import org.jsoup.Jsoup;
import org.jsoup.nodes.Element;
import org.jsoup.select.Elements;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Parses searchStudentOdDetails's Details fragment, preserving VTOP's own count and exclusions. */
public final class OfficialOdParser {
    private static final Pattern TOTAL = Pattern.compile("Total\\s+Count\\s*:\\s*(\\d+)(?![\\d.])", Pattern.CASE_INSENSITIVE);
    private OfficialOdParser() {}

    public static OfficialOdSummary parse(String html, long fetchedAtMillis) {
        Element details = Jsoup.parse(html == null ? "" : html).getElementById("Details");
        if (details == null) throw new IllegalArgumentException("OD Details response is unavailable");
        Matcher count = TOTAL.matcher(details.text().replace('\u00a0', ' '));
        if (!count.find()) throw new IllegalArgumentException("VTOP did not report an OD total");
        int total = Integer.parseInt(count.group(1));
        while (count.find()) if (Integer.parseInt(count.group(1)) != total) {
            throw new IllegalArgumentException("Conflicting VTOP OD totals");
        }

        List<OfficialOdSummary.Entry> entries = new ArrayList<>();
        boolean recognized = false;
        for (Element table : details.select("table")) {
            Map<String, Integer> headers = new HashMap<>();
            for (Element row : table.select("tr")) {
                if (row.closest("table") != table) continue;
                Elements cells = cells(row);
                Map<String, Integer> candidate = new HashMap<>();
                for (int i = 0; i < cells.size(); i++) candidate.put(cells.get(i).text().trim().toLowerCase(Locale.US), i);
                if (candidate.keySet().containsAll(java.util.Arrays.asList("type", "reason", "basis", "date", "time", "remarks"))) {
                    headers = candidate; recognized = true; continue;
                }
                if (headers.isEmpty()) continue;
                int maximum = java.util.Collections.max(headers.values());
                if (cells.size() <= maximum) continue;
                entries.add(new OfficialOdSummary.Entry(value(cells, headers, "type"), value(cells, headers, "reason"),
                        value(cells, headers, "basis"), value(cells, headers, "date"), value(cells, headers, "time"),
                        value(cells, headers, "remarks")));
            }
            if (recognized) break;
        }
        if (total > 0 && (!recognized || entries.isEmpty())) throw new IllegalArgumentException("OD details table is unavailable");
        String explanation = "";
        for (Element heading : details.select("h1,h2,h3,h4,h5,h6")) {
            if (heading.text().toLowerCase(Locale.US).contains("od count")) { explanation = heading.text(); break; }
        }
        return new OfficialOdSummary(total, explanation, fetchedAtMillis, entries);
    }

    private static Elements cells(Element row) {
        Elements result = new Elements();
        for (Element cell : row.children()) if (cell.tagName().equals("td") || cell.tagName().equals("th")) result.add(cell);
        return result;
    }
    private static String value(Elements cells, Map<String, Integer> headers, String name) {
        return cells.get(headers.get(name)).text().trim();
    }
}
