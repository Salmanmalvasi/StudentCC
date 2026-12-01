package com.salmanmalvasi.studentcc.planning;

import android.content.Context;
import android.content.SharedPreferences;

/** Targets are local user preferences; they do not claim verified campus eligibility. */
public final class AttendancePolicyRepository {
  private final SharedPreferences prefs;

  public AttendancePolicyRepository(Context c) {
    this(c.getSharedPreferences("attendance_planning_policy", Context.MODE_PRIVATE));
  }

  public AttendancePolicyRepository(SharedPreferences p) {
    prefs = p;
  }

  public AttendancePolicy read(AcademicRepository.Scope scope) {
    String key = scope.key();
    try {
      return new AttendancePolicy(
          Double.parseDouble(prefs.getString(key + "_course", "75")),
          Double.parseDouble(prefs.getString(key + "_buffer", "85")));
    } catch (Exception e) {
      return AttendancePolicy.defaults();
    }
  }

  public void save(AcademicRepository.Scope scope, AttendancePolicy policy) {
    if (scope.account.isEmpty() || scope.semester.isEmpty())
      throw new IllegalStateException("Select an account and semester");
    prefs
        .edit()
        .putString(scope.key() + "_course", Double.toString(policy.courseMinimum))
        .putString(scope.key() + "_buffer", Double.toString(policy.overallBuffer))
        .apply();
  }
}
