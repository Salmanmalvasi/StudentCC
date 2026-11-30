package com.salmanmalvasi.studentcc.sync;

import com.salmanmalvasi.studentcc.models.Attendance;
import com.salmanmalvasi.studentcc.models.AttendanceRecord;
import com.salmanmalvasi.studentcc.models.Course;
import com.salmanmalvasi.studentcc.models.Slot;
import org.jsoup.Jsoup;
import org.jsoup.nodes.Document;
import org.jsoup.nodes.Element;
import org.jsoup.select.Elements;
import java.text.ParsePosition;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Attendance tables observed on VTOP in November 2026, plus the previous portal layout. */
final class VTOPAttendanceParser {
    private static final Pattern HANDLER = Pattern.compile(
            "(?:callStudentAttendanceDetailDisplay|processViewAttendanceDetail)\\s*\\(([^)]*)\\)");
    private static final Pattern ARGUMENT = Pattern.compile("(['\"])(.*?)\\1");
    private static final Pattern COURSE_CODE = Pattern.compile("\\b[A-Z]{2,}\\d{3,}[A-Z]?\\b");

    private static Document document(String html) {
        return Jsoup.parse(html == null ? "" : html.replace("\\u003C", "<").replace("\\u003E", ">")
                .replace("\\u003c", "<").replace("\\u003e", ">").replace("\\r", "\r")
                .replace("\\n", "\n").replace("\\\"", "\"").replace("\\\\", "\\"));
    }

    private static Elements cells(Element row) {
        Elements result = new Elements();
        for (Element child : row.children()) {
            if (child.tagName().equals("td") || child.tagName().equals("th")) result.add(child);
        }
        return result;
    }

    private static Map<String, Integer> headings(Element table) {
        Map<String, Integer> result = new HashMap<>();
        for (Element row : table.select("tr")) {
            if (row.closest("table") != table) continue;
            Elements cells = cells(row);
            Map<String, Integer> candidate = new HashMap<>();
            for (int i = 0; i < cells.size(); i++) {
                String heading = cells.get(i).text().toLowerCase(Locale.US).replaceAll("\\s+", " ").trim();
                if (heading.equals("course detail") || heading.contains("course code")) candidate.put("code", i);
                else if (heading.contains("course title")) candidate.put("title", i);
                else if (heading.contains("course type")) candidate.put("type", i);
                else if (heading.equals("class detail")) candidate.put("class", i);
                else if (heading.equals("slot")) candidate.put("slot", i);
                else if (heading.contains("attended")) candidate.put("attended", i);
                else if (heading.contains("total classes") || heading.equals("total")) candidate.put("total", i);
                else if (heading.contains("percentage") || heading.equals("%")) candidate.put("percentage", i);
                else if (heading.equals("date") || heading.equals("attendance date")) candidate.put("date", i);
                else if (heading.equals("status") || heading.equals("attendance status")) candidate.put("status", i);
            }
            if (candidate.containsKey("code") || candidate.containsKey("date")) return candidate;
        }
        return result;
    }

    private static String text(Elements cells, Map<String, Integer> headings, String key, int fallback) {
        int index = headings.getOrDefault(key, fallback);
        return index >= 0 && index < cells.size() ? cells.get(index).text().trim() : "";
    }

    private static List<String> arguments(Element row) {
        List<String> args = new ArrayList<>();
        for (Element action : row.select("[onclick]")) {
            Matcher call = HANDLER.matcher(action.attr("onclick"));
            if (!call.find()) continue;
            Matcher argument = ARGUMENT.matcher(call.group(1));
            while (argument.find()) args.add(argument.group(2));
            if (args.size() == 2 || args.size() == 4) return args;
            args.clear();
        }
        return args;
    }

    private static String slot(Elements cells, Map<String, Integer> headings) {
        if (headings.containsKey("class")) {
            String[] parts = text(cells, headings, "class", -1).split("\\s+-\\s+", 3);
            return parts.length > 1 ? parts[1].trim() : "";
        }
        return text(cells, headings, "slot", 4);
    }

    private static String code(Elements cells, Map<String, Integer> headings) {
        String detail = text(cells, headings, "code", 1);
        Matcher match = COURSE_CODE.matcher(detail.toUpperCase(Locale.US));
        return match.find() ? match.group() : detail;
    }

    private static String type(Elements cells, Map<String, Integer> headings) {
        if (cells.isEmpty()) return "Theory";
        List<String> args = arguments(cells.first().parent());
        if (args.size() == 4) {
            String type = args.get(3);
            return type.equals("LO") || type.equals("ELA") || type.equals("LAB") ? "Lab" : "Theory";
        }
        String value = text(cells, headings, "type", headings.containsKey("class") ? -1 : 3);
        return value.toLowerCase(Locale.US).contains("lab") ? "Lab" : "Theory";
    }

    static VTOPHtmlParsers.AttendanceSummaryResult summary(String html, List<Course> courses, List<Slot> slots) {
        List<Attendance> attendance = new ArrayList<>();
        int attended = 0, total = 0;
        for (Element table : document(html).select("table")) {
            Map<String, Integer> headers = headings(table);
            if (!headers.containsKey("attended") || !headers.containsKey("total")) continue;
            for (Element row : table.select("tr")) {
                if (row.closest("table") != table) continue;
                Elements cells = cells(row);
                String present = text(cells, headers, "attended", -1);
                String conducted = text(cells, headers, "total", -1);
                if (!present.matches("\\d+") || !conducted.matches("\\d+")) continue;
                String slot = slot(cells, headers).split("\\+")[0].trim();
                Integer id = VTOPHtmlParsers.resolveCourseId(courses, slots, slot,
                        type(cells, headers).equals("Lab") ? Course.TYPE_LAB : Course.TYPE_THEORY, code(cells, headers));
                if (id == null) continue;
                try {
                    Attendance item = new Attendance();
                    item.attended = Integer.parseInt(present); item.total = Integer.parseInt(conducted);
                    if (item.attended > item.total) continue;
                    String percentage = text(cells, headers, "percentage", -1).replace("%", "").trim();
                    double pct = percentage.matches("\\d+(?:\\.\\d+)?") ? Double.parseDouble(percentage)
                            : item.total == 0 ? 0 : item.attended * 100.0 / item.total;
                    if (pct < 0 || pct > 100) continue;
                    item.id = attendance.size() + 1; item.courseId = id; item.percentage = (int) pct;
                    attendance.add(item); attended += item.attended; total += item.total;
                } catch (NumberFormatException ignored) { /* Retain cached values for invalid rows. */ }
            }
            if (!attendance.isEmpty()) break;
        }
        float overall = total == 0 ? 0f : Math.round(attended * 10000.0 / total) / 100.0f;
        return new VTOPHtmlParsers.AttendanceSummaryResult(attendance, attended, total, overall);
    }

    static List<VTOPHtmlParsers.DetailedAttendanceLink> links(String html) {
        List<VTOPHtmlParsers.DetailedAttendanceLink> result = new ArrayList<>();
        for (Element table : document(html).select("table")) {
            Map<String, Integer> headers = headings(table);
            for (Element row : table.select("tr")) {
                if (row.closest("table") != table) continue;
                List<String> args = arguments(row);
                if (args.isEmpty()) continue;
                Elements cells = cells(row);
                if (cells.isEmpty()) continue;
                String slotName = slot(cells, headers);
                String firstSlot = slotName.split("\\+")[0].trim();
                String code = code(cells, headers);
                String title = text(cells, headers, "title", headers.containsKey("class") ? -1 : 2);
                if (args.size() == 4) {
                    String[] courseDetail = text(cells, headers, "code", -1).split("\\s+-\\s+", 3);
                    if (courseDetail.length > 1) title = courseDetail[1];
                    result.add(new VTOPHtmlParsers.DetailedAttendanceLink(code, title, type(cells, headers), firstSlot,
                            "", slotName, args.get(0), args.get(1), args.get(2), args.get(3)));
                } else {
                    result.add(new VTOPHtmlParsers.DetailedAttendanceLink(code, title, type(cells, headers), firstSlot,
                            args.get(0), args.get(1)));
                }
            }
        }
        return result;
    }

    static List<AttendanceRecord> records(String html, int courseId, String slotName) {
        List<AttendanceRecord> result = new ArrayList<>();
        for (Element table : document(html).select("table")) {
            Map<String, Integer> headers = headings(table);
            boolean legacy = headers.isEmpty();
            if (!legacy && (!headers.containsKey("date") || !headers.containsKey("status"))) continue;
            for (Element row : table.select("tr")) {
                if (row.closest("table") != table) continue;
                Elements cells = cells(row);
                if (cells.size() < 5) continue;
                String dateText = text(cells, headers, "date", 1);
                String status = text(cells, headers, "status", 4);
                Date date = date(dateText);
                if (date == null || status.isEmpty()) continue;
                AttendanceRecord record = new AttendanceRecord();
                record.courseId = courseId; record.dateString = dateText; record.date = date.getTime();
                record.status = status; record.remarks = slotName;
                record.session = slotName != null && slotName.toUpperCase(Locale.US).matches(".*L\\d+.*") ? "Lab" : "Class";
                result.add(record);
            }
            if (!result.isEmpty()) break;
        }
        return result;
    }

    private static Date date(String value) {
        for (String pattern : new String[] {"dd-MMM-yyyy", "dd-MM-yyyy", "dd/MM/yyyy", "yyyy-MM-dd"}) {
            SimpleDateFormat format = new SimpleDateFormat(pattern, Locale.ENGLISH); format.setLenient(false);
            ParsePosition position = new ParsePosition(0); Date parsed = format.parse(value, position);
            if (parsed != null && position.getIndex() == value.length()) return parsed;
        }
        return null;
    }
}
