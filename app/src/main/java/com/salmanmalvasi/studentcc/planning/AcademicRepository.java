package com.salmanmalvasi.studentcc.planning;

import android.content.Context;
import android.content.SharedPreferences;
import androidx.room.InvalidationTracker;
import com.salmanmalvasi.studentcc.helpers.AppDatabase;
import com.salmanmalvasi.studentcc.helpers.SettingsRepository;
import com.salmanmalvasi.studentcc.integrations.studentcc.StudentCCSemesterResolver;
import io.reactivex.rxjava3.core.Observable;
import io.reactivex.rxjava3.core.ObservableEmitter;
import io.reactivex.rxjava3.core.Single;
import io.reactivex.rxjava3.schedulers.Schedulers;
import io.reactivex.rxjava3.subjects.PublishSubject;
import io.reactivex.rxjava3.subjects.Subject;
import java.util.Set;
import java.util.concurrent.TimeUnit;

/** Reads one Room transaction on IO; only completed, scoped ingestion verifies ownership. */
public final class AcademicRepository {
  private final Context context;
  private final AppDatabase database;
  private final Subject<Integer> refreshes = PublishSubject.<Integer>create().toSerialized();

  public AcademicRepository(Context context) {
    this.context = context.getApplicationContext();
    database = AppDatabase.getInstance(this.context);
  }

  public static final class Scope {
    public final String account, semester;

    public Scope(String account, String semester) {
      this.account = AcademicSnapshot.clean(account).toUpperCase(java.util.Locale.ROOT);
      this.semester = AcademicSnapshot.clean(semester);
    }

    public boolean matches(Scope other) {
      return account.equals(other.account) && semester.equals(other.semester);
    }

    public String key() {
      return AcademicSnapshot.digest(account + "\n" + semester);
    }
  }

  public static Scope scope(Context context) {
    SharedPreferences p = SettingsRepository.getSharedPreferences(context);
    String account = SettingsRepository.getAuthorizedUsername(context);
    String selected = p.getString("semester", "");
    String semester =
        StudentCCSemesterResolver.resolve(
            selected,
            p.getString("semestersMapJson", ""),
            p.getString("semesterID", p.getString("semesterSubId", "")));
    if (semester.isEmpty()
        && AcademicSnapshot.clean(selected).isEmpty()
        && account.equals(p.getString("last_vtop_semester_owner", "")))
      semester = p.getString("last_vtop_semester_id", "");
    return new Scope(account, semester);
  }

  public static SharedPreferences metadata(Context context) {
    return context.getSharedPreferences("academic_snapshot_scope", Context.MODE_PRIVATE);
  }

  public Single<AcademicSnapshot> load() {
    return Single.fromCallable(this::read).subscribeOn(Schedulers.io());
  }

  /** Refreshes through the same latest-only stream used for Room and scope invalidations. */
  public void refresh() {
    refreshes.onNext(1);
  }

  /** Caller must be off the main thread. */
  public AcademicSnapshot read() {
    Scope before = scope(context);
    SharedPreferences m = metadata(context);
    long now = System.currentTimeMillis(), updated = m.getLong("updated", 0);
    boolean owner =
        before.account.equals(m.getString("account", ""))
            && before.semester.equals(m.getString("semester", ""));
    AcademicSnapshot.Raw raw = database.academicSnapshotDao().read();
    AcademicSnapshot candidate =
        new AcademicSnapshot(before.account, before.semester, now, updated, owner, false, raw);
    boolean verified =
        owner
            && candidate.attendanceFingerprint.equals(m.getString("fingerprint", ""))
            && before.matches(scope(context));
    java.util.Map<String, Long> timestamps = new java.util.LinkedHashMap<>();
    com.salmanmalvasi.studentcc.sync.DataFreshnessManager freshness =
        com.salmanmalvasi.studentcc.sync.DataFreshnessManager.getInstance();
    for (String dataset :
        new String[] {"profile_courses", "timetable", "calendar", "detailed_attendance", "marks"})
      timestamps.put(dataset, freshness.getLastRefreshTime(context, dataset));
    return new AcademicSnapshot(
        before.account,
        before.semester,
        now,
        updated,
        verified,
        m.getBoolean("syncing", false),
        raw,
        timestamps);
  }

  public Observable<AcademicSnapshot> observe() {
    Observable<Integer> changes =
        Observable.create(
            rawEmitter -> {
              ObservableEmitter<Integer> emitter = rawEmitter.serialize();
              InvalidationTracker.Observer observer =
                  new InvalidationTracker.Observer(
                      "courses",
                      "slots",
                      "timetable",
                      "attendance",
                      "attendance_records",
                      "calendar_events",
                      "exams") {
                    @Override
                    public void onInvalidated(Set<String> tables) {
                      if (!emitter.isDisposed()) emitter.onNext(1);
                    }
                  };
              SharedPreferences settings = SettingsRepository.getSharedPreferences(context),
                  meta = metadata(context);
              SharedPreferences.OnSharedPreferenceChangeListener listener =
                  (p, k) -> {
                    boolean relevant = p == meta || isRelevantSettingKey(k);
                    if (relevant && !emitter.isDisposed()) emitter.onNext(1);
                  };
              database.getInvalidationTracker().addObserver(observer);
              settings.registerOnSharedPreferenceChangeListener(listener);
              meta.registerOnSharedPreferenceChangeListener(listener);
              emitter.setCancellable(
                  () -> {
                    database.getInvalidationTracker().removeObserver(observer);
                    settings.unregisterOnSharedPreferenceChangeListener(listener);
                    meta.unregisterOnSharedPreferenceChangeListener(listener);
                  });
              emitter.onNext(1);
            });
    Observable<Integer> coalesced = immediateThenDebounced(changes, Schedulers.computation());
    return Observable.merge(
            coalesced, refreshes, Observable.interval(30, TimeUnit.SECONDS).map(ignored -> 1))
        .switchMapSingle(v -> load());
  }

  static Observable<Integer> immediateThenDebounced(
      Observable<Integer> changes, io.reactivex.rxjava3.core.Scheduler scheduler) {
    return changes.publish(
        shared ->
            Observable.merge(
                shared.take(1), shared.skip(1).debounce(100, TimeUnit.MILLISECONDS, scheduler)));
  }

  static boolean isRelevantSettingKey(String key) {
    return key == null
        || java.util.Arrays.asList(
                "verified_username",
                "username",
                "semester",
                "semestersMapJson",
                "semesterID",
                "semesterSubId",
                "last_vtop_semester_owner",
                "last_vtop_semester_id",
                "isVTOPSignedIn")
            .contains(key);
  }

  public static boolean isCurrent(Context c, String account, String semester) {
    return new Scope(account, semester).matches(scope(c));
  }

  public static void beginSync(Context c, String account, String semester) {
    if (isCurrent(c, account, semester)) metadata(c).edit().putBoolean("syncing", true).apply();
  }

  public static void endSync(Context c) {
    metadata(c).edit().putBoolean("syncing", false).apply();
  }

  /** Called after successful official summary writes, never after login or OD alone. */
  public static boolean completeIngestion(Context c, String account, String semester) {
    if (!isCurrent(c, account, semester)) return false;
    AcademicSnapshot s =
        new AcademicSnapshot(
            account,
            semester,
            System.currentTimeMillis(),
            System.currentTimeMillis(),
            true,
            false,
            AppDatabase.getInstance(c).academicSnapshotDao().read());
    if (!s.scopeVerified || s.components.isEmpty() || !isCurrent(c, account, semester))
      return false;
    return metadata(c)
        .edit()
        .putString("account", s.account)
        .putString("semester", s.semester)
        .putString("fingerprint", s.attendanceFingerprint)
        .putLong("updated", s.capturedAt)
        .commit();
  }
}
