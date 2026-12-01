package com.salmanmalvasi.studentcc.planning;

import android.content.Context;
import com.salmanmalvasi.studentcc.models.Timetable;
import java.time.LocalDate;
import java.util.*;

/**
 * One dated resolver for Today, calendar and widgets. Call off the main thread.
 */
public final class TimetableRepository {
  /**
   * Resolved classes for a date plus the regular weekday fallback when a holiday
   * hides them.
   */
  public static final class DaySchedule {
    public final List<Timetable.AllData> scheduledClasses;
    public final List<Timetable.AllData> regularClasses;
    public final boolean holiday;

    DaySchedule(
        List<Timetable.AllData> scheduledClasses,
        List<Timetable.AllData> regularClasses,
        boolean holiday) {
      this.scheduledClasses = scheduledClasses;
      this.regularClasses = regularClasses;
      this.holiday = holiday;
    }
  }

  public static List<Timetable.AllData> onDate(Context c, LocalDate date) {
    return daySchedule(c, date).scheduledClasses;
  }

  /**
   * Resolves both the effective dated schedule and the regular weekday classes
   * for {@code date}.
   */
  public static DaySchedule daySchedule(Context c, LocalDate date) {
    AcademicSnapshot snapshot = new AcademicRepository(c).read();
    ScheduleOverrideRepository overrides = new ScheduleOverrideRepository(c);
    AcademicRepository.Scope scope = new AcademicRepository.Scope(snapshot.account, snapshot.semester);
    overrides.migrateCurrentWeek(c, scope);
    ScheduleRepository schedule = new ScheduleRepository(snapshot, overrides.read(scope));
    if (snapshot.account.isEmpty() || snapshot.semester.isEmpty()) {
      return new DaySchedule(Collections.emptyList(), Collections.emptyList(), false);
    }
    AttendanceSimulation.Overlay sim =
        AttendanceSimulation.evaluate(snapshot, schedule, new PlanRepository(c).read(scope));
    List<Timetable.AllData> scheduled = toRows(snapshot, schedule.onDate(date), sim);
    boolean holiday = schedule.isHoliday(date);
    int weekday = date.getDayOfWeek().getValue() % 7;
    List<Timetable.AllData> regular =
        scheduled.isEmpty()
            ? toRows(snapshot, schedule.regularWeekday(weekday, date), sim)
            : scheduled;
    return new DaySchedule(
        Collections.unmodifiableList(scheduled),
        Collections.unmodifiableList(regular),
        holiday);
  }

  private static List<Timetable.AllData> toRows(
      AcademicSnapshot snapshot,
      List<ScheduleRepository.Session> sessions,
      AttendanceSimulation.Overlay sim) {
    List<Timetable.AllData> rows = new ArrayList<>();
    for (ScheduleRepository.Session s : sessions) {
      AcademicSnapshot.Component course = snapshot.components.get(s.componentKey);
      if (course == null)
        continue;
      Timetable.AllData row = new Timetable.AllData();
      row.courseTitle = course.label();
      row.courseCode = course.code;
      row.courseType = course.lab ? "lab" : course.type;
      row.startTime = s.start.toString();
      row.endTime = s.end.toString();
      row.venue = course.venue;
      row.attendancePercentage = course.known()
          ? (int) Math.floor(AttendanceEngine.percentage(course.attended, course.total))
          : null;
      int missed = sim != null ? sim.missedForComponent(course.key) : 0;
      if (missed > 0 && course.known()) {
        row.simulatedMissedUnits = missed;
        row.simulatedAttendancePercentage =
            (int) Math.floor(AttendanceEngine.percentage(course.attended, (long) course.total + missed));
      }
      for (AcademicSnapshot.SlotInfo slot : snapshot.slots.values())
        if (slot.courseId == course.courseId) {
          row.slotId = slot.slotId;
          break;
        }
      rows.add(row);
    }
    return rows;
  }
}
