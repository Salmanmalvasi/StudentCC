package com.salmanmalvasi.studentcc.planning;

import android.app.Application;
import android.content.SharedPreferences;
import androidx.lifecycle.*;
import io.reactivex.rxjava3.android.schedulers.AndroidSchedulers;
import io.reactivex.rxjava3.core.Single;
import io.reactivex.rxjava3.disposables.CompositeDisposable;
import io.reactivex.rxjava3.schedulers.Schedulers;
import java.time.*;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;

/** Owns screen actions and saved selection; all Room reads and calculations run on IO. */
public class PlannerViewModel extends AndroidViewModel {
  public static final class State {
    public final AcademicSnapshot snapshot;
    public final ScheduleRepository schedule;
    public final AttendancePolicy policy;
    public final List<ScheduleRepository.Session> candidates, selected;
    public final List<PlanRepository.Plan> plans;
    public final AttendanceEngine.Result result;
    public final int missingSelections;
    public final String error;

    State(
        AcademicSnapshot snapshot,
        ScheduleRepository schedule,
        AttendancePolicy policy,
        List<ScheduleRepository.Session> candidates,
        List<ScheduleRepository.Session> selected,
        List<PlanRepository.Plan> plans,
        AttendanceEngine.Result result,
        int missing,
        String error) {
      this.snapshot = snapshot;
      this.schedule = schedule;
      this.policy = policy;
      this.candidates = candidates;
      this.selected = selected;
      this.plans = plans;
      this.result = result;
      missingSelections = missing;
      this.error = error;
    }
  }

  public final MutableLiveData<State> state = new MutableLiveData<>();
  public final MutableLiveData<String> error = new MutableLiveData<>();
  private final SavedStateHandle saved;
  private final AcademicRepository academics;
  private final PlanRepository plans;
  private final AttendancePolicyRepository policies;
  private final ScheduleOverrideRepository overrides;
  private final CompositeDisposable tasks = new CompositeDisposable();
  private final AtomicInteger revision = new AtomicInteger();
  private final AtomicInteger readFailures = new AtomicInteger();
  private boolean cleared;
  private AcademicSnapshot snapshot;
  private io.reactivex.rxjava3.disposables.Disposable computation;
  private final List<SharedPreferences> observed = new ArrayList<>();
  private final SharedPreferences.OnSharedPreferenceChangeListener listener;

  public PlannerViewModel(Application application, SavedStateHandle saved) {
    super(application);
    this.saved = saved;
    academics = new AcademicRepository(application);
    plans = new PlanRepository(application);
    policies = new AttendancePolicyRepository(application);
    overrides = new ScheduleOverrideRepository(application);
    listener =
        (p, k) -> new android.os.Handler(android.os.Looper.getMainLooper()).post(this::recalculate);
    for (String name :
        new String[] {
          "attendance_local_plans", "attendance_planning_policy", "dated_schedule_overrides"
        }) {
      SharedPreferences p = application.getSharedPreferences(name, 0);
      p.registerOnSharedPreferenceChangeListener(listener);
      observed.add(p);
    }
    tasks.add(
        academics
            .observe()
            .doOnNext(snapshot -> readFailures.set(0))
            .doOnError(e -> error.postValue("Academic data could not be loaded. Retrying."))
            .retryWhen(
                errors ->
                    errors.concatMap(
                        failure ->
                            io.reactivex.rxjava3.core.Observable.timer(
                                retryDelaySeconds(
                                    readFailures.updateAndGet(value -> Math.min(6, value + 1))),
                                java.util.concurrent.TimeUnit.SECONDS)))
            .observeOn(AndroidSchedulers.mainThread())
            .subscribe(
                this::acceptSnapshot,
                e -> error.setValue("Academic data could not be loaded. Try syncing VTOP.")));
  }

  private void acceptSnapshot(AcademicSnapshot next) {
    if (cleared) return;
    AcademicRepository.Scope incoming = new AcademicRepository.Scope(next.account, next.semester);
    if (!incoming.matches(AcademicRepository.scope(getApplication()))) return;
    if (snapshot != null) {
      AcademicRepository.Scope current =
          new AcademicRepository.Scope(snapshot.account, snapshot.semester);
      if (!incoming.matches(current)) {
        saved.set("edit_id", null);
        saved.set("baseline", null);
        saved.set("component_key", "");
        saved.set("sessions", new ArrayList<String>());
      }
    }
    snapshot = next;
    recalculate();
  }

  static long retryDelaySeconds(int attempt) {
    int exponent = Math.min(5, Math.max(0, attempt - 1));
    return Math.min(30L, 1L << exponent);
  }

  public String value(String key, String fallback) {
    String v = saved.get(key);
    return v == null ? fallback : v;
  }

  public String component() {
    return value("component_key", "");
  }

  public String mode() {
    return value("mode", "Dates");
  }

  public LocalDate from() {
    return parse(value("from", LocalDate.now(AcademicSnapshot.CAMPUS_ZONE).toString()));
  }

  public LocalDate to() {
    return parse(value("to", from().plusDays(6).toString()));
  }

  private static LocalDate parse(String v) {
    try {
      return LocalDate.parse(v);
    } catch (Exception e) {
      return LocalDate.now(AcademicSnapshot.CAMPUS_ZONE);
    }
  }

  public void setDates(LocalDate from, LocalDate to) {
    saved.set("from", from.toString());
    saved.set("to", to.toString());
    saved.set("sessions", new ArrayList<String>());
    recalculate();
  }

  public void setComponent(String key) {
    saved.set("component_key", key);
    saved.set("sessions", new ArrayList<String>());
    recalculate();
  }

  public void setMode(String mode) {
    saved.set("mode", mode);
    saved.set("sessions", new ArrayList<String>());
    recalculate();
  }

  public void toggleSession(String id, boolean selected) {
    ArrayList<String> ids = saved.get("sessions");
    ids = ids == null ? new ArrayList<>() : new ArrayList<>(ids);
    ids.remove(id);
    if (selected) ids.add(id);
    saved.set("sessions", ids);
    recalculate();
  }

  public void setTargets(double course, double buffer) {
    policies.save(scope(), new AttendancePolicy(course, buffer));
    recalculate();
  }

  public void setEnd(LocalDate end) {
    overrides.setEnd(scope(), end);
    TimetableReminderScheduler.request(getApplication());
    recalculate();
  }

  public void refresh() {
    academics.refresh();
  }

  private AcademicRepository.Scope scope() {
    return snapshot == null
        ? AcademicRepository.scope(getApplication())
        : new AcademicRepository.Scope(snapshot.account, snapshot.semester);
  }

  private void recalculate() {
    if (cleared || snapshot == null) return;
    final int request = revision.incrementAndGet();
    AcademicSnapshot source = snapshot;
    AcademicRepository.Scope scope = scope();
    String key = component(), mode = mode(), baseline = value("baseline", "");
    LocalDate from = from(), to = to();
    ArrayList<String> list = saved.get("sessions");
    Set<String> chosen = new HashSet<>(list == null ? Collections.emptyList() : list);
    if (computation != null) computation.dispose();
    computation =
        Single.fromCallable(
                () -> {
                  overrides.migrateCurrentWeek(getApplication(), scope);
                  ScheduleRepository schedule =
                      new ScheduleRepository(source, overrides.read(scope));
                  AttendancePolicy policy = policies.read(scope);
                  List<ScheduleRepository.Session> candidates = new ArrayList<>(),
                      selected = new ArrayList<>();
                  for (ScheduleRepository.Session s : schedule.between(from, to))
                    if (key.isEmpty() || key.equals(s.componentKey)) {
                      candidates.add(s);
                      if (mode.equals("Dates") || chosen.contains(s.id)) selected.add(s);
                    }
                  Set<String> resolved = new HashSet<>();
                  for (ScheduleRepository.Session s : selected) resolved.add(s.id);
                  int missing = 0;
                  if (mode.equals("Classes"))
                    for (String id : chosen) if (!resolved.contains(id)) missing++;
                  return new State(
                      source,
                      schedule,
                      policy,
                      Collections.unmodifiableList(candidates),
                      Collections.unmodifiableList(selected),
                      plans.read(scope),
                      AttendanceEngine.evaluate(source, schedule, policy, selected, baseline),
                      missing,
                      "");
                })
            .subscribeOn(Schedulers.io())
            .observeOn(AndroidSchedulers.mainThread())
            .subscribe(
                s -> {
                  if (request == revision.get()
                      && scope.matches(AcademicRepository.scope(getApplication()))) {
                    state.setValue(s);
                    error.setValue(null);
                  }
                },
                e ->
                    error.setValue(
                        e.getMessage() == null
                            ? "The plan could not be calculated."
                            : e.getMessage()));
  }

  public void save(String label) {
    State s = state.getValue();
    if (s == null || s.selected.isEmpty())
      throw new IllegalStateException("Select future sessions before saving");
    if (!scope().matches(AcademicRepository.scope(getApplication())))
      throw new IllegalStateException("Account or semester changed");
    PlanRepository.Plan p = new PlanRepository.Plan();
    p.id = saved.get("edit_id");
    p.label = AcademicSnapshot.clean(label).isEmpty() ? "Absence plan" : label.trim();
    p.baseline = s.snapshot.generation;
    p.from = from().toString();
    p.to = to().toString();
    p.componentKey = component();
    p.mode = mode();
    for (ScheduleRepository.Session session : s.selected) p.sessionIds.add(session.id);
    plans.save(scope(), p);
    saved.set("edit_id", p.id);
    saved.set("baseline", p.baseline);
    recalculate();
  }

  public void edit(PlanRepository.Plan p) {
    saved.set("edit_id", p.id);
    saved.set("baseline", p.baseline);
    saved.set("from", p.from);
    saved.set("to", p.to);
    saved.set("component_key", p.componentKey == null ? "" : p.componentKey);
    saved.set("mode", p.mode == null ? "Dates" : p.mode);
    saved.set("sessions", new ArrayList<>(p.sessionIds));
    recalculate();
  }

  public void newPlan() {
    saved.set("edit_id", null);
    saved.set("baseline", null);
    saved.set("sessions", new ArrayList<String>());
    recalculate();
  }

  public void cancel(String id) {
    plans.cancel(scope(), id);
    newPlan();
  }

  public void delete(String id) {
    plans.delete(scope(), id);
    newPlan();
  }

  @Override
  protected void onCleared() {
    cleared = true;
    tasks.dispose();
    if (computation != null) computation.dispose();
    for (SharedPreferences p : observed) p.unregisterOnSharedPreferenceChangeListener(listener);
  }
}
