package com.salmanmalvasi.studentcc.planning;

import android.content.Context;
import android.content.SharedPreferences;
import com.google.gson.Gson;
import com.google.gson.annotations.SerializedName;
import com.salmanmalvasi.studentcc.helpers.SettingsRepository;
import java.time.*;
import java.util.*;

/** Explicit dated overrides shared by Home, planner, calendar and widgets. */
public final class ScheduleOverrideRepository {
  private static class Saved {
    @SerializedName("days")
    Map<String, Integer> days = new HashMap<>();

    @SerializedName("end")
    String end;
  }

  private final SharedPreferences prefs;
  private final Gson gson = new Gson();

  public ScheduleOverrideRepository(Context c) {
    prefs = c.getSharedPreferences("dated_schedule_overrides", Context.MODE_PRIVATE);
  }

  private Saved saved(AcademicRepository.Scope s) {
    try {
      Saved r = gson.fromJson(prefs.getString(s.key(), "{}"), Saved.class);
      return r == null ? new Saved() : r;
    } catch (Exception e) {
      return new Saved();
    }
  }

  public ScheduleRepository.Overrides read(AcademicRepository.Scope s) {
    Saved data = saved(s);
    ScheduleRepository.Overrides r = new ScheduleRepository.Overrides();
    if (data.days != null)
      for (Map.Entry<String, Integer> e : data.days.entrySet())
        try {
          if (e.getValue() >= -1 && e.getValue() <= 6)
            r.followDay.put(LocalDate.parse(e.getKey()), e.getValue());
        } catch (Exception ignored) {
        }
    try {
      if (data.end != null) r.teachingEnd = LocalDate.parse(data.end);
    } catch (Exception ignored) {
    }
    return r;
  }

  public void setDay(AcademicRepository.Scope s, LocalDate date, Integer follow) {
    if (follow != null && (follow < -1 || follow > 6))
      throw new IllegalArgumentException("Invalid weekday");
    Saved data = saved(s);
    if (data.days == null) data.days = new HashMap<>();
    if (follow == null) data.days.remove(date.toString());
    else data.days.put(date.toString(), follow);
    prefs.edit().putString(s.key(), gson.toJson(data)).apply();
  }

  public void setEnd(AcademicRepository.Scope s, LocalDate end) {
    Saved data = saved(s);
    data.end = end == null ? null : end.toString();
    prefs.edit().putString(s.key(), gson.toJson(data)).apply();
  }

  public static LocalDate dateForWeekday(int index) {
    LocalDate today = LocalDate.now(AcademicSnapshot.CAMPUS_ZONE);
    return today.minusDays(today.getDayOfWeek().getValue() % 7).plusDays(index);
  }

  /** Read only the legacy current-week flags; old weeks must not leak into forecasts. */
  public void migrateCurrentWeek(Context c, AcademicRepository.Scope scope) {
    SharedPreferences legacy = SettingsRepository.getSharedPreferences(c);
    Calendar now = Calendar.getInstance(TimeZone.getTimeZone("Asia/Kolkata"));
    String week = now.get(Calendar.YEAR) + "-W" + now.get(Calendar.WEEK_OF_YEAR);
    if (!week.equals(legacy.getString("week_override_key", ""))
        || prefs.getBoolean(scope.key() + "_migrated_" + week, false)) return;
    for (int i = 0; i < 7; i++) {
      if (legacy.getBoolean("holiday_" + i, false)) setDay(scope, dateForWeekday(i), -1);
      else {
        int follow = legacy.getInt("working_override_" + i, -1);
        if (follow >= 0 && follow <= 6) setDay(scope, dateForWeekday(i), follow);
      }
    }
    prefs.edit().putBoolean(scope.key() + "_migrated_" + week, true).apply();
  }
}
