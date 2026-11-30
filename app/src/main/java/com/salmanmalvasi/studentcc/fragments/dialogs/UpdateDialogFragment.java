package com.salmanmalvasi.studentcc.fragments.dialogs;

import android.app.Dialog;
import android.content.DialogInterface;
import android.os.Bundle;
import android.text.Html;
import android.view.KeyEvent;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.widget.Button;
import android.widget.ProgressBar;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.fragment.app.DialogFragment;

import org.json.JSONObject;

import io.noties.markwon.Markwon;
import io.reactivex.rxjava3.disposables.CompositeDisposable;
import com.salmanmalvasi.studentcc.BuildConfig;
import com.salmanmalvasi.studentcc.R;
import com.salmanmalvasi.studentcc.helpers.ApkUpdateManager;
import com.salmanmalvasi.studentcc.helpers.FirebaseConfigHelper;
import com.salmanmalvasi.studentcc.helpers.GitHubReleaseMetadata;
import com.salmanmalvasi.studentcc.helpers.SettingsRepository;

public class UpdateDialogFragment extends DialogFragment implements ApkUpdateManager.StatusListener {
    private static final String ARG_VERSION_NAME = "versionName";
    private static final String ARG_RELEASE_NOTES = "releaseNotes";
    private static final String ARG_DOWNLOAD_URL = "downloadUrl";
    private static final String ARG_SHA256 = "sha256";
    private static final String ARG_MANDATORY = "mandatory";

    private final CompositeDisposable disposables = new CompositeDisposable();
    private String versionName = "";
    private String releaseNotes = "";
    private String downloadUrl = "";
    private String sha256 = "";
    private boolean mandatory = false;
    private boolean checkingRemote = false;
    private boolean refreshMetadataOnRetry = false;

    private TextView titleView;
    private TextView descriptionView;
    private TextView releaseNotesView;
    private ProgressBar progressBar;
    private TextView statusView;
    private Button updateButton;
    private Button cancelButton;

    public UpdateDialogFragment() {
        // Required empty public constructor
    }

    public static UpdateDialogFragment newInstance(String versionName, String releaseNotes) {
        return newInstance(versionName, releaseNotes, "", "", false);
    }

    public static UpdateDialogFragment newInstance(String versionName, String releaseNotes, String downloadUrl, String sha256) {
        return newInstance(versionName, releaseNotes, downloadUrl, sha256, false);
    }

    public static UpdateDialogFragment newInstance(
            String versionName,
            String releaseNotes,
            String downloadUrl,
            String sha256,
            boolean mandatory) {
        Bundle args = new Bundle();
        UpdateDialogFragment fragment = new UpdateDialogFragment();

        args.putString(ARG_VERSION_NAME, versionName == null ? "" : versionName);
        args.putString(ARG_RELEASE_NOTES, releaseNotes == null ? "" : releaseNotes);
        args.putString(ARG_DOWNLOAD_URL, downloadUrl == null ? "" : downloadUrl);
        args.putString(ARG_SHA256, sha256 == null ? "" : sha256);
        args.putBoolean(ARG_MANDATORY, mandatory);

        fragment.setArguments(args);
        fragment.setCancelable(!mandatory);
        return fragment;
    }

    public boolean isMandatory() {
        Bundle args = getArguments();
        return mandatory || (args != null && args.getBoolean(ARG_MANDATORY, false));
    }

    public void updateReleaseState(
            String versionName,
            String releaseNotes,
            String downloadUrl,
            String sha256,
            boolean mandatory) {
        Bundle args = getArguments();
        if (args == null) {
            args = new Bundle();
            setArguments(args);
        }
        this.versionName = versionName == null ? "" : versionName;
        this.releaseNotes = releaseNotes == null ? "" : releaseNotes;
        this.downloadUrl = downloadUrl == null ? "" : downloadUrl;
        this.sha256 = sha256 == null ? "" : sha256;
        this.mandatory = mandatory;

        args.putString(ARG_VERSION_NAME, this.versionName);
        args.putString(ARG_RELEASE_NOTES, this.releaseNotes);
        args.putString(ARG_DOWNLOAD_URL, this.downloadUrl);
        args.putString(ARG_SHA256, this.sha256);
        args.putBoolean(ARG_MANDATORY, this.mandatory);

        applyDialogCancelability();
        bindContent();
    }

    @Nullable
    @Override
    public View onCreateView(@NonNull LayoutInflater inflater, @Nullable ViewGroup container, @Nullable Bundle savedInstanceState) {
        View dialogFragment = inflater.inflate(R.layout.layout_dialog_update, container, false);
        Bundle args = getArguments();

        if (args != null) {
            this.versionName = args.getString(ARG_VERSION_NAME, "");
            this.releaseNotes = args.getString(ARG_RELEASE_NOTES, "");
            this.downloadUrl = args.getString(ARG_DOWNLOAD_URL, "");
            this.sha256 = args.getString(ARG_SHA256, "");
            this.mandatory = args.getBoolean(ARG_MANDATORY, false);
        }

        titleView = dialogFragment.findViewById(R.id.text_view_title);
        descriptionView = dialogFragment.findViewById(R.id.text_view_description);
        releaseNotesView = dialogFragment.findViewById(R.id.text_view_release_notes);
        progressBar = dialogFragment.findViewById(R.id.progress_update_download);
        statusView = dialogFragment.findViewById(R.id.text_view_update_status);
        updateButton = dialogFragment.findViewById(R.id.button_update);
        cancelButton = dialogFragment.findViewById(R.id.button_cancel);

        applyDialogCancelability();
        bindContent();

        cancelButton.setOnClickListener(view -> {
            if (!mandatory) {
                dismiss();
            }
        });

        updateButton.setOnClickListener(view -> onUpdateActionClicked());

        if (mandatory) {
            ApkUpdateManager.setStatusListener(this);
        }

        return dialogFragment;
    }

    private void onUpdateActionClicked() {
        if (!mandatory) {
            if (downloadUrl.isEmpty()) SettingsRepository.openDownloadPage(requireContext());
            else ApkUpdateManager.download(requireContext(), downloadUrl, sha256);
            dismiss();
            return;
        }

        if (checkingRemote) {
            return;
        }

        if (downloadUrl.isEmpty() || refreshMetadataOnRetry) {
            refreshMetadataOnRetry = false;
            refreshReleaseForMandatoryRetry();
            return;
        }

        ApkUpdateManager.setStatusListener(this);
        ApkUpdateManager.download(requireContext(), downloadUrl, sha256);
    }

    private void refreshReleaseForMandatoryRetry() {
        if (!isAdded() || checkingRemote) return;
        checkingRemote = true;
        showStatus(true, getString(R.string.update_checking_status));
        updateButton.setEnabled(false);

        FirebaseConfigHelper.fetchAndActivate(true, () -> {
            if (!isAdded()) return;
            disposables.add(SettingsRepository.fetchLatestReleaseStrict().subscribe(
                    about -> {
                        checkingRemote = false;
                        if (!isAdded()) return;
                        long remoteMin = FirebaseConfigHelper.getLong(FirebaseConfigHelper.Keys.MINIMUM_SUPPORTED_VERSION_CODE);
                        boolean stillMandatory = GitHubReleaseMetadata.isMandatoryUpdate(
                                about, BuildConfig.VERSION_CODE, BuildConfig.VERSION_NAME, remoteMin);
                        boolean newer = GitHubReleaseMetadata.isNewer(
                                about, BuildConfig.VERSION_CODE, BuildConfig.VERSION_NAME);

                        if (!stillMandatory && !newer) {
                            dismissAllowingStateLoss();
                            return;
                        }

                        updateReleaseState(
                                about.optString("tagName", about.optString("versionName", versionName)),
                                about.optString("releaseNotes", releaseNotes),
                                about.optString("downloadUrl", ""),
                                about.optString("sha256", ""),
                                stillMandatory
                        );
                        updateButton.setEnabled(true);

                        if (!this.downloadUrl.isEmpty()) {
                            ApkUpdateManager.setStatusListener(this);
                            ApkUpdateManager.download(requireContext(), this.downloadUrl, this.sha256);
                        } else if (!stillMandatory) {
                            dismissAllowingStateLoss();
                        } else {
                            showStatus(false, getString(R.string.update_network_error_status));
                            updateButton.setText(R.string.retry_update);
                        }
                    },
                    error -> {
                        checkingRemote = false;
                        if (!isAdded()) return;
                        long remoteMin = FirebaseConfigHelper.getLong(FirebaseConfigHelper.Keys.MINIMUM_SUPPORTED_VERSION_CODE);
                        if (remoteMin <= BuildConfig.VERSION_CODE && GitHubReleaseMetadata.minimumSupportedVersionCode(
                                SettingsRepository.getCachedReleaseFallback(requireContext())) <= BuildConfig.VERSION_CODE) {
                            dismissAllowingStateLoss();
                            return;
                        }
                        updateButton.setEnabled(true);
                        updateButton.setText(R.string.retry_update);
                        showStatus(false, getString(R.string.update_network_error_status));
                    }
            ));
        });
    }

    private void bindContent() {
        if (titleView == null || descriptionView == null || releaseNotesView == null || updateButton == null || cancelButton == null || !isAdded()) {
            return;
        }

        if (mandatory) {
            titleView.setText(R.string.mandatory_update_title);
            cancelButton.setVisibility(View.GONE);
            if (!downloadUrl.isEmpty() && !versionName.isEmpty()) {
                descriptionView.setText(Html.fromHtml(
                        requireContext().getString(R.string.mandatory_update_message, versionName),
                        Html.FROM_HTML_MODE_LEGACY));
                updateButton.setText(R.string.update_now);
            } else {
                descriptionView.setText(R.string.mandatory_update_offline_message);
                updateButton.setText(R.string.retry_update);
            }
        } else {
            titleView.setText(R.string.update_title);
            cancelButton.setVisibility(View.VISIBLE);
            descriptionView.setText(Html.fromHtml(
                    requireContext().getString(R.string.update_message, versionName),
                    Html.FROM_HTML_MODE_LEGACY));
            updateButton.setText(R.string.download_update);
        }

        Markwon markwon = Markwon.create(requireContext());
        markwon.setMarkdown(releaseNotesView, releaseNotes == null ? "" : releaseNotes);
    }

    private void showStatus(boolean showProgress, String message) {
        if (progressBar != null) {
            progressBar.setVisibility(showProgress ? View.VISIBLE : View.GONE);
        }
        if (statusView != null) {
            if (message == null || message.trim().isEmpty()) {
                statusView.setVisibility(View.GONE);
            } else {
                statusView.setText(message);
                statusView.setVisibility(View.VISIBLE);
            }
        }
    }

    private void applyDialogCancelability() {
        setCancelable(!mandatory);
        Dialog dialog = getDialog();
        if (dialog != null) {
            dialog.setCancelable(!mandatory);
            dialog.setCanceledOnTouchOutside(!mandatory);
            dialog.setOnKeyListener((DialogInterface d, int keyCode, KeyEvent event) ->
                    mandatory && keyCode == KeyEvent.KEYCODE_BACK);
        }
    }

    @NonNull
    @Override
    public Dialog onCreateDialog(@Nullable Bundle savedInstanceState) {
        Dialog dialog = super.onCreateDialog(savedInstanceState);
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);
        return dialog;
    }

    @Override
    public void onStart() {
        super.onStart();
        applyDialogCancelability();
    }

    @Override
    public void onDestroyView() {
        super.onDestroyView();
        disposables.clear();
        ApkUpdateManager.clearStatusListener(this);
        titleView = null;
        descriptionView = null;
        releaseNotesView = null;
        progressBar = null;
        statusView = null;
        updateButton = null;
        cancelButton = null;
    }

    @Override
    public void onUpdateStatus(ApkUpdateManager.UpdateState state, String message) {
        if (!isAdded() || updateButton == null) return;
        switch (state) {
            case DOWNLOADING:
            case VERIFYING:
                updateButton.setEnabled(false);
                showStatus(true, message);
                break;
            case PERMISSION_REQUIRED:
                updateButton.setEnabled(true);
                updateButton.setText(R.string.update_now);
                showStatus(false, message);
                break;
            case READY_TO_INSTALL:
            case INSTALLER_LAUNCHED:
                updateButton.setEnabled(true);
                updateButton.setText(R.string.install_update);
                showStatus(false, message);
                break;
            case FAILED:
                updateButton.setEnabled(true);
                updateButton.setText(R.string.retry_update);
                if (mandatory && getString(R.string.update_download_failed).equals(message)) {
                    // Refresh URL metadata on next retry if the failure came from a stale/unreachable release.
                    refreshMetadataOnRetry = true;
                }
                showStatus(false, message);
                break;
            case IDLE:
                updateButton.setEnabled(true);
                showStatus(false, message);
                if (mandatory) {
                    long remoteMin = FirebaseConfigHelper.getLong(FirebaseConfigHelper.Keys.MINIMUM_SUPPORTED_VERSION_CODE);
                    if (BuildConfig.VERSION_CODE >= remoteMin) {
                        dismissAllowingStateLoss();
                    }
                }
                break;
        }
    }
}
