package com.salmanmalvasi.studentcc.fragments.dialogs;

import android.os.Bundle;
import android.content.SharedPreferences;
import com.salmanmalvasi.studentcc.helpers.SettingsRepository;
import com.salmanmalvasi.studentcc.helpers.OfficialOdStore;
import android.text.format.DateUtils;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;
import com.google.android.material.bottomsheet.BottomSheetBehavior;
import com.google.android.material.bottomsheet.BottomSheetDialog;
import com.google.android.material.bottomsheet.BottomSheetDialogFragment;
import com.salmanmalvasi.studentcc.R;
import com.salmanmalvasi.studentcc.helpers.OfficialOdRepository;
import com.salmanmalvasi.studentcc.models.OfficialOdSummary;
import io.reactivex.rxjava3.android.schedulers.AndroidSchedulers;
import io.reactivex.rxjava3.disposables.Disposable;
import java.util.Collections;
import java.util.List;

/** The /40 card opens the original approval reasons, dates, time ranges and remarks. */
public final class OfficialOdDialogFragment extends BottomSheetDialogFragment {
    private OfficialOdRepository repository;
    private View content;
    private Disposable refresh;
    private final SharedPreferences.OnSharedPreferenceChangeListener odChanges = (preferences, key) -> {
        if (repository != null && (key == null || key.startsWith(OfficialOdStore.KEY_PREFIX)
                || key.equals("semester") || key.equals("verified_username"))) render(repository.getCached());
    };
    private final EntryAdapter adapter = new EntryAdapter();

    @Nullable @Override public View onCreateView(@NonNull LayoutInflater inflater, @Nullable ViewGroup container,
                                                @Nullable Bundle savedInstanceState) {
        content = inflater.inflate(R.layout.dialog_official_od, container, false);
        repository = OfficialOdRepository.getInstance(requireContext());
        RecyclerView entries = content.findViewById(R.id.recycler_official_od);
        entries.setLayoutManager(new LinearLayoutManager(requireContext())); entries.setAdapter(adapter);
        content.findViewById(R.id.button_official_od_close).setOnClickListener(view -> dismiss());
        content.findViewById(R.id.button_official_od_refresh).setOnClickListener(view -> refresh(true));
        render(repository.getCached());
        return content;
    }

    @Override public void onStart() {
        super.onStart();
        SettingsRepository.getSharedPreferences(requireContext()).registerOnSharedPreferenceChangeListener(odChanges);
        refresh(false);
        if (getDialog() instanceof BottomSheetDialog && content != null) {
            BottomSheetDialog dialog = (BottomSheetDialog) getDialog();
            content.getLayoutParams().height = (int) (getResources().getDisplayMetrics().heightPixels * 0.85f);
            content.requestLayout();
            dialog.getBehavior().setState(BottomSheetBehavior.STATE_EXPANDED);
        }
    }

    @Override public void onStop() {
        SettingsRepository.getSharedPreferences(requireContext()).unregisterOnSharedPreferenceChangeListener(odChanges);
        super.onStop();
    }

    private void refresh(boolean force) {
        if (content == null) return;
        if (refresh != null) refresh.dispose();
        content.findViewById(R.id.progress_official_od).setVisibility(View.VISIBLE);
        content.findViewById(R.id.button_official_od_refresh).setEnabled(false);
        refresh = (force ? repository.refresh() : repository.refreshIfNeeded()).observeOn(AndroidSchedulers.mainThread()).subscribe(this::render, error -> {
            render(repository.getCached());
            if (content != null) ((TextView) content.findViewById(R.id.text_official_od_status)).setText(R.string.official_od_refresh_failed);
        });
    }

    private void render(OfficialOdSummary summary) {
        if (content == null) return;
        content.findViewById(R.id.progress_official_od).setVisibility(View.GONE);
        content.findViewById(R.id.button_official_od_refresh).setEnabled(true);
        TextView count = content.findViewById(R.id.text_official_od_count);
        TextView explanation = content.findViewById(R.id.text_official_od_explanation);
        TextView status = content.findViewById(R.id.text_official_od_status);
        count.setText(summary == null ? getString(R.string.official_od_unknown) : getString(R.string.official_od_count, summary.totalCount));
        explanation.setText(summary == null || summary.countExplanation.isEmpty()
                ? getString(R.string.official_od_explanation) : summary.countExplanation);
        if (summary == null) status.setText(R.string.official_od_unavailable);
        else {
            String updated = getString(R.string.official_od_updated, DateUtils.getRelativeTimeSpanString(summary.fetchedAtMillis,
                    System.currentTimeMillis(), DateUtils.MINUTE_IN_MILLIS));
            status.setText(summary.entries.isEmpty() ? getString(R.string.official_od_empty) + "\n" + updated : updated);
        }
        adapter.entries = summary == null ? Collections.emptyList() : summary.entries;
        adapter.notifyDataSetChanged();
    }

    @Override public void onDestroyView() {
        if (refresh != null) refresh.dispose();
        refresh = null; content = null;
        super.onDestroyView();
    }

    private static final class EntryAdapter extends RecyclerView.Adapter<EntryHolder> {
        List<OfficialOdSummary.Entry> entries = Collections.emptyList();
        @NonNull @Override public EntryHolder onCreateViewHolder(@NonNull ViewGroup parent, int type) {
            return new EntryHolder(LayoutInflater.from(parent.getContext()).inflate(R.layout.item_official_od, parent, false));
        }
        @Override public void onBindViewHolder(@NonNull EntryHolder holder, int position) { holder.bind(entries.get(position)); }
        @Override public int getItemCount() { return entries.size(); }
    }
    private static final class EntryHolder extends RecyclerView.ViewHolder {
        EntryHolder(View view) { super(view); }
        void bind(OfficialOdSummary.Entry entry) {
            ((TextView) itemView.findViewById(R.id.text_official_od_reason)).setText(entry.reason);
            set(R.id.text_official_od_type, R.string.official_od_type_basis, entry.type, entry.basis);
            set(R.id.text_official_od_dates, R.string.official_od_date, entry.dates);
            set(R.id.text_official_od_times, R.string.official_od_time, entry.times);
            TextView remarks = itemView.findViewById(R.id.text_official_od_remarks);
            remarks.setVisibility(entry.remarks.isEmpty() ? View.GONE : View.VISIBLE);
            set(R.id.text_official_od_remarks, R.string.official_od_remarks, entry.remarks);
        }
        private void set(int id, int string, Object... values) {
            ((TextView) itemView.findViewById(id)).setText(itemView.getContext().getString(string, values));
        }
    }
}
