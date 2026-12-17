package com.salmanmalvasi.studentcc.adapters;

import android.content.Context;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.content.SharedPreferences;
import com.google.android.material.button.MaterialButton;
import com.google.android.material.card.MaterialCardView;
import com.google.android.material.color.MaterialColors;
import com.salmanmalvasi.studentcc.helpers.SettingsRepository;
import com.salmanmalvasi.studentcc.R;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.ConcatAdapter;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import java.util.Calendar;
import java.util.List;

import io.reactivex.rxjava3.android.schedulers.AndroidSchedulers;
import io.reactivex.rxjava3.core.SingleObserver;
import io.reactivex.rxjava3.disposables.Disposable;
import io.reactivex.rxjava3.schedulers.Schedulers;
import com.salmanmalvasi.studentcc.helpers.AppDatabase;
import com.salmanmalvasi.studentcc.interfaces.TimetableDao;
import com.salmanmalvasi.studentcc.models.Timetable;

/**
 * ┬─── Timetable Hierarchy
 * ├─ {@link com.salmanmalvasi.studentcc.fragments.HomeFragment}
 * ├─ {@link TimetableAdapter}      - ViewPager2 (Current File)
 * ╰→ {@link TimetableItemAdapter}  - RecyclerView
 */
public class TimetableAdapter extends RecyclerView.Adapter<TimetableAdapter.ViewHolder> {
    private static final String[] DAY_NAMES = {
            "Sunday", "Monday", "Tuesday", "Wednesday", "Thursday", "Friday", "Saturday"
    };

    Context applicationContext;
    private final boolean[] showRegularOnHoliday = new boolean[7];

    @NonNull
    @Override
    public TimetableAdapter.ViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
        Context context = parent.getContext();
        this.applicationContext = context.getApplicationContext();

        RecyclerView timetableView = new RecyclerView(context);
        ViewGroup.LayoutParams timetableParams = new ViewGroup.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.MATCH_PARENT
        );
        timetableView.setLayoutParams(timetableParams);
        timetableView.setLayoutManager(new LinearLayoutManager(context));
        timetableView.setClipToPadding(false);

        return new ViewHolder(timetableView);
    }

    @Override
    public void onBindViewHolder(@NonNull TimetableAdapter.ViewHolder holder, int position) {
        RecyclerView timetableView = (RecyclerView) holder.itemView;

        if (holder.request != null) holder.request.dispose();
        java.time.LocalDate date = com.salmanmalvasi.studentcc.planning.ScheduleOverrideRepository.dateForWeekday(position);
        java.time.LocalDate today = java.time.LocalDate.now(com.salmanmalvasi.studentcc.planning.AcademicSnapshot.CAMPUS_ZONE);
        int status = date.isBefore(today) ? TimetableItemAdapter.STATUS_PAST
                : date.equals(today) ? TimetableItemAdapter.STATUS_PRESENT : TimetableItemAdapter.STATUS_FUTURE;
        holder.request = io.reactivex.rxjava3.core.Single.fromCallable(
                () -> com.salmanmalvasi.studentcc.planning.TimetableRepository.daySchedule(
                        timetableView.getContext().getApplicationContext(), date))
                .subscribeOn(Schedulers.io())
                .observeOn(AndroidSchedulers.mainThread())
                .subscribe(schedule -> bindDaySchedule(timetableView, position, date, status, schedule),
                        e -> timetableView.setAdapter(new EmptyStateAdapter(EmptyStateAdapter.TYPE_ERROR, "Error: " + e.getLocalizedMessage())));
    }

    private void bindDaySchedule(
            RecyclerView timetableView,
            int position,
            java.time.LocalDate viewedDate,
            int status,
            com.salmanmalvasi.studentcc.planning.TimetableRepository.DaySchedule schedule) {
        Context context = timetableView.getContext();
        if (!schedule.scheduledClasses.isEmpty()) {
            showRegularOnHoliday[position] = false;
            TimetableItemAdapter items = new TimetableItemAdapter(schedule.scheduledClasses, status, viewedDate);
            if (hasSimulatedAttendance(schedule.scheduledClasses)) {
                timetableView.setAdapter(new ConcatAdapter(new SimulationNoticeAdapter(), items));
            } else {
                timetableView.setAdapter(items);
            }
            return;
        }
        String dayName = (position >= 0 && position < DAY_NAMES.length) ? DAY_NAMES[position] : "this day";
        if (schedule.regularClasses.isEmpty()) {
            timetableView.setAdapter(new EmptyStateAdapter(
                    EmptyStateAdapter.TYPE_NO_TIMETABLE,
                    context.getString(R.string.no_classes)));
            return;
        }
        if (showRegularOnHoliday[position]) {
            String notice = schedule.holiday
                    ? "Holiday · Showing regular " + dayName + " classes"
                    : "No classes today · Showing regular " + dayName + " classes";
            RecyclerView.Adapter<?> banner = new RegularScheduleBannerAdapter(notice, () -> {
                showRegularOnHoliday[position] = false;
                notifyItemChanged(position);
            });
            RecyclerView.Adapter<?> items = new TimetableItemAdapter(
                    schedule.regularClasses, TimetableItemAdapter.STATUS_FUTURE, viewedDate);
            if (hasSimulatedAttendance(schedule.regularClasses)) {
                timetableView.setAdapter(new ConcatAdapter(banner, new SimulationNoticeAdapter(), items));
            } else {
                timetableView.setAdapter(new ConcatAdapter(banner, items));
            }
            return;
        }
        String title = schedule.holiday
                ? "Holiday — No classes"
                : context.getString(R.string.no_classes);
        String subtitle = schedule.holiday
                ? dayName + " is marked as a holiday on your calendar. Tap below to inspect your usual " + dayName + " timetable."
                : "No classes scheduled on this date. Tap below to inspect your usual " + dayName + " timetable.";
        timetableView.setAdapter(new EmptyStateAdapter(
                EmptyStateAdapter.TYPE_NO_TIMETABLE,
                title,
                subtitle,
                new EmptyStateAdapter.ButtonAttributes() {
                    @Override
                    public void onClick() {
                        showRegularOnHoliday[position] = true;
                        notifyItemChanged(position);
                    }

                    @Override
                    public int getButtonTextId() {
                        return R.string.no_classes;
                    }

                    @Override
                    public String getButtonText() {
                        return "View " + dayName + " classes";
                    }
                }));
    }

    private static boolean hasSimulatedAttendance(List<Timetable.AllData> classes) {
        for (Timetable.AllData row : classes) {
            if (row.simulatedMissedUnits > 0 && row.simulatedAttendancePercentage != null) {
                return true;
            }
        }
        return false;
    }

    /** One-line notice shown above the day list while a simulation is active. */
    private static final class SimulationNoticeAdapter
            extends RecyclerView.Adapter<SimulationNoticeAdapter.NoticeViewHolder> {
        private static final String MESSAGE =
                "Simulated attendance is shown on each class. Official VTOP is unchanged.";

        @NonNull
        @Override
        public NoticeViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
            Context context = parent.getContext();
            float density = context.getResources().getDisplayMetrics().density;
            TextView label = new TextView(context);
            RecyclerView.LayoutParams params = new RecyclerView.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            int marginH = (int) (24 * density);
            int marginTop = (int) (4 * density);
            params.setMargins(marginH, marginTop, marginH, 0);
            label.setLayoutParams(params);
            label.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
            label.setTextColor(MaterialColors.getColor(
                    context, com.google.android.material.R.attr.colorPrimary, 0));
            return new NoticeViewHolder(label);
        }

        @Override
        public void onBindViewHolder(@NonNull NoticeViewHolder holder, int position) {
            holder.label.setText(MESSAGE);
        }

        @Override
        public int getItemCount() {
            return 1;
        }

        static final class NoticeViewHolder extends RecyclerView.ViewHolder {
            final TextView label;

            NoticeViewHolder(TextView itemView) {
                super(itemView);
                this.label = itemView;
            }
        }
    }

    private static final class RegularScheduleBannerAdapter
            extends RecyclerView.Adapter<RegularScheduleBannerAdapter.BannerViewHolder> {
        private final String message;
        private final Runnable onHide;

        RegularScheduleBannerAdapter(String message, Runnable onHide) {
            this.message = message;
            this.onHide = onHide;
        }

        @NonNull
        @Override
        public BannerViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
            Context context = parent.getContext();
            float density = context.getResources().getDisplayMetrics().density;

            MaterialCardView card = new MaterialCardView(context);
            RecyclerView.LayoutParams cardParams = new RecyclerView.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            int marginH = (int) (24 * density);
            int marginV = (int) (8 * density);
            cardParams.setMargins(marginH, marginV, marginH, marginV / 2);
            card.setLayoutParams(cardParams);
            card.setRadius(12 * density);
            card.setCardElevation(0f);
            card.setStrokeWidth((int) Math.max(1f, density));
            card.setStrokeColor(MaterialColors.getColor(
                    context, com.google.android.material.R.attr.colorOutlineVariant, 0));
            card.setCardBackgroundColor(MaterialColors.getColor(
                    context, com.google.android.material.R.attr.colorSurfaceVariant, 0));

            LinearLayout row = new LinearLayout(context);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            int padH = (int) (14 * density);
            int padV = (int) (8 * density);
            row.setPadding(padH, padV, padH / 2, padV);

            TextView label = new TextView(context);
            LinearLayout.LayoutParams labelParams = new LinearLayout.LayoutParams(
                    0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
            label.setLayoutParams(labelParams);
            label.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
            label.setTextColor(MaterialColors.getColor(
                    context, com.google.android.material.R.attr.colorOnSurfaceVariant, 0));

            MaterialButton hideBtn = new MaterialButton(
                    context, null, com.google.android.material.R.attr.materialButtonOutlinedStyle);
            hideBtn.setLayoutParams(new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
            hideBtn.setText("Hide");
            hideBtn.setMinHeight(0);
            hideBtn.setMinimumHeight(0);
            hideBtn.setInsetTop(0);
            hideBtn.setInsetBottom(0);

            row.addView(label);
            row.addView(hideBtn);
            card.addView(row);
            return new BannerViewHolder(card, label, hideBtn);
        }

        @Override
        public void onBindViewHolder(@NonNull BannerViewHolder holder, int position) {
            holder.label.setText(message);
            holder.hideBtn.setOnClickListener(v -> onHide.run());
        }

        @Override
        public int getItemCount() {
            return 1;
        }

        static final class BannerViewHolder extends RecyclerView.ViewHolder {
            final TextView label;
            final MaterialButton hideBtn;

            BannerViewHolder(View itemView, TextView label, MaterialButton hideBtn) {
                super(itemView);
                this.label = label;
                this.hideBtn = hideBtn;
            }
        }
    }

    @Override
    public void onViewRecycled(@NonNull ViewHolder holder) {
        if (holder.request != null) {
            holder.request.dispose();
            holder.request = null;
        }
        super.onViewRecycled(holder);
    }

    @Override
    public int getItemCount() {
        return 7;
    }

    public static class ViewHolder extends RecyclerView.ViewHolder {
        Disposable request;
        public ViewHolder(@NonNull View itemView) {
            super(itemView);
        }
    }
}
