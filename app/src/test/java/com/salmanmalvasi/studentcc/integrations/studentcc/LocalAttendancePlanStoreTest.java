package com.salmanmalvasi.studentcc.integrations.studentcc;

import static org.junit.Assert.*;

import com.salmanmalvasi.studentcc.planning.*;
import java.util.Arrays;
import org.junit.Test;

public class LocalAttendancePlanStoreTest {
  private PlanRepository.Plan plan() {
    PlanRepository.Plan p = new PlanRepository.Plan();
    p.label = "Travel";
    p.from = "2026-11-27";
    p.to = "2026-11-28";
    p.baseline = "generation_a";
    p.componentKey = "class70_theory";
    p.mode = "Classes";
    p.sessionIds = Arrays.asList("session_one", "session_two");
    return p;
  }

  @Test
  public void savedPlansSurviveProcessRecreationAndUseStableIds() {
    StudentCCSharingStoreTest.TestPreferences preferences =
        new StudentCCSharingStoreTest.TestPreferences();
    AcademicRepository.Scope scope = new AcademicRepository.Scope("ACCOUNT_A", "CH2026271");
    PlanRepository repository = new PlanRepository(preferences);
    PlanRepository.Plan p = repository.save(scope, plan());
    PlanRepository.Plan restored = new PlanRepository(preferences).read(scope).get(0);
    assertEquals(p.id, restored.id);
    String persisted = preferences.getString(scope.key(), "[]");
    assertTrue(persisted.contains("\"sessionIds\""));
    assertTrue(persisted.contains("\"baseline\""));
    assertTrue(persisted.contains("\"account\""));
    assertEquals(p.baseline, restored.baseline);
    assertEquals(p.sessionIds, restored.sessionIds);
    assertEquals("class70_theory", restored.componentKey);
  }

  @Test
  public void otherAccountsAndSemestersCannotReadPlan() {
    PlanRepository repository = new PlanRepository(new StudentCCSharingStoreTest.TestPreferences());
    repository.save(new AcademicRepository.Scope("ACCOUNT_A", "CH2026271"), plan());
    assertTrue(repository.read(new AcademicRepository.Scope("ACCOUNT_B", "CH2026271")).isEmpty());
    assertTrue(repository.read(new AcademicRepository.Scope("ACCOUNT_A", "CH2026275")).isEmpty());
    assertEquals(1, repository.read(new AcademicRepository.Scope("account_a", "CH2026271")).size());
  }

  @Test
  public void editCancelAndDeleteAffectOnlyLocalPlan() {
    PlanRepository repository = new PlanRepository(new StudentCCSharingStoreTest.TestPreferences());
    AcademicRepository.Scope scope = new AcademicRepository.Scope("ACCOUNT_A", "CH2026271");
    PlanRepository.Plan p = repository.save(scope, plan());
    p.label = "Updated travel";
    repository.save(scope, p);
    assertEquals(1, repository.read(scope).size());
    assertEquals("Updated travel", repository.read(scope).get(0).label);
    repository.cancel(scope, p.id);
    assertTrue(repository.read(scope).get(0).cancelled);
    repository.delete(scope, p.id);
    assertTrue(repository.read(scope).isEmpty());
  }

  @Test
  public void targetsPersistAndStayScoped() {
    StudentCCSharingStoreTest.TestPreferences preferences =
        new StudentCCSharingStoreTest.TestPreferences();
    AttendancePolicyRepository repository = new AttendancePolicyRepository(preferences);
    AcademicRepository.Scope scope = new AcademicRepository.Scope("ACCOUNT_A", "CH2026271");
    repository.save(scope, new AttendancePolicy(80, 90));
    assertEquals(80, new AttendancePolicyRepository(preferences).read(scope).courseMinimum, 0);
    assertEquals(90, repository.read(scope).overallBuffer, 0);
    assertEquals(
        75,
        repository.read(new AcademicRepository.Scope("ACCOUNT_B", "CH2026271")).courseMinimum,
        0);
  }

  @Test(expected = IllegalStateException.class)
  public void unscopedPlanCannotBeSaved() {
    new PlanRepository(new StudentCCSharingStoreTest.TestPreferences())
        .save(new AcademicRepository.Scope("", ""), plan());
  }
}
