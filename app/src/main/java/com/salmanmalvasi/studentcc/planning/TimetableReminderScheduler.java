package com.salmanmalvasi.studentcc.planning;

import android.app.*;
import android.content.*;
import android.os.*;
import com.salmanmalvasi.studentcc.helpers.SettingsRepository;
import com.salmanmalvasi.studentcc.receivers.TimetableNotificationReceiver;
import java.time.*;

/** Existing class reminders use dated sessions. Local absence plans never create reminders. */
public final class TimetableReminderScheduler {
  private static final Handler handler = new Handler(Looper.getMainLooper());
  private static Runnable pending;

  public static synchronized void request(Context context) {
    Context app = context.getApplicationContext();
    if (pending != null) handler.removeCallbacks(pending);
    pending =
        () ->
            io.reactivex.rxjava3.core.Completable.fromAction(() -> schedule(app))
                .subscribeOn(io.reactivex.rxjava3.schedulers.Schedulers.io())
                .subscribe(
                    () -> {},
                    e ->
                        android.util.Log.w(
                            "TimetableReminders", "Could not schedule class reminders", e));
    handler.postDelayed(pending, 500);
  }

  public static synchronized void cancel(Context context) {
    AlarmManager alarms = (AlarmManager) context.getSystemService(Context.ALARM_SERVICE);
    if (alarms == null) return;
    android.content.SharedPreferences prefs = SettingsRepository.getSharedPreferences(context);
    int count = prefs.getInt("dated_class_alarm_count", 0);
    for (int i = 0; i < count; i++) {
      PendingIntent p =
          PendingIntent.getBroadcast(
              context,
              100000 + i,
              new Intent(context, TimetableNotificationReceiver.class),
              PendingIntent.FLAG_NO_CREATE | PendingIntent.FLAG_IMMUTABLE);
      if (p != null) {
        alarms.cancel(p);
        p.cancel();
      }
    }
    prefs.edit().putInt("dated_class_alarm_count", 0).apply();
  }

  private static synchronized void schedule(Context context) {
    AcademicSnapshot snapshot = new AcademicRepository(context).read();
    ScheduleOverrideRepository overrides = new ScheduleOverrideRepository(context);
    ScheduleRepository schedule =
        new ScheduleRepository(
            snapshot,
            overrides.read(new AcademicRepository.Scope(snapshot.account, snapshot.semester)));
    AlarmManager alarms = (AlarmManager) context.getSystemService(Context.ALARM_SERVICE);
    if (alarms == null) return;
    android.content.SharedPreferences prefs = SettingsRepository.getSharedPreferences(context);
    cancel(context);
    if (!snapshot.scopeVerified || snapshot.account.isEmpty() || snapshot.semester.isEmpty()) {
      prefs.edit().putInt("dated_class_alarm_count", 0).apply();
      return;
    }
    LocalDate today = snapshot.today(), end = today.plusDays(55);
    if (schedule.teachingEnd != null && schedule.teachingEnd.isBefore(end))
      end = schedule.teachingEnd;
    int count = 0;
    for (LocalDate date = today; !date.isAfter(end); date = date.plusDays(1))
      for (ScheduleRepository.Session session : schedule.onDate(date)) {
        long start =
            date.atTime(session.start)
                .atZone(AcademicSnapshot.CAMPUS_ZONE)
                .toInstant()
                .toEpochMilli();
        for (long trigger : new long[] {start - 30 * 60 * 1000L, start})
          if (trigger > System.currentTimeMillis()) {
            Intent intent = new Intent(context, TimetableNotificationReceiver.class);
            PendingIntent p =
                PendingIntent.getBroadcast(
                    context,
                    100000 + count++,
                    intent,
                    PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
            if (Build.VERSION.SDK_INT < 31 || alarms.canScheduleExactAlarms())
              alarms.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, trigger, p);
            else alarms.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, trigger, p);
          }
      }
    prefs.edit().putInt("dated_class_alarm_count", count).apply();
  }
}
