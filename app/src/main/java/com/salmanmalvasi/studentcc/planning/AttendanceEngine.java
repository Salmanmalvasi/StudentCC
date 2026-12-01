package com.salmanmalvasi.studentcc.planning;

import java.math.*;
import java.util.*;

/** Pure counts-based calculations. No DAO queries, OD allowance arithmetic or writes. */
public final class AttendanceEngine {
  public enum Outcome {
    WITHIN_TARGET,
    BELOW_TARGET,
    UNKNOWN
  }

  public static final class Impact {
    public final AcademicSnapshot.Component component;
    public final int missedUnits, remainingUnits;
    public final double before, after, maxFinal;
    public final long needed, canMiss;
    public final boolean meetsTarget;

    Impact(AcademicSnapshot.Component c, int missed, int remaining, double target) {
      component = c;
      missedUnits = missed;
      remainingUnits = remaining;
      before = c.known() ? percentage(c.attended, c.total) : Double.NaN;
      after = c.known() ? percentage(c.attended, (long) c.total + missed) : Double.NaN;
      maxFinal =
          c.known() && remaining >= 0 && missed <= remaining
              ? percentage(
                  (long) c.attended + Math.max(0, remaining - missed), (long) c.total + remaining)
              : Double.NaN;
      needed = c.known() ? requiredAttendance(c.attended, (long) c.total + missed, target) : -1;
      canMiss = c.known() ? skipCapacity(c.attended, c.total, target, remaining) : -1;
      meetsTarget = c.known() && atLeast(c.attended, (long) c.total + missed, target);
    }
  }

  public static final class Result {
    public final Outcome outcome;
    public final List<Impact> impacts;
    public final double before, after, maxFinal;
    public final int missedUnits, missedSessions;
    public final boolean estimated, baselineChanged;
    public final String generation;

    Result(
        Outcome o,
        List<Impact> i,
        double before,
        double after,
        double max,
        int units,
        int sessions,
        boolean estimated,
        String generation,
        boolean changed) {
      outcome = o;
      impacts = Collections.unmodifiableList(i);
      this.before = before;
      this.after = after;
      maxFinal = max;
      missedUnits = units;
      missedSessions = sessions;
      this.estimated = estimated;
      this.generation = generation;
      baselineChanged = changed;
    }
  }

  public static Result evaluate(
      AcademicSnapshot snapshot,
      ScheduleRepository schedule,
      AttendancePolicy policy,
      List<ScheduleRepository.Session> selected,
      String baseline) {
    Map<String, Integer> misses = new LinkedHashMap<>();
    Set<String> unique = new HashSet<>();
    boolean estimated = !schedule.hasCalendar || !schedule.hasKnownEnd() || schedule.endEstimated;
    int units = 0;
    for (ScheduleRepository.Session s : selected)
      if (unique.add(s.id)) {
        misses.put(s.componentKey, misses.getOrDefault(s.componentKey, 0) + s.units);
        units += s.units;
        estimated |= s.estimated;
      }
    Map<String, ScheduleRepository.Session> available = new HashMap<>();
    if (schedule.hasKnownEnd())
      for (ScheduleRepository.Session session : schedule.remaining())
        available.put(session.id, session);
    else if (!selected.isEmpty()) {
      java.time.LocalDate end = snapshot.today();
      for (ScheduleRepository.Session session : selected)
        if (session.date.isAfter(end)) end = session.date;
      if (java.time.temporal.ChronoUnit.DAYS.between(snapshot.today(), end) <= 366)
        for (ScheduleRepository.Session session : schedule.between(snapshot.today(), end))
          available.put(session.id, session);
    }
    boolean selectionValid = true;
    for (ScheduleRepository.Session session : selected) {
      ScheduleRepository.Session current = available.get(session.id);
      if (current == null || session.units <= 0 || current.units != session.units)
        selectionValid = false;
    }
    List<Impact> impacts = new ArrayList<>();
    boolean known =
        selectionValid
            && snapshot.scopeVerified
            && !snapshot.syncing
            && snapshot.attendanceFresh
            && snapshot.scheduleComplete;
    boolean safe = true;
    long a = 0, t = 0;
    for (AcademicSnapshot.Component c : snapshot.components.values()) {
      if (!c.attendanceRequired) continue;
      if (c.known()) {
        a += c.attended;
        t += c.total;
      } else known = false;
      int missed = misses.getOrDefault(c.key, 0);
      int remaining = schedule.hasKnownEnd() ? schedule.remainingUnits(c.key) : -1;
      Impact impact = new Impact(c, missed, remaining, policy.courseMinimum);
      impacts.add(impact);
      safe &= impact.meetsTarget;
      known &= c.known();
      if (remaining >= 0 && missed > remaining) known = false;
    }
    for (String key : misses.keySet()) if (!snapshot.components.containsKey(key)) known = false;
    int remaining = schedule.hasKnownEnd() ? schedule.remainingUnits(null) : -1;
    double before = t > 0 ? percentage(a, t) : Double.NaN,
        after = t > 0 ? percentage(a, t + units) : Double.NaN;
    double max =
        selectionValid && t > 0 && remaining >= 0
            ? percentage(a + Math.max(0, remaining - units), t + remaining)
            : Double.NaN;
    safe &= t > 0 && atLeast(a, t + units, policy.overallBuffer);
    Outcome outcome =
        !known || estimated ? Outcome.UNKNOWN : safe ? Outcome.WITHIN_TARGET : Outcome.BELOW_TARGET;
    return new Result(
        outcome,
        impacts,
        before,
        after,
        max,
        units,
        unique.size(),
        estimated,
        snapshot.generation,
        baseline != null && !baseline.isEmpty() && !baseline.equals(snapshot.generation));
  }

  public static double percentage(long attended, long total) {
    return total > 0 ? attended * 100.0 / total : Double.NaN;
  }

  public static boolean atLeast(long a, long t, double target) {
    return t > 0
        && BigDecimal.valueOf(a)
                .multiply(BigDecimal.valueOf(100))
                .compareTo(BigDecimal.valueOf(t).multiply(BigDecimal.valueOf(target)))
            >= 0;
  }

  public static long requiredAttendance(long a, long t, double target) {
    validate(a, t, target);
    if (atLeast(a, t, target)) return 0;
    if (target == 100) return -1;
    if (target == 0) return 0;
    return BigDecimal.valueOf(target)
        .multiply(BigDecimal.valueOf(t))
        .subtract(BigDecimal.valueOf(a).multiply(BigDecimal.valueOf(100)))
        .divide(
            BigDecimal.valueOf(100).subtract(BigDecimal.valueOf(target)), 0, RoundingMode.CEILING)
        .max(BigDecimal.ZERO)
        .longValue();
  }

  public static long algebraicSkipCapacity(long a, long t, double target) {
    validate(a, t, target);
    if (target == 0) return Long.MAX_VALUE;
    return BigDecimal.valueOf(a)
        .multiply(BigDecimal.valueOf(100))
        .divide(BigDecimal.valueOf(target), 0, RoundingMode.FLOOR)
        .subtract(BigDecimal.valueOf(t))
        .max(BigDecimal.ZERO)
        .longValue();
  }

  public static long skipCapacity(long a, long t, double target, int remaining) {
    validate(a, t, target);
    if (remaining < 0) return -1;
    if (target == 0) return remaining;
    return Math.min(algebraicSkipCapacity(a, t, target), remaining);
  }

  private static void validate(long a, long t, double p) {
    if (a < 0 || t < 0 || a > t || !Double.isFinite(p) || p < 0 || p > 100)
      throw new IllegalArgumentException("Invalid attendance counts or target");
  }
}
