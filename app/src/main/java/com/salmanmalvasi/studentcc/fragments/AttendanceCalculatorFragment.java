package com.salmanmalvasi.studentcc.fragments;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.os.Bundle;
import android.text.Editable;
import android.text.TextUtils;
import android.text.TextWatcher;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.AdapterView;
import android.widget.ArrayAdapter;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.Spinner;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.content.ContextCompat;
import androidx.fragment.app.Fragment;
import androidx.fragment.app.FragmentManager;

import com.google.android.material.button.MaterialButton;
import com.google.android.material.chip.Chip;
import com.google.android.material.chip.ChipGroup;
import com.google.android.material.datepicker.MaterialDatePicker;
import com.google.android.material.progressindicator.LinearProgressIndicator;
import com.google.android.material.textfield.TextInputEditText;

import java.text.SimpleDateFormat;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Date;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import com.salmanmalvasi.studentcc.R;
import com.salmanmalvasi.studentcc.helpers.AppDatabase;
import com.salmanmalvasi.studentcc.helpers.SettingsRepository;
import com.salmanmalvasi.studentcc.helpers.SkipAdvisorEngine;
import com.salmanmalvasi.studentcc.models.AttendanceRecord;
import com.salmanmalvasi.studentcc.planning.AcademicRepository;
import com.salmanmalvasi.studentcc.planning.AcademicSnapshot;
import com.salmanmalvasi.studentcc.planning.AttendanceEngine;
import com.salmanmalvasi.studentcc.planning.AttendancePolicy;
import com.salmanmalvasi.studentcc.planning.AttendanceSimulation;
import com.salmanmalvasi.studentcc.planning.PlanRepository;
import com.salmanmalvasi.studentcc.planning.ScheduleOverrideRepository;
import com.salmanmalvasi.studentcc.planning.ScheduleRepository;

import io.reactivex.rxjava3.android.schedulers.AndroidSchedulers;
import io.reactivex.rxjava3.core.Single;
import io.reactivex.rxjava3.disposables.CompositeDisposable;
import io.reactivex.rxjava3.schedulers.Schedulers;

public class AttendanceCalculatorFragment extends Fragment {

    private static final DateTimeFormatter DISPLAY_DATE_FMT =
            DateTimeFormatter.ofPattern("dd-MM-yyyy", Locale.ENGLISH);
    private static final DateTimeFormatter LID_DATE_FMT =
            DateTimeFormatter.ofPattern("dd MMM yyyy", Locale.ENGLISH);

    private TextInputEditText inputStart;
    private TextInputEditText inputEnd;
    private ViewGroup coursePreview;
    private MaterialButton buttonApply;
    private MaterialButton btnClearLeaveSim;
    private androidx.core.widget.NestedScrollView scrollView;
    private View cardActiveSimulation;
    private TextView textActiveSimBadge;
    private TextView textActiveSimSummary;
    private AttendanceSimulation.Overlay latestSimOverlay = AttendanceSimulation.empty();

    private TextView textOverallPct;
    private TextView textCurrentStats;
    private LinearProgressIndicator progressAttendanceBar;
    private TextView textAttendanceStatusPill;

    // LID Banner & note
    private View layoutLidBanner;
    private TextView textLidBanner;
    private TextView textDateRangeLidNote;
    private LocalDate lidDate = null;
    private LocalDate fatLabStartDate = null;
    private String lidDateFormatted = null;

    // Semester-End Forecast views
    private View cardSemesterProjection;
    private TextView textProjectionSubtitle;
    private View layoutFatLabBanner;
    private TextView textFatLabBanner;
    private TextView textProjectionRemainingClasses;
    private TextView textProjectionRemainingDays;
    private TextView textProjectionMaxOverall;
    private TextView btnToggleCourseForecasts;
    private LinearLayout containerCourseForecasts;

    // GitHub-Style Attendance Heatmap views
    private com.salmanmalvasi.studentcc.widgets.AttendanceHeatmapView attendanceHeatmapView;
    private TextView textHeatmapTotalBadge;
    private TextView textHeatmapSelectedDay;

    // Surplus Skip Buffer Badge
    private TextView textSurplusSkipBadge;

    // Calendar-aware Point of No Return alerts
    private TextView textSingleSkipRecoverWarning;
    private TextView textTargetSimPointOfNoReturn;

    // Schedule & component state (keyed by componentKey, never ambiguous courseCode or slotId)
    private AcademicSnapshot latestSnapshot;
    private ScheduleRepository latestSchedule;
    private final Map<String, Integer> remainingClassesMap = new HashMap<>();
    private final Map<String, Boolean> isLabCourseMap = new HashMap<>();
    private final Map<String, Integer> activeSimulatedAbsences = new HashMap<>();
    private int totalClassesRemainingOverall = 0;
    private boolean isFatLabWeekActive = false;

    // Quick 1-Class Skip simulator
    private Spinner spinnerSingleSkipCourse;
    private MaterialButton buttonSingleSkipMinus;
    private MaterialButton buttonSingleSkipPlus;
    private TextView textSingleSkipCount;
    private TextView textSkipOneBadge;
    private LinearLayout layoutSingleSkipResult;
    private TextView textSingleSkipHeadline;
    private TextView textSingleSkipDropBadge;
    private TextView textSingleSkipDetail;
    private int singleSkipCount = 1;
    private ArrayAdapter<CourseItem> singleSkipCourseAdapter;

    // Leave mode chips
    private ChipGroup chipGroupLeaveMode;
    private Chip chipLeaveOnePerDay;

    private Spinner spinnerCourses;
    private ChipGroup chipGroupTargets;
    private TextInputEditText inputTarget;
    private LinearLayout layoutSimResult;
    private TextView textSimHeadline;
    private TextView textSimResult;

    private LocalDate startDate = null;
    private LocalDate endDate = null;

    private final List<ScheduleRepository.Session> lastPlannedSessions = new ArrayList<>();
    private final List<SlotPreview> lastSlotPreview = new ArrayList<>();

    private final CompositeDisposable disposables = new CompositeDisposable();

    private final BroadcastReceiver syncReceiver = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            if (isAdded()) {
                refreshAllData();
            }
        }
    };

    private static class CourseItem {
        final String key;
        final String displayName;
        final String code;
        final int attended;
        final int total;
        final boolean isLab;

        CourseItem(String key, String displayName, String code, int attended, int total, boolean isLab) {
            this.key = key;
            this.displayName = displayName;
            this.code = code;
            this.attended = attended;
            this.total = total;
            this.isLab = isLab;
        }

        @NonNull
        @Override
        public String toString() {
            return displayName;
        }
    }

    private final List<CourseItem> courseItemList = new ArrayList<>();
    private ArrayAdapter<CourseItem> courseSpinnerAdapter;

    @Nullable
    @Override
    public View onCreateView(@NonNull LayoutInflater inflater, @Nullable ViewGroup container,
            @Nullable Bundle savedInstanceState) {
        View view = inflater.inflate(R.layout.fragment_attendance_calculator, container, false);

        View appBar = view.findViewById(R.id.app_bar);
        com.google.android.material.appbar.MaterialToolbar toolbar = view.findViewById(R.id.toolbar);
        scrollView = view.findViewById(R.id.scroll_attendance_calculator);
        View contentContainer = view.findViewById(R.id.container_calculator_content);
        if (toolbar != null) {
            toolbar.setNavigationOnClickListener(v -> {
                if (getActivity() != null) {
                    getActivity().onBackPressed();
                }
            });
        }
        if (contentContainer != null) {
            final int padStart = contentContainer.getPaddingStart();
            final int padTop = contentContainer.getPaddingTop();
            final int padEnd = contentContainer.getPaddingEnd();
            final int padBottom = contentContainer.getPaddingBottom();
            androidx.core.view.ViewCompat.setOnApplyWindowInsetsListener(view, (v, windowInsets) -> {
                androidx.core.graphics.Insets insets = windowInsets.getInsets(
                        androidx.core.view.WindowInsetsCompat.Type.systemBars()
                                | androidx.core.view.WindowInsetsCompat.Type.displayCutout());
                if (appBar != null) {
                    appBar.setPadding(insets.left, insets.top, insets.right, 0);
                }
                contentContainer.setPaddingRelative(
                        padStart + insets.left,
                        padTop,
                        padEnd + insets.right,
                        padBottom + insets.bottom);
                return windowInsets;
            });
            androidx.core.view.ViewCompat.requestApplyInsets(view);
        }

        cardActiveSimulation = view.findViewById(R.id.card_active_simulation);
        textActiveSimBadge = view.findViewById(R.id.text_active_sim_badge);
        textActiveSimSummary = view.findViewById(R.id.text_active_sim_summary);
        MaterialButton btnViewSimulatedClasses = view.findViewById(R.id.btn_view_simulated_classes);
        MaterialButton btnClearSimulation = view.findViewById(R.id.btn_clear_simulation);
        if (btnViewSimulatedClasses != null) {
            btnViewSimulatedClasses.setOnClickListener(v -> showSimulatedAttendanceOnHome());
        }
        if (btnClearSimulation != null) {
            btnClearSimulation.setOnClickListener(v -> clearSimulation());
        }

        // Heatmap views
        attendanceHeatmapView = view.findViewById(R.id.attendance_heatmap_view);
        textHeatmapTotalBadge = view.findViewById(R.id.text_heatmap_total_badge);
        textHeatmapSelectedDay = view.findViewById(R.id.text_heatmap_selected_day);

        if (attendanceHeatmapView != null) {
            attendanceHeatmapView
                    .setOnDayClickListener((date, attendedCount, presentCount, odCount, totalConducted) -> {
                        SimpleDateFormat sdf = new SimpleDateFormat("EEEE, dd MMM yyyy", Locale.ENGLISH);
                        if (textHeatmapSelectedDay != null) {
                            if (attendedCount > 0) {
                                textHeatmapSelectedDay.setText("📅 " + sdf.format(date.getTime()) + ": " + attendedCount
                                        + " classes attended (" + presentCount + " Present, " + odCount + " On Duty)");
                            } else if (totalConducted > 0) {
                                textHeatmapSelectedDay.setText("📅 " + sdf.format(date.getTime())
                                        + ": Missed / Absent (" + totalConducted + " conducted)");
                            } else {
                                textHeatmapSelectedDay.setText(
                                        "📅 " + sdf.format(date.getTime()) + ": No classes scheduled / attended");
                            }
                        }
                    });
            loadAttendanceHeatmapData();
        }

        // Header and Overview views (Current Standing card removed from top)
        textOverallPct = null;
        textCurrentStats = null;
        progressAttendanceBar = null;
        textAttendanceStatusPill = null;
        layoutLidBanner = null;
        textLidBanner = null;
        textDateRangeLidNote = view.findViewById(R.id.text_date_range_lid_note);

        // Semester-End Forecast views
        cardSemesterProjection = view.findViewById(R.id.card_semester_projection);
        textProjectionSubtitle = view.findViewById(R.id.text_projection_subtitle);
        layoutFatLabBanner = view.findViewById(R.id.layout_fat_lab_banner);
        textFatLabBanner = view.findViewById(R.id.text_fat_lab_banner);
        textProjectionRemainingClasses = view.findViewById(R.id.text_projection_remaining_classes);
        textProjectionRemainingDays = view.findViewById(R.id.text_projection_remaining_days);
        textProjectionMaxOverall = view.findViewById(R.id.text_projection_max_overall);
        btnToggleCourseForecasts = view.findViewById(R.id.btn_toggle_course_forecasts);
        containerCourseForecasts = view.findViewById(R.id.container_course_forecasts);

        if (btnToggleCourseForecasts != null && containerCourseForecasts != null) {
            btnToggleCourseForecasts.setOnClickListener(v -> {
                if (containerCourseForecasts.getVisibility() == View.VISIBLE) {
                    containerCourseForecasts.setVisibility(View.GONE);
                    btnToggleCourseForecasts.setText("View course-wise max attendance ▼");
                } else {
                    containerCourseForecasts.setVisibility(View.VISIBLE);
                    btnToggleCourseForecasts.setText("Hide course-wise max attendance ▲");
                }
            });
            btnToggleCourseForecasts.setOnClickListener(v ->
                    setCourseForecastsExpanded(containerCourseForecasts.getVisibility() != View.VISIBLE));
        }

        // Quick 1-Class Skip views
        spinnerSingleSkipCourse = view.findViewById(R.id.spinner_single_skip_course);
        buttonSingleSkipMinus = view.findViewById(R.id.button_single_skip_minus);
        buttonSingleSkipPlus = view.findViewById(R.id.button_single_skip_plus);
        textSingleSkipCount = view.findViewById(R.id.text_single_skip_count);
        textSkipOneBadge = view.findViewById(R.id.text_skip_one_badge);
        layoutSingleSkipResult = view.findViewById(R.id.layout_single_skip_result);
        textSingleSkipHeadline = view.findViewById(R.id.text_single_skip_headline);
        textSingleSkipDropBadge = view.findViewById(R.id.text_single_skip_drop_badge);
        textSingleSkipDetail = view.findViewById(R.id.text_single_skip_detail);
        textSingleSkipRecoverWarning = view.findViewById(R.id.text_single_skip_recover_warning);

        View layoutSingleSkipCountClickable = view.findViewById(R.id.layout_single_skip_count_clickable);
        if (layoutSingleSkipCountClickable != null) {
            layoutSingleSkipCountClickable.setOnClickListener(v -> showCustomSkipCountDialog());
        }

        setupSkipPresetChip(view, R.id.chip_skip_1, 1);
        setupSkipPresetChip(view, R.id.chip_skip_2, 2);
        setupSkipPresetChip(view, R.id.chip_skip_3, 3);
        setupSkipPresetChip(view, R.id.chip_skip_5, 5);
        setupSkipPresetChip(view, R.id.chip_skip_10, 10);
        setupSkipPresetChip(view, R.id.chip_skip_15, 15);
        setupSkipPresetChip(view, R.id.chip_skip_20, 20);
        setupSkipPresetChip(view, R.id.chip_skip_25, 25);
        View chipCustom = view.findViewById(R.id.chip_skip_custom);
        if (chipCustom != null) {
            chipCustom.setOnClickListener(v -> showCustomSkipCountDialog());
        }

        // Target / Bunk simulator views
        spinnerCourses = view.findViewById(R.id.spinner_courses);
        chipGroupTargets = view.findViewById(R.id.chip_group_targets);
        inputTarget = view.findViewById(R.id.input_target_percentage);
        layoutSimResult = view.findViewById(R.id.layout_target_simulation_result);
        textSimHeadline = view.findViewById(R.id.text_sim_headline);
        textSimResult = view.findViewById(R.id.text_target_simulation_result);
        textSurplusSkipBadge = view.findViewById(R.id.text_surplus_skip_badge);
        textTargetSimPointOfNoReturn = view.findViewById(R.id.text_target_sim_point_of_no_return);

        // Date selection and mode views
        chipGroupLeaveMode = view.findViewById(R.id.chip_group_leave_mode);
        chipLeaveOnePerDay = view.findViewById(R.id.chip_leave_one_per_day);
        inputStart = view.findViewById(R.id.input_start_date);
        inputEnd = view.findViewById(R.id.input_end_date);
        coursePreview = view.findViewById(R.id.layout_course_preview);
        buttonApply = view.findViewById(R.id.button_apply);
        btnClearLeaveSim = view.findViewById(R.id.button_clear_leave_sim);
        MaterialButton buttonCalculate = view.findViewById(R.id.button_calculate);

        inputStart.setOnClickListener(v -> showDatePicker(inputStart));
        inputEnd.setOnClickListener(v -> showDatePicker(inputEnd));

        setupOverviewAndCourses();
        setupSingleSkipSimulator();
        setupTargetListeners();
        loadSemesterEndForecast();

        buttonCalculate.setOnClickListener(v -> calculateDateRangeImpact());
        buttonApply.setOnClickListener(v -> applyChanges());
        if (btnClearLeaveSim != null) {
            btnClearLeaveSim.setOnClickListener(v -> clearSimulation());
        }

        getParentFragmentManager().setFragmentResultListener("dataUpdated", getViewLifecycleOwner(), (requestKey, result) -> {
            if (isAdded()) {
                refreshAllData();
            }
        });

        return view;
    }

    private void loadAttendanceHeatmapData() {
        disposables.add(
                AppDatabase.getInstance(requireContext()).attendanceRecordDao().getAll()
                        .subscribeOn(Schedulers.io())
                        .observeOn(AndroidSchedulers.mainThread())
                        .subscribe(records -> {
                            if (attendanceHeatmapView != null) {
                                attendanceHeatmapView.setAttendanceData(records);
                            }
                            if (textHeatmapTotalBadge != null && records != null) {
                                int attended = 0;
                                for (AttendanceRecord r : records) {
                                    String s = r.status != null ? r.status.trim().toLowerCase() : "";
                                    if (s.contains("present") || s.equals("p") || s.contains("on duty")
                                            || s.contains("duty") || s.equals("od")) {
                                        attended++;
                                    }
                                }
                                textHeatmapTotalBadge.setText(attended + " Attended");
                            }
                        }, throwable -> android.util.Log.w("AttendanceCalc", "Could not load records for heatmap",
                                throwable)));
    }

    public void refreshAllData() {
        if (!isAdded() || getContext() == null) return;
        setupOverviewAndCourses();
        loadAttendanceHeatmapData();
        loadSemesterEndForecast();
    }

    private void setupOverviewAndCourses() {
        Context context = requireContext();
        Context appContext = context.getApplicationContext();
        SharedPreferences sp = SettingsRepository.getSharedPreferences(context);
        int totalOverall = sp.getInt("totalClasses", 0);
        int attendedOverall = sp.getInt("attendedClasses", 0);

        if (courseSpinnerAdapter == null) {
            courseItemList.clear();
            courseItemList.add(new CourseItem("ALL", "Overall (All Courses)", "ALL", attendedOverall, totalOverall, false));
            courseSpinnerAdapter = new ArrayAdapter<>(context, android.R.layout.simple_spinner_dropdown_item,
                    courseItemList);
            spinnerCourses.setAdapter(courseSpinnerAdapter);
        }

        if (singleSkipCourseAdapter == null && spinnerSingleSkipCourse != null) {
            singleSkipCourseAdapter = new ArrayAdapter<>(context, android.R.layout.simple_spinner_dropdown_item,
                    courseItemList);
            spinnerSingleSkipCourse.setAdapter(singleSkipCourseAdapter);
        }

        disposables.add(
                Single.fromCallable(() -> {
                    AcademicSnapshot snapshot = new AcademicRepository(appContext).read();
                    AcademicRepository.Scope scope = new AcademicRepository.Scope(snapshot.account, snapshot.semester);
                    ScheduleRepository.Overrides overrides = new ScheduleOverrideRepository(appContext).read(scope);
                    ScheduleRepository schedule = new ScheduleRepository(snapshot, overrides);
                    AttendanceSimulation.Overlay simOverlay = AttendanceSimulation.evaluate(
                            snapshot, schedule, new PlanRepository(appContext).read(scope));
                    return new Object[] { snapshot, schedule, simOverlay };
                })
                        .subscribeOn(Schedulers.io())
                        .observeOn(AndroidSchedulers.mainThread())
                        .subscribe(result -> {
                            AcademicSnapshot snapshot = (AcademicSnapshot) result[0];
                            ScheduleRepository schedule = (ScheduleRepository) result[1];
                            AttendanceSimulation.Overlay simOverlay = (AttendanceSimulation.Overlay) result[2];
                            latestSnapshot = snapshot;
                            latestSchedule = schedule;
                            latestSimOverlay = simOverlay;

                            activeSimulatedAbsences.clear();
                            activeSimulatedAbsences.putAll(simOverlay.missedByComponent);
                            updateActiveSimulationCard(simOverlay);

                            List<CourseItem> items = new ArrayList<>();
                            int dbAttended = 0;
                            int dbTotal = 0;
                            for (AcademicSnapshot.Component c : snapshot.components.values()) {
                                if (!c.attendanceRequired || !c.known()) continue;
                                int att = c.attended;
                                int tot = c.total;
                                dbAttended += att;
                                dbTotal += tot;

                                int pct = (int) Math.round(AttendanceEngine.percentage(att, tot));
                                int simMissed = simOverlay.missedForComponent(c.key);
                                String title = c.label();
                                String code = c.code.isEmpty() ? title : (c.lab ? c.code + " (Lab)" : c.code);
                                items.add(new CourseItem(c.key, title + " (" + pct + "%)", code, att, tot, c.lab));
                                String displayLabel;
                                if (simMissed > 0) {
                                    int simPct = (int) Math.round(AttendanceEngine.percentage(att, (long) tot + simMissed));
                                    displayLabel = title + " (" + pct + "% → " + simPct + "% sim)";
                                } else {
                                    displayLabel = title + " (" + pct + "%)";
                                }
                                items.add(new CourseItem(c.key, displayLabel, code, att, tot, c.lab));
                            }

                            int finalAttended = dbTotal > 0 ? dbAttended : attendedOverall;
                            int finalTotal = dbTotal > 0 ? dbTotal : totalOverall;

                            String prevSelectedKey = (spinnerCourses != null && spinnerCourses.getSelectedItem() instanceof CourseItem)
                                    ? ((CourseItem) spinnerCourses.getSelectedItem()).key
                                    : null;
                            String prevSingleSkipKey = (spinnerSingleSkipCourse != null && spinnerSingleSkipCourse.getSelectedItem() instanceof CourseItem)
                                    ? ((CourseItem) spinnerSingleSkipCourse.getSelectedItem()).key
                                    : null;

                            String overallLabel = simOverlay.isActive() && finalTotal > 0
                                    ? String.format(Locale.ENGLISH, "Overall (%.1f%% → %.1f%% sim)",
                                            AttendanceEngine.percentage(finalAttended, finalTotal),
                                            AttendanceEngine.percentage(finalAttended, (long) finalTotal + simOverlay.totalMissed))
                                    : "Overall (All Courses)";

                            courseItemList.clear();
                            courseItemList.add(new CourseItem("ALL", "Overall (All Courses)", "ALL", finalAttended, finalTotal, false));
                            courseItemList.add(new CourseItem("ALL", overallLabel, "ALL", finalAttended, finalTotal, false));
                            courseItemList.addAll(items);

                            if (courseSpinnerAdapter != null) courseSpinnerAdapter.notifyDataSetChanged();
                            if (singleSkipCourseAdapter != null) singleSkipCourseAdapter.notifyDataSetChanged();

                            if (prevSelectedKey != null && spinnerCourses != null) {
                                for (int i = 0; i < courseItemList.size(); i++) {
                                    if (prevSelectedKey.equals(courseItemList.get(i).key)) {
                                        spinnerCourses.setSelection(i);
                                        break;
                                    }
                                }
                            }
                            if (prevSingleSkipKey != null && spinnerSingleSkipCourse != null) {
                                for (int i = 0; i < courseItemList.size(); i++) {
                                    if (prevSingleSkipKey.equals(courseItemList.get(i).key)) {
                                        spinnerSingleSkipCourse.setSelection(i);
                                        break;
                                    }
                                }
                            }

                            runSingleSkipSimulation();
                            runTargetSimulation();
                        }, throwable -> android.util.Log.w("AttendanceCalc", "Could not load per-course stats",
                                throwable)));

        if (spinnerCourses != null) {
            spinnerCourses.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
                @Override
                public void onItemSelected(AdapterView<?> parent, View view, int position, long id) {
                    runTargetSimulation();
                }

                @Override
                public void onNothingSelected(AdapterView<?> parent) {
                }
            });
        }
    }

    private void setupSingleSkipSimulator() {
        if (spinnerSingleSkipCourse != null) {
            spinnerSingleSkipCourse.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
                @Override
                public void onItemSelected(AdapterView<?> parent, View view, int position, long id) {
                    runSingleSkipSimulation();
                }

                @Override
                public void onNothingSelected(AdapterView<?> parent) {
                }
            });
        }

        if (buttonSingleSkipMinus != null) {
            buttonSingleSkipMinus.setOnClickListener(v -> {
                if (singleSkipCount > 1) {
                    singleSkipCount--;
                    updateSingleSkipUI();
                }
            });
        }

        if (buttonSingleSkipPlus != null) {
            buttonSingleSkipPlus.setOnClickListener(v -> {
                if (singleSkipCount < 100) {
                    singleSkipCount++;
                    updateSingleSkipUI();
                }
            });
        }

        updateSingleSkipUI();
    }

    private void updateSingleSkipUI() {
        if (textSingleSkipCount != null) {
            textSingleSkipCount
                    .setText(singleSkipCount == 1 ? "Skipping 1 Class" : "Skipping " + singleSkipCount + " Classes");
        }
        if (textSkipOneBadge != null) {
            textSkipOneBadge.setText(singleSkipCount == 1 ? "1 CLASS" : singleSkipCount + " CLASSES");
        }
        runSingleSkipSimulation();
    }

    private void runSingleSkipSimulation() {
        if (spinnerSingleSkipCourse == null || textSingleSkipHeadline == null || textSingleSkipDetail == null)
            return;
        CourseItem selected = (CourseItem) spinnerSingleSkipCourse.getSelectedItem();
        if (selected == null && !courseItemList.isEmpty()) {
            selected = courseItemList.get(0);
        }
        if (selected == null || selected.total <= 0) {
            textSingleSkipHeadline.setText("No Data");
            textSingleSkipDetail.setText("Please sync your attendance data first.");
            if (textSingleSkipDropBadge != null)
                textSingleSkipDropBadge.setText("-0.00%");
            if (textSingleSkipRecoverWarning != null)
                textSingleSkipRecoverWarning.setVisibility(View.GONE);
            return;
        }

        int extraSim = "ALL".equals(selected.key)
                ? activeSimulatedAbsences.values().stream().mapToInt(Integer::intValue).sum()
                : activeSimulatedAbsences.getOrDefault(selected.key, 0);

        int curAttended = selected.attended;
        int curTotal = selected.total + extraSim;
        double curPct = AttendanceEngine.percentage(curAttended, curTotal);

        int newAttended = curAttended;
        int newTotal = curTotal + singleSkipCount;
        double newPct = AttendanceEngine.percentage(newAttended, newTotal);
        double drop = Math.max(0.0, curPct - newPct);

        if (textSingleSkipDropBadge != null) {
            textSingleSkipDropBadge.setText(String.format(Locale.ENGLISH, "-%.2f%%", drop));
        }

        int remaining = "ALL".equals(selected.key) ? totalClassesRemainingOverall
                : remainingClassesMap.getOrDefault(selected.key, 0);
        boolean isLab = selected.isLab || Boolean.TRUE.equals(isLabCourseMap.get(selected.key));

        if (isLab && isFatLabWeekActive) {
            if (layoutSingleSkipResult != null)
                layoutSingleSkipResult.setBackgroundResource(R.drawable.bg_sim_safe);
            textSingleSkipHeadline.setText("🔒 Lab Attendance Locked");
            textSingleSkipDetail.setText(
                    "This is a lab course and FAT Lab week is active. Lab attendance was locked a week before LID, so no more lab classes can be conducted or skipped.");
            if (textSingleSkipRecoverWarning != null) {
                textSingleSkipRecoverWarning.setVisibility(View.VISIBLE);
                textSingleSkipRecoverWarning.setText("ℹ️ Lab classes have already concluded for the semester.");
                textSingleSkipRecoverWarning.setTextColor(0xFF38BDF8);
            }
            return;
        }

        // Exact recovery formula without double counting skipped classes inside remaining:
        // Attending all non-skipped remaining sessions yields (A + max(0, R - s)) / (T + max(R, s)).
        long maxAttendableRemaining = Math.max(0L, (long) remaining - singleSkipCount);
        long finalDenom = (long) curTotal + Math.max(remaining, singleSkipCount);
        double maxRecoverable = remaining > 0
                ? AttendanceEngine.percentage(curAttended + maxAttendableRemaining, finalDenom)
                : newPct;

        if (AttendanceEngine.atLeast(newAttended, newTotal, 75.0)) {
            if (layoutSingleSkipResult != null)
                layoutSingleSkipResult.setBackgroundResource(R.drawable.bg_sim_safe);
            textSingleSkipHeadline.setText(String.format(Locale.ENGLISH, "SAFE: Projected %.2f%% (≥ 75%%)", newPct));
            long buffer = AttendanceEngine.algebraicSkipCapacity(newAttended, newTotal, 75.0);
            textSingleSkipDetail.setText(String.format(Locale.ENGLISH,
                    "Skipping %d %s of %s drops attendance from %.2f%% (%d/%d) to %.2f%% (%d/%d). You can still miss %d more %s before dropping below 75%%.",
                    singleSkipCount, singleSkipCount == 1 ? "class" : "classes", selected.code, curPct, curAttended,
                    curTotal, newPct, newAttended, newTotal, buffer, buffer == 1 ? "class" : "classes"));

            if (textSingleSkipRecoverWarning != null) {
                if (remaining > 0) {
                    textSingleSkipRecoverWarning.setVisibility(View.VISIBLE);
                    textSingleSkipRecoverWarning.setText(String.format(Locale.ENGLISH,
                            "📅 Calendar Awareness: %d %s remaining till LID. Best possible final attendance after these skips is %.2f%%.",
                            remaining, remaining == 1 ? "class" : "classes", maxRecoverable));
                    textSingleSkipRecoverWarning.setTextColor(0xFF10B981);
                } else {
                    textSingleSkipRecoverWarning.setVisibility(View.GONE);
                }
            }
        } else {
            if (layoutSingleSkipResult != null)
                layoutSingleSkipResult.setBackgroundResource(R.drawable.bg_sim_warning);
            textSingleSkipHeadline
                    .setText(String.format(Locale.ENGLISH, "⚠️ SHORT: Projected %.2f%% (< 75%%)", newPct));
            long mustAttend = AttendanceEngine.requiredAttendance(newAttended, newTotal, 75.0);
            textSingleSkipDetail.setText(String.format(Locale.ENGLISH,
                    "Skipping %d %s of %s drops attendance from %.2f%% (%d/%d) to %.2f%% (%d/%d). This drops below the 75%% mandatory threshold!",
                    singleSkipCount, singleSkipCount == 1 ? "class" : "classes", selected.code, curPct, curAttended,
                    curTotal, newPct, newAttended, newTotal));

            if (textSingleSkipRecoverWarning != null) {
                textSingleSkipRecoverWarning.setVisibility(View.VISIBLE);
                if (remaining > 0 && maxRecoverable < 75.0) {
                    textSingleSkipRecoverWarning.setText(String.format(Locale.ENGLISH,
                            "🚨 POINT OF NO RETURN: Skipping %d %s leaves only %d remaining %s before LID. Even attending 100%% of remaining classes yields %.2f%%.",
                            singleSkipCount, singleSkipCount == 1 ? "class" : "classes",
                            maxAttendableRemaining, maxAttendableRemaining == 1 ? "class" : "classes", maxRecoverable));
                    textSingleSkipRecoverWarning.setTextColor(0xFFF43F5E);
                } else if (remaining > 0) {
                    textSingleSkipRecoverWarning.setText(String.format(Locale.ENGLISH,
                            "⚠️ Recovery Window: You must attend the next %d classes out of %d remaining to climb back to 75%% (Best final: %.2f%%).",
                            mustAttend, maxAttendableRemaining, maxRecoverable));
                    textSingleSkipRecoverWarning.setTextColor(0xFFF59E0B);
                } else {
                    textSingleSkipRecoverWarning.setText(String.format(Locale.ENGLISH,
                            "⚠️ You need to attend %d consecutive classes to recover to 75%%.", mustAttend));
                    textSingleSkipRecoverWarning.setTextColor(0xFFF43F5E);
                }
            }
        }
    }

    private void loadSemesterEndForecast() {
        // The forecast may still be running when the calculator closes.
        Context appContext = requireContext().getApplicationContext();
        disposables.add(
                Single.fromCallable(() -> {
                    SkipAdvisorEngine.SemesterProjection projection =
                            new SkipAdvisorEngine(appContext).calculateSemesterEndProjection();
                    AttendanceSimulation.Overlay simOverlay = AttendanceSimulation.load(appContext);
                    return new Object[] { projection, simOverlay };
                })
                        .subscribeOn(Schedulers.io())
                        .observeOn(AndroidSchedulers.mainThread())
                        .subscribe(pair -> {
                            SkipAdvisorEngine.SemesterProjection projection =
                                    (SkipAdvisorEngine.SemesterProjection) pair[0];
                            AttendanceSimulation.Overlay simOverlay = (AttendanceSimulation.Overlay) pair[1];
                            if (projection == null || !isAdded())
                                return;

                            totalClassesRemainingOverall = projection.totalClassesRemaining;
                            totalClassesRemainingOverall = Math.max(0,
                                    projection.totalClassesRemaining - simOverlay.totalMissed);
                            isFatLabWeekActive = projection.isFatLabWeek;
                            if (projection.estimatedSemesterEnd != null) {
                                lidDate = Instant.ofEpochMilli(projection.estimatedSemesterEnd.getTime())
                                        .atZone(AcademicSnapshot.CAMPUS_ZONE)
                                        .toLocalDate();
                                lidDateFormatted = lidDate.format(LID_DATE_FMT);
                                fatLabStartDate = projection.fatLabStartDate != null
                                        ? Instant.ofEpochMilli(projection.fatLabStartDate.getTime())
                                                .atZone(AcademicSnapshot.CAMPUS_ZONE).toLocalDate()
                                        : lidDate.minusDays(6);
                                if (textDateRangeLidNote != null) {
                                    textDateRangeLidNote.setText(
                                            "* Attendance is strictly counted up to the Last Instructional Day (LID: "
                                                    + lidDateFormatted + ") and never beyond.");
                                }
                            } else {
                                lidDate = null;
                                lidDateFormatted = null;
                                fatLabStartDate = null;
                            }

                            remainingClassesMap.clear();
                            isLabCourseMap.clear();

                            if (textProjectionRemainingClasses != null) {
                                textProjectionRemainingClasses.setText(projection.totalClassesRemaining + " classes");
                                textProjectionRemainingClasses.setText(simOverlay.isActive()
                                        ? totalClassesRemainingOverall + " (-" + simOverlay.totalMissed + " sim)"
                                        : projection.totalClassesRemaining + " classes");
                            }
                            if (textProjectionRemainingDays != null) {
                                textProjectionRemainingDays.setText(projection.estimatedDaysRemaining + " days");
                            }
                            if (textProjectionMaxOverall != null) {
                                textProjectionMaxOverall.setText(
                                        String.format(Locale.ENGLISH, "%.2f%%", projection.maxAchievableOverall));
                            }

                            if (layoutFatLabBanner != null) {
                                layoutFatLabBanner.setVisibility(projection.isFatLabWeek ? View.VISIBLE : View.GONE);
                            }

                            if (textProjectionSubtitle != null) {
                                if (lidDateFormatted != null) {
                                    textProjectionSubtitle.setText(projection.isEndPast
                                            ? "Last Instructional Day passed (" + lidDateFormatted + ") • Semester concluded"
                                            : "Calculated up to LID (" + lidDateFormatted + ") • Timetable cross-referenced");
                                } else {
                                    textProjectionSubtitle.setText("Teaching-end date unavailable in synced calendar");
                                }
                                String baseSubtitle = lidDateFormatted != null
                                        ? (projection.isEndPast
                                                ? "Last Instructional Day passed (" + lidDateFormatted + ") • Semester concluded"
                                                : "Calculated up to LID (" + lidDateFormatted + ") • Timetable cross-referenced")
                                        : "Teaching-end date unavailable in synced calendar";
                                textProjectionSubtitle.setText(simOverlay.isActive()
                                        ? "Simulated preview (-" + simOverlay.totalMissed + " classes) • " + baseSubtitle
                                        : baseSubtitle);
                            }

                            long sumMaxAttended = 0;
                            long sumMaxTotal = 0;
                            if (containerCourseForecasts != null) {
                                containerCourseForecasts.removeAllViews();
                                LayoutInflater inflater = LayoutInflater.from(requireContext());
                                for (SkipAdvisorEngine.SemesterProjection.CourseProjection cp
                                        : projection.courseProjections.values()) {
                                    if (cp == null)
                                        continue;

                                    String key = cp.componentKey != null ? cp.componentKey : cp.courseCode;
                                    remainingClassesMap.put(key, cp.remainingClasses);
                                    int simMissed = simOverlay.missedForComponent(key);
                                    int effTotal = cp.currentTotal + simMissed;
                                    int effRem = Math.max(0, cp.remainingClasses - simMissed);
                                    long finalDenom = (long) cp.currentTotal + Math.max(cp.remainingClasses, simMissed);
                                    if (cp.currentTotal > 0) {
                                        sumMaxAttended += (long) cp.currentAttended + effRem;
                                        sumMaxTotal += finalDenom;
                                    }

                                    remainingClassesMap.put(key, effRem);
                                    isLabCourseMap.put(key, cp.isLab);

                                    View row = inflater.inflate(R.layout.item_semester_subject_row,
                                            containerCourseForecasts, false);
                                    TextView txtCode = row.findViewById(R.id.text_subject_code);
                                    TextView txtTitle = row.findViewById(R.id.text_subject_title);
                                    TextView txtAttBadge = row.findViewById(R.id.text_subject_att_badge);
                                    TextView txtClasses = row.findViewById(R.id.text_subject_classes);
                                    TextView txtMarksBadge = row.findViewById(R.id.text_subject_marks_badge);

                                    String courseHeading = (cp.courseTitle != null && !cp.courseTitle.isEmpty())
                                            ? cp.courseTitle
                                            : cp.courseCode;
                                    txtCode.setText(courseHeading);
                                    if (cp.isLocked) {
                                        txtTitle.setText(cp.courseCode + " • 🔒 Lab Attendance Locked (FAT Lab week)");
                                    } else if (cp.isLab) {
                                        txtTitle.setText(cp.courseCode + " • Lab Course • Locks 1 week before LID");
                                    } else {
                                        txtTitle.setText(cp.courseCode + " • Theory Course • Runs till LID");
                                    }

                                    txtAttBadge.setText(String.format(Locale.ENGLISH, "%.2f%%", cp.currentAttendance));
                                    txtClasses.setText(String.format(Locale.ENGLISH, "%d/%d attended • %d classes left",
                                            cp.currentAttended, cp.currentTotal, cp.remainingClasses));

                                    txtMarksBadge.setText(
                                            String.format(Locale.ENGLISH, "Max: %.2f%%", cp.maxAchievableAttendance));
                                    if (simMissed > 0 && effTotal > 0) {
                                        double effPct = AttendanceEngine.percentage(cp.currentAttended, effTotal);
                                        double simMaxPct = finalDenom > 0
                                                ? AttendanceEngine.percentage((long) cp.currentAttended + effRem, finalDenom)
                                                : effPct;
                                        txtAttBadge.setText(String.format(Locale.ENGLISH, "%.2f%% (Sim)", effPct));
                                        txtAttBadge.setTextColor(effPct >= 75.0 ? 0xFFF59E0B : 0xFFF43F5E);
                                        txtClasses.setText(String.format(Locale.ENGLISH,
                                                "%d/%d sim (-%d • was %d/%d) • %d left",
                                                cp.currentAttended, effTotal, simMissed,
                                                cp.currentAttended, cp.currentTotal, effRem));
                                        txtMarksBadge.setText(String.format(Locale.ENGLISH, "Max: %.2f%%", simMaxPct));
                                    } else {
                                        txtAttBadge.setText(String.format(Locale.ENGLISH, "%.2f%%", cp.currentAttendance));
                                        txtAttBadge.setTextColor(cp.currentAttendance >= 75.0f ? 0xFF10B981 : 0xFFF43F5E);
                                        txtClasses.setText(String.format(Locale.ENGLISH, "%d/%d attended • %d classes left",
                                                cp.currentAttended, cp.currentTotal, cp.remainingClasses));
                                        txtMarksBadge.setText(
                                                String.format(Locale.ENGLISH, "Max: %.2f%%", cp.maxAchievableAttendance));
                                    }
                                    txtMarksBadge.setTextColor(0xFF10B981);

                                    containerCourseForecasts.addView(row);
                                }
                            }

                            if (textProjectionMaxOverall != null) {
                                double overallMax = simOverlay.isActive() && sumMaxTotal > 0
                                        ? AttendanceEngine.percentage(sumMaxAttended, sumMaxTotal)
                                        : projection.maxAchievableOverall;
                                textProjectionMaxOverall.setText(
                                        String.format(Locale.ENGLISH, "%.2f%%", overallMax));
                            }

                            runSingleSkipSimulation();
                            runTargetSimulation();
                        }, throwable -> android.util.Log.w("AttendanceCalc", "Could not load semester end forecast",
                                throwable)));
    }

    private void setupTargetListeners() {
        if (chipGroupTargets != null) {
            chipGroupTargets.setOnCheckedStateChangeListener((group, checkedIds) -> {
                if (checkedIds.isEmpty())
                    return;
                int id = checkedIds.get(0);
                if (id == R.id.chip_target_75) {
                    inputTarget.setText("75");
                } else if (id == R.id.chip_target_80) {
                    inputTarget.setText("80");
                } else if (id == R.id.chip_target_85) {
                    inputTarget.setText("85");
                } else if (id == R.id.chip_target_90) {
                    inputTarget.setText("90");
                }
            });
        }

        inputTarget.addTextChangedListener(new TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence s, int start, int count, int after) {
            }

            @Override
            public void onTextChanged(CharSequence s, int start, int before, int count) {
                runTargetSimulation();
            }

            @Override
            public void afterTextChanged(Editable s) {
            }
        });

        runTargetSimulation();
    }

    private void runTargetSimulation() {
        if (inputTarget == null || textSimHeadline == null || textSimResult == null)
            return;

        String targetStr = inputTarget.getText() != null ? inputTarget.getText().toString().trim() : "75";
        if (TextUtils.isEmpty(targetStr)) {
            textSimHeadline.setText("Enter a Target %");
            textSimResult.setText("Type a percentage above to calculate attendance feasibility.");
            if (textSurplusSkipBadge != null)
                textSurplusSkipBadge.setVisibility(View.GONE);
            if (textTargetSimPointOfNoReturn != null)
                textTargetSimPointOfNoReturn.setVisibility(View.GONE);
            return;
        }

        double targetPct;
        try {
            targetPct = Double.parseDouble(targetStr);
        } catch (Exception e) {
            return;
        }

        if (!Double.isFinite(targetPct) || targetPct <= 0 || targetPct >= 100) {
            textSimHeadline.setText("Target out of bounds");
            textSimResult.setText("Target percentage must be between 1% and 99%.");
            if (textSurplusSkipBadge != null)
                textSurplusSkipBadge.setVisibility(View.GONE);
            if (textTargetSimPointOfNoReturn != null)
                textTargetSimPointOfNoReturn.setVisibility(View.GONE);
            return;
        }

        CourseItem selected = (CourseItem) spinnerCourses.getSelectedItem();
        if (selected == null && !courseItemList.isEmpty()) {
            selected = courseItemList.get(0);
        }
        if (selected == null || selected.total <= 0) {
            textSimHeadline.setText("No Data Found");
            textSimResult.setText("Please sync your attendance data first.");
            if (textSurplusSkipBadge != null)
                textSurplusSkipBadge.setVisibility(View.GONE);
            if (textTargetSimPointOfNoReturn != null)
                textTargetSimPointOfNoReturn.setVisibility(View.GONE);
            return;
        }

        int extraSim = "ALL".equals(selected.key)
                ? activeSimulatedAbsences.values().stream().mapToInt(Integer::intValue).sum()
                : activeSimulatedAbsences.getOrDefault(selected.key, 0);

        int curAttended = selected.attended;
        int curTotal = selected.total + extraSim;
        double curPct = AttendanceEngine.percentage(curAttended, curTotal);

        boolean scheduleKnown = latestSchedule != null && latestSchedule.hasKnownEnd();
        int remaining = "ALL".equals(selected.key) ? totalClassesRemainingOverall
                : remainingClassesMap.getOrDefault(selected.key, 0);
        boolean isLab = selected.isLab || Boolean.TRUE.equals(isLabCourseMap.get(selected.key));

        if (isLab && isFatLabWeekActive) {
            remaining = 0;
        }

        if (textSurplusSkipBadge != null) {
            if (isLab && isFatLabWeekActive) {
                textSurplusSkipBadge.setVisibility(View.VISIBLE);
                textSurplusSkipBadge.setText("🔒 Lab Attendance Locked (FAT Lab Week)");
            } else {
                textSurplusSkipBadge.setVisibility(View.GONE);
            }
        }

        if (AttendanceEngine.atLeast(curAttended, curTotal, targetPct)) {
            long algebraicBunkable = AttendanceEngine.algebraicSkipCapacity(curAttended, curTotal, targetPct);
            long bunkable = scheduleKnown ? Math.min(algebraicBunkable, remaining) : algebraicBunkable;

            layoutSimResult.setBackgroundResource(R.drawable.bg_sim_safe);
            if (bunkable > 0) {
                textSimHeadline.setText(String.format(Locale.ENGLISH, "🎉 You can safely bunk %d %s!",
                        bunkable, bunkable == 1 ? "class" : "classes"));
                double afterBunkPct = AttendanceEngine.percentage(curAttended, curTotal + bunkable);
                String boundNote = (scheduleKnown && algebraicBunkable > remaining)
                        ? String.format(Locale.ENGLISH, " (Capped by %d remaining scheduled %s before LID)",
                                remaining, remaining == 1 ? "class" : "classes")
                        : "";
                textSimResult.setText(String.format(Locale.ENGLISH,
                        "Current is %.2f%% (%d/%d). Missing %d more %s keeps your standing at %.2f%% (Target: %.2f%%).%s",
                        curPct, curAttended, curTotal, bunkable, bunkable == 1 ? "class" : "classes",
                        afterBunkPct, targetPct, boundNote));
            } else if (scheduleKnown && remaining == 0 && algebraicBunkable > 0) {
                textSimHeadline.setText("✅ Safe — no remaining classes before LID.");
                textSimResult.setText(String.format(Locale.ENGLISH,
                        "Current attendance is %.2f%% (%d/%d), above your %.2f%% target, with 0 scheduled classes left.",
                        curPct, curAttended, curTotal, targetPct));
            } else {
                textSimHeadline.setText("⚡ On the edge! Cannot miss any classes.");
                textSimResult.setText(String.format(Locale.ENGLISH,
                        "Current attendance is %.2f%%. Any absence will drop you below your %.2f%% target.",
                        curPct, targetPct));
            }

            if (textTargetSimPointOfNoReturn != null) {
                if (isLab && isFatLabWeekActive) {
                    textTargetSimPointOfNoReturn.setVisibility(View.VISIBLE);
                    textTargetSimPointOfNoReturn.setText(
                            "🔒 Lab Attendance Locked: FAT Lab week is active. Lab attendance was locked a week before LID. No future classes remain for this lab.");
                    textTargetSimPointOfNoReturn.setTextColor(0xFF38BDF8);
                } else {
                    textTargetSimPointOfNoReturn.setVisibility(View.GONE);
                }
            }
        } else {
            long mustAttend = AttendanceEngine.requiredAttendance(curAttended, curTotal, targetPct);

            layoutSimResult.setBackgroundResource(R.drawable.bg_sim_warning);
            textSimHeadline.setText(String.format(Locale.ENGLISH, "⚠️ Attend next %d consecutive %s!",
                    mustAttend, mustAttend == 1 ? "class" : "classes"));
            double afterAttendPct = AttendanceEngine.percentage(curAttended + mustAttend, curTotal + mustAttend);
            textSimResult.setText(String.format(Locale.ENGLISH,
                    "Current is %.2f%% (%d/%d). Attend %d %s in a row without missing to reach %.2f%%.",
                    curPct, curAttended, curTotal, mustAttend, mustAttend == 1 ? "class" : "classes", afterAttendPct));

            if (textTargetSimPointOfNoReturn != null) {
                if (isLab && isFatLabWeekActive) {
                    textTargetSimPointOfNoReturn.setVisibility(View.VISIBLE);
                    textTargetSimPointOfNoReturn.setText(
                            "🔒 Lab Attendance Locked: FAT Lab week is active. It is impossible to attend more lab classes.");
                    textTargetSimPointOfNoReturn.setTextColor(0xFFF43F5E);
                } else if (scheduleKnown && (mustAttend < 0 || mustAttend > remaining)) {
                    double bestFinal = AttendanceEngine.percentage(curAttended + remaining, curTotal + remaining);
                    textTargetSimPointOfNoReturn.setVisibility(View.VISIBLE);
                    textTargetSimPointOfNoReturn.setText(String.format(Locale.ENGLISH,
                            "🚨 POINT OF NO RETURN: Need %d consecutive %s but only %d %s left before LID (Best possible final: %.2f%%).",
                            mustAttend, mustAttend == 1 ? "class" : "classes",
                            remaining, remaining == 1 ? "class" : "classes", bestFinal));
                    textTargetSimPointOfNoReturn.setTextColor(0xFFF43F5E);
                } else {
                    textTargetSimPointOfNoReturn.setVisibility(View.GONE);
                }
            }
        }
    }

    private void calculateDateRangeImpact() {
        try {
            if (startDate == null || endDate == null) {
                String missingDate = startDate == null
                        ? (endDate == null ? "both start and end dates" : "start date")
                        : "end date";
                Toast.makeText(requireContext(), "Please pick " + missingDate, Toast.LENGTH_SHORT).show();
                return;
            }
            if (endDate.isBefore(startDate)) {
                Toast.makeText(requireContext(), "End date must be after start date", Toast.LENGTH_SHORT).show();
                return;
            }

            if (lidDate != null) {
                if (startDate.isAfter(lidDate)) {
                    Toast.makeText(requireContext(), "Selected start date is after Last Instructional Day ("
                            + lidDateFormatted + "). No attendance counted.", Toast.LENGTH_LONG).show();
                    coursePreview.removeAllViews();
                    buttonApply.setEnabled(false);
                    return;
                }
                if (endDate.isAfter(lidDate)) {
                    endDate = lidDate;
                    inputEnd.setText(endDate.format(DISPLAY_DATE_FMT));
                    Toast.makeText(requireContext(),
                            "Date range capped at Last Instructional Day (LID: " + lidDateFormatted + ")",
                            Toast.LENGTH_SHORT).show();
                }
            }

            long daysDiff = java.time.temporal.ChronoUnit.DAYS.between(startDate, endDate) + 1;
            if (daysDiff > 365) {
                Toast.makeText(requireContext(), "Date range too large (max 365 days)", Toast.LENGTH_SHORT).show();
                return;
            }

            buttonApply.setEnabled(false);
            computeSlotMissesAndPreview(startDate, endDate);
        } catch (Exception e) {
            android.util.Log.e("AttendanceCalc", "Error calculating attendance", e);
            Toast.makeText(requireContext(), "Error calculating attendance: " + e.getMessage(), Toast.LENGTH_SHORT)
                    .show();
        }
    }

    private void computeSlotMissesAndPreview(LocalDate from, LocalDate to) {
        lastPlannedSessions.clear();
        lastSlotPreview.clear();
        coursePreview.removeAllViews();

        final boolean skipOnePerDay = chipLeaveOnePerDay != null && chipLeaveOnePerDay.isChecked();
        Context appContext = requireContext().getApplicationContext();

        disposables.add(
                Single.fromCallable(() -> {
                    AcademicSnapshot snapshot = new AcademicRepository(appContext).read();
                    AcademicRepository.Scope scope = new AcademicRepository.Scope(snapshot.account, snapshot.semester);
                    ScheduleRepository.Overrides overrides = new ScheduleOverrideRepository(appContext).read(scope);
                    ScheduleRepository schedule = new ScheduleRepository(snapshot, overrides);

                    List<ScheduleRepository.Session> allSessions = schedule.between(from, to);
                    List<ScheduleRepository.Session> selectedSessions = new ArrayList<>();
                    if (skipOnePerDay) {
                        java.util.Set<LocalDate> coveredDays = new java.util.HashSet<>();
                        for (ScheduleRepository.Session s : allSessions) {
                            if (coveredDays.add(s.date)) {
                                selectedSessions.add(s);
                            }
                        }
                    } else {
                        selectedSessions.addAll(allSessions);
                    }

                    AttendanceEngine.Result eval = AttendanceEngine.evaluate(
                            snapshot, schedule, new AttendancePolicy(75.0, 85.0), selectedSessions, "");
                    return new Object[] { snapshot, selectedSessions, eval };
                })
                        .subscribeOn(Schedulers.io())
                        .observeOn(AndroidSchedulers.mainThread())
                        .subscribe(pair -> {
                            AcademicSnapshot snapshot = (AcademicSnapshot) pair[0];
                            @SuppressWarnings("unchecked")
                            List<ScheduleRepository.Session> sessions = (List<ScheduleRepository.Session>) pair[1];
                            AttendanceEngine.Result eval = (AttendanceEngine.Result) pair[2];

                            lastPlannedSessions.clear();
                            lastPlannedSessions.addAll(sessions);

                            if (sessions.isEmpty()) {
                                Toast.makeText(requireContext(), "No scheduled classes in the selected date range",
                                        Toast.LENGTH_SHORT).show();
                                buttonApply.setEnabled(false);
                                return;
                            }

                            Map<String, List<String>> slotLabels = new HashMap<>();
                            for (ScheduleRepository.Session s : sessions) {
                                slotLabels.computeIfAbsent(s.componentKey, k -> new ArrayList<>());
                                if (!slotLabels.get(s.componentKey).contains(s.slotLabel)) {
                                    slotLabels.get(s.componentKey).add(s.slotLabel);
                                }
                            }

                            lastSlotPreview.clear();
                            for (AttendanceEngine.Impact impact : eval.impacts) {
                                if (impact.missedUnits <= 0) continue;
                                String joinedSlots = String.join("+",
                                        slotLabels.getOrDefault(impact.component.key, java.util.Collections.emptyList()));
                                lastSlotPreview.add(new SlotPreview(
                                        impact.component.key,
                                        joinedSlots,
                                        impact.component.code,
                                        impact.component.title,
                                        impact.component.lab,
                                        impact.missedUnits,
                                        impact.before,
                                        impact.after));
                            }

                            coursePreview.removeAllViews();
                            if (!Double.isNaN(eval.before) && !Double.isNaN(eval.after)) {
                                Chip summaryChip = new Chip(requireContext());
                                summaryChip.setText(String.format(Locale.ENGLISH,
                                        "Overall: %.2f%% → %.2f%% (-%d %s)",
                                        eval.before, eval.after, eval.missedUnits,
                                        eval.missedUnits == 1 ? "unit" : "units"));
                                summaryChip.setCheckable(false);
                                summaryChip.setClickable(false);
                                coursePreview.addView(summaryChip);
                            }

                            for (SlotPreview preview : lastSlotPreview) {
                                Chip chip = new Chip(requireContext());
                                chip.setText(buildPreviewLabel(preview));
                                chip.setCheckable(false);
                                chip.setClickable(false);
                                coursePreview.addView(chip);
                            }

                            boolean hasResults = !lastSlotPreview.isEmpty();
                            buttonApply.setEnabled(hasResults);
                            if (hasResults) {
                                Toast.makeText(requireContext(),
                                        "Found " + lastSlotPreview.size() + " affected components ("
                                                + eval.missedUnits + " units)",
                                        Toast.LENGTH_SHORT).show();
                            } else {
                                Toast.makeText(requireContext(), "No classes found for the selected range",
                                        Toast.LENGTH_SHORT).show();
                            }
                        }, throwable -> {
                            android.util.Log.e("AttendanceCalc", "Error computing missed slots", throwable);
                            Toast.makeText(requireContext(), "Error computing missed slots", Toast.LENGTH_SHORT).show();
                        }));
    }

    private String buildPreviewLabel(SlotPreview preview) {
        StringBuilder sb = new StringBuilder();
        if (!TextUtils.isEmpty(preview.courseCode)) {
            sb.append(preview.courseCode);
        } else if (!TextUtils.isEmpty(preview.courseTitle)) {
            sb.append(preview.courseTitle);
        } else {
            sb.append("Course");
        }
        if (preview.isLab) {
            sb.append(" [Lab]");
        }
        if (!TextUtils.isEmpty(preview.slotLabel)) {
            sb.append(" (").append(preview.slotLabel).append(")");
        }
        sb.append(" : -").append(preview.missedCount).append(preview.missedCount == 1 ? " unit" : " units");
        if (Double.isFinite(preview.beforePct) && Double.isFinite(preview.afterPct)) {
            sb.append(String.format(Locale.ENGLISH, " (%.2f%% → %.2f%%)", preview.beforePct, preview.afterPct));
        }
        return sb.toString();
    }

    /**
     * Applies the calculated absences ONLY to local preview state and persists a local scenario
     * in PlanRepository; official Room attendance records remain untouched.
     */
    private void applyChanges() {
        if (lastPlannedSessions.isEmpty() || latestSnapshot == null) {
            Toast.makeText(requireContext(), "No changes to apply", Toast.LENGTH_SHORT).show();
            return;
        }

        PlanRepository.Plan plan = new PlanRepository.Plan();
        plan.label = startDate + " to " + endDate;
        plan.baseline = latestSnapshot.generation;
        plan.from = startDate.toString();
        plan.to = endDate.toString();
        plan.componentKey = "";
        plan.mode = chipLeaveOnePerDay != null && chipLeaveOnePerDay.isChecked() ? "Dates (1/day)" : "Dates";
        final AcademicSnapshot snapshot = latestSnapshot;
        final LocalDate from = startDate;
        final LocalDate to = endDate;
        final String mode = chipLeaveOnePerDay != null && chipLeaveOnePerDay.isChecked() ? "Dates (1/day)" : "Dates";
        final List<ScheduleRepository.Session> sessions = new ArrayList<>(lastPlannedSessions);
        Context appContext = requireContext().getApplicationContext();

        activeSimulatedAbsences.clear();
        for (ScheduleRepository.Session session : lastPlannedSessions) {
            plan.sessionIds.add(session.id);
            activeSimulatedAbsences.put(
                    session.componentKey,
                    activeSimulatedAbsences.getOrDefault(session.componentKey, 0) + session.units);
        }
        buttonApply.setEnabled(false);
        disposables.add(
                io.reactivex.rxjava3.core.Completable.fromAction(() ->
                        AttendanceSimulation.saveCalculatorPreview(
                                appContext, snapshot, from, to, mode, sessions))
                        .subscribeOn(Schedulers.io())
                        .observeOn(AndroidSchedulers.mainThread())
                        .subscribe(() -> {
                            if (!isAdded()) return;
                            com.salmanmalvasi.studentcc.widgets.TodayTimetableWidget.updateAllWidgets(appContext);
                            showSimulatedAttendanceOnHome();
                            Toast.makeText(appContext,
                                    "Simulated attendance is on your home schedule. Official VTOP is unchanged.",
                                    Toast.LENGTH_LONG).show();
                        }, error -> {
                            if (isAdded()) {
                                buttonApply.setEnabled(true);
                                Toast.makeText(requireContext(), "Could not save simulation preview",
                                        Toast.LENGTH_SHORT).show();
                            }
                        }));
    }

    private void clearSimulation() {
        Context appContext = requireContext().getApplicationContext();
        disposables.add(
                io.reactivex.rxjava3.core.Completable.fromAction(() ->
                        AttendanceSimulation.clearActivePlans(appContext))
                        .subscribeOn(Schedulers.io())
                        .observeOn(AndroidSchedulers.mainThread())
                        .subscribe(() -> {
                            if (!isAdded()) return;
                            activeSimulatedAbsences.clear();
                            latestSimOverlay = AttendanceSimulation.empty();
                            updateActiveSimulationCard(latestSimOverlay);
                            if (buttonApply != null) {
                                buttonApply.setEnabled(!lastSlotPreview.isEmpty());
                            }
                            requireContext().sendBroadcast(
                                    new Intent("DATA_UPDATED").setPackage(requireContext().getPackageName()));
                            refreshAllData();
                            Toast.makeText(requireContext(),
                                    "Simulation cleared. Showing official VTOP attendance.",
                                    Toast.LENGTH_SHORT).show();
                        }, error -> {}));
    }

    private void setCourseForecastsExpanded(boolean expanded) {
        if (containerCourseForecasts == null || btnToggleCourseForecasts == null) return;
        containerCourseForecasts.setVisibility(expanded ? View.VISIBLE : View.GONE);
        btnToggleCourseForecasts.setText(expanded
                ? "Hide course-wise attendance ▲"
                : "View course-wise max attendance ▼");
    }

    /**
     * Closes the calculator so the home timetable is visible. Home reloads the saved
     * simulation overlay and draws the simulated percentage on each class card.
     */
    private void showSimulatedAttendanceOnHome() {
        if (!isAdded()) return;
        FragmentManager fragmentManager = getParentFragmentManager();
        if (!fragmentManager.isStateSaved()) {
            fragmentManager.popBackStack();
        }
        Context context = requireContext();
        context.sendBroadcast(new Intent("DATA_UPDATED").setPackage(context.getPackageName()));
    }

    private void updateActiveSimulationCard(AttendanceSimulation.Overlay simOverlay) {
        boolean active = simOverlay != null && simOverlay.isActive();
        if (cardActiveSimulation != null) {
            cardActiveSimulation.setVisibility(active ? View.VISIBLE : View.GONE);
        }
        if (btnClearLeaveSim != null) {
            btnClearLeaveSim.setVisibility(active ? View.VISIBLE : View.GONE);
        }
        if (!active) return;
        if (textActiveSimBadge != null) {
            textActiveSimBadge.setText(String.format(Locale.ENGLISH, "-%d %s",
                    simOverlay.totalMissed, simOverlay.totalMissed == 1 ? "class" : "classes"));
        }
        if (textActiveSimSummary != null) {
            StringBuilder sb = new StringBuilder();
            if (simOverlay.officialTotal > 0) {
                sb.append(String.format(Locale.ENGLISH,
                        "Overall: %.2f%% (%d/%d) → %.2f%% (%d/%d simulated)",
                        simOverlay.officialPercentage,
                        simOverlay.officialAttended,
                        simOverlay.officialTotal,
                        simOverlay.simulatedPercentage,
                        simOverlay.officialAttended,
                        simOverlay.simulatedTotal));
            } else {
                sb.append("Simulated absences applied to your classes.");
            }
            if (!simOverlay.activePlanLabel.isEmpty()) {
                sb.append("\nPlan: ").append(simOverlay.activePlanLabel);
            }
            textActiveSimSummary.setText(sb.toString());
        }
    }

    private static class SlotPreview {
        final String componentKey;
        final String slotLabel;
        final String courseCode;
        final String courseTitle;
        final boolean isLab;
        final int missedCount;
        final double beforePct;
        final double afterPct;

        SlotPreview(String componentKey, String slotLabel, String courseCode, String courseTitle,
                boolean isLab, int missedCount, double beforePct, double afterPct) {
            this.componentKey = componentKey;
            this.slotLabel = slotLabel;
            this.courseCode = courseCode;
            this.courseTitle = courseTitle;
            this.isLab = isLab;
            this.missedCount = missedCount;
            this.beforePct = beforePct;
            this.afterPct = afterPct;
        }
    }

    @Override
    public void onResume() {
        super.onResume();
        refreshAllData();
        IntentFilter filter = new IntentFilter("DATA_UPDATED");
        filter.addAction("OD_COUNT_UPDATED");
        ContextCompat.registerReceiver(requireContext(), syncReceiver, filter, ContextCompat.RECEIVER_NOT_EXPORTED);
    }

    @Override
    public void onPause() {
        super.onPause();
        try {
            requireContext().unregisterReceiver(syncReceiver);
        } catch (Exception ignored) {
        }
    }

    @Override
    public void onDestroyView() {
        super.onDestroyView();
        disposables.clear();
    }

    private void showDatePicker(EditText editText) {
        MaterialDatePicker<Long> datePicker = MaterialDatePicker.Builder.datePicker()
                .setTitleText("Select date")
                .build();
        datePicker.show(getParentFragmentManager(), "DATE_PICKER");
        datePicker.addOnPositiveButtonClickListener(selection -> {
            LocalDate picked = Instant.ofEpochMilli(selection).atZone(ZoneOffset.UTC).toLocalDate();
            editText.setText(picked.format(DISPLAY_DATE_FMT));
            if (editText == inputStart) {
                startDate = picked;
            } else if (editText == inputEnd) {
                endDate = picked;
            }
        });
    }

    private void setupSkipPresetChip(View parent, int chipId, int count) {
        View chip = parent.findViewById(chipId);
        if (chip != null) {
            chip.setOnClickListener(v -> {
                singleSkipCount = count;
                updateSingleSkipUI();
            });
        }
    }

    private void showCustomSkipCountDialog() {
        if (!isAdded() || getContext() == null) return;
        android.widget.EditText input = new android.widget.EditText(requireContext());
        input.setInputType(android.text.InputType.TYPE_CLASS_NUMBER);
        input.setHint("1 - 100");
        input.setText(String.valueOf(singleSkipCount));
        input.setSelection(input.getText().length());

        android.widget.FrameLayout container = new android.widget.FrameLayout(requireContext());
        int pad = (int) (20 * getResources().getDisplayMetrics().density);
        container.setPadding(pad, pad / 2, pad, 0);
        container.addView(input);

        new com.google.android.material.dialog.MaterialAlertDialogBuilder(requireContext())
                .setTitle("Simulate Skipping Classes")
                .setMessage("Enter the number of classes you want to simulate skipping (1 to 100):")
                .setView(container)
                .setPositiveButton("Simulate", (dialog, which) -> {
                    String str = input.getText().toString().trim();
                    if (!TextUtils.isEmpty(str)) {
                        try {
                            int count = Integer.parseInt(str);
                            if (count < 1) count = 1;
                            if (count > 100) count = 100;
                            singleSkipCount = count;
                            updateSingleSkipUI();
                        } catch (Exception ignored) {
                        }
                    }
                })
                .setNegativeButton("Cancel", null)
                .show();
    }
}
