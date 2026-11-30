package com.salmanmalvasi.studentcc.planning;

import static org.junit.Assert.*;

import com.salmanmalvasi.studentcc.models.*;
import io.reactivex.rxjava3.schedulers.TestScheduler;
import io.reactivex.rxjava3.subjects.PublishSubject;
import java.time.*;
import java.util.*;
import java.util.concurrent.TimeUnit;
import org.junit.Test;

public class AttendancePlanningTest {
  static final LocalDate TODAY = LocalDate.of(2026, 11, 25);
  static final long NOW =
      TODAY.atTime(8, 0).atZone(AcademicSnapshot.CAMPUS_ZONE).toInstant().toEpochMilli();

  static Course course(int id, String type) {
    Course c = new Course();
    c.id = id;
    c.code = "CSE1001";
    c.title = "Database Systems";
    c.type = type;
    c.vtopClassId = "CLASS" + id;
    c.semesterId = "CH2026271";
    return c;
  }

  static Slot slot(int id, int course, String label) {
    Slot s = new Slot();
    s.id = id;
    s.courseId = course;
    s.slot = label;
    return s;
  }

  static Attendance counts(int course, int a, int t) {
    Attendance r = new Attendance();
    r.courseId = course;
    r.attended = a;
    r.total = t;
    return r;
  }

  static Timetable period(int slot, int day, String start, String end) {
    Timetable p = new Timetable();
    p.startTime = start;
    p.endTime = end;
    switch (day) {
      case 0:
        p.sunday = slot;
        break;
      case 1:
        p.monday = slot;
        break;
      case 2:
        p.tuesday = slot;
        break;
      case 3:
        p.wednesday = slot;
        break;
      case 4:
        p.thursday = slot;
        break;
      case 5:
        p.friday = slot;
        break;
      case 6:
        p.saturday = slot;
    }
    return p;
  }

  static CalendarEvent event(LocalDate date, String text, String type) {
    return new CalendarEvent(
        date.format(java.time.format.DateTimeFormatter.ofPattern("MMMM uuuu", Locale.ENGLISH))
            .toUpperCase(Locale.ROOT),
        date.getDayOfMonth(),
        text,
        type,
        "",
        "Academic");
  }

  static AcademicSnapshot snapshot(
      List<Course> c,
      List<Slot> s,
      List<Timetable> p,
      List<Attendance> a,
      List<AttendanceRecord> r,
      List<CalendarEvent> e) {
    return new AcademicSnapshot(
        "owner", "CH2026271", NOW, NOW, true, false, new AcademicSnapshot.Raw(c, s, p, a, r, e));
  }

  static AcademicSnapshot one(int a, int t) {
    return snapshot(
        Arrays.asList(course(70, "theory")),
        Arrays.asList(slot(2, 70, "A1")),
        Arrays.asList(period(2, 3, "10:00", "10:50")),
        Arrays.asList(counts(70, a, t)),
        Collections.emptyList(),
        Arrays.asList(event(TODAY.plusDays(35), "Last Instructional Day", "Instructional Day")));
  }

  @Test
  public void initialSnapshotTriggerCannotBeStarvedByLaterInvalidations() {
    TestScheduler scheduler = new TestScheduler();
    PublishSubject<Integer> changes = PublishSubject.create();
    io.reactivex.rxjava3.observers.TestObserver<Integer> observer =
        AcademicRepository.immediateThenDebounced(changes, scheduler).test();

    changes.onNext(1);
    observer.assertValue(1);
    for (int value = 2; value <= 6; value++) {
      changes.onNext(value);
      scheduler.advanceTimeBy(20, TimeUnit.MILLISECONDS);
    }
    observer.assertValueCount(1);
    scheduler.advanceTimeBy(100, TimeUnit.MILLISECONDS);
    observer.assertValues(1, 6);
  }

  @Test
  public void preferenceClearAndScopeKeysInvalidateAcademicState() {
    assertTrue(AcademicRepository.isRelevantSettingKey(null));
    assertTrue(AcademicRepository.isRelevantSettingKey("semester"));
    assertTrue(AcademicRepository.isRelevantSettingKey("verified_username"));
    assertFalse(AcademicRepository.isRelevantSettingKey("todaysClassesCount"));
  }

  @Test
  public void academicReadRetriesUseCappedBackoff() {
    assertEquals(1, PlannerViewModel.retryDelaySeconds(1));
    assertEquals(2, PlannerViewModel.retryDelaySeconds(2));
    assertEquals(4, PlannerViewModel.retryDelaySeconds(3));
    assertEquals(16, PlannerViewModel.retryDelaySeconds(5));
    assertEquals(30, PlannerViewModel.retryDelaySeconds(6));
    assertEquals(30, PlannerViewModel.retryDelaySeconds(100));
  }

  @Test
  public void courseIdIsNeverInterpretedAsSlotId() {
    AcademicSnapshot s = one(80, 100);
    assertEquals(70, s.slots.get(2).courseId);
    assertEquals(70, s.components.values().iterator().next().courseId);
    ScheduleRepository schedule = new ScheduleRepository(s, new ScheduleRepository.Overrides());
    assertEquals(s.byCourseId.get(70).key, schedule.between(TODAY, TODAY).get(0).componentKey);
  }

  @Test
  public void sameCodeTheoryAndLabStaySeparate() {
    AcademicSnapshot s =
        snapshot(
            Arrays.asList(course(70, "theory"), course(71, "lab")),
            Arrays.asList(slot(2, 70, "A1"), slot(90, 71, "L1")),
            Arrays.asList(period(2, 3, "10:00", "10:50"), period(90, 3, "11:00", "11:50")),
            Arrays.asList(counts(70, 80, 100), counts(71, 7, 10)),
            Collections.emptyList(),
            Arrays.asList(event(TODAY.plusDays(7), "LID", "Instructional Day")));
    assertEquals(2, s.components.size());
    assertNotEquals(s.byCourseId.get(70).key, s.byCourseId.get(71).key);
    AttendanceEngine.Result r =
        AttendanceEngine.evaluate(
            s,
            new ScheduleRepository(s, new ScheduleRepository.Overrides()),
            new AttendancePolicy(75, 0),
            Collections.emptyList(),
            "");
    assertEquals(AttendanceEngine.Outcome.BELOW_TARGET, r.outcome);
  }

  @Test
  public void twoLabPeriodsHaveTwoUnitsNotFour() {
    AcademicSnapshot s =
        snapshot(
            Arrays.asList(course(71, "lab")),
            Arrays.asList(slot(2, 71, "L1"), slot(3, 71, "L2")),
            Arrays.asList(period(2, 3, "10:00", "10:50"), period(3, 3, "10:55", "11:45")),
            Arrays.asList(counts(71, 90, 100)),
            Collections.emptyList(),
            Arrays.asList(event(TODAY.plusDays(14), "LID", "Instructional Day")));
    List<ScheduleRepository.Session> sessions =
        new ScheduleRepository(s, new ScheduleRepository.Overrides()).between(TODAY, TODAY);
    assertEquals(1, sessions.size());
    assertEquals(2, sessions.get(0).units);
  }

  @Test
  public void aggregatedLabLabelsHaveExplicitUnits() {
    assertEquals(
        2, ScheduleRepository.periodUnits("L31+L32", LocalTime.of(10, 0), LocalTime.of(11, 50)));
    assertEquals(
        1, ScheduleRepository.periodUnits("L31", LocalTime.of(10, 0), LocalTime.of(11, 50)));
  }

  @Test
  public void duplicatePeriodsAreCountedOnce() {
    AcademicSnapshot s = one(90, 100);
    AcademicSnapshot.Raw raw =
        new AcademicSnapshot.Raw(
            Arrays.asList(course(70, "theory")),
            Arrays.asList(slot(2, 70, "A1")),
            Arrays.asList(period(2, 3, "10:00", "10:50"), period(2, 3, "10:00", "10:50")),
            Arrays.asList(counts(70, 90, 100)),
            Collections.emptyList(),
            Arrays.asList(event(TODAY.plusDays(7), "LID", "Instructional Day")));
    s = new AcademicSnapshot("owner", "CH2026271", NOW, NOW, true, false, raw);
    assertEquals(
        1,
        new ScheduleRepository(s, new ScheduleRepository.Overrides())
            .between(TODAY, TODAY)
            .get(0)
            .units);
  }

  @Test
  public void recoveryDoesNotDoubleCountSelectedRemainder() {
    List<Timetable> periods = new ArrayList<>();
    for (int i = 0; i < 5; i++) periods.add(period(2, 3, (10 + i) + ":00", (10 + i) + ":50"));
    AcademicSnapshot s =
        snapshot(
            Arrays.asList(course(70, "theory")),
            Arrays.asList(slot(2, 70, "A1")),
            periods,
            Arrays.asList(counts(70, 30, 40)),
            Collections.emptyList(),
            Arrays.asList(event(TODAY.plusDays(7), "Last Instructional Day", "Instructional Day")));
    ScheduleRepository schedule = new ScheduleRepository(s, new ScheduleRepository.Overrides());
    assertEquals(10, schedule.remainingUnits(null));
    AttendanceEngine.Result r =
        AttendanceEngine.evaluate(
            s,
            schedule,
            new AttendancePolicy(75, 0),
            Arrays.asList(schedule.remaining().get(0)),
            "");
    assertEquals(5, r.missedUnits);
    assertEquals(70, r.maxFinal, 0);
    assertEquals(70, r.impacts.get(0).maxFinal, 0);
  }

  @Test
  public void twoIndividuallyWithinTargetDaysCanFailTogether() {
    AcademicSnapshot s =
        snapshot(
            Arrays.asList(course(70, "theory")),
            Arrays.asList(slot(2, 70, "A1")),
            Arrays.asList(
                period(2, 3, "10:00", "10:50"),
                period(2, 3, "11:00", "11:50"),
                period(2, 3, "12:00", "12:50")),
            Arrays.asList(counts(70, 90, 100)),
            Collections.emptyList(),
            Arrays.asList(event(TODAY.plusDays(14), "LID", "Instructional Day")));
    ScheduleRepository schedule = new ScheduleRepository(s, new ScheduleRepository.Overrides());
    ScheduleRepository.Session first = schedule.remaining().get(0),
        second = schedule.remaining().get(1);
    AttendancePolicy p = new AttendancePolicy(75, 85);
    assertEquals(
        AttendanceEngine.Outcome.WITHIN_TARGET,
        AttendanceEngine.evaluate(s, schedule, p, Arrays.asList(first), "").outcome);
    assertEquals(
        AttendanceEngine.Outcome.BELOW_TARGET,
        AttendanceEngine.evaluate(s, schedule, p, Arrays.asList(first, second), "").outcome);
  }

  @Test
  public void repeatedSessionSelectionDoesNotDuplicateAbsence() {
    AcademicSnapshot s = one(90, 100);
    ScheduleRepository schedule = new ScheduleRepository(s, new ScheduleRepository.Overrides());
    ScheduleRepository.Session session = schedule.remaining().get(0);
    AttendanceEngine.Result r =
        AttendanceEngine.evaluate(
            s, schedule, new AttendancePolicy(75, 85), Arrays.asList(session, session), "");
    assertEquals(1, r.missedUnits);
    assertEquals(1, r.missedSessions);
  }

  @Test
  public void exactThresholdChecksPrecedeDisplayRounding() {
    assertFalse(AttendanceEngine.atLeast(7499, 10000, 75));
    assertTrue(AttendanceEngine.atLeast(7500, 10000, 75));
    assertEquals(4, AttendanceEngine.requiredAttendance(7499, 10000, 75));
  }

  @Test
  public void targetsZeroAndOneHundredHaveExplicitBehavior() {
    assertEquals(0, AttendanceEngine.requiredAttendance(0, 100, 0));
    assertEquals(-1, AttendanceEngine.requiredAttendance(99, 100, 100));
    assertEquals(0, AttendanceEngine.requiredAttendance(100, 100, 100));
    assertEquals(7, AttendanceEngine.skipCapacity(0, 100, 0, 7));
    assertEquals(0, AttendanceEngine.skipCapacity(100, 100, 100, 7));
  }

  @Test
  public void absenceCapacityIsBoundedByRealSchedule() {
    assertEquals(3, AttendanceEngine.skipCapacity(100, 100, 75, 3));
    assertEquals(-1, AttendanceEngine.skipCapacity(100, 100, 75, -1));
    assertEquals(0, AttendanceEngine.skipCapacity(100, 100, 75, 0));
  }

  @Test
  public void zeroTotalIsUnknown() {
    assertTrue(Double.isNaN(AttendanceEngine.percentage(0, 0)));
    AcademicSnapshot s = one(0, 0);
    assertEquals(
        AttendanceEngine.Outcome.UNKNOWN,
        AttendanceEngine.evaluate(
                s,
                new ScheduleRepository(s, new ScheduleRepository.Overrides()),
                AttendancePolicy.defaults(),
                Collections.emptyList(),
                "")
            .outcome);
  }

  @Test
  public void missingAttendanceIsUnknownRatherThanSafe() {
    AcademicSnapshot s =
        snapshot(
            Arrays.asList(course(70, "theory")),
            Arrays.asList(slot(2, 70, "A1")),
            Arrays.asList(period(2, 3, "10:00", "10:50")),
            Collections.emptyList(),
            Collections.emptyList(),
            Arrays.asList(event(TODAY.plusDays(7), "LID", "Instructional Day")));
    assertEquals(
        AttendanceEngine.Outcome.UNKNOWN,
        AttendanceEngine.evaluate(
                s,
                new ScheduleRepository(s, new ScheduleRepository.Overrides()),
                AttendancePolicy.defaults(),
                Collections.emptyList(),
                "")
            .outcome);
  }

  @Test
  public void staleUnverifiedAndSyncingSnapshotsBlockAssurances() {
    AcademicSnapshot original = one(100, 100);
    AcademicSnapshot.Raw raw =
        new AcademicSnapshot.Raw(
            Arrays.asList(course(70, "theory")),
            Arrays.asList(slot(2, 70, "A1")),
            Arrays.asList(period(2, 3, "10:00", "10:50")),
            Arrays.asList(counts(70, 100, 100)),
            Collections.emptyList(),
            Arrays.asList(event(TODAY.plusDays(7), "LID", "Instructional Day")));
    for (AcademicSnapshot s :
        Arrays.asList(
            new AcademicSnapshot("owner", "CH2026271", NOW, NOW - 180001, true, false, raw),
            new AcademicSnapshot("owner", "CH2026271", NOW, NOW, false, false, raw),
            new AcademicSnapshot("owner", "CH2026271", NOW, NOW, true, true, raw)))
      assertEquals(
          AttendanceEngine.Outcome.UNKNOWN,
          AttendanceEngine.evaluate(
                  s,
                  new ScheduleRepository(s, new ScheduleRepository.Overrides()),
                  AttendancePolicy.defaults(),
                  Collections.emptyList(),
                  "")
              .outcome);
  }

  @Test
  public void oldSemesterRowsCannotVerifyNewSemester() {
    Course c = course(70, "theory");
    c.semesterId = "CH2025261";
    AcademicSnapshot s =
        snapshot(
            Arrays.asList(c),
            Collections.emptyList(),
            Collections.emptyList(),
            Collections.emptyList(),
            Collections.emptyList(),
            Collections.emptyList());
    assertFalse(s.scopeVerified);
    assertTrue(s.components.isEmpty());
  }

  @Test
  public void conflictingCountsBecomeUnknown() {
    AcademicSnapshot s =
        snapshot(
            Arrays.asList(course(70, "theory")),
            Arrays.asList(slot(2, 70, "A1")),
            Arrays.asList(period(2, 3, "10:00", "10:50")),
            Arrays.asList(counts(70, 80, 100), counts(70, 90, 100)),
            Collections.emptyList(),
            Collections.emptyList());
    assertFalse(s.byCourseId.get(70).known());
  }

  @Test
  public void duplicateComponentIdentityCannotVerify() {
    Course a = course(70, "theory"), b = course(71, "theory");
    b.vtopClassId = a.vtopClassId;
    AcademicSnapshot s =
        snapshot(
            Arrays.asList(a, b),
            Collections.emptyList(),
            Collections.emptyList(),
            Collections.emptyList(),
            Collections.emptyList(),
            Collections.emptyList());
    assertFalse(s.scopeVerified);
  }

  @Test
  public void missingCalendarHasNoInventedSemesterEnd() {
    AcademicSnapshot s =
        snapshot(
            Arrays.asList(course(70, "theory")),
            Arrays.asList(slot(2, 70, "A1")),
            Arrays.asList(period(2, 3, "10:00", "10:50")),
            Arrays.asList(counts(70, 90, 100)),
            Collections.emptyList(),
            Collections.emptyList());
    ScheduleRepository schedule = new ScheduleRepository(s, new ScheduleRepository.Overrides());
    assertFalse(schedule.hasKnownEnd());
    assertEquals(0, schedule.remaining().size());
    AttendanceEngine.Result r =
        AttendanceEngine.evaluate(
            s, schedule, AttendancePolicy.defaults(), schedule.between(TODAY, TODAY), "");
    assertEquals(AttendanceEngine.Outcome.UNKNOWN, r.outcome);
    assertTrue(Double.isNaN(r.maxFinal));
  }

  @Test
  public void pastLidGivesZeroRemaining() {
    AcademicSnapshot s =
        snapshot(
            Arrays.asList(course(70, "theory")),
            Arrays.asList(slot(2, 70, "A1")),
            Arrays.asList(period(2, 3, "10:00", "10:50")),
            Arrays.asList(counts(70, 90, 100)),
            Collections.emptyList(),
            Arrays.asList(event(TODAY.minusDays(1), "LID", "Instructional Day")));
    ScheduleRepository schedule = new ScheduleRepository(s, new ScheduleRepository.Overrides());
    assertEquals(TODAY.minusDays(1), schedule.teachingEnd);
    assertEquals(0, schedule.remainingUnits(null));
  }

  @Test
  public void unrelatedSemesterLidIsIgnored() {
    AcademicSnapshot s =
        snapshot(
            Arrays.asList(course(70, "theory")),
            Arrays.asList(slot(2, 70, "A1")),
            Arrays.asList(period(2, 3, "10:00", "10:50")),
            Arrays.asList(counts(70, 90, 100)),
            Collections.emptyList(),
            Arrays.asList(
                event(LocalDate.of(2027, 4, 30), "LID", "Instructional Day"),
                event(LocalDate.of(2026, 12, 1), "LID", "Instructional Day")));
    assertEquals(
        LocalDate.of(2026, 12, 1),
        new ScheduleRepository(s, new ScheduleRepository.Overrides()).teachingEnd);
  }

  @Test
  public void winterCalendarIncludesDecemberOfStartYear() {
    assertTrue(ScheduleRepository.inSemester(LocalDate.of(2026, 12, 1), "CH2026275"));
    assertTrue(ScheduleRepository.inSemester(LocalDate.of(2027, 4, 30), "CH2026275"));
    assertFalse(ScheduleRepository.inSemester(LocalDate.of(2026, 11, 30), "CH2026275"));
  }

  @Test
  public void officialHolidayAndMakeupSaturdayAreShared() {
    LocalDate saturday = LocalDate.of(2026, 11, 28);
    AcademicSnapshot s =
        snapshot(
            Arrays.asList(course(70, "theory")),
            Arrays.asList(slot(2, 70, "A1")),
            Arrays.asList(period(2, 1, "10:00", "10:50")),
            Arrays.asList(counts(70, 90, 100)),
            Collections.emptyList(),
            Arrays.asList(
                event(saturday, "Follow Monday timetable", "Instructional Day"),
                event(TODAY, "Holiday", "Holiday"),
                event(TODAY.plusDays(14), "LID", "Instructional Day")));
    ScheduleRepository schedule = new ScheduleRepository(s, new ScheduleRepository.Overrides());
    assertEquals(1, schedule.between(saturday, saturday).size());
    assertEquals(1, schedule.onDate(saturday).size());
    assertTrue(schedule.isHoliday(TODAY));
    assertEquals(1, schedule.dayIndex(saturday));
  }

  @Test
  public void userHolidayOverrideAndExplicitWorkingDayWin() {
    AcademicSnapshot s = one(90, 100);
    ScheduleRepository.Overrides override = new ScheduleRepository.Overrides();
    override.followDay.put(TODAY, -1);
    assertEquals(0, new ScheduleRepository(s, override).between(TODAY, TODAY).size());
    override.followDay.put(TODAY, 3);
    assertEquals(1, new ScheduleRepository(s, override).between(TODAY, TODAY).size());
  }

  @Test
  public void labsDoNotCloseSevenDaysBeforeLid() {
    AcademicSnapshot s =
        snapshot(
            Arrays.asList(course(71, "lab")),
            Arrays.asList(slot(2, 71, "L1")),
            Arrays.asList(period(2, 3, "10:00", "10:50")),
            Arrays.asList(counts(71, 90, 100)),
            Collections.emptyList(),
            Arrays.asList(event(TODAY.plusDays(1), "LID", "Instructional Day")));
    assertEquals(
        1,
        new ScheduleRepository(s, new ScheduleRepository.Overrides()).between(TODAY, TODAY).size());
  }

  @Test
  public void postedAndCompletedSessionsAreNotSimulatedAgain() {
    AttendanceRecord record = new AttendanceRecord();
    record.courseId = 70;
    record.dateString = "25-Nov-2026";
    record.status = "Present";
    AcademicSnapshot s =
        snapshot(
            Arrays.asList(course(70, "theory")),
            Arrays.asList(slot(2, 70, "A1")),
            Arrays.asList(period(2, 3, "10:00", "10:50")),
            Arrays.asList(counts(70, 90, 100)),
            Arrays.asList(record),
            Arrays.asList(event(TODAY.plusDays(7), "LID", "Instructional Day")));
    ScheduleRepository schedule = new ScheduleRepository(s, new ScheduleRepository.Overrides());
    assertTrue(schedule.between(TODAY, TODAY).isEmpty());
    assertEquals(1, schedule.onDate(TODAY).size());
  }

  @Test
  public void generationIsStableAcrossLocalIdRemapping() {
    AcademicSnapshot a = one(90, 100);
    Course c = course(999, "theory");
    c.vtopClassId = "CLASS70";
    AcademicSnapshot b =
        snapshot(
            Arrays.asList(c),
            Arrays.asList(slot(9999, 999, "A1")),
            Arrays.asList(period(9999, 3, "10:00", "10:50")),
            Arrays.asList(counts(999, 90, 100)),
            Collections.emptyList(),
            Arrays.asList(
                event(TODAY.plusDays(35), "Last Instructional Day", "Instructional Day")));
    assertEquals(a.generation, b.generation);
  }

  @Test
  public void changedCountsReevaluateSavedBaseline() {
    AcademicSnapshot a = one(90, 100), b = one(91, 101);
    assertNotEquals(a.generation, b.generation);
    AttendanceEngine.Result r =
        AttendanceEngine.evaluate(
            b,
            new ScheduleRepository(b, new ScheduleRepository.Overrides()),
            AttendancePolicy.defaults(),
            Collections.emptyList(),
            a.generation);
    assertTrue(r.baselineChanged);
  }

  @Test
  public void snapshotDoesNotFollowMutableRoomEntities() {
    Course c = course(70, "theory");
    Attendance a = counts(70, 90, 100);
    AcademicSnapshot s =
        snapshot(
            Arrays.asList(c),
            Collections.emptyList(),
            Collections.emptyList(),
            Arrays.asList(a),
            Collections.emptyList(),
            Collections.emptyList());
    c.title = "Changed";
    a.attended = 0;
    assertEquals("Database Systems", s.byCourseId.get(70).title);
    assertEquals(Integer.valueOf(90), s.byCourseId.get(70).attended);
  }

  @Test
  public void campusDatesDoNotFollowTravelTimezone() {
    TimeZone previous = TimeZone.getDefault();
    try {
      TimeZone.setDefault(TimeZone.getTimeZone("America/Los_Angeles"));
      assertEquals(TODAY, one(90, 100).today());
      assertEquals(TODAY, PlanningDates.selectedDate(PlanningDates.pickerDay(TODAY)));
    } finally {
      TimeZone.setDefault(previous);
    }
  }

  @Test
  public void componentKeysAreScopedToAccount() {
    AcademicSnapshot.Raw raw =
        new AcademicSnapshot.Raw(
            Arrays.asList(course(70, "theory")),
            Arrays.asList(slot(2, 70, "A1")),
            Collections.emptyList(),
            Arrays.asList(counts(70, 90, 100)),
            Collections.emptyList(),
            Collections.emptyList());
    AcademicSnapshot a = new AcademicSnapshot("owner_a", "CH2026271", NOW, NOW, true, false, raw),
        b = new AcademicSnapshot("owner_b", "CH2026271", NOW, NOW, true, false, raw);
    assertNotEquals(a.byCourseId.get(70).key, b.byCourseId.get(70).key);
  }

  @Test
  public void fractionalTargetsUseAnExactDecimalDenominator() {
    assertEquals(852, AttendanceEngine.requiredAttendance(0, 148, 85.2));
    assertTrue(AttendanceEngine.atLeast(852, 1000, 85.2));
    assertFalse(AttendanceEngine.atLeast(851, 1000, 85.2));
  }

  @Test
  public void partialCalendarDoesNotVerifyForecast() {
    AcademicSnapshot s =
        snapshot(
            Arrays.asList(course(70, "theory")),
            Arrays.asList(slot(2, 70, "A1")),
            Arrays.asList(period(2, 3, "10:00", "10:50")),
            Arrays.asList(counts(70, 90, 100)),
            Collections.emptyList(),
            Arrays.asList(event(TODAY.plusDays(1), "Holiday", "Holiday")));
    ScheduleRepository schedule = new ScheduleRepository(s, new ScheduleRepository.Overrides());
    assertTrue(schedule.hasCalendar);
    assertFalse(schedule.hasKnownEnd());
    AttendanceEngine.Result result =
        AttendanceEngine.evaluate(
            s, schedule, AttendancePolicy.defaults(), schedule.between(TODAY, TODAY), "");
    assertEquals(AttendanceEngine.Outcome.UNKNOWN, result.outcome);
    assertTrue(Double.isNaN(result.maxFinal));
  }

  @Test
  public void completedAndOngoingPeriodsAreExcludedFromFuturePlans() {
    AcademicSnapshot s =
        snapshot(
            Arrays.asList(course(70, "theory")),
            Arrays.asList(slot(2, 70, "A1")),
            Arrays.asList(
                period(2, 3, "07:00", "07:50"),
                period(2, 3, "08:00", "08:50"),
                period(2, 3, "09:00", "09:50")),
            Arrays.asList(counts(70, 90, 100)),
            Collections.emptyList(),
            Arrays.asList(event(TODAY.plusDays(7), "LID", "Instructional Day")));
    List<ScheduleRepository.Session> future =
        new ScheduleRepository(s, new ScheduleRepository.Overrides()).between(TODAY, TODAY);
    assertEquals(1, future.size());
    assertEquals(LocalTime.of(9, 0), future.get(0).start);
    assertEquals(1, future.get(0).units);
  }

  @Test(expected = IllegalArgumentException.class)
  public void nanPolicyIsRejected() {
    new AttendancePolicy(Double.NaN, 85);
  }

  @Test(expected = IllegalArgumentException.class)
  public void invalidCountsAreRejected() {
    AttendanceEngine.requiredAttendance(101, 100, 75);
  }

  @Test
  public void distinctCoursesSharingPlaceholderVtopClassIdStayVerified() {
    Course a = course(70, "theory");
    a.code = "BSSC102N";
    a.title = "Indian Constitution";
    a.vtopClassId = "CH2026270103302";
    Course b = course(71, "theory");
    b.code = "CFOC657M";
    b.title = "Understanding Incubation and Entrepreneurship";
    b.vtopClassId = "CH2026270103302";
    AcademicSnapshot s =
        snapshot(
            Arrays.asList(a, b),
            Collections.emptyList(),
            Collections.emptyList(),
            Collections.emptyList(),
            Collections.emptyList(),
            Collections.emptyList());
    assertTrue(s.scopeVerified);
    assertEquals(2, s.components.size());
    assertNotEquals(s.byCourseId.get(70).key, s.byCourseId.get(71).key);
  }

  @Test
  public void calculationHelpersMatchExactCountsAcrossThresholds() {
    // 30/40 == 75% exact; 29/39 < 75%; 3/4 == 75%; recovery from 27/40 requires 12 classes
    assertTrue(AttendanceEngine.atLeast(30, 40, 75.0));
    assertFalse(AttendanceEngine.atLeast(29, 39, 75.0));
    assertEquals(0L, AttendanceEngine.algebraicSkipCapacity(30, 40, 75.0));
    assertEquals(12L, AttendanceEngine.requiredAttendance(27, 40, 75.0));
    // Single skip recovery: 30/40 + 10 remaining - 5 skipped = 35/50 = 70%
    double maxAfterSkips = AttendanceEngine.percentage(30 + Math.max(0, 10 - 5), 40 + Math.max(10, 5));
    assertEquals(70.0, maxAfterSkips, 0.0001);
  }

  @Test
  public void vtopLabLidTheoryLidAndDayOrderCalendarStringsResolveAccurately() {
    LocalDate labLid = TODAY.plusDays(3);
    LocalDate satDayOrder = TODAY.plusDays(4);
    LocalDate theoryLid = TODAY.plusDays(7);
    AcademicSnapshot s =
        snapshot(
            Arrays.asList(course(70, "theory"), course(71, "lab")),
            Arrays.asList(slot(2, 70, "A1"), slot(3, 71, "L1+L2")),
            Arrays.asList(
                period(2, 3, "09:00", "09:50"),
                period(3, 3, "14:00", "15:40")),
            Arrays.asList(counts(70, 30, 40), counts(71, 20, 24)),
            Collections.emptyList(),
            Arrays.asList(
                event(labLid, "(Working Day / LID for LAB courses)", "Working Day / LID for LAB courses"),
                event(satDayOrder, "(Instructional Day/ Wedensday Day Order/ LAB FAT)", "Instructional Day"),
                event(theoryLid, "(Working Day/ LID for Theory Classes)", "Working Day/ LID for Theory Classes")));
    ScheduleRepository schedule = new ScheduleRepository(s, new ScheduleRepository.Overrides());
    assertEquals(theoryLid, schedule.teachingEnd);
    assertEquals(3, schedule.dayIndex(satDayOrder));
    List<ScheduleRepository.Session> betweenLabAndTheory = schedule.between(satDayOrder, theoryLid);
    assertTrue(betweenLabAndTheory.stream().anyMatch(x -> !x.componentKey.endsWith("|LAB")));
    assertFalse(betweenLabAndTheory.stream().anyMatch(x -> x.componentKey.endsWith("|LAB")));
  }

  @Test
  public void regularWeekdayExposesUsualMondayClassesEvenWhenHoliday() {
    LocalDate holidayMonday = LocalDate.of(2026, 11, 23); // Monday
    AcademicSnapshot s =
        snapshot(
            Arrays.asList(course(70, "theory"), course(71, "lab")),
            Arrays.asList(slot(2, 70, "A1"), slot(3, 71, "L1"), slot(4, 71, "L2")),
            Arrays.asList(
                period(2, 1, "08:00", "08:50"),
                period(3, 1, "09:50", "10:40"),
                period(4, 1, "10:45", "11:35")),
            Arrays.asList(counts(70, 20, 24), counts(71, 10, 12)),
            Collections.emptyList(),
            Arrays.asList(
                event(holidayMonday, "Holiday", "Holiday"),
                event(TODAY.plusDays(35), "Last Instructional Day", "Instructional Day")));
    ScheduleRepository schedule = new ScheduleRepository(s, new ScheduleRepository.Overrides());
    assertTrue(schedule.isHoliday(holidayMonday));
    assertTrue(schedule.onDate(holidayMonday).isEmpty());
    List<ScheduleRepository.Session> regularMonday = schedule.regularWeekday(1, holidayMonday);
    assertEquals(2, regularMonday.size());
    assertEquals("08:00", regularMonday.get(0).start.toString());
    assertEquals("09:50", regularMonday.get(1).start.toString());
    assertEquals("11:35", regularMonday.get(1).end.toString());
    assertEquals("L1+L2", regularMonday.get(1).slotLabel);
  }

  @Test
  public void simulationOverlayComputesPerComponentAndOverallWithoutMutatingSnapshot() {
    Course theory = course(70, "theory");
    theory.semesterId = "CH2026271";
    Course lab = course(71, "lab");
    lab.semesterId = "CH2026271";
    AcademicSnapshot s =
        snapshot(
            Arrays.asList(theory, lab),
            Arrays.asList(slot(2, 70, "A1"), slot(3, 71, "L1"), slot(4, 71, "L2")),
            Arrays.asList(
                period(2, TODAY.plusDays(1).getDayOfWeek().getValue() % 7, "08:00", "08:50"),
                period(3, TODAY.plusDays(1).getDayOfWeek().getValue() % 7, "09:50", "10:40"),
                period(4, TODAY.plusDays(1).getDayOfWeek().getValue() % 7, "10:45", "11:35")),
            Arrays.asList(counts(70, 24, 30), counts(71, 10, 12)),
            Collections.emptyList(),
            Arrays.asList(event(TODAY.plusDays(35), "Last Instructional Day", "Instructional Day")));
    ScheduleRepository schedule = new ScheduleRepository(s, new ScheduleRepository.Overrides());
    LocalDate targetDay = TODAY.plusDays(1);
    List<ScheduleRepository.Session> sessions = schedule.between(targetDay, targetDay);
    assertEquals(2, sessions.size()); // 1 theory (1 unit) + 1 merged lab (2 units) = 3 units

    PlanRepository.Plan activePlan = new PlanRepository.Plan();
    activePlan.id = "calculator_preview_test";
    activePlan.baseline = s.generation;
    activePlan.from = targetDay.toString();
    activePlan.to = targetDay.toString();
    for (ScheduleRepository.Session session : sessions) {
      activePlan.sessionIds.add(session.id);
    }

    AttendanceSimulation.Overlay overlay =
        AttendanceSimulation.evaluate(s, schedule, Collections.singletonList(activePlan));
    assertTrue(overlay.isActive());
    assertEquals(3, overlay.totalMissed);
    assertEquals(1, overlay.missedForComponent(s.byCourseId.get(70).key));
    assertEquals(2, overlay.missedForComponent(s.byCourseId.get(71).key));
    assertEquals(1, overlay.missedForCourse(70));
    assertEquals(2, overlay.missedForCourse(71));
    assertEquals(34, overlay.officialAttended);
    assertEquals(42, overlay.officialTotal);
    assertEquals(45, overlay.simulatedTotal);
    assertEquals(30, s.byCourseId.get(70).total.intValue()); // official snapshot unchanged
    assertEquals(12, s.byCourseId.get(71).total.intValue());

    // Baseline mismatch invalidates stale simulation plan
    activePlan.baseline = "stale_generation";
    AttendanceSimulation.Overlay stale =
        AttendanceSimulation.evaluate(s, schedule, Collections.singletonList(activePlan));
    assertFalse(stale.isActive());
    assertEquals(0, stale.totalMissed);

    // Quick-sync course cache must reject mismatched or un-scoped courses
    assertTrue(com.salmanmalvasi.studentcc.services.VTOPService.coursesMatchSemester(
        "CH2026271", Arrays.asList(theory, lab)));
    assertFalse(com.salmanmalvasi.studentcc.services.VTOPService.coursesMatchSemester(
        "CH2025265", Arrays.asList(theory, lab)));
    assertFalse(com.salmanmalvasi.studentcc.services.VTOPService.coursesMatchSemester(
        "CH2026271", Collections.emptyList()));
  }
}
