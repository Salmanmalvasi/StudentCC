package com.salmanmalvasi.studentcc.planning;

import com.salmanmalvasi.studentcc.models.CalendarEvent;

import java.text.ParseException;
import java.text.SimpleDateFormat;
import java.time.DayOfWeek;
import java.time.Instant;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.Collections;
import java.util.Comparator;
import java.util.Date;
import java.util.HashMap;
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

    private static final DateTimeFormatter SHORT_DATE_FMT =
            DateTimeFormatter.ofPattern("MMM d", Locale.ENGLISH);

    private static final class ExamBlock {
        final LocalDate startDate;
        LocalDate endDate;
        final String label;

        ExamBlock(LocalDate date, String label) {
            this.startDate = date;
            this.endDate = date;
            this.label = label;
        }
    }

    /**
     * Resolves the effective start date for counting remaining classes toward CAT lock.
     * Uses the date the user is viewing, clamped to {@code today} so already-elapsed days are not recounted.
     */
    public static LocalDate resolveEffectiveStartDate(LocalDate viewedDate, LocalDate today) {
        LocalDate safeToday = today != null ? today : LocalDate.now(AcademicSnapshot.CAMPUS_ZONE);
        if (viewedDate == null || viewedDate.isBefore(safeToday)) {
            return safeToday;
        }
        return viewedDate;
    }

    public static Calendar toCalendar(LocalDate date) {
        Calendar cal = Calendar.getInstance();
        cal.set(Calendar.YEAR, date.getYear());
        cal.set(Calendar.MONTH, date.getMonthValue() - 1);
        cal.set(Calendar.DAY_OF_MONTH, date.getDayOfMonth());
        normalizeToStartOfDay(cal);
        return cal;
    }

    public static LocalDate toLocalDate(Calendar cal) {
        return LocalDate.of(
                cal.get(Calendar.YEAR),
                cal.get(Calendar.MONTH) + 1,
                cal.get(Calendar.DAY_OF_MONTH));
    }

    /**
     * Scans synced Academic Calendar events to find the earliest upcoming CAT/FAT start date
     * relative to {@code now}. Multi-day blocks for the same exam keep their first start date.
     */
    public static CatDateInfo findNextCatFromCalendar(List<CalendarEvent> events, Calendar now) {
        if (events == null || events.isEmpty()) {
            return null;
        }
        Calendar todayStart = (Calendar) (now != null ? now.clone() : Calendar.getInstance());
        normalizeToStartOfDay(todayStart);
        LocalDate refDate = toLocalDate(todayStart);

        List<ExamBlock> entries = new ArrayList<>();
        for (CalendarEvent ev : events) {
            if (ev == null || ev.text == null || ev.month == null || ev.date <= 0) {
                continue;
            }
            String text = ev.text.trim();
            if (!EXAM_LOCK_EVENT_PATTERN.matcher(text).find()) {
                continue;
            }
            Calendar parsed = parseCalendarEventDate(ev.month, ev.date);
            if (parsed == null) {
                continue;
            }
            entries.add(new ExamBlock(toLocalDate(parsed), classifyExamLabel(text)));
        }
        return pickNextExamBlock(entries, refDate);
    }

    /**
     * Resolves the next upcoming CAT/FAT exam relative to {@code referenceDate}, checking:
     * 1) custom user-set date (if not already past {@code referenceDate}),
     * 2) Academic Calendar events, and
     * 3) synced Exam schedule entries.
     */
    public static CatDateInfo resolveNextCat(
            long customDateMs,
            List<CalendarEvent> calendarEvents,
            List<AcademicSnapshot.ExamInfo> exams,
            LocalDate referenceDate) {
        LocalDate ref = referenceDate != null ? referenceDate : LocalDate.now(AcademicSnapshot.CAMPUS_ZONE);
        if (customDateMs > 0L) {
            LocalDate customDate = Instant.ofEpochMilli(customDateMs)
                    .atZone(AcademicSnapshot.CAMPUS_ZONE)
                    .toLocalDate();
            if (!customDate.isBefore(ref)) {
                return new CatDateInfo(toCalendar(customDate), "CAT");
            }
        }
        CatDateInfo fromCalendar = findNextCatFromCalendar(calendarEvents, toCalendar(ref));
        if (fromCalendar != null) {
            return fromCalendar;
        }
        if (exams != null && !exams.isEmpty()) {
            List<ExamBlock> examEntries = new ArrayList<>();
            for (AcademicSnapshot.ExamInfo ex : exams) {
                if (ex == null || ex.title == null || ex.title.isEmpty()) {
                    continue;
                }
                String up = ex.title.toUpperCase(Locale.US);
                if (up.contains("CAT") || up.contains("FAT")
                        || EXAM_LOCK_EVENT_PATTERN.matcher(ex.title).find()) {
                    examEntries.add(new ExamBlock(ex.date(), classifyExamLabel(ex.title)));
                }
            }
            return pickNextExamBlock(examEntries, ref);
        }
        return null;
    }

    private static CatDateInfo pickNextExamBlock(List<ExamBlock> entries, LocalDate refDate) {
        if (entries.isEmpty()) {
            return null;
        }
        entries.sort(Comparator.comparing((ExamBlock b) -> b.startDate));
        List<ExamBlock> merged = new ArrayList<>();
        for (ExamBlock entry : entries) {
            ExamBlock lastSame = null;
            for (int i = merged.size() - 1; i >= 0; i--) {
                ExamBlock candidate = merged.get(i);
                if (candidate.label.equals(entry.label)
                        && ChronoUnit.DAYS.between(candidate.endDate, entry.startDate) <= 14) {
                    lastSame = candidate;
                    break;
                }
            }
            if (lastSame != null) {
                if (entry.endDate.isAfter(lastSame.endDate)) {
                    lastSame.endDate = entry.endDate;
                }
            } else {
                merged.add(new ExamBlock(entry.startDate, entry.label));
            }
        }
        for (ExamBlock block : merged) {
            if (!block.endDate.isBefore(refDate)) {
                return new CatDateInfo(toCalendar(block.startDate), block.label);
            }
        }
        return null;
    }

    private static String classifyExamLabel(String text) {
        if (text == null) {
            return "CAT";
        }
        String compact = text.toUpperCase(Locale.US).replaceAll("[\\s\\-–]+", "");
        if (compact.contains("CATII") || compact.contains("CAT2")) {
            return "CAT-II";
        } else if (compact.contains("CATI") || compact.contains("CAT1")) {
            return "CAT-I";
        } else if (compact.contains("FAT") || compact.contains("FINALASSESSMENT")) {
            return "FAT";
        }
        return "CAT";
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
     * Returns the Wednesday strictly before {@code catStart} as a {@link LocalDate}.
     */
    public static LocalDate computeLockLocalDate(LocalDate catStart) {
        LocalDate lock = catStart.minusDays(1);
        while (lock.getDayOfWeek() != DayOfWeek.WEDNESDAY) {
            lock = lock.minusDays(1);
        }
        return lock;
    }

    /**
     * Counts remaining scheduled units per component from {@code viewedDate} (clamped to today)
     * through {@code lockDate} (inclusive), using the dated {@link ScheduleRepository} so
     * holidays, day-order overrides, posted attendance, and already-started classes on today
     * are respected.
     */
    public static Map<String, Integer> countRemainingClassesByComponent(
            ScheduleRepository schedule,
            LocalDate viewedDate,
            LocalDate lockDate) {
        if (schedule == null || lockDate == null) {
            return Collections.emptyMap();
        }
        LocalDate start = resolveEffectiveStartDate(viewedDate, schedule.snapshot.today());
        if (lockDate.isBefore(start)) {
            return Collections.emptyMap();
        }
        LocalDate end = ChronoUnit.DAYS.between(start, lockDate) > 366
                ? start.plusDays(366)
                : lockDate;
        Map<String, Integer> counts = new HashMap<>();
        for (ScheduleRepository.Session session : schedule.between(start, end)) {
            counts.put(session.componentKey,
                    counts.getOrDefault(session.componentKey, 0) + session.units);
        }
        return counts;
    }

    /**
     * Counts remaining scheduled units for one component from {@code viewedDate} (clamped to today)
     * through {@code lockDate} (inclusive).
     */
    public static int countRemainingClassesForComponent(
            ScheduleRepository schedule,
            String componentKey,
            LocalDate viewedDate,
            LocalDate lockDate) {
        if (componentKey == null || componentKey.isEmpty()) {
            return 0;
        }
        return countRemainingClassesByComponent(schedule, viewedDate, lockDate)
                .getOrDefault(componentKey, 0);
    }

    public static String formatBudgetSummary(String examLabel, CourseCatBudget budget) {
        return formatBudgetSummaryForDate(examLabel, budget, null, null);
    }

    public static String formatBudgetSummaryForDate(
            String examLabel,
            CourseCatBudget budget,
            LocalDate viewedDate,
            LocalDate today) {
        if (budget == null) {
            return "";
        }
        String prefix = (examLabel != null && !examLabel.trim().isEmpty())
                ? examLabel.trim() + " lock"
                : "CAT lock";
        String dateTag = "";
        if (viewedDate != null && today != null && viewedDate.isAfter(today)) {
            dateTag = " (from " + viewedDate.format(SHORT_DATE_FMT) + ")";
        }
        if (!budget.canReachTarget) {
            return String.format(Locale.ENGLISH,
                    "%s%s: %d left, can miss 0 (max %.0f%%)",
                    prefix, dateTag, budget.classesTillLock, budget.projectedMaxPercent);
        }
        return String.format(Locale.ENGLISH,
                "%s%s: %d left, can miss %d",
                prefix, dateTag, budget.classesTillLock, budget.canMissTillLock);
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
