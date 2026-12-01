package com.salmanmalvasi.studentcc.planning;

import android.content.Context;
import java.time.LocalDate;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Non-destructive local simulation overlay resolved from saved PlanRepository entries. */
public final class AttendanceSimulation {
  public static final String PREVIEW_PLAN_ID_PREFIX = "calculator_preview_";

  private AttendanceSimulation() {}

  public static final class Overlay {
    public final Map<String, Integer> missedByComponent;
    public final Map<Integer, Integer> missedByCourseId;
    public final int totalMissed;
    public final int officialAttended;
    public final int officialTotal;
    public final int simulatedTotal;
    public final double officialPercentage;
    public final double simulatedPercentage;
    public final String activePlanLabel;
    public final String activePlanMode;

    Overlay(
        Map<String, Integer> missedByComponent,
        Map<Integer, Integer> missedByCourseId,
        int totalMissed,
        int officialAttended,
        int officialTotal,
        String activePlanLabel,
        String activePlanMode) {
      this.missedByComponent = Collections.unmodifiableMap(missedByComponent);
      this.missedByCourseId = Collections.unmodifiableMap(missedByCourseId);
      this.totalMissed = totalMissed;
      this.officialAttended = officialAttended;
      this.officialTotal = officialTotal;
      this.simulatedTotal = officialTotal + totalMissed;
      this.officialPercentage =
          officialTotal > 0 ? AttendanceEngine.percentage(officialAttended, officialTotal) : 0.0;
      this.simulatedPercentage =
          simulatedTotal > 0 ? AttendanceEngine.percentage(officialAttended, simulatedTotal) : 0.0;
      this.activePlanLabel = activePlanLabel == null ? "" : activePlanLabel;
      this.activePlanMode = activePlanMode == null ? "" : activePlanMode;
    }

    public boolean isActive() {
      return totalMissed > 0;
    }

    public int missedForComponent(String componentKey) {
      return componentKey == null ? 0 : missedByComponent.getOrDefault(componentKey, 0);
    }

    public int missedForCourse(int courseId) {
      return missedByCourseId.getOrDefault(courseId, 0);
    }
  }

  public static Overlay empty() {
    return new Overlay(
        Collections.emptyMap(), Collections.emptyMap(), 0, 0, 0, "", "");
  }

  public static Overlay load(Context context) {
    if (context == null) return empty();
    try {
      AcademicSnapshot snapshot = new AcademicRepository(context).read();
      AcademicRepository.Scope scope =
          new AcademicRepository.Scope(snapshot.account, snapshot.semester);
      if (scope.account.isEmpty() || scope.semester.isEmpty()) {
        return empty();
      }
      ScheduleRepository.Overrides overrides =
          new ScheduleOverrideRepository(context).read(scope);
      ScheduleRepository schedule = new ScheduleRepository(snapshot, overrides);
      List<PlanRepository.Plan> plans = new PlanRepository(context).read(scope);
      return evaluate(snapshot, schedule, plans);
    } catch (Exception ignored) {
      return empty();
    }
  }

  public static Overlay evaluate(
      AcademicSnapshot snapshot,
      ScheduleRepository schedule,
      List<PlanRepository.Plan> plans) {
    if (snapshot == null) return empty();
    int officialAttended = 0;
    int officialTotal = 0;
    for (AcademicSnapshot.Component component : snapshot.components.values()) {
      if (!component.attendanceRequired || !component.known()) continue;
      officialAttended += component.attended;
      officialTotal += component.total;
    }

    Map<String, Integer> missedByComponent = new LinkedHashMap<>();
    Map<Integer, Integer> missedByCourseId = new HashMap<>();
    int totalMissed = 0;
    String activeLabel = "";
    String activeMode = "";

    if (schedule != null && plans != null && !plans.isEmpty()) {
      Set<String> seenSessionIds = new HashSet<>();
      for (PlanRepository.Plan plan : plans) {
        if (plan == null || plan.cancelled || plan.sessionIds == null || plan.sessionIds.isEmpty()) {
          continue;
        }
        if (plan.baseline != null
            && !plan.baseline.isEmpty()
            && !plan.baseline.equals(snapshot.generation)) {
          continue;
        }
        LocalDate from = parseDate(plan.from);
        LocalDate to = parseDate(plan.to);
        if (from == null || to == null || to.isBefore(from)) {
          continue;
        }
        Set<String> planIds = new HashSet<>(plan.sessionIds);
        boolean matchedPlan = false;
        for (ScheduleRepository.Session session : schedule.between(from, to)) {
          if (!planIds.contains(session.id) || !seenSessionIds.add(session.id)) {
            continue;
          }
          matchedPlan = true;
          missedByComponent.put(
              session.componentKey,
              missedByComponent.getOrDefault(session.componentKey, 0) + session.units);
          AcademicSnapshot.Component component = snapshot.components.get(session.componentKey);
          if (component != null) {
            missedByCourseId.put(
                component.courseId,
                missedByCourseId.getOrDefault(component.courseId, 0) + session.units);
          }
          totalMissed += session.units;
        }
        if (matchedPlan && activeLabel.isEmpty()) {
          activeLabel = plan.label != null ? plan.label : "";
          activeMode = plan.mode != null ? plan.mode : "";
        }
      }
    }

    return new Overlay(
        missedByComponent,
        missedByCourseId,
        totalMissed,
        officialAttended,
        officialTotal,
        activeLabel,
        activeMode);
  }

  public static void saveCalculatorPreview(
      Context context,
      AcademicSnapshot snapshot,
      LocalDate from,
      LocalDate to,
      String mode,
      List<ScheduleRepository.Session> sessions) {
    if (context == null || snapshot == null || sessions == null || sessions.isEmpty()) return;
    AcademicRepository.Scope scope =
        new AcademicRepository.Scope(snapshot.account, snapshot.semester);
    PlanRepository repo = new PlanRepository(context);
    for (PlanRepository.Plan existing : repo.read(scope)) {
      if (!existing.cancelled
          && existing.id != null
          && existing.id.startsWith(PREVIEW_PLAN_ID_PREFIX)) {
        repo.delete(scope, existing.id);
      }
    }
    PlanRepository.Plan plan = new PlanRepository.Plan();
    plan.id = PREVIEW_PLAN_ID_PREFIX + scope.key();
    plan.label = from + " to " + to;
    plan.baseline = snapshot.generation;
    plan.from = from.toString();
    plan.to = to.toString();
    plan.componentKey = "";
    plan.mode = mode;
    for (ScheduleRepository.Session session : sessions) {
      plan.sessionIds.add(session.id);
    }
    repo.save(scope, plan);
  }

  public static void clearActivePlans(Context context) {
    if (context == null) return;
    AcademicRepository.Scope scope = AcademicRepository.scope(context);
    if (scope.account.isEmpty() || scope.semester.isEmpty()) return;
    PlanRepository repo = new PlanRepository(context);
    for (PlanRepository.Plan existing : repo.read(scope)) {
      if (!existing.cancelled && existing.id != null) {
        repo.delete(scope, existing.id);
      }
    }
  }

  private static LocalDate parseDate(String raw) {
    if (raw == null || raw.trim().isEmpty()) return null;
    try {
      return LocalDate.parse(raw.trim());
    } catch (Exception ignored) {
      return null;
    }
  }
}
