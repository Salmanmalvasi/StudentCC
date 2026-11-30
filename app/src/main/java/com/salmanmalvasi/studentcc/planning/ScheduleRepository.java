package com.salmanmalvasi.studentcc.planning;

import java.time.*;
import java.util.*;
import java.util.regex.*;

/** One dated schedule and one unit rule shared by forecasts, date plans and class plans. */
public final class ScheduleRepository {
  public static final class Overrides {
    public final Map<LocalDate, Integer> followDay = new HashMap<>();
    public final Set<LocalDate> holidays = new HashSet<>();
    public LocalDate teachingEnd;
    public final Map<String, LocalDate> componentEnd = new HashMap<>();
  }

  public static final class Session {
    public final String id, componentKey, slotLabel;
    public final LocalDate date;
    public final LocalTime start, end;
    public final int units;
    public final boolean estimated;

    Session(
        String key,
        String slot,
        LocalDate day,
        LocalTime start,
        LocalTime end,
        int units,
        boolean estimated) {
      componentKey = key;
      slotLabel = slot;
      date = day;
      this.start = start;
      this.end = end;
      this.units = units;
      this.estimated = estimated;
      id = key + "|" + day + "|" + start + "|" + end;
    }
  }

  public final AcademicSnapshot snapshot;
  public final Overrides overrides;
  public final LocalDate teachingEnd;
  public final boolean endEstimated, hasCalendar;
  private final Map<LocalDate, Boolean> holidays = new HashMap<>();
  private final Map<LocalDate, Integer> officialFollow = new HashMap<>();
  private final Map<String, LocalDate> componentEnds = new HashMap<>();
  private List<Session> remainingCache;

  public ScheduleRepository(AcademicSnapshot snapshot, Overrides overrides) {
    this.snapshot = snapshot;
    this.overrides = overrides;
    LocalDate last = null;
    LocalDate labFallback = null;
    boolean calendarAvailable = false;
    for (AcademicSnapshot.CalendarDay d : snapshot.calendar) {
      if (!inSemester(d.date, snapshot.semester)) continue;
      calendarAvailable = true;
      String t = d.description();
      boolean hasLid =
          t.contains("last instructional day") || t.matches(".*\\b(lid|l\\.i\\.d)\\b.*");
      boolean isLabLid =
          t.contains("last lab class")
              || t.contains("last laboratory class")
              || t.contains("last lab instructional day")
              || (hasLid
                  && (t.matches(".*\\b(?:lid|l\\.i\\.d)\\b\\s*(?:for\\s+)?lab\\b.*")
                      || (t.contains("lab") && !t.contains("theory") && !t.contains("lab fat"))));
      if (isLabLid) {
        if (labFallback == null || d.date.isAfter(labFallback)) labFallback = d.date;
        for (AcademicSnapshot.Component c : snapshot.components.values())
          if (c.lab) componentEnds.put(c.key, d.date);
      } else if (hasLid) {
        if (last == null || d.date.isAfter(last)) last = d.date;
      }
      boolean holiday =
          t.contains("holiday")
              || t.contains("vacation")
              || t.contains("recess")
              || t.contains("non-instructional")
              || t.contains("non instructional")
              || t.contains("no instructional");
      if (holiday) holidays.put(d.date, true);
      for (int i = 0; i < 7; i++) {
        String name = DayOfWeek.of(i == 0 ? 7 : i).name().toLowerCase(Locale.ROOT);
        String namePattern = i == 3 ? "(?:wednesday|wedensday)" : name;
        if (t.matches(".*(?:follow|following|as per)\\s+(?:the\\s+)?" + namePattern + ".*")
            || t.matches(".*\\b" + namePattern + "\\s+(?:day\\s+order|timetable|schedule)\\b.*"))
          officialFollow.put(d.date, i);
      }
    }
    if (last == null) last = labFallback;
    hasCalendar = calendarAvailable;
    teachingEnd = overrides.teachingEnd != null ? overrides.teachingEnd : last;
    endEstimated = overrides.teachingEnd != null;
    componentEnds.putAll(overrides.componentEnd);
  }

  public List<Session> between(LocalDate from, LocalDate to) {
    return resolve(from, to, true);
  }

  public List<Session> onDate(LocalDate date) {
    return resolve(date, date, false);
  }

  /**
   * Returns the regular timetable sessions for {@code weekdayIndex} (0=Sunday..6=Saturday),
   * ignoring holidays, day-order substitutions, and teaching-end bounds so students can inspect
   * their standard weekday classes even on a holiday.
   */
  public List<Session> regularWeekday(int weekdayIndex, LocalDate referenceDate) {
    if (weekdayIndex < 0 || weekdayIndex > 6) {
      throw new IllegalArgumentException("Weekday index must be in 0..6");
    }
    LocalDate anchor = referenceDate != null ? referenceDate : snapshot.today();
    List<Session> result = new ArrayList<>();
    collectDaySessions(anchor, weekdayIndex, false, false, result);
    sortSessions(result);
    return Collections.unmodifiableList(result);
  }

  private List<Session> resolve(LocalDate from, LocalDate to, boolean future) {
    if (from == null
        || to == null
        || to.isBefore(from)
        || java.time.temporal.ChronoUnit.DAYS.between(from, to) > 366)
      throw new IllegalArgumentException("Choose a range of at most one year");
    List<Session> result = new ArrayList<>();
    LocalDate begin = future && from.isBefore(snapshot.today()) ? snapshot.today() : from;
    for (LocalDate d = begin; !d.isAfter(to); d = d.plusDays(1)) {
      if (teachingEnd != null && d.isAfter(teachingEnd)) break;
      if (!inSemester(d, snapshot.semester)) continue;
      if (overrides.holidays.contains(d)) continue;
      Integer override = overrides.followDay.get(d);
      if (override != null && override < 0) continue;
      if (override == null && Boolean.TRUE.equals(holidays.get(d))) continue;
      int day =
          override != null
              ? override
              : officialFollow.getOrDefault(d, d.getDayOfWeek().getValue() % 7);
      collectDaySessions(d, day, future, true, result);
    }
    sortSessions(result);
    return Collections.unmodifiableList(result);
  }

  private void collectDaySessions(
      LocalDate d,
      int day,
      boolean future,
      boolean honorComponentEnd,
      List<Session> result) {
    Map<String, List<AcademicSnapshot.Period>> perCourse = new LinkedHashMap<>();
    Set<String> seen = new HashSet<>();
    for (AcademicSnapshot.Period p : snapshot.periods) {
      if (p.dayIndex != day) continue;
      AcademicSnapshot.SlotInfo slot = snapshot.slots.get(p.slotId);
      if (slot == null) continue;
      AcademicSnapshot.Component c = snapshot.byCourseId.get(slot.courseId);
      if (c == null || (future && !c.attendanceRequired)) continue;
      if (honorComponentEnd) {
        LocalDate end = componentEnds.get(c.key);
        if (end != null && d.isAfter(end)) continue;
      }
      if (future
          && d.equals(snapshot.today())
          && !p.start.isAfter(
              Instant.ofEpochMilli(snapshot.capturedAt)
                  .atZone(AcademicSnapshot.CAMPUS_ZONE)
                  .toLocalTime())) continue;
      boolean posted = false;
      for (AcademicSnapshot.PostedAttendance a : snapshot.posted)
        if (a.courseId == c.courseId && d.equals(a.date)) {
          posted = true;
          break;
        }
      if (future && posted) continue;
      if (seen.add(c.key + "|" + p.start + "|" + p.end))
        perCourse.computeIfAbsent(c.key, k -> new ArrayList<>()).add(p);
    }
    for (Map.Entry<String, List<AcademicSnapshot.Period>> entry : perCourse.entrySet()) {
      List<AcademicSnapshot.Period> rows = entry.getValue();
      rows.sort(Comparator.comparing(p -> p.start));
      LocalTime start = null, end = null;
      int units = 0;
      List<String> labels = new ArrayList<>();
      for (AcademicSnapshot.Period p : rows) {
        if (start != null && Duration.between(end, p.start).toMinutes() > 15) {
          result.add(
              new Session(
                  entry.getKey(),
                  String.join("+", labels),
                  d,
                  start,
                  end,
                  units,
                  !hasCalendar || teachingEnd == null || endEstimated));
          start = null;
          units = 0;
          labels.clear();
        }
        if (start == null) start = p.start;
        end = p.end;
        String label = snapshot.slots.get(p.slotId).label;
        units += periodUnits(label, p.start, p.end);
        if (!labels.contains(label)) labels.add(label);
      }
      if (start != null)
        result.add(
            new Session(
                entry.getKey(),
                String.join("+", labels),
                d,
                start,
                end,
                units,
                !hasCalendar || teachingEnd == null || endEstimated));
    }
  }

  private static void sortSessions(List<Session> result) {
    result.sort(
        Comparator.comparing((Session s) -> s.date)
            .thenComparing(s -> s.start)
            .thenComparing(s -> s.componentKey));
  }

  public List<Session> remaining() {
    if (remainingCache == null)
      remainingCache =
          teachingEnd == null
              ? Collections.emptyList()
              : between(
                  snapshot.today(),
                  teachingEnd.isBefore(snapshot.today()) ? snapshot.today() : teachingEnd);
    return remainingCache;
  }

  public boolean hasKnownEnd() {
    return teachingEnd != null;
  }

  public int remainingUnits(String component) {
    int n = 0;
    for (Session s : remaining())
      if (component == null || component.equals(s.componentKey)) n += s.units;
    return n;
  }

  public boolean isHoliday(LocalDate day) {
    if (teachingEnd != null && day.isAfter(teachingEnd)) return true;
    if (overrides.holidays.contains(day)) return true;
    Integer user = overrides.followDay.get(day);
    return user != null ? user < 0 : Boolean.TRUE.equals(holidays.get(day));
  }

  public static int periodUnits(String label, LocalTime start, LocalTime end) {
    Set<String> labels = new HashSet<>();
    Matcher m = Pattern.compile("\\bL\\d+\\b").matcher(label.toUpperCase(Locale.ROOT));
    while (m.find()) labels.add(m.group());
    return labels.size() > 1 && Duration.between(start, end).toMinutes() >= 90 ? labels.size() : 1;
  }

  public int dayIndex(LocalDate day) {
    return overrides.followDay.getOrDefault(
        day, officialFollow.getOrDefault(day, day.getDayOfWeek().getValue() % 7));
  }

  public static boolean inSemester(LocalDate date, String semester) {
    try {
      int y = Integer.parseInt(semester.substring(2, 6));
      if (semester.endsWith("5"))
        return !date.isBefore(LocalDate.of(y, 12, 1)) && !date.isAfter(LocalDate.of(y + 1, 6, 30));
      if (semester.endsWith("1"))
        return !date.isBefore(LocalDate.of(y, 6, 1)) && !date.isAfter(LocalDate.of(y, 12, 31));
      return date.getYear() == y || date.getYear() == y + 1;
    } catch (Exception e) {
      return true;
    }
  }
}
