package com.salmanmalvasi.studentcc.planning;

import static androidx.test.espresso.Espresso.onView;
import static androidx.test.espresso.action.ViewActions.*;
import static org.junit.Assert.*;

import android.content.Context;
import android.content.Intent;
import android.view.View;
import android.widget.Spinner;
import android.widget.TextView;
import androidx.test.core.app.*;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import com.salmanmalvasi.studentcc.R;
import com.salmanmalvasi.studentcc.activities.MainActivity;
import com.salmanmalvasi.studentcc.fragments.AttendanceCalculatorFragment;
import com.salmanmalvasi.studentcc.helpers.*;
import com.salmanmalvasi.studentcc.models.*;
import java.time.*;
import java.util.*;
import org.junit.*;
import org.junit.runner.RunWith;

@RunWith(AndroidJUnit4.class)
public class ConnectedPlanningTest {
  private Context context;
  private AppDatabase database;
  private AcademicRepository.Scope scope;
  private LocalDate day;

  @Before
  public void seed() {
    context = ApplicationProvider.getApplicationContext();
    com.google.firebase.inappmessaging.FirebaseInAppMessaging.getInstance()
        .setMessagesSuppressed(true);
    database = AppDatabase.getInstance(context);
    day = LocalDate.now(AcademicSnapshot.CAMPUS_ZONE).plusDays(1);
    seedScope(new AcademicRepository.Scope("SYNTHETIC_PLANNING", "CH2026271"), 70, 90);
  }

  private void seedScope(AcademicRepository.Scope next, int firstCourseId, int attended) {
    scope = next;
    SettingsRepository.recordAuthenticatedUsername(context, scope.account);
    SettingsRepository.getSharedPreferences(context)
        .edit()
        .putString("semester", scope.semester)
        .commit();
    AcademicRepository.metadata(context).edit().clear().commit();
    database.clearAllTables();
    List<Course> courses = new ArrayList<>();
    List<Slot> slots = new ArrayList<>();
    List<Attendance> attendance = new ArrayList<>();
    List<Timetable> periods = new ArrayList<>();
    for (int i = 0; i < 2; i++) {
      Course c = new Course();
      c.id = firstCourseId + i;
      c.code = "CSE1001";
      c.title = "Database Systems";
      c.type = i == 0 ? "theory" : "lab";
      c.semesterId = scope.semester;
      c.vtopClassId = "SYNTHETIC_CLASS" + i;
      courses.add(c);
      Attendance a = new Attendance();
      a.courseId = c.id;
      a.attended = attended;
      a.total = 100;
      a.percentage = attended;
      attendance.add(a);
      for (int j = 0; j < 2; j++) {
        Slot s = new Slot();
        s.id = 2 + i * 2 + j;
        s.courseId = c.id;
        s.slot = i == 0 ? "A1" : "L" + (j + 1);
        slots.add(s);
        Timetable p = new Timetable();
        p.startTime = (10 + i * 3 + j) + ":00";
        p.endTime = (10 + i * 3 + j) + ":50";
        int weekday = day.getDayOfWeek().getValue() % 7;
        switch (weekday) {
          case 0:
            p.sunday = s.id;
            break;
          case 1:
            p.monday = s.id;
            break;
          case 2:
            p.tuesday = s.id;
            break;
          case 3:
            p.wednesday = s.id;
            break;
          case 4:
            p.thursday = s.id;
            break;
          case 5:
            p.friday = s.id;
            break;
          case 6:
            p.saturday = s.id;
        }
        periods.add(p);
      }
    }
    database.coursesDao().insertCourses(courses).blockingAwait();
    database.coursesDao().insertSlots(slots).blockingAwait();
    database.attendanceDao().insert(attendance).blockingAwait();
    database.timetableDao().insert(periods).blockingAwait();
    LocalDate end = day.plusDays(14);
    database
        .calendarEventDao()
        .insertAll(
            Arrays.asList(
                new CalendarEvent(
                    end.format(
                        java.time.format.DateTimeFormatter.ofPattern("MMMM uuuu", Locale.ENGLISH)),
                    end.getDayOfMonth(),
                    "Last Instructional Day",
                    "Instructional Day",
                    "",
                    "Academic")));
    assertTrue(AcademicRepository.completeIngestion(context, scope.account, scope.semester));
  }

  private void awaitCalculatorLoaded(ActivityScenario<PlanningTestActivity> scenario)
      throws Exception {
    long until = System.currentTimeMillis() + 10000;
    java.util.concurrent.atomic.AtomicBoolean ready =
        new java.util.concurrent.atomic.AtomicBoolean();
    while (System.currentTimeMillis() < until) {
      scenario.onActivity(
          a -> {
            Spinner spinner = a.findViewById(R.id.spinner_courses);
            ready.set(spinner != null && spinner.getAdapter() != null && spinner.getAdapter().getCount() >= 3);
          });
      if (ready.get()) return;
      Thread.sleep(100);
    }
    fail("AttendanceCalculatorFragment did not populate separated course components");
  }

  private void awaitCalendarViewModelState(
      ActivityScenario<PlanningTestActivity> scenario,
      java.util.function.Predicate<PlannerViewModel.State> expected)
      throws Exception {
    long until = System.currentTimeMillis() + 10000;
    java.util.concurrent.atomic.AtomicBoolean ready =
        new java.util.concurrent.atomic.AtomicBoolean();
    while (System.currentTimeMillis() < until) {
      scenario.onActivity(
          a -> {
            androidx.fragment.app.Fragment current =
                a.getSupportFragmentManager()
                    .findFragmentById(R.id.frame_layout_fragment_container);
            if (!(current instanceof com.salmanmalvasi.studentcc.fragments.CalendarFragment)) {
              ready.set(false);
              return;
            }
            AttendanceViewModel vm =
                new androidx.lifecycle.ViewModelProvider(current).get(AttendanceViewModel.class);
            PlannerViewModel.State state = vm.state.getValue();
            ready.set(state != null && expected.test(state));
          });
      if (ready.get()) return;
      Thread.sleep(100);
    }
    fail("AttendanceViewModel did not publish expected state");
  }

  @Test
  public void calculatorKeepsTheoryAndLabSeparateAndDoesNotMutateOfficialAttendance()
      throws Exception {
    try (ActivityScenario<PlanningTestActivity> scenario =
        ActivityScenario.launch(PlanningTestActivity.class)) {
      awaitCalculatorLoaded(scenario);
      scenario.onActivity(
          a -> {
            Spinner spinner = a.findViewById(R.id.spinner_courses);
            // Overall + CSE1001 Theory + CSE1001 Lab = 3 distinct entries
            assertEquals(3, spinner.getAdapter().getCount());
          });
      SkipAdvisorEngine engine = new SkipAdvisorEngine(context);
      SkipAdvisorEngine.SemesterProjection proj = engine.calculateSemesterEndProjection();
      assertEquals(2, proj.courseProjections.size());
      assertFalse(engine.calculateRecommendations().isEmpty());

      // Official Room attendance remains 90/100 before & after recreation
      scenario.recreate();
      awaitCalculatorLoaded(scenario);
      for (Attendance a : database.attendanceDao().getAll().blockingGet()) {
        assertEquals(Integer.valueOf(90), a.attended);
        assertEquals(Integer.valueOf(100), a.total);
      }
    }
  }

  @Test
  public void datedCalendarSkipAdvisorAndTimetableResolveTheSameOverride() {
    ScheduleOverrideRepository overrides = new ScheduleOverrideRepository(context);
    LocalDate saturday =
        day.with(java.time.temporal.TemporalAdjusters.nextOrSame(DayOfWeek.SATURDAY));
    overrides.setDay(scope, saturday, day.getDayOfWeek().getValue() % 7);
    AcademicSnapshot snapshot = new AcademicRepository(context).read();
    ScheduleRepository schedule = new ScheduleRepository(snapshot, overrides.read(scope));
    assertEquals(
        schedule.onDate(saturday).size(), TimetableRepository.onDate(context, saturday).size());
    overrides.setDay(scope, saturday, -1);
    assertTrue(TimetableRepository.onDate(context, saturday).isEmpty());
  }

  @Test
  public void earlierAccountCannotPublishItsAttendanceIntoNewScope() {
    SettingsRepository.recordAuthenticatedUsername(context, "SYNTHETIC_OTHER");
    assertFalse(AcademicRepository.completeIngestion(context, scope.account, scope.semester));
    assertFalse(new AcademicRepository(context).read().scopeVerified);
  }

  @Test
  public void retainedViewModelPublishesLatestScopeAfterHiddenReseed() throws Exception {
    Intent intent = new Intent(context, PlanningTestActivity.class).putExtra("fragment", "calendar");
    try (ActivityScenario<PlanningTestActivity> scenario = ActivityScenario.launch(intent)) {
      awaitCalendarViewModelState(
          scenario,
          s -> s.snapshot.account.equals(scope.account) && s.snapshot.semester.equals(scope.semester));
      java.util.concurrent.atomic.AtomicReference<String> originalGeneration =
          new java.util.concurrent.atomic.AtomicReference<>();
      java.util.concurrent.atomic.AtomicReference<AttendanceViewModel> originalModel =
          new java.util.concurrent.atomic.AtomicReference<>();
      scenario.onActivity(
          a -> {
            androidx.fragment.app.Fragment cal =
                a.getSupportFragmentManager()
                    .findFragmentById(R.id.frame_layout_fragment_container);
            AttendanceViewModel vm =
                new androidx.lifecycle.ViewModelProvider(cal).get(AttendanceViewModel.class);
            originalModel.set(vm);
            originalGeneration.set(vm.state.getValue().snapshot.generation);
            a.getSupportFragmentManager()
                .beginTransaction()
                .replace(R.id.frame_layout_fragment_container, new androidx.fragment.app.Fragment())
                .addToBackStack("hidden_calendar")
                .commit();
            a.getSupportFragmentManager().executePendingTransactions();
          });

      AcademicRepository.Scope replacement =
          new AcademicRepository.Scope("SYNTHETIC_RESEEDED", "CH2026272");
      seedScope(replacement, 170, 80);
      AcademicSnapshot expectedSnapshot = new AcademicRepository(context).read();
      assertTrue(expectedSnapshot.scopeVerified);
      scenario.onActivity(
          a -> {
            assertTrue(a.getSupportFragmentManager().popBackStackImmediate());
            androidx.fragment.app.Fragment restored =
                a.getSupportFragmentManager()
                    .findFragmentById(R.id.frame_layout_fragment_container);
            assertSame(
                originalModel.get(),
                new androidx.lifecycle.ViewModelProvider(restored).get(AttendanceViewModel.class));
          });
      awaitCalendarViewModelState(
          scenario,
          state -> {
            AcademicSnapshot.Component component = state.snapshot.byCourseId.get(170);
            return state.snapshot.account.equals(replacement.account)
                && state.snapshot.semester.equals(replacement.semester)
                && state.snapshot.scopeVerified
                && state.snapshot.generation.equals(expectedSnapshot.generation)
                && !state.snapshot.generation.equals(originalGeneration.get())
                && component != null
                && Integer.valueOf(80).equals(component.attended);
          });
    }
  }

  @Test
  public void seeSimulatedClassesReturnsToTimetableAndShowsSavedProjection() throws Exception {
    day = LocalDate.now(AcademicSnapshot.CAMPUS_ZONE);
    seedScope(scope, 70, 75);
    AcademicSnapshot snapshot = new AcademicRepository(context).read();
    ScheduleRepository schedule =
        new ScheduleRepository(snapshot, new ScheduleOverrideRepository(context).read(scope));
    List<ScheduleRepository.Session> sessions = schedule.onDate(day);
    assertFalse(sessions.isEmpty());
    ScheduleRepository.Session missed = sessions.get(0);
    AttendanceSimulation.saveCalculatorPreview(
        context, snapshot, day, day, "Dates", Collections.singletonList(missed));
    assertTrue(AttendanceSimulation.load(context).isActive());

    try (ActivityScenario<MainActivity> scenario = ActivityScenario.launch(MainActivity.class)) {
      scenario.onActivity(activity -> {
        View calculator = activity.findViewById(R.id.chip_attendance_calc);
        assertNotNull(calculator);
        assertTrue(calculator.performClick());
        activity.getSupportFragmentManager().executePendingTransactions();
      });

      awaitView(scenario, R.id.btn_view_simulated_classes, View::isShown);
      scenario.onActivity(activity -> {
        AttendanceCalculatorFragment calculator = (AttendanceCalculatorFragment) activity
            .getSupportFragmentManager().findFragmentById(android.R.id.content);
        assertNotNull(calculator);
        calculator.refreshAllData();
        assertTrue(activity.findViewById(R.id.btn_view_simulated_classes).performClick());
        activity.getSupportFragmentManager().executePendingTransactions();
        assertEquals(0, activity.getSupportFragmentManager().getBackStackEntryCount());
      });

      String expected = (7500 / (100 + missed.units)) + "%";
      awaitView(scenario, R.id.text_view_schedule_attendance,
          badge -> badge.isShown() && expected.contentEquals(((TextView) badge).getText()));
      for (Attendance attendance : database.attendanceDao().getAll().blockingGet()) {
        assertEquals(Integer.valueOf(75), attendance.attended);
        assertEquals(Integer.valueOf(100), attendance.total);
      }
    }
  }

  private void awaitView(
      ActivityScenario<MainActivity> scenario, int viewId, java.util.function.Predicate<View> check)
      throws InterruptedException {
    long until = android.os.SystemClock.uptimeMillis() + 10000;
    java.util.concurrent.atomic.AtomicBoolean ready = new java.util.concurrent.atomic.AtomicBoolean();
    while (android.os.SystemClock.uptimeMillis() < until) {
      scenario.onActivity(activity -> {
        View view = activity.findViewById(viewId);
        ready.set(view != null && check.test(view));
      });
      if (ready.get()) return;
      Thread.sleep(100);
    }
    fail("Expected view state for " + context.getResources().getResourceEntryName(viewId));
  }

  @Test
  public void calculatorControlsRemainReachableAtLargeText() throws Exception {
    try (ActivityScenario<PlanningTestActivity> scenario =
        ActivityScenario.launch(PlanningTestActivity.class)) {
      awaitCalculatorLoaded(scenario);
      scenario.onActivity(
          a -> {
            View calc = a.findViewById(R.id.button_calculate);
            assertNotNull(calc);
            calc.requestRectangleOnScreen(
                new android.graphics.Rect(0, 0, calc.getWidth(), calc.getHeight()), true);
            android.graphics.Rect visible = new android.graphics.Rect();
            assertTrue(calc.getGlobalVisibleRect(visible));
            assertTrue(calc.isEnabled());
          });
    }
  }

  @Test
  public void primaryNavigationRestoresOriginalTabsAndCalculators() {
    try (ActivityScenario<com.salmanmalvasi.studentcc.activities.MainActivity> scenario =
        ActivityScenario.launch(com.salmanmalvasi.studentcc.activities.MainActivity.class)) {
      scenario.onActivity(
          a -> {
            com.google.android.material.bottomnavigation.BottomNavigationView navigation =
                a.findViewById(R.id.bottom_navigation);
            assertEquals(5, navigation.getMenu().size());
            assertNotNull(navigation.getMenu().findItem(R.id.item_home));
            assertNotNull(navigation.getMenu().findItem(R.id.item_performance));
            assertNotNull(navigation.getMenu().findItem(R.id.item_gpa_calculator));
            assertNotNull(navigation.getMenu().findItem(R.id.item_hostel_info));
            assertNotNull(navigation.getMenu().findItem(R.id.item_profile));

            navigation.setSelectedItemId(R.id.item_performance);
            a.getSupportFragmentManager().executePendingTransactions();
            assertTrue(
                a.getSupportFragmentManager().findFragmentByTag("PERFORMANCE_FRAGMENT_TAG")
                    instanceof com.salmanmalvasi.studentcc.fragments.PerformanceFragment);

            navigation.setSelectedItemId(R.id.item_gpa_calculator);
            a.getSupportFragmentManager().executePendingTransactions();
            assertTrue(
                a.getSupportFragmentManager().findFragmentByTag("GPA_CALCULATOR_FRAGMENT_TAG")
                    instanceof com.salmanmalvasi.studentcc.fragments.GPACalculatorFragment);

            navigation.setSelectedItemId(R.id.item_home);
            a.getSupportFragmentManager().executePendingTransactions();
            assertTrue(
                a.getSupportFragmentManager().findFragmentByTag("HOME_FRAGMENT_TAG")
                    instanceof com.salmanmalvasi.studentcc.fragments.HomeFragment);
          });
    }
  }

  @After
  public void clearPlans() {
    context.getSharedPreferences("attendance_local_plans", 0).edit().clear().commit();
    context.getSharedPreferences("dated_schedule_overrides", 0).edit().clear().commit();
    android.content.SharedPreferences encrypted =
        SettingsRepository.getEncryptedSharedPreferences(context);
    if (encrypted != null) encrypted.edit().remove("verified_username").remove("username").commit();
    SettingsRepository.getSharedPreferences(context)
        .edit()
        .remove("verified_username")
        .remove("username")
        .remove("semester")
        .commit();
    AcademicRepository.metadata(context).edit().clear().commit();
  }
}
