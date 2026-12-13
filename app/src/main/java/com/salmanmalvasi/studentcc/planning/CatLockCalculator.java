package com.salmanmalvasi.studentcc.planning;

import com.salmanmalvasi.studentcc.models.CalendarEvent;

import java.text.ParseException;
import java.text.SimpleDateFormat;
import java.util.Calendar;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * Pure-Java calculator for VIT CAT attendance lock windows.
 *
 * <p>At VIT, attendance for CAT-1 / CAT-2 locks on the Wednesday strictly before
 * the CAT start date (for example, if CAT starts on Saturday, attendance locks
 * on the preceding Wednesday).</p>
 */
public final class CatLockCalculator {

    private static final Pattern EXAM_LOCK_EVENT_PATTERN = Pattern.compile(
            "(?i)\\b(CAT\\s*[-–]?\\s*(I{1,2}|[12])|CONTINUOUS\\s+ASSESSMENT\\s+TEST|FAT|FINAL\\s+ASSESSMENT\\s+TEST)\\b");

    private CatLockCalculator() {
    }

    public static final class CatDateInfo {
        public final Calendar catStart;
        public final String label;

        public CatDateInfo(Calendar catStart, String label) {
            this.catStart = catStart;
            this.label = label;
        }
    }

    /**
     * At VIT, students with CGPA >= 9.0 are exempted from the 75% minimum attendance requirement.
     */
    public static boolean isCgpaExempt(float cgpa) {
        return cgpa >= 9.0f;
    }

    /**
     * Scans synced Academic Calendar events to find the earliest upcoming CAT start date.
     */
    public static CatDateInfo findNextCatFromCalendar(List<CalendarEvent> events, Calendar now) {
        if (events == null || events.isEmpty()) {
            return null;
        }
        Calendar todayStart = (Calendar) (now != null ? now.clone() : Calendar.getInstance());
        normalizeToStartOfDay(todayStart);

        Calendar earliest = null;
        String earliestLabel = "CAT";

        for (CalendarEvent ev : events) {
            if (ev == null || ev.text == null || ev.month == null || ev.date <= 0) {
                continue;
            }
            String text = ev.text.trim();
            if (!EXAM_LOCK_EVENT_PATTERN.matcher(text).find()) {
                continue;
            }
            Calendar parsed = parseCalendarEventDate(ev.month, ev.date);
            if (parsed == null || parsed.before(todayStart)) {
                continue;
            }
            if (earliest == null || parsed.before(earliest)) {
                earliest = parsed;
                String compact = text.toUpperCase(Locale.US).replaceAll("[\\s\\-–]+", "");
                if (compact.contains("CATII") || compact.contains("CAT2")) {
                    earliestLabel = "CAT-II";
                } else if (compact.contains("CATI") || compact.contains("CAT1")) {
                    earliestLabel = "CAT-I";
                } else if (compact.contains("FAT") || compact.contains("FINALASSESSMENT")) {
                    earliestLabel = "FAT";
                } else {
                    earliestLabel = "CAT";
                }
            }
        }
        return earliest != null ? new CatDateInfo(earliest, earliestLabel) : null;
    }

    static Calendar parseCalendarEventDate(String monthYear, int dayOfMonth) {
        if (monthYear == null || monthYear.trim().isEmpty() || dayOfMonth < 1 || dayOfMonth > 31) {
            return null;
        }
        String cleaned = monthYear.trim().replaceAll("\\s+", " ");
        String[] patterns = {"MMMM yyyy", "MMM yyyy", "MMMM-yyyy", "MMM-yyyy"};
        for (String p : patterns) {
            try {
                SimpleDateFormat fmt = new SimpleDateFormat(p, Locale.US);
                fmt.setLenient(false);
                Date d = fmt.parse(cleaned);
                if (d != null) {
                    Calendar cal = Calendar.getInstance();
                    cal.setTime(d);
                    cal.set(Calendar.DAY_OF_MONTH, dayOfMonth);
                    normalizeToStartOfDay(cal);
                    return cal;
                }
            } catch (ParseException ignored) {
            }
        }
        return null;
    }

    public static final class CourseCatBudget {
        public final int classesTillLock;
        public final int canMissTillLock;
        public final int mustAttendTillLock;
        public final double projectedMaxPercent;
        public final boolean canReachTarget;

        public CourseCatBudget(int classesTillLock,
                               int canMissTillLock,
                               int mustAttendTillLock,
                               double projectedMaxPercent,
                               boolean canReachTarget) {
            this.classesTillLock = classesTillLock;
            this.canMissTillLock = canMissTillLock;
            this.mustAttendTillLock = mustAttendTillLock;
            this.projectedMaxPercent = projectedMaxPercent;
            this.canReachTarget = canReachTarget;
        }
    }

    /**
     * Returns the Wednesday strictly before {@code catStart} (at 23:59:59 local time).
     */
    public static Calendar computeLockDate(Calendar catStart) {
        Calendar lock = (Calendar) catStart.clone();
        normalizeToStartOfDay(lock);
        // Step back at least 1 day so even if CAT starts on a Wednesday, we get the previous Wednesday.
        lock.add(Calendar.DAY_OF_YEAR, -1);
        while (lock.get(Calendar.DAY_OF_WEEK) != Calendar.WEDNESDAY) {
            lock.add(Calendar.DAY_OF_YEAR, -1);
        }
        return lock;
    }

    /**
     * Counts scheduled class units from {@code startDay} (inclusive) through {@code lockDay} (inclusive)
     * given a map of {@code Calendar.DAY_OF_WEEK -> unitsPerDay}.
     */
    public static int countClassesBetween(Calendar startDay, Calendar lockDay, Map<Integer, Integer> unitsByWeekday) {
        if (startDay == null || lockDay == null || unitsByWeekday == null || unitsByWeekday.isEmpty()) {
            return 0;
        }
        Calendar cursor = (Calendar) startDay.clone();
        normalizeToStartOfDay(cursor);
        Calendar end = (Calendar) lockDay.clone();
        normalizeToStartOfDay(end);

        if (cursor.after(end)) {
            return 0;
        }

        int totalUnits = 0;
        while (!cursor.after(end)) {
            Integer units = unitsByWeekday.get(cursor.get(Calendar.DAY_OF_WEEK));
            if (units != null && units > 0) {
                totalUnits += units;
            }
            cursor.add(Calendar.DAY_OF_YEAR, 1);
        }
        return totalUnits;
    }

    /**
     * Calculates how many of the remaining {@code classesTillLock} can be missed while
     * finishing at or above {@code targetPercent} (typically 75.0) at CAT lock.
     */
    public static CourseCatBudget calculateCourseBudget(
            int attended,
            int total,
            int classesTillLock,
            double targetPercent) {
        int safeAttended = Math.max(0, attended);
        int safeTotal = Math.max(safeAttended, total);
        int safeRemaining = Math.max(0, classesTillLock);

        int projectedTotal = safeTotal + safeRemaining;
        if (projectedTotal == 0) {
            return new CourseCatBudget(0, 0, 0, 100.0, true);
        }

        int maxAttended = safeAttended + safeRemaining;
        double projectedMaxPercent = (maxAttended * 100.0) / projectedTotal;

        // Minimum attended classes required at lock to be >= targetPercent
        int minRequiredAttended = (int) Math.ceil((targetPercent / 100.0) * projectedTotal - 1e-9);

        if (maxAttended < minRequiredAttended) {
            return new CourseCatBudget(safeRemaining, 0, safeRemaining, projectedMaxPercent, false);
        }

        int canMiss = Math.min(safeRemaining, Math.max(0, maxAttended - minRequiredAttended));
        int mustAttend = Math.max(0, safeRemaining - canMiss);
        return new CourseCatBudget(safeRemaining, canMiss, mustAttend, projectedMaxPercent, true);
    }

    public static int daysBetween(Calendar startDay, Calendar endDay) {
        Calendar a = (Calendar) startDay.clone();
        Calendar b = (Calendar) endDay.clone();
        normalizeToStartOfDay(a);
        normalizeToStartOfDay(b);
        long diffMs = b.getTimeInMillis() - a.getTimeInMillis();
        return (int) Math.round(diffMs / (24.0 * 60 * 60 * 1000));
    }

    private static void normalizeToStartOfDay(Calendar cal) {
        cal.set(Calendar.HOUR_OF_DAY, 0);
        cal.set(Calendar.MINUTE, 0);
        cal.set(Calendar.SECOND, 0);
        cal.set(Calendar.MILLISECOND, 0);
    }
}
