package com.salmanmalvasi.studentcc.planning;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.Calendar;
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
}
