package com.salmanmalvasi.studentcc.helpers;

import android.content.Context;
import android.util.Log;

import com.salmanmalvasi.studentcc.models.SkipRecommendation;
import com.salmanmalvasi.studentcc.planning.AcademicRepository;
import com.salmanmalvasi.studentcc.planning.AcademicSnapshot;
import com.salmanmalvasi.studentcc.planning.AttendanceEngine;
import com.salmanmalvasi.studentcc.planning.ScheduleOverrideRepository;
import com.salmanmalvasi.studentcc.planning.ScheduleRepository;

import java.time.DayOfWeek;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Date;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Skip Advisor Engine backed by AcademicSnapshot, ScheduleRepository, and AttendanceEngine.
 * Uses explicit course/component identities, keeps theory & lab separate, resolves dated
 * overrides/holidays/LID boundaries uniformly, and shares one unit rule with the calculator.
 */
public class SkipAdvisorEngine {

    private static final String TAG = "SkipAdvisorEngine";

    private double minOverallAttendance = 85.0;
    private double minCourseAttendance = 75.0;

    private final Context context;

    public SkipAdvisorEngine(Context context) {
        this.context = context.getApplicationContext();
    }

    public void setThresholds(float overallThreshold, float courseThreshold) {
        this.minOverallAttendance = overallThreshold;
        this.minCourseAttendance = courseThreshold;
    }

    public static boolean isLabSlot(String slot, String courseType) {
        return AcademicSnapshot.isLab(courseType, slot);
    }

    public static class SemesterProjection {
        public int estimatedDaysRemaining;
        public int totalClassesRemaining;
        public float maxAchievableOverall;
        public Map<String, CourseProjection> courseProjections = new LinkedHashMap<>();
        public Date estimatedSemesterEnd;
        public boolean hasKnownEnd;
        public boolean isEndPast;
        public boolean isFatLabWeek;
        public Date fatLabStartDate;

        public static class CourseProjection {
            public String componentKey;
            public int courseId;
            public String courseCode;
            public String courseTitle;
            public boolean isLab;
            public boolean isLocked;
            public int currentAttended;
            public int currentTotal;
            public int remainingClasses;
            public float currentAttendance;
            public float maxAchievableAttendance;
        }
    }

    private static Date toDate(LocalDate date) {
        return date == null ? null : Date.from(date.atStartOfDay(AcademicSnapshot.CAMPUS_ZONE).toInstant());
    }

    public SemesterProjection calculateSemesterEndProjection() {
        SemesterProjection projection = new SemesterProjection();
        try {
            AcademicSnapshot snapshot = new AcademicRepository(context).read();
            AcademicRepository.Scope scope = new AcademicRepository.Scope(snapshot.account, snapshot.semester);
            ScheduleRepository.Overrides overrides = new ScheduleOverrideRepository(context).read(scope);
            ScheduleRepository schedule = new ScheduleRepository(snapshot, overrides);

            projection.hasKnownEnd = schedule.hasKnownEnd();
            LocalDate today = snapshot.today();
            LocalDate teachingEnd = schedule.teachingEnd;

            if (teachingEnd != null) {
                projection.estimatedSemesterEnd = toDate(teachingEnd);
                projection.isEndPast = teachingEnd.isBefore(today);

                LocalDate fatLabCal = teachingEnd.minusDays(6);
                projection.fatLabStartDate = toDate(fatLabCal);
                projection.isFatLabWeek = !today.isBefore(fatLabCal) && !today.isAfter(teachingEnd);
            }

            List<ScheduleRepository.Session> remainingSessions = schedule.hasKnownEnd()
                    ? schedule.remaining()
                    : java.util.Collections.emptyList();

            java.util.Set<LocalDate> remainingDays = new java.util.HashSet<>();
            Map<String, Integer> remainingByComponent = new HashMap<>();
            int totalRemaining = 0;

            for (ScheduleRepository.Session s : remainingSessions) {
                remainingDays.add(s.date);
                remainingByComponent.put(s.componentKey,
                        remainingByComponent.getOrDefault(s.componentKey, 0) + s.units);
                totalRemaining += s.units;
            }

            projection.estimatedDaysRemaining = remainingDays.size();
            projection.totalClassesRemaining = totalRemaining;

            long sumAttended = 0;
            long sumTotal = 0;

            for (AcademicSnapshot.Component c : snapshot.components.values()) {
                if (!c.attendanceRequired) continue;
                int rem = schedule.hasKnownEnd() ? remainingByComponent.getOrDefault(c.key, 0) : 0;

                if (c.known()) {
                    sumAttended += c.attended;
                    sumTotal += c.total;
                }

                SemesterProjection.CourseProjection cp = new SemesterProjection.CourseProjection();
                cp.componentKey = c.key;
                cp.courseId = c.courseId;
                cp.courseCode = c.code.isEmpty() ? c.title : c.code;
                cp.courseTitle = c.label();
                cp.isLab = c.lab;
                cp.isLocked = c.lab && (projection.isFatLabWeek || (teachingEnd != null && projection.isEndPast));
                cp.currentAttended = c.attended != null ? c.attended : 0;
                cp.currentTotal = c.total != null ? c.total : 0;
                cp.currentAttendance = c.known() ? (float) AttendanceEngine.percentage(c.attended, c.total) : 0f;
                cp.remainingClasses = cp.isLocked ? 0 : rem;
                cp.maxAchievableAttendance = (c.known() && (cp.currentTotal + cp.remainingClasses) > 0)
                        ? (float) AttendanceEngine.percentage(
                                (long) cp.currentAttended + cp.remainingClasses,
                                (long) cp.currentTotal + cp.remainingClasses)
                        : (c.known() ? cp.currentAttendance : 0f);

                projection.courseProjections.put(c.key, cp);
            }

            projection.maxAchievableOverall = (sumTotal + totalRemaining) > 0
                    ? (float) AttendanceEngine.percentage(sumAttended + totalRemaining, sumTotal + totalRemaining)
                    : 0f;

        } catch (Exception e) {
            Log.e(TAG, "Error calculating semester-end projection", e);
        }
        return projection;
    }

    public static SemesterProjection.CourseProjection findCourseProjection(
            SemesterProjection proj, String courseCode, String courseTitle) {
        if (proj == null || proj.courseProjections == null) return null;
        if (proj.courseProjections.containsKey(courseCode)) {
            return proj.courseProjections.get(courseCode);
        }
        if (courseCode != null && !courseCode.trim().isEmpty()) {
            String cleanCode = courseCode.trim().toUpperCase(Locale.US);
            for (SemesterProjection.CourseProjection cp : proj.courseProjections.values()) {
                if (cp.courseCode != null && cp.courseCode.trim().equalsIgnoreCase(cleanCode)) {
                    return cp;
                }
            }
            String baseCode = cleanCode.replaceAll("[^A-Z0-9]", "");
            for (SemesterProjection.CourseProjection cp : proj.courseProjections.values()) {
                if (cp.courseCode == null) continue;
                String key = cp.courseCode.toUpperCase(Locale.US).replaceAll("[^A-Z0-9]", "");
                if (key.equals(baseCode) || baseCode.startsWith(key) || key.startsWith(baseCode)) {
                    return cp;
                }
            }
        }
        if (courseTitle != null && !courseTitle.trim().isEmpty()) {
            String cleanTitle = courseTitle.trim().toLowerCase(Locale.US);
            for (SemesterProjection.CourseProjection cp : proj.courseProjections.values()) {
                if (cp.courseTitle != null && cp.courseTitle.trim().toLowerCase(Locale.US).contains(cleanTitle)) {
                    return cp;
                }
            }
        }
        return null;
    }

    public int estimateTotalClassesRemainingInSemester() {
        return calculateSemesterEndProjection().totalClassesRemaining;
    }

    public List<SkipRecommendation> calculateRecommendations() {
        List<SkipRecommendation> recommendations = new ArrayList<>();
        try {
            AcademicSnapshot snapshot = new AcademicRepository(context).read();
            long overallAttended = 0;
            long overallTotal = 0;
            boolean hasAnyAttendance = false;
            for (AcademicSnapshot.Component c : snapshot.components.values()) {
                if (!c.attendanceRequired) continue;
                if (c.known()) {
                    overallAttended += c.attended;
                    overallTotal += c.total;
                    hasAnyAttendance = true;
                }
            }
            if (!hasAnyAttendance && snapshot.components.isEmpty()) {
                Log.w(TAG, "No attendance data available");
                return recommendations;
            }
            float currentOverall = overallTotal > 0 ? (float) AttendanceEngine.percentage(overallAttended, overallTotal) : 0f;

            AcademicRepository.Scope scope = new AcademicRepository.Scope(snapshot.account, snapshot.semester);
            ScheduleRepository.Overrides overrides = new ScheduleOverrideRepository(context).read(scope);
            ScheduleRepository schedule = new ScheduleRepository(snapshot, overrides);

            LocalDate today = snapshot.today();
            for (int dayOffset = 0; dayOffset < 7; dayOffset++) {
                LocalDate targetDate = today.plusDays(dayOffset);
                String dayName = targetDate.getDayOfWeek().name();
                String dayOfWeek = dayName.charAt(0) + dayName.substring(1).toLowerCase(Locale.ENGLISH);

                if (schedule.isHoliday(targetDate)) {
                    String holidayName = targetDate.getDayOfWeek() == DayOfWeek.SUNDAY
                            ? "Sunday Weekend"
                            : (schedule.teachingEnd != null && targetDate.isAfter(schedule.teachingEnd))
                                    ? "After Last Instructional Day"
                                    : holidayLabel(snapshot, targetDate);

                    SkipRecommendation holidayRec = new SkipRecommendation();
                    holidayRec.date = toDate(targetDate).getTime();
                    holidayRec.dayOfWeek = dayOfWeek;
                    holidayRec.currentOverall = currentOverall;
                    holidayRec.overallAfterSkip = currentOverall;
                    holidayRec.calculatedAt = System.currentTimeMillis();
                    holidayRec.isHoliday = true;
                    holidayRec.holidayName = holidayName;
                    holidayRec.canSkip = true;
                    holidayRec.hasClasses = false;
                    holidayRec.numClasses = 0;
                    recommendations.add(holidayRec);
                    continue;
                }

                List<ScheduleRepository.Session> daySessions = schedule.onDate(targetDate);
                if (daySessions.isEmpty()) continue;

                SkipRecommendation rec = new SkipRecommendation();
                rec.date = toDate(targetDate).getTime();
                rec.dayOfWeek = dayOfWeek;
                rec.currentOverall = currentOverall;
                rec.calculatedAt = System.currentTimeMillis();
                rec.hasClasses = true;
                rec.isLongWeekend = targetDate.getDayOfWeek() == DayOfWeek.FRIDAY;

                Map<String, Integer> unitsByComponent = new LinkedHashMap<>();
                int totalUnits = 0;
                boolean hasLab = false;

                for (ScheduleRepository.Session session : daySessions) {
                    AcademicSnapshot.Component comp = snapshot.components.get(session.componentKey);
                    if (comp == null) continue;

                    SkipRecommendation.ClassInfo info = new SkipRecommendation.ClassInfo();
                    info.courseCode = comp.code.isEmpty() ? comp.title : comp.code;
                    info.courseTitle = comp.title;
                    info.startTime = session.start.toString();
                    info.endTime = session.end.toString();
                    info.courseType = comp.lab ? "Lab" : comp.project ? "Project" : "Theory";
                    rec.classes.add(info);
                    if (comp.lab) hasLab = true;

                    unitsByComponent.put(comp.key,
                            unitsByComponent.getOrDefault(comp.key, 0) + session.units);
                    totalUnits += session.units;
                }

                rec.numClasses = totalUnits;
                rec.hasLabs = hasLab;

                boolean allSubjectsSafe = true;
                boolean anySubjectRisky = false;
                boolean allEvidenceKnown = snapshot.scopeVerified && overallTotal > 0;
                StringBuilder riskReasons = new StringBuilder();

                for (Map.Entry<String, Integer> entry : unitsByComponent.entrySet()) {
                    AcademicSnapshot.Component comp = snapshot.components.get(entry.getKey());
                    if (comp == null) {
                        allEvidenceKnown = false;
                        continue;
                    }
                    int unitsToSkip = entry.getValue();
                    String displayCode = (comp.code.isEmpty() ? comp.title : comp.code)
                            + (comp.lab ? " (Lab)" : "");

                    if (!comp.known()) {
                        allEvidenceKnown = false;
                        allSubjectsSafe = false;
                        riskReasons.append(displayCode).append(" attendance pending. ");
                        continue;
                    }

                    double beforePct = AttendanceEngine.percentage(comp.attended, comp.total);
                    long afterTotal = (long) comp.total + unitsToSkip;
                    double afterPct = AttendanceEngine.percentage(comp.attended, afterTotal);
                    boolean safe = AttendanceEngine.atLeast(comp.attended, afterTotal, minCourseAttendance);

                    SkipRecommendation.SubjectImpact impact = new SkipRecommendation.SubjectImpact();
                    impact.componentKey = comp.key;
                    impact.courseCode = displayCode;
                    impact.courseTitle = comp.label();
                    impact.currentAttendance = (float) beforePct;
                    impact.afterSkipAttendance = (float) afterPct;
                    impact.isSafe = safe;
                    rec.subjectImpacts.add(impact);

                    if (!safe) {
                        allSubjectsSafe = false;
                        riskReasons.append(displayCode).append(" -> ")
                                .append(String.format(Locale.ENGLISH, "%.2f%%", afterPct)).append(". ");
                    } else if (!AttendanceEngine.atLeast(comp.attended, afterTotal, minCourseAttendance + 2.0)) {
                        anySubjectRisky = true;
                        riskReasons.append(displayCode).append(" close (")
                                .append(String.format(Locale.ENGLISH, "%.2f%%", afterPct)).append("). ");
                    }
                }

                rec.overallAfterSkip = overallTotal > 0
                        ? (float) AttendanceEngine.percentage(overallAttended, overallTotal + totalUnits)
                        : 0f;

                boolean overallSafe = overallTotal > 0
                        && AttendanceEngine.atLeast(overallAttended, overallTotal + totalUnits, minOverallAttendance);

                rec.canSkip = allEvidenceKnown && allSubjectsSafe && overallSafe;
                rec.isRisky = anySubjectRisky && rec.canSkip;
                rec.riskReason = riskReasons.length() > 0 ? riskReasons.toString().trim() : null;
                recommendations.add(rec);
            }
        } catch (Exception e) {
            Log.e(TAG, "Error calculating recommendations", e);
        }
        return recommendations;
    }

    private static String holidayLabel(AcademicSnapshot snapshot, LocalDate date) {
        for (AcademicSnapshot.CalendarDay d : snapshot.calendar) {
            if (date.equals(d.date) && d.text != null && !d.text.isEmpty()) {
                return d.text;
            }
        }
        return "Non-instructional day";
    }

    public Map<String, Integer> calculateSkippableClasses() {
        Map<String, Integer> skippableMap = new LinkedHashMap<>();
        try {
            AcademicSnapshot snapshot = new AcademicRepository(context).read();
            for (AcademicSnapshot.Component c : snapshot.components.values()) {
                if (!c.attendanceRequired || !c.known()) continue;
                long maxSkip = AttendanceEngine.algebraicSkipCapacity(
                        c.attended, c.total, minCourseAttendance);
                String label = c.code.isEmpty() ? c.title : (c.lab ? c.code + " (Lab)" : c.code);
                skippableMap.put(label, (int) Math.min(Integer.MAX_VALUE, maxSkip));
            }
        } catch (Exception e) {
            Log.e(TAG, "Error calculating skippable classes", e);
        }
        return skippableMap;
    }
}
