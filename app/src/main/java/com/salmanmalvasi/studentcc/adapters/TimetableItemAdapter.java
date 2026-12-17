package com.salmanmalvasi.studentcc.adapters;

import android.animation.ObjectAnimator;
import android.annotation.SuppressLint;
import android.content.Context;
import android.content.Intent;
import android.text.Html;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.view.animation.LinearInterpolator;
import android.widget.Button;
import android.widget.ImageView;
import android.widget.ProgressBar;
import android.widget.RelativeLayout;
import android.widget.TextView;

import androidx.annotation.DrawableRes;
import androidx.annotation.NonNull;
import androidx.core.content.ContextCompat;
import androidx.core.graphics.drawable.DrawableCompat;
import androidx.recyclerview.widget.RecyclerView;

import com.google.android.material.bottomsheet.BottomSheetDialog;
import com.google.android.material.chip.Chip;
import com.google.android.material.color.MaterialColors;

import java.text.DecimalFormat;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.Date;
import java.util.List;
import java.util.Locale;

import io.reactivex.rxjava3.android.schedulers.AndroidSchedulers;
import io.reactivex.rxjava3.core.SingleObserver;
import io.reactivex.rxjava3.disposables.Disposable;
import io.reactivex.rxjava3.schedulers.Schedulers;
import com.salmanmalvasi.studentcc.R;
import com.salmanmalvasi.studentcc.helpers.AppDatabase;
import com.salmanmalvasi.studentcc.helpers.SettingsRepository;
import com.salmanmalvasi.studentcc.interfaces.CoursesDao;
import com.salmanmalvasi.studentcc.interfaces.ExamsDao;
import com.salmanmalvasi.studentcc.models.Course;
import com.salmanmalvasi.studentcc.models.Timetable;

/**
 * ┬─── Timetable Hierarchy
 * ├─ {@link com.salmanmalvasi.studentcc.fragments.HomeFragment}
 * ├─ {@link TimetableAdapter} - ViewPager2
 * ╰→ {@link TimetableItemAdapter} - RecyclerView(Current File)
 */
public class TimetableItemAdapter extends RecyclerView.Adapter<TimetableItemAdapter.ViewHolder> {
    public static final int STATUS_PAST = 1;
    public static final int STATUS_PRESENT = 2;
    public static final int STATUS_FUTURE = 3;

    private final List<CombinedTimetableItem> timetable;
    private final int status;
    private final java.time.LocalDate viewedDate;

    public TimetableItemAdapter(List<Timetable.AllData> originalTimetable, int status) {
        this(originalTimetable, status, null);
    }

    public TimetableItemAdapter(
            List<Timetable.AllData> originalTimetable,
            int status,
            java.time.LocalDate viewedDate) {
        this.timetable = combineTimetableItems(originalTimetable);
        this.status = status;
        this.viewedDate = viewedDate;
    }

    // Class to represent combined timetable items
    public static class CombinedTimetableItem {
        public int slotId;
        public String startTime;
        public String endTime;
        public String courseType;
        public String courseCode;
        public String courseTitle;
        public String venue;
        public Integer attendancePercentage;
        public Integer simulatedAttendancePercentage;
        public int simulatedMissedUnits;
        public List<Integer> slotIds; // For combined items

        public CombinedTimetableItem(Timetable.AllData original) {
            this.slotId = original.slotId;
            this.startTime = original.startTime;
            this.endTime = original.endTime;
            this.courseType = original.courseType;
            this.courseCode = original.courseCode;
            this.courseTitle = original.courseTitle;
            this.venue = original.venue;
            this.attendancePercentage = original.attendancePercentage;
            this.simulatedAttendancePercentage = original.simulatedAttendancePercentage;
            this.simulatedMissedUnits = original.simulatedMissedUnits;
            this.slotIds = new ArrayList<>();
            this.slotIds.add(original.slotId);
        }
    }

    // Method to combine consecutive courses with the same course code
    private List<CombinedTimetableItem> combineTimetableItems(List<Timetable.AllData> originalTimetable) {
        List<CombinedTimetableItem> combinedList = new ArrayList<>();

        if (originalTimetable.isEmpty()) {
            return combinedList;
        }

        android.util.Log.d("TimetableAdapter", "Original timetable size: " + originalTimetable.size());
        CombinedTimetableItem currentItem = new CombinedTimetableItem(originalTimetable.get(0));

        for (int i = 1; i < originalTimetable.size(); i++) {
            Timetable.AllData nextItem = originalTimetable.get(i);

            // Check if the next item has the same course code and is consecutive
            if (currentItem.courseCode != null &&
                    currentItem.courseCode.equals(nextItem.courseCode) &&
                    areConsecutive(currentItem.endTime, nextItem.startTime)) {

                android.util.Log.d("TimetableAdapter",
                        "Combining courses: " + currentItem.courseCode + " from " + currentItem.startTime + "-"
                                + currentItem.endTime + " with " + nextItem.startTime + "-" + nextItem.endTime);
                // Combine the items
                currentItem.endTime = nextItem.endTime;
                currentItem.slotIds.add(nextItem.slotId);
            } else {
                // Add the current item to the list and start a new one
                combinedList.add(currentItem);
                currentItem = new CombinedTimetableItem(nextItem);
            }
        }

        // Add the last item
        combinedList.add(currentItem);

        android.util.Log.d("TimetableAdapter", "Combined timetable size: " + combinedList.size());
        return combinedList;
    }

    // Check if two time slots are consecutive (allowing small gaps)
    private boolean areConsecutive(String endTime, String startTime) {
        try {
            SimpleDateFormat timeFormat = new SimpleDateFormat("HH:mm", Locale.getDefault());
            Date end = timeFormat.parse(endTime);
            Date start = timeFormat.parse(startTime);

            if (end != null && start != null) {
                long diffInMinutes = (start.getTime() - end.getTime()) / (1000 * 60);
                android.util.Log.d("TimetableAdapter",
                        "Time difference between " + endTime + " and " + startTime + ": " + diffInMinutes + " minutes");
                // Consider courses consecutive if gap is 30 minutes or less (to account for
                // break time)
                return diffInMinutes >= 0 && diffInMinutes <= 30;
            }
        } catch (Exception e) {
            android.util.Log.e("TimetableAdapter", "Error parsing times: " + endTime + " -> " + startTime, e);
        }
        return false;
    }

    @NonNull
    @Override
    public TimetableItemAdapter.ViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
        ViewGroup timetableItem = (ViewGroup) LayoutInflater
                .from(parent.getContext())
                .inflate(R.layout.layout_item_timatable, parent, false);

        return new ViewHolder(timetableItem);
    }

    @Override
    public void onBindViewHolder(@NonNull TimetableItemAdapter.ViewHolder holder, int position) {
        holder.setTimetableItem(this.timetable.get(position), this.status, this.viewedDate);

        // Dynamic staggered entrance animation
        holder.itemView.setAlpha(0f);
        holder.itemView.setTranslationY(24f);
        holder.itemView.animate()
                .alpha(1f)
                .translationY(0f)
                .setDuration(300)
                .setStartDelay(Math.min(position * 35L, 250L))
                .setInterpolator(new android.view.animation.DecelerateInterpolator())
                .start();
    }

    @Override
    public int getItemCount() {
        return timetable.size();
    }

    public static class ViewHolder extends RecyclerView.ViewHolder {
        private static final int MULTIPLYING_FACTOR = 5;

        ViewGroup timetableItem;
        ProgressBar classProgress;

        public ViewHolder(@NonNull View itemView) {
            super(itemView);
            this.timetableItem = (ViewGroup) itemView;
            this.classProgress = this.timetableItem.findViewById(R.id.progress_bar_timetable);
        }

        public void setTimetableItem(CombinedTimetableItem timetableItem, int status) {
            setTimetableItem(timetableItem, status, null);
        }

        public void setTimetableItem(
                CombinedTimetableItem timetableItem,
                int status,
                java.time.LocalDate viewedDate) {
            ImageView courseType = this.timetableItem.findViewById(R.id.image_view_course_type);
            TextView courseCode = this.timetableItem.findViewById(R.id.text_view_course_code);
            TextView courseName = this.timetableItem.findViewById(R.id.text_view_course_name);

            // Debug: Log all available data
            android.util.Log.d("TimetableAdapter", "=== Timetable Item Data ===");
            android.util.Log.d("TimetableAdapter", "Course Code: " + timetableItem.courseCode);
            android.util.Log.d("TimetableAdapter", "Course Title: " + timetableItem.courseTitle);
            android.util.Log.d("TimetableAdapter", "Course Type: " + timetableItem.courseType);

            @DrawableRes
            int courseTypeId = R.drawable.ic_theory;
            if (timetableItem.courseType != null && timetableItem.courseType.equals("lab")) {
                courseTypeId = R.drawable.ic_lab;
            }
            courseType.setImageDrawable(ContextCompat.getDrawable(this.timetableItem.getContext(), courseTypeId));

            // Hide course code, show only course name
            courseCode.setVisibility(View.GONE);

            // Set course name/title as the main display
            if (timetableItem.courseTitle != null && !timetableItem.courseTitle.isEmpty()
                    && !timetableItem.courseTitle.equals("null")) {
                courseName.setText(timetableItem.courseTitle);
                courseName.setVisibility(View.VISIBLE);
                android.util.Log.d("TimetableAdapter", "✓ Using course title: " + timetableItem.courseTitle);
            } else {
                // Fallback to course code if course title is not available
                if (timetableItem.courseCode != null && !timetableItem.courseCode.isEmpty()
                        && !timetableItem.courseCode.equals("null")) {
                    courseName.setText(timetableItem.courseCode);
                    courseName.setVisibility(View.VISIBLE);
                    android.util.Log.d("TimetableAdapter", "⚠ Using course code fallback: " + timetableItem.courseCode);
                } else {
                    courseName.setText("Unknown Course");
                    courseName.setVisibility(View.VISIBLE);
                }
            }

            boolean simulated = timetableItem.simulatedMissedUnits > 0
                    && timetableItem.simulatedAttendancePercentage != null;
            setTimings(timetableItem.startTime, timetableItem.endTime, status, "");
            bindSimulatedAttendance(timetableItem, simulated);

            Integer effectivePct = timetableItem.simulatedAttendancePercentage != null
                    ? timetableItem.simulatedAttendancePercentage
                    : timetableItem.attendancePercentage;
            ImageView endDrawable = this.timetableItem.findViewById(R.id.image_view_failed_attendance);
            if (effectivePct != null && effectivePct < 75) {
                endDrawable.setImageDrawable(
                        ContextCompat.getDrawable(this.timetableItem.getContext(), R.drawable.ic_feedback));
                DrawableCompat.setTint(
                        DrawableCompat.wrap(endDrawable.getDrawable()),
                        MaterialColors.getColor(endDrawable, R.attr.colorError));
            } else {
                endDrawable.setImageDrawable(
                        ContextCompat.getDrawable(this.timetableItem.getContext(), R.drawable.ic_chevron_right));
                DrawableCompat.setTint(
                        DrawableCompat.wrap(endDrawable.getDrawable()),
                        MaterialColors.getColor(endDrawable, R.attr.colorOnSurfaceVariant));
            }
            this.classProgress.setOnClickListener(view -> this.onClick(timetableItem.slotId, viewedDate));
        }

        private void onClick(int slotId, java.time.LocalDate viewedDate) {
            Context context = this.timetableItem.getContext();

            BottomSheetDialog bottomSheetDialog = new BottomSheetDialog(context);
            View bottomSheetLayout = View.inflate(context, R.layout.layout_bottom_sheet_course_info, null);
            bottomSheetDialog.setContentView(bottomSheetLayout);
            bottomSheetDialog.show();

            AppDatabase appDatabase = AppDatabase.getInstance(context.getApplicationContext());
            CoursesDao coursesDao = appDatabase.coursesDao();

            io.reactivex.rxjava3.core.Single.zip(
                    coursesDao.getCourseBySlotId(slotId),
                    io.reactivex.rxjava3.core.Single.fromCallable(() ->
                            com.salmanmalvasi.studentcc.planning.AttendanceSimulation.load(context.getApplicationContext())),
                    android.util.Pair::new)
                    .subscribeOn(Schedulers.io())
                    .observeOn(AndroidSchedulers.mainThread())
                    .subscribe(new SingleObserver<android.util.Pair<Course.AllData, com.salmanmalvasi.studentcc.planning.AttendanceSimulation.Overlay>>() {
                        @Override
                        public void onSubscribe(@io.reactivex.rxjava3.annotations.NonNull Disposable d) {
                        }

                        @Override
                        public void onSuccess(@io.reactivex.rxjava3.annotations.NonNull android.util.Pair<Course.AllData, com.salmanmalvasi.studentcc.planning.AttendanceSimulation.Overlay> result) {
                            Course.AllData course = result.first;
                            com.salmanmalvasi.studentcc.planning.AttendanceSimulation.Overlay simulation = result.second;
                            TextView courseTitle = bottomSheetLayout.findViewById(R.id.text_view_course_title);
                            TextView courseCode = bottomSheetLayout.findViewById(R.id.text_view_course_code);
                            TextView faculty = bottomSheetLayout.findViewById(R.id.text_view_faculty);
                            TextView venue = bottomSheetLayout.findViewById(R.id.text_view_venue);
                            TextView attendanceExcessText = bottomSheetLayout
                                    .findViewById(R.id.text_view_attendance_excess);
                            TextView attendanceText = bottomSheetLayout.findViewById(R.id.text_view_attendance);

                            Chip slot = bottomSheetLayout.findViewById(R.id.chip_slot);

                            ProgressBar attendanceProgress = bottomSheetLayout
                                    .findViewById(R.id.progress_bar_attendance);

                            courseTitle.setText(course.courseTitle);
                            courseCode.setText(course.courseCode);
                            faculty.setText(Html.fromHtml(context.getString(R.string.faculty, course.faculty),
                                    Html.FROM_HTML_MODE_LEGACY));
                            venue.setText(Html.fromHtml(context.getString(R.string.venue, course.venue),
                                    Html.FROM_HTML_MODE_LEGACY));

                            if (course.courseType.equals("lab")) {
                                slot.setChipIconResource(R.drawable.ic_lab);
                            } else {
                                slot.setChipIconResource(R.drawable.ic_theory);
                            }

                            slot.setText(course.slot);

                            if (course.attendancePercentage == null) {
                                attendanceText.setText(context.getString(R.string.na));
                                attendanceProgress.setProgress(0);
                            } else {
                                attendanceText.setText(new DecimalFormat("#'%'").format(course.attendancePercentage));
                                attendanceProgress.setProgress(course.attendancePercentage);
                                int simMissed = (simulation != null && course.courseId != null)
                                        ? simulation.missedForCourse(course.courseId)
                                        : 0;
                                final int displayAttended = course.attendanceAttended != null ? course.attendanceAttended : 0;
                                final int officialTotal = course.attendanceTotal != null ? course.attendanceTotal : 0;
                                final int displayTotal = officialTotal + simMissed;
                                final int displayPct = (simMissed > 0 && displayTotal > 0)
                                        ? (int) Math.round(com.salmanmalvasi.studentcc.planning.AttendanceEngine
                                                .percentage(displayAttended, displayTotal))
                                        : course.attendancePercentage;

                                attendanceText.setText(simMissed > 0
                                        ? String.format(Locale.ENGLISH, "%d%%*", displayPct)
                                        : new DecimalFormat("#'%'").format(displayPct));
                                attendanceProgress.setProgress(displayPct);

                                // Add click listener to toggle between percentage and attended/total format
                                attendanceText.setOnClickListener(view -> {
                                    TextView attendanceText1 = (TextView) view;

                                    if (attendanceText1.getText().toString().contains("%")) {
                                        // Switch to attended/total format
                                        attendanceText1.setText(String.format(Locale.ENGLISH, "%d/%d",
                                                displayAttended, displayTotal));
                                        // Add visual feedback
                                        attendanceText1.setAlpha(0.7f);
                                        attendanceText1.postDelayed(() -> attendanceText1.setAlpha(1.0f), 150);
                                    } else {
                                        // Switch back to percentage format
                                        attendanceText1.setText(simMissed > 0
                                                ? String.format(Locale.ENGLISH, "%d%%*", displayPct)
                                                : new DecimalFormat("#'%'").format(displayPct));
                                        // Add visual feedback
                                        attendanceText1.setAlpha(0.7f);
                                        attendanceText1.postDelayed(() -> attendanceText1.setAlpha(1.0f), 150);
                                    }
                                });

                                //
                                // percentage = attended * 100 / total
                                //
                                // CALCULATING POSITIVE EXCESS
                                // (attended) * 100 / (total + x) = 75
                                // 100 * attended = 75 * total + 75 * x
                                // x = (100 * attended - 75 * total) / 75
                                // positiveExcess = floor(x) <-- can afford these many days off
                                //
                                // CALCULATING NEGATIVE EXCESS
                                // (attended + x) * 100 / (total + x) = 75
                                // 100 * attended + 100 * x = 75 * total + 75 * x
                                // 25 * x = 75 * total - 100 * attended
                                // x = (75 * total - 100 * attended) / 25
                                // negativeExcess = ceil(x) <-- requires these many extra classes
                                //
                                if (course.attendanceAttended != null && course.attendanceTotal != null
                                        && displayTotal > 0) {
                                    boolean atTarget = com.salmanmalvasi.studentcc.planning.AttendanceEngine.atLeast(
                                            displayAttended, displayTotal, 75.0);
                                    if (!atTarget) {
                                        attendanceProgress.setSecondaryProgress(75);
                                    }

                                    String simPrefix = simMissed > 0
                                            ? String.format(Locale.ENGLISH, "Sim (-%d · was %d%%): ", simMissed, course.attendancePercentage)
                                            : "";
                                    float studentCgpa = com.salmanmalvasi.studentcc.helpers.SettingsRepository
                                            .getSharedPreferences(context).getFloat("cgpa", 0f);
                                    boolean cgpaExempt = com.salmanmalvasi.studentcc.planning.CatLockCalculator
                                            .isCgpaExempt(studentCgpa);

                                    attendanceExcessText.setVisibility(View.VISIBLE);
                                    if (cgpaExempt) {
                                        attendanceExcessText.setText(simPrefix + "Exempted from 75% criteria (9+ CGPA)");
                                        attendanceExcessText.setTextColor(0xFF2E7D32);
                                    } else if (atTarget) {
                                        long skip = com.salmanmalvasi.studentcc.planning.AttendanceEngine
                                                .algebraicSkipCapacity(
                                                        displayAttended, displayTotal, 75.0);
                                        String msg = skip > 0
                                                ? "You can skip " + skip + " more"
                                                : "On edge (75%)";
                                        attendanceExcessText.setText(simPrefix + msg);
                                        if (skip == 0) {
                                            attendanceExcessText.setTextColor(
                                                    MaterialColors.getColor(attendanceExcessText,
                                                            R.attr.colorSecondary));
                                        }
                                    } else {
                                        long needed = com.salmanmalvasi.studentcc.planning.AttendanceEngine
                                                .requiredAttendance(
                                                        displayAttended, displayTotal, 75.0);
                                        String msg = needed >= 0
                                                ? "You need to attend " + needed + " more"
                                                : "Cannot reach 75%";
                                        attendanceExcessText.setText(simPrefix + msg);
                                        attendanceExcessText.setTextColor(
                                                MaterialColors.getColor(attendanceExcessText, R.attr.colorError));
                                    }

                                    // Append CAT lock budget computed from the viewed date's remaining classes
                                    if (!cgpaExempt && course.courseCode != null) {
                                        final Integer courseIdForCat = course.courseId;
                                        final String codeForCat = course.courseCode.trim();
                                        final String typeForCat = course.courseType != null ? course.courseType.trim() : "";
                                        final java.time.LocalDate dateForCat = viewedDate;
                                        final String baseLine = attendanceExcessText.getText().toString();
                                        io.reactivex.rxjava3.core.Single.fromCallable(() -> {
                                            Context appCtx = context.getApplicationContext();
                                            android.content.SharedPreferences prefs = com.salmanmalvasi.studentcc.helpers.SettingsRepository
                                                    .getSharedPreferences(appCtx);
                                            long customMs = prefs.getLong("cat_lock_custom_date_ms", 0L);

                                            com.salmanmalvasi.studentcc.planning.AcademicSnapshot snapshot =
                                                    new com.salmanmalvasi.studentcc.planning.AcademicRepository(appCtx).read();
                                            com.salmanmalvasi.studentcc.planning.AcademicRepository.Scope scope =
                                                    new com.salmanmalvasi.studentcc.planning.AcademicRepository.Scope(
                                                            snapshot.account, snapshot.semester);
                                            com.salmanmalvasi.studentcc.planning.ScheduleRepository.Overrides overrides =
                                                    new com.salmanmalvasi.studentcc.planning.ScheduleOverrideRepository(appCtx).read(scope);
                                            com.salmanmalvasi.studentcc.planning.ScheduleRepository schedule =
                                                    new com.salmanmalvasi.studentcc.planning.ScheduleRepository(snapshot, overrides);

                                            java.time.LocalDate today = snapshot.today();
                                            java.time.LocalDate effectiveStart =
                                                    com.salmanmalvasi.studentcc.planning.CatLockCalculator
                                                            .resolveEffectiveStartDate(dateForCat, today);

                                            java.util.List<com.salmanmalvasi.studentcc.models.CalendarEvent> calendarEvents =
                                                    java.util.Collections.emptyList();
                                            try {
                                                calendarEvents = appDatabase.calendarEventDao().getAll().blockingGet();
                                            } catch (Exception ignored) {
                                            }

                                            com.salmanmalvasi.studentcc.planning.CatLockCalculator.CatDateInfo catInfo =
                                                    com.salmanmalvasi.studentcc.planning.CatLockCalculator.resolveNextCat(
                                                            customMs, calendarEvents, snapshot.exams, effectiveStart);
                                            if (catInfo == null) return "";

                                            java.time.LocalDate lockDate =
                                                    com.salmanmalvasi.studentcc.planning.CatLockCalculator.computeLockLocalDate(
                                                            com.salmanmalvasi.studentcc.planning.CatLockCalculator.toLocalDate(catInfo.catStart));

                                            com.salmanmalvasi.studentcc.planning.AcademicSnapshot.Component comp =
                                                    findCatLockComponent(snapshot, courseIdForCat, codeForCat, typeForCat);
                                            int tillLock;
                                            if (comp != null && !snapshot.periods.isEmpty()) {
                                                tillLock = com.salmanmalvasi.studentcc.planning.CatLockCalculator
                                                        .countRemainingClassesForComponent(
                                                                schedule, comp.key, effectiveStart, lockDate);
                                            } else {
                                                tillLock = countFallbackCatClasses(
                                                        appDatabase, codeForCat, typeForCat, effectiveStart, lockDate);
                                            }

                                            com.salmanmalvasi.studentcc.planning.CatLockCalculator.CourseCatBudget budget =
                                                    com.salmanmalvasi.studentcc.planning.CatLockCalculator.calculateCourseBudget(
                                                            displayAttended, displayTotal, tillLock, 75.0);
                                            return com.salmanmalvasi.studentcc.planning.CatLockCalculator
                                                    .formatBudgetSummaryForDate(catInfo.label, budget, effectiveStart, today);
                                        })
                                                .subscribeOn(Schedulers.io())
                                                .observeOn(AndroidSchedulers.mainThread())
                                                .subscribe(catLine -> {
                                                    if (bottomSheetDialog.isShowing() && catLine != null && !catLine.isEmpty()) {
                                                        attendanceExcessText.setText(baseLine + "\n" + catLine);
                                                    }
                                                }, err -> {
                                                });
                                    }
                                } else {
                                    attendanceExcessText.setVisibility(View.GONE);
                                }
                            }

                            // Set up detailed attendance button
                            Button btnDetailedAttendance = bottomSheetLayout.findViewById(R.id.btn_detailed_attendance);
                            btnDetailedAttendance.setOnClickListener(v -> {
                                Intent intent = new Intent(context,
                                        com.salmanmalvasi.studentcc.ui.attendance.DetailedAttendanceActivity.class);
                                if (course.courseId != null) {
                                    intent.putExtra(
                                            com.salmanmalvasi.studentcc.ui.attendance.DetailedAttendanceActivity.EXTRA_COURSE_ID,
                                            course.courseId);
                                }
                                intent.putExtra(
                                        com.salmanmalvasi.studentcc.ui.attendance.DetailedAttendanceActivity.EXTRA_COURSE_CODE,
                                        course.courseCode);
                                intent.putExtra(
                                        com.salmanmalvasi.studentcc.ui.attendance.DetailedAttendanceActivity.EXTRA_COURSE_TITLE,
                                        course.courseTitle);
                                context.startActivity(intent);
                                bottomSheetDialog.dismiss();
                            });

                            bottomSheetLayout.findViewById(R.id.progress_bar_loading).setVisibility(View.GONE);
                            bottomSheetLayout.findViewById(R.id.linear_layout_container).setVisibility(View.VISIBLE);
                        }

                        @Override
                        public void onError(@io.reactivex.rxjava3.annotations.NonNull Throwable e) {
                        }
                    });
        }

        private void bindSimulatedAttendance(CombinedTimetableItem timetableItem, boolean simulated) {
            View badge = this.timetableItem.findViewById(R.id.layout_schedule_attendance);
            TextView percentage = this.timetableItem.findViewById(R.id.text_view_schedule_attendance);
            TextView caption = this.timetableItem.findViewById(R.id.text_view_schedule_attendance_caption);
            if (badge == null || percentage == null || caption == null) {
                return;
            }
            if (!(this.timetableItem instanceof com.google.android.material.card.MaterialCardView)) {
                badge.setVisibility(View.GONE);
                return;
            }
            com.google.android.material.card.MaterialCardView card =
                    (com.google.android.material.card.MaterialCardView) this.timetableItem;
            if (!simulated) {
                badge.setVisibility(View.GONE);
                card.setStrokeColor(MaterialColors.getColor(card, com.google.android.material.R.attr.colorOutlineVariant));
                return;
            }
            int simulatedPct = timetableItem.simulatedAttendancePercentage;
            int color = simulatedPct < 75
                    ? MaterialColors.getColor(card, com.google.android.material.R.attr.colorError)
                    : MaterialColors.getColor(card, com.google.android.material.R.attr.colorPrimary);
            percentage.setText(simulatedPct + "%");
            percentage.setTextColor(color);
            String official = timetableItem.attendancePercentage != null
                    ? "was " + timetableItem.attendancePercentage + "%"
                    : "simulated";
            caption.setText("sim · -" + timetableItem.simulatedMissedUnits + " · " + official);
            caption.setTextColor(color);
            badge.setVisibility(View.VISIBLE);
            card.setStrokeColor(color);
        }

        @SuppressLint("SetTextI18n")
        private void setTimings(String startTime, String endTime, int status, String simSuffix) {
            try {
                String suffix = simSuffix == null ? "" : simSuffix;
                ((TextView) this.timetableItem.findViewById(R.id.text_view_timings)).setText(
                        SettingsRepository.getSystemFormattedTime(this.timetableItem.getContext(), startTime) +
                                " - "
                                + SettingsRepository.getSystemFormattedTime(this.timetableItem.getContext(), endTime)
                                + suffix);
            } catch (Exception ignored) {
            }

            Calendar calendarFirstHourToday = Calendar.getInstance();
            Calendar calendarLastHourToday = Calendar.getInstance();
            calendarFirstHourToday.set(Calendar.HOUR_OF_DAY, 0);
            calendarFirstHourToday.set(Calendar.MINUTE, 0);
            calendarLastHourToday.set(Calendar.HOUR_OF_DAY, 23);
            calendarLastHourToday.set(Calendar.MINUTE, 59);

            AppDatabase appDatabase = AppDatabase.getInstance(this.timetableItem.getContext().getApplicationContext());
            ExamsDao examsDao = appDatabase.examsDao();

            examsDao
                    .isExamsOngoing(calendarFirstHourToday.getTimeInMillis(), calendarLastHourToday.getTimeInMillis())
                    .subscribeOn(Schedulers.single())
                    .observeOn(AndroidSchedulers.mainThread())
                    .subscribe(new SingleObserver<Boolean>() {
                        @Override
                        public void onSubscribe(@io.reactivex.rxjava3.annotations.NonNull Disposable d) {
                        }

                        @Override
                        public void onSuccess(@io.reactivex.rxjava3.annotations.NonNull Boolean isOngoing) {
                            if (isOngoing) {
                                return;
                            }

                            SimpleDateFormat hour24 = new SimpleDateFormat("HH:mm", Locale.ENGLISH);

                            try {
                                Date startTimeDate = hour24.parse(startTime);
                                Date endTimeDate = hour24.parse(endTime);

                                if (startTimeDate != null && endTimeDate != null) {
                                    if (status == STATUS_PAST) {
                                        classProgress.setProgress(100);
                                    } else if (status == STATUS_PRESENT) {
                                        Date now = hour24.parse(hour24.format(Calendar.getInstance().getTime()));

                                        if (now == null) {
                                            return;
                                        }

                                        if (now.after(endTimeDate)) {
                                            classProgress.setProgress(100);
                                        } else if (now.after(startTimeDate)) {
                                            long duration = endTimeDate.getTime() - startTimeDate.getTime();
                                            long durationComplete = now.getTime() - startTimeDate.getTime();
                                            long durationPending = endTimeDate.getTime() - now.getTime();

                                            setMaxClassProgress(duration);
                                            setClassProgressComplete(durationComplete);
                                            setClassProgressPending(durationPending, 0);
                                        } else {
                                            long duration = endTimeDate.getTime() - startTimeDate.getTime();
                                            long durationPending = startTimeDate.getTime() - now.getTime();

                                            setMaxClassProgress(duration);
                                            setClassProgressPending(duration, durationPending);
                                        }
                                    }
                                }
                            } catch (Exception ignored) {
                            }
                        }

                        @Override
                        public void onError(@io.reactivex.rxjava3.annotations.NonNull Throwable e) {
                        }
                    });
        }

        private void setClassProgressPending(long duration, long delay) {
            ObjectAnimator objectAnimator = ObjectAnimator.ofInt(
                    this.classProgress,
                    "progress",
                    this.classProgress.getProgress(),
                    this.classProgress.getMax());
            objectAnimator.setDuration(duration);
            objectAnimator.setInterpolator(new LinearInterpolator());
            objectAnimator.setStartDelay(delay);
            objectAnimator.start();
        }

        private void setClassProgressComplete(long duration) {
            int minutes = (int) duration / (1000 * 60);
            this.classProgress.setProgress(minutes * MULTIPLYING_FACTOR, true);
        }

        private void setMaxClassProgress(long duration) {
            int minutes = (int) duration / (1000 * 60);
            this.classProgress.setMax(minutes * MULTIPLYING_FACTOR);
        }

        private static com.salmanmalvasi.studentcc.planning.AcademicSnapshot.Component findCatLockComponent(
                com.salmanmalvasi.studentcc.planning.AcademicSnapshot snapshot,
                Integer courseId,
                String courseCode,
                String courseType) {
            if (snapshot == null) return null;
            if (courseId != null) {
                com.salmanmalvasi.studentcc.planning.AcademicSnapshot.Component byId =
                        snapshot.byCourseId.get(courseId);
                if (byId != null) return byId;
            }
            if (courseCode == null || courseCode.isEmpty()) return null;
            boolean wantLab = courseType != null && courseType.toLowerCase(Locale.US).contains("lab");
            com.salmanmalvasi.studentcc.planning.AcademicSnapshot.Component fallback = null;
            for (com.salmanmalvasi.studentcc.planning.AcademicSnapshot.Component c : snapshot.components.values()) {
                if (c.code.equalsIgnoreCase(courseCode)) {
                    if (c.lab == wantLab) return c;
                    if (fallback == null) fallback = c;
                }
            }
            return fallback;
        }

        private static int countFallbackCatClasses(
                AppDatabase appDatabase,
                String codeForCat,
                String typeForCat,
                java.time.LocalDate startDate,
                java.time.LocalDate lockDate) {
            if (lockDate.isBefore(startDate)) {
                return 0;
            }
            java.util.Map<Integer, Integer> perDay = new java.util.HashMap<>();
            for (int calDay = Calendar.SUNDAY; calDay <= Calendar.SATURDAY; calDay++) {
                // TimetableDao.get uses 0=Sunday..6=Saturday while Calendar uses 1=Sunday..7=Saturday.
                int daoDay = calDay - 1;
                try {
                    for (Timetable.AllData s : appDatabase.timetableDao().get(daoDay).blockingGet()) {
                        if (s.courseCode != null && s.courseCode.trim().equals(codeForCat)
                                && (typeForCat.isEmpty() || s.courseType == null || s.courseType.trim().equals(typeForCat))) {
                            Integer prev = perDay.get(calDay);
                            perDay.put(calDay, (prev == null ? 0 : prev) + 1);
                        }
                    }
                } catch (Exception ignored) {
                }
            }
            return com.salmanmalvasi.studentcc.planning.CatLockCalculator.countClassesBetween(
                    com.salmanmalvasi.studentcc.planning.CatLockCalculator.toCalendar(startDate),
                    com.salmanmalvasi.studentcc.planning.CatLockCalculator.toCalendar(lockDate),
                    perDay);
        }
    }
}
