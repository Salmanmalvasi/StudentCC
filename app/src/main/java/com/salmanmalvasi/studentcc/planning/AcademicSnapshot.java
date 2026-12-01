package com.salmanmalvasi.studentcc.planning;

import com.salmanmalvasi.studentcc.models.*;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.*;
import java.util.*;

/** Immutable, account/semester-scoped copy of one transactional academic read. */
public final class AcademicSnapshot {
  public static final ZoneId CAMPUS_ZONE = ZoneId.of("Asia/Kolkata");
  public final String account, semester, generation;
  public final long capturedAt, attendanceUpdatedAt;
  public final boolean scopeVerified, syncing;
  public final Map<String, Component> components;
  public final Map<Integer, Component> byCourseId;
  public final Map<Integer, SlotInfo> slots;
  public final List<Period> periods;
  public final List<CalendarDay> calendar;
  public final List<PostedAttendance> posted;
  public final List<ExamInfo> exams;
  public final boolean attendanceFresh, scheduleComplete;
  public final String attendanceFingerprint;
  public final String source = "VTOP / Room";
  public final Map<String, Long> datasetUpdatedAt;

  public static final class Raw {
    public final List<Course> courses;
    public final List<Slot> slots;
    public final List<Timetable> timetable;
    public final List<Exam> exams;
    public final List<Attendance> attendance;
    public final List<AttendanceRecord> records;
    public final List<CalendarEvent> calendar;

    public Raw(
        List<Course> c,
        List<Slot> s,
        List<Timetable> t,
        List<Attendance> a,
        List<AttendanceRecord> r,
        List<CalendarEvent> e) {
      this(c, s, t, a, r, e, Collections.emptyList());
    }

    public Raw(
        List<Course> c,
        List<Slot> s,
        List<Timetable> t,
        List<Attendance> a,
        List<AttendanceRecord> r,
        List<CalendarEvent> e,
        List<Exam> exams) {
      courses = c;
      slots = s;
      timetable = t;
      attendance = a;
      records = r;
      calendar = e;
      this.exams = exams;
    }
  }

  public static final class Component {
    public final int courseId;
    public final String key, code, title, type, classId, semesterId, faculty, venue;
    public final Integer attended, total;
    public final boolean lab, project, attendanceRequired;

    Component(Course c, String account, String semester, String slotSignature, Attendance a) {
      courseId = c.id;
      code = clean(c.code);
      title = clean(c.title);
      type = clean(c.type);
      classId = clean(c.vtopClassId);
      semesterId = clean(c.semesterId);
      faculty = clean(c.faculty);
      venue = clean(c.venue);
      lab = isLab(type, slotSignature);
      project = type.toLowerCase(Locale.ROOT).contains("project");
      attendanceRequired = !project || a != null;
      String identity =
          classId.isEmpty()
              ? code + "|" + type.toUpperCase(Locale.ROOT) + "|" + slotSignature
              : (code.isEmpty() ? classId : classId + "|" + code);
      key =
          account
              + "|"
              + semester
              + "|"
              + identity
              + "|"
              + (lab ? "LAB" : project ? "PROJECT" : "THEORY");
      boolean valid =
          a != null
              && a.attended != null
              && a.total != null
              && a.attended >= 0
              && a.total >= 0
              && a.attended <= a.total;
      attended = valid ? a.attended : null;
      total = valid ? a.total : null;
    }

    public boolean known() {
      return attended != null && total != null && total > 0;
    }

    public String label() {
      return (title.isEmpty() ? code : title)
          + " · "
          + (lab ? "Lab" : project ? "Project" : "Theory");
    }
  }

  public static final class SlotInfo {
    public final int slotId, courseId;
    public final String label;

    SlotInfo(Slot s) {
      slotId = s.id;
      courseId = s.courseId == null ? -1 : s.courseId;
      label = clean(s.slot);
    }
  }

  public static final class Period {
    public final int dayIndex, slotId;
    public final LocalTime start, end;

    Period(int d, int s, String a, String b) {
      dayIndex = d;
      slotId = s;
      start = time(a);
      end = time(b);
      if (!end.isAfter(start)) throw new IllegalArgumentException("Invalid period");
    }
  }

  public static final class CalendarDay {
    public final LocalDate date;
    public final String text, type, category;

    CalendarDay(CalendarEvent e) {
      date = date(e.month, e.date);
      text = clean(e.text);
      type = clean(e.type);
      category = clean(e.category);
    }

    public String description() {
      return (text + " " + type + " " + category).toLowerCase(Locale.ENGLISH);
    }
  }

  public static final class ExamInfo {
    public final int courseId;
    public final String title, venue;
    public final long start, end;

    ExamInfo(Exam exam) {
      courseId = exam.courseId == null ? -1 : exam.courseId;
      title = clean(exam.title);
      venue = clean(exam.venue);
      start = exam.startTime;
      end = exam.endTime == null ? start : exam.endTime;
    }

    public LocalDate date() {
      return Instant.ofEpochMilli(start).atZone(CAMPUS_ZONE).toLocalDate();
    }
  }

  public static final class PostedAttendance {
    public final int courseId;
    public final LocalDate date;
    public final String status, slot;

    PostedAttendance(AttendanceRecord r) {
      courseId = r.courseId == null ? -1 : r.courseId;
      date = recordDate(r);
      status = clean(r.status);
      slot = clean(r.remarks);
    }
  }

  public AcademicSnapshot(
      String account,
      String semester,
      long now,
      long updatedAt,
      boolean verified,
      boolean syncing,
      Raw raw) {
    this(account, semester, now, updatedAt, verified, syncing, raw, Collections.emptyMap());
  }

  public AcademicSnapshot(
      String account,
      String semester,
      long now,
      long updatedAt,
      boolean verified,
      boolean syncing,
      Raw raw,
      Map<String, Long> timestamps) {
    Map<String, Long> times = new LinkedHashMap<>(timestamps);
    times.put("attendance_summary", updatedAt);
    datasetUpdatedAt = Collections.unmodifiableMap(times);
    this.account = clean(account).toUpperCase(Locale.ROOT);
    this.semester = clean(semester);
    capturedAt = now;
    attendanceUpdatedAt = updatedAt;
    this.syncing = syncing;
    attendanceFresh =
        updatedAt > 0
            && now >= updatedAt
            && now - updatedAt
                <= com.salmanmalvasi.studentcc.sync.DataFreshnessManager
                    .FRESHNESS_ATTENDANCE_SUMMARY_MS;
    Map<Integer, Attendance> counts = new HashMap<>();
    Set<Integer> conflicts = new HashSet<>();
    for (Attendance a : raw.attendance)
      if (a.courseId != null) {
        Attendance old = counts.put(a.courseId, a);
        if (old != null
            && (!Objects.equals(old.attended, a.attended) || !Objects.equals(old.total, a.total)))
          conflicts.add(a.courseId);
      }
    Map<Integer, SlotInfo> slotMap = new LinkedHashMap<>();
    Map<Integer, List<String>> labels = new HashMap<>();
    for (Slot s : raw.slots) {
      SlotInfo info = new SlotInfo(s);
      slotMap.put(s.id, info);
      labels.computeIfAbsent(info.courseId, k -> new ArrayList<>()).add(info.label);
    }
    Map<Integer, Component> ids = new LinkedHashMap<>();
    Map<String, Component> keys = new LinkedHashMap<>();
    boolean compatible = true;
    for (Course c : raw.courses) {
      if (c.semesterId != null
          && !c.semesterId.trim().isEmpty()
          && !this.semester.equals(c.semesterId.trim())) {
        compatible = false;
        continue;
      }
      List<String> signature = labels.getOrDefault(c.id, Collections.emptyList());
      List<String> sorted = new ArrayList<>(signature);
      Collections.sort(sorted);
      Component component =
          new Component(
              c,
              this.account,
              this.semester,
              String.join("+", sorted),
              conflicts.contains(c.id) ? null : counts.get(c.id));
      ids.put(c.id, component);
      if (keys.put(component.key, component) != null) compatible = false;
    }
    scopeVerified = verified && compatible && !this.account.isEmpty() && !this.semester.isEmpty();
    components = Collections.unmodifiableMap(keys);
    byCourseId = Collections.unmodifiableMap(ids);
    slots = Collections.unmodifiableMap(slotMap);
    boolean validSchedule = true;
    List<Period> p = new ArrayList<>();
    for (Timetable t : raw.timetable) {
      Integer[] days = {
        t.sunday, t.monday, t.tuesday, t.wednesday, t.thursday, t.friday, t.saturday
      };
      for (int i = 0; i < days.length; i++)
        if (days[i] != null && slotMap.containsKey(days[i]))
          try {
            p.add(new Period(i, days[i], t.startTime, t.endTime));
          } catch (Exception ignored) {
            validSchedule = false;
          }
    }
    scheduleComplete = validSchedule && !p.isEmpty();
    periods = Collections.unmodifiableList(p);
    List<CalendarDay> e = new ArrayList<>();
    for (CalendarEvent c : raw.calendar) {
      CalendarDay day = new CalendarDay(c);
      if (day.date != null) e.add(day);
    }
    calendar = Collections.unmodifiableList(e);
    List<PostedAttendance> r = new ArrayList<>();
    for (AttendanceRecord a : raw.records) {
      PostedAttendance item = new PostedAttendance(a);
      if (item.date != null && !item.status.isEmpty()) r.add(item);
    }
    posted = Collections.unmodifiableList(r);
    List<ExamInfo> x = new ArrayList<>();
    for (Exam exam : raw.exams)
      if (exam.startTime != null && exam.startTime > 0) x.add(new ExamInfo(exam));
    x.sort(Comparator.comparingLong(exam -> exam.start));
    exams = Collections.unmodifiableList(x);
    List<String> fingerprint = new ArrayList<>();
    for (Component c : keys.values()) fingerprint.add(c.key + "|" + c.attended + "/" + c.total);
    attendanceFingerprint = digest(String.join("\n", new TreeSet<>(fingerprint)));
    for (Period row : p)
      if (byCourseId.containsKey(slotMap.get(row.slotId).courseId))
        fingerprint.add(
            row.dayIndex
                + "|"
                + slotMap.get(row.slotId).label
                + "|"
                + byCourseId.get(slotMap.get(row.slotId).courseId).key
                + "|"
                + row.start
                + "|"
                + row.end);
    for (CalendarDay day : e) fingerprint.add(day.date + "|" + day.description());
    for (PostedAttendance row : r)
      if (ids.containsKey(row.courseId))
        fingerprint.add(
            ids.get(row.courseId).key + "|" + row.date + "|" + row.status + "|" + row.slot);
    Collections.sort(fingerprint);
    generation =
        digest(this.account + "\n" + this.semester + "\n" + String.join("\n", fingerprint));
  }

  public LocalDate today() {
    return Instant.ofEpochMilli(capturedAt).atZone(CAMPUS_ZONE).toLocalDate();
  }

  public static boolean isLab(String type, String slot) {
    String t = clean(type).toLowerCase(Locale.ROOT);
    return t.contains("lab")
        || t.contains("practical")
        || t.equals("ela")
        || clean(slot).toUpperCase(Locale.ROOT).matches(".*(?:^|[+ ,])L\\d+.*");
  }

  public static String clean(String value) {
    return value == null ? "" : value.trim();
  }

  public static String digest(String value) {
    try {
      byte[] b =
          MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8));
      StringBuilder s = new StringBuilder();
      for (byte x : b) s.append(String.format(Locale.ROOT, "%02x", x & 255));
      return s.toString();
    } catch (Exception e) {
      throw new IllegalStateException(e);
    }
  }

  private static final java.time.format.DateTimeFormatter TIME_FORMATTER =
      java.time.format.DateTimeFormatter.ofPattern("H:mm");
  private static final java.time.format.DateTimeFormatter MONTH_YEAR_FORMATTER =
      new java.time.format.DateTimeFormatterBuilder()
          .parseCaseInsensitive()
          .appendPattern("MMMM uuuu")
          .toFormatter(Locale.ENGLISH);
  private static final java.time.format.DateTimeFormatter[] RECORD_DATE_FORMATTERS =
      new java.time.format.DateTimeFormatter[] {
        recordFormatter("dd-MMM-uuuu"),
        recordFormatter("dd-MM-uuuu"),
        recordFormatter("uuuu-MM-dd"),
        recordFormatter("dd/MM/uuuu")
      };

  private static java.time.format.DateTimeFormatter recordFormatter(String pattern) {
    return new java.time.format.DateTimeFormatterBuilder()
        .parseCaseInsensitive()
        .appendPattern(pattern)
        .toFormatter(Locale.ENGLISH)
        .withResolverStyle(java.time.format.ResolverStyle.STRICT);
  }

  private static LocalTime time(String value) {
    return LocalTime.parse(clean(value), TIME_FORMATTER);
  }

  private static LocalDate date(String month, int day) {
    try {
      return java.time.YearMonth.parse(clean(month), MONTH_YEAR_FORMATTER).atDay(day);
    } catch (Exception e) {
      return null;
    }
  }

  private static LocalDate recordDate(AttendanceRecord r) {
    String raw = clean(r.dateString);
    for (java.time.format.DateTimeFormatter formatter : RECORD_DATE_FORMATTERS)
      try {
        return LocalDate.parse(raw, formatter);
      } catch (Exception ignored) {
      }
    return r.date > 0 ? Instant.ofEpochMilli(r.date).atZone(CAMPUS_ZONE).toLocalDate() : null;
  }
}
