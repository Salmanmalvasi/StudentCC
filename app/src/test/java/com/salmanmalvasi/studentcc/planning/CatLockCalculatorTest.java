package com.salmanmalvasi.studentcc.planning;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

import com.salmanmalvasi.studentcc.models.Attendance;
import com.salmanmalvasi.studentcc.models.CalendarEvent;
import com.salmanmalvasi.studentcc.models.Course;
import com.salmanmalvasi.studentcc.models.Slot;
import com.salmanmalvasi.studentcc.models.Timetable;

import org.junit.Test;

import java.time.LocalDate;
import java.util.Arrays;
import java.util.Calendar;
import java.util.Collections;
import java.util.HashMap;
import java.util.Map;

public class CatLockCalculatorTest {

    @Test
    public void computeLockDate_saturdayCatLocksOnPrecedingWednesday() {
        Calendar sat = Calendar.getInstance();
        sat.set(2026, Calendar.DECEMBER, 19, 9, 0, 0); // Saturday Dec 19, 2026

        Calendar lock = CatLockCalculator.computeLockDate(sat);
        assertEquals(Calendar.WEDNESDAY, lock.get(Calendar.DAY_OF_WEEK));
        assertEquals(16, lock.get(Calendar.DAY_OF_MONTH));
        assertEquals(Calendar.DECEMBER, lock.get(Calendar.MONTH));
    }

    @Test
    public void computeLockDate_mondayCatLocksOnPreviousWednesday() {
        Calendar mon = Calendar.getInstance();
        mon.set(2026, Calendar.DECEMBER, 21, 9, 0, 0); // Monday Dec 21, 2026

        Calendar lock = CatLockCalculator.computeLockDate(mon);
        assertEquals(Calendar.WEDNESDAY, lock.get(Calendar.DAY_OF_WEEK));
        assertEquals(16, lock.get(Calendar.DAY_OF_MONTH));
    }

    @Test
    public void computeLockDate_wednesdayCatLocksOnPreviousWednesday() {
        Calendar wed = Calendar.getInstance();
        wed.set(2026, Calendar.DECEMBER, 16, 9, 0, 0); // Wednesday Dec 16, 2026

        Calendar lock = CatLockCalculator.computeLockDate(wed);
        assertEquals(Calendar.WEDNESDAY, lock.get(Calendar.DAY_OF_WEEK));
        assertEquals(9, lock.get(Calendar.DAY_OF_MONTH));
    }

    @Test
    public void countClassesBetween_countsScheduledWeekdaysInclusively() {
        Calendar start = Calendar.getInstance();
        start.set(2026, Calendar.DECEMBER, 14, 0, 0, 0); // Monday
        Calendar lock = Calendar.getInstance();
        lock.set(2026, Calendar.DECEMBER, 16, 0, 0, 0); // Wednesday

        Map<Integer, Integer> schedule = new HashMap<>();
        schedule.put(Calendar.MONDAY, 1);
        schedule.put(Calendar.WEDNESDAY, 2);
        schedule.put(Calendar.FRIDAY, 1);

        assertEquals(3, CatLockCalculator.countClassesBetween(start, lock, schedule));
    }

    @Test
    public void calculateCourseBudget_computesCanMissAndMustAttend() {
        // 18/20 attended (90%), 4 classes till lock, target 75%
        // Projected total = 24 -> minRequired = ceil(0.75 * 24) = 18
        // Max attended = 22 -> canMiss = min(4, 22 - 18) = 4, mustAttend = 0
        CatLockCalculator.CourseCatBudget budget =
                CatLockCalculator.calculateCourseBudget(18, 20, 4, 75.0);
        assertTrue(budget.canReachTarget);
        assertEquals(4, budget.classesTillLock);
        assertEquals(4, budget.canMissTillLock);
        assertEquals(0, budget.mustAttendTillLock);
    }

    @Test
    public void calculateCourseBudget_handlesUnreachableTarget() {
        // 10/20 attended (50%), 4 classes till lock, target 75%
        // Projected total = 24 -> max attended = 14 (58.3%) < 18
        CatLockCalculator.CourseCatBudget budget =
                CatLockCalculator.calculateCourseBudget(10, 20, 4, 75.0);
        assertFalse(budget.canReachTarget);
        assertEquals(0, budget.canMissTillLock);
        assertEquals(4, budget.mustAttendTillLock);
    }

    @Test
    public void isCgpaExempt_trueForNineAndAbove() {
        assertTrue(CatLockCalculator.isCgpaExempt(9.0f));
        assertTrue(CatLockCalculator.isCgpaExempt(9.45f));
        assertFalse(CatLockCalculator.isCgpaExempt(8.99f));
    }

    @Test
    public void findNextCatFromCalendar_detectsUpcomingCatStart() {
        Calendar now = Calendar.getInstance();
        now.set(2026, Calendar.DECEMBER, 13, 0, 0, 0);

        java.util.List<com.salmanmalvasi.studentcc.models.CalendarEvent> events = new java.util.ArrayList<>();
        events.add(new com.salmanmalvasi.studentcc.models.CalendarEvent("DECEMBER 2026", 19, "CAT - I Starts", "Other", "", ""));
        events.add(new com.salmanmalvasi.studentcc.models.CalendarEvent("JANUARY 2027", 23, "CAT - II", "Other", "", ""));

        CatLockCalculator.CatDateInfo info = CatLockCalculator.findNextCatFromCalendar(events, now);
        assertEquals("CAT-I", info.label);
        assertEquals(19, info.catStart.get(Calendar.DAY_OF_MONTH));
    }

    @Test
    public void findNextCatFromCalendar_transitionsCat1ToCat2ToFatAndStopsAfterFat() {
        java.util.List<com.salmanmalvasi.studentcc.models.CalendarEvent> events = new java.util.ArrayList<>();
        events.add(new com.salmanmalvasi.studentcc.models.CalendarEvent("FEBRUARY 2026", 14, "CAT - I", "Other", "", ""));
        events.add(new com.salmanmalvasi.studentcc.models.CalendarEvent("MARCH 2026", 21, "CAT - II", "Other", "", ""));
        events.add(new com.salmanmalvasi.studentcc.models.CalendarEvent("APRIL 2026", 25, "FAT - Theory", "Other", "", ""));

        Calendar afterCat1 = Calendar.getInstance();
        afterCat1.set(2026, Calendar.FEBRUARY, 20, 0, 0, 0);
        CatLockCalculator.CatDateInfo next1 = CatLockCalculator.findNextCatFromCalendar(events, afterCat1);
        assertEquals("CAT-II", next1.label);

        Calendar afterCat2 = Calendar.getInstance();
        afterCat2.set(2026, Calendar.MARCH, 28, 0, 0, 0);
        CatLockCalculator.CatDateInfo next2 = CatLockCalculator.findNextCatFromCalendar(events, afterCat2);
        assertEquals("FAT", next2.label);

        Calendar afterFat = Calendar.getInstance();
        afterFat.set(2026, Calendar.MAY, 1, 0, 0, 0);
        assertEquals(null, CatLockCalculator.findNextCatFromCalendar(events, afterFat));
    }

    @Test
    public void resolveEffectiveStartDate_clampsPastToTodayAndKeepsFuture() {
        LocalDate today = LocalDate.of(2026, 12, 17);
        assertEquals(today, CatLockCalculator.resolveEffectiveStartDate(LocalDate.of(2026, 12, 14), today));
        assertEquals(today, CatLockCalculator.resolveEffectiveStartDate(today, today));
        assertEquals(today, CatLockCalculator.resolveEffectiveStartDate(null, today));
        LocalDate future = LocalDate.of(2026, 12, 21);
        assertEquals(future, CatLockCalculator.resolveEffectiveStartDate(future, today));
    }

    @Test
    public void findNextCatFromCalendar_multiDayExamKeepsStartDateAndAdvancesAfterBlock() {
        java.util.List<CalendarEvent> events = new java.util.ArrayList<>();
        events.add(new CalendarEvent("FEBRUARY 2026", 14, "CAT - I", "Other", "", ""));
        events.add(new CalendarEvent("FEBRUARY 2026", 16, "CAT - I", "Other", "", ""));
        events.add(new CalendarEvent("FEBRUARY 2026", 18, "CAT - I", "Other", "", ""));
        events.add(new CalendarEvent("FEBRUARY 2026", 19, "CAT - I", "Other", "", ""));
        events.add(new CalendarEvent("MARCH 2026", 21, "CAT - II", "Other", "", ""));

        // Mid-CAT-I (Feb 18) should still anchor CAT-I start at Feb 14 (lock Feb 11 -> 0 left)
        CatLockCalculator.CatDateInfo midCat1 = CatLockCalculator.resolveNextCat(
                0L, events, Collections.emptyList(), LocalDate.of(2026, 2, 18));
        assertNotNull(midCat1);
        assertEquals("CAT-I", midCat1.label);
        assertEquals(LocalDate.of(2026, 2, 14), CatLockCalculator.toLocalDate(midCat1.catStart));
        assertEquals(LocalDate.of(2026, 2, 11),
                CatLockCalculator.computeLockLocalDate(CatLockCalculator.toLocalDate(midCat1.catStart)));

        // After CAT-I block finishes (Feb 20), transitions to CAT-II
        CatLockCalculator.CatDateInfo afterCat1 = CatLockCalculator.resolveNextCat(
                0L, events, Collections.emptyList(), LocalDate.of(2026, 2, 20));
        assertNotNull(afterCat1);
        assertEquals("CAT-II", afterCat1.label);
        assertEquals(LocalDate.of(2026, 3, 21), CatLockCalculator.toLocalDate(afterCat1.catStart));
    }

    @Test
    public void countRemainingClasses_fromViewedDateAndRemainingTimeNow() {
        // Course meets Mon, Wed, Fri at 09:00-09:50; CAT-I starts Sat Dec 26 -> lock Wed Dec 23.
        Course c = new Course();
        c.id = 1;
        c.code = "CSE1001";
        c.title = "Algorithms";
        c.type = "theory";
        c.vtopClassId = "CLS1";
        c.semesterId = "CH2026271";

        Slot s = new Slot();
        s.id = 10;
        s.courseId = 1;
        s.slot = "A1";

        Attendance att = new Attendance();
        att.courseId = 1;
        att.attended = 15;
        att.total = 20;

        Timetable mon = new Timetable();
        mon.monday = 10;
        mon.startTime = "09:00";
        mon.endTime = "09:50";

        Timetable wed = new Timetable();
        wed.wednesday = 10;
        wed.startTime = "09:00";
        wed.endTime = "09:50";

        Timetable fri = new Timetable();
        fri.friday = 10;
        fri.startTime = "09:00";
        fri.endTime = "09:50";

        // Dec 16 (Wed) is a holiday to verify holiday exclusion
        CalendarEvent holiday = new CalendarEvent("DECEMBER 2026", 16, "Holiday", "Holiday", "", "");
        CalendarEvent cat1 = new CalendarEvent("DECEMBER 2026", 26, "CAT - I", "Other", "", "");

        AcademicSnapshot.Raw raw = new AcademicSnapshot.Raw(
                Collections.singletonList(c),
                Collections.singletonList(s),
                Arrays.asList(mon, wed, fri),
                Collections.singletonList(att),
                Collections.emptyList(),
                Arrays.asList(holiday, cat1),
                Collections.emptyList());

        LocalDate lockDate = CatLockCalculator.computeLockLocalDate(LocalDate.of(2026, 12, 26));
        assertEquals(LocalDate.of(2026, 12, 23), lockDate);

        // Today = Mon Dec 14 at 08:00 (BEFORE 09:00 class): Mon 14, Fri 18, Mon 21, Wed 23 = 4 classes (Wed 16 holiday excluded)
        long morningMs = LocalDate.of(2026, 12, 14).atTime(8, 0)
                .atZone(AcademicSnapshot.CAMPUS_ZONE).toInstant().toEpochMilli();
        AcademicSnapshot morningSnap = new AcademicSnapshot("22BCE0001", "CH2026271", morningMs, morningMs, true, false, raw);
        ScheduleRepository morningSched = new ScheduleRepository(morningSnap, new ScheduleRepository.Overrides());
        String key = morningSnap.byCourseId.get(1).key;

        assertEquals(4, CatLockCalculator.countRemainingClassesForComponent(
                morningSched, key, LocalDate.of(2026, 12, 14), lockDate));

        // Today = Mon Dec 14 at 10:00 (AFTER 09:00 class started): Fri 18, Mon 21, Wed 23 = 3 classes remaining NOW
        long middayMs = LocalDate.of(2026, 12, 14).atTime(10, 0)
                .atZone(AcademicSnapshot.CAMPUS_ZONE).toInstant().toEpochMilli();
        AcademicSnapshot middaySnap = new AcademicSnapshot("22BCE0001", "CH2026271", middayMs, middayMs, true, false, raw);
        ScheduleRepository middaySched = new ScheduleRepository(middaySnap, new ScheduleRepository.Overrides());

        assertEquals(3, CatLockCalculator.countRemainingClassesForComponent(
                middaySched, key, LocalDate.of(2026, 12, 14), lockDate));
        // Viewing a past date (Sun Dec 13) clamps to today -> still 3 remaining now
        assertEquals(3, CatLockCalculator.countRemainingClassesForComponent(
                middaySched, key, LocalDate.of(2026, 12, 13), lockDate));

        // Viewing future date Mon Dec 21 -> only Mon 21 + Wed 23 = 2 remaining from viewed date
        int fromMon21 = CatLockCalculator.countRemainingClassesForComponent(
                morningSched, key, LocalDate.of(2026, 12, 21), lockDate);
        assertEquals(2, fromMon21);

        // Budget recalculated according to remaining classes from viewed date:
        // From Mon 14 morning (4 left): 15/20 + 4 -> total 24, minReq 18, maxAtt 19 -> canMiss 1
        CatLockCalculator.CourseCatBudget budgetMon14 =
                CatLockCalculator.calculateCourseBudget(15, 20, 4, 75.0);
        assertEquals(1, budgetMon14.canMissTillLock);

        // From Mon 21 (2 left): 15/20 + 2 -> total 22, minReq 17, maxAtt 17 -> canMiss 0
        CatLockCalculator.CourseCatBudget budgetMon21 =
                CatLockCalculator.calculateCourseBudget(15, 20, fromMon21, 75.0);
        assertEquals(2, budgetMon21.classesTillLock);
        assertEquals(0, budgetMon21.canMissTillLock);

        // Viewing lock day Wed Dec 23 -> 1 class remaining
        assertEquals(1, CatLockCalculator.countRemainingClassesForComponent(
                morningSched, key, LocalDate.of(2026, 12, 23), lockDate));

        // Viewing after lock day Thu Dec 24 -> 0 classes remaining
        assertEquals(0, CatLockCalculator.countRemainingClassesForComponent(
                morningSched, key, LocalDate.of(2026, 12, 24), lockDate));
    }

    @Test
    public void formatBudgetSummary_formatsReachableUnreachableAndFutureDateTag() {
        CatLockCalculator.CourseCatBudget reachable =
                CatLockCalculator.calculateCourseBudget(15, 20, 4, 75.0);
        assertEquals("CAT-I lock: 4 left, can miss 1",
                CatLockCalculator.formatBudgetSummary("CAT-I", reachable));
        assertEquals("CAT-I lock (from Dec 21): 4 left, can miss 1",
                CatLockCalculator.formatBudgetSummaryForDate(
                        "CAT-I", reachable, LocalDate.of(2026, 12, 21), LocalDate.of(2026, 12, 14)));

        CatLockCalculator.CourseCatBudget unreachable =
                CatLockCalculator.calculateCourseBudget(10, 20, 4, 75.0);
        assertEquals("CAT-I lock: 4 left, can miss 0 (max 58%)",
                CatLockCalculator.formatBudgetSummary("CAT-I", unreachable));
    }
}
