package com.salmanmalvasi.studentcc.planning;

import android.app.Application;
import androidx.lifecycle.SavedStateHandle;

/**
 * Official attendance and forecasts use the planner's same state pipeline, with no selected
 * absences.
 */
public final class AttendanceViewModel extends PlannerViewModel {
  public AttendanceViewModel(Application application, SavedStateHandle saved) {
    super(application, official(saved));
  }

  private static SavedStateHandle official(SavedStateHandle saved) {
    saved.set("mode", "Classes");
    saved.set("sessions", new java.util.ArrayList<String>());
    return saved;
  }
}
