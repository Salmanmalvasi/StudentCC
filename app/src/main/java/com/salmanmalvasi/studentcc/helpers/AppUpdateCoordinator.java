package com.salmanmalvasi.studentcc.helpers;

import android.widget.Toast;

import androidx.appcompat.app.AppCompatActivity;
import androidx.fragment.app.Fragment;
import androidx.fragment.app.FragmentManager;
import androidx.lifecycle.Lifecycle;

import org.json.JSONObject;

import io.reactivex.rxjava3.disposables.CompositeDisposable;
import com.salmanmalvasi.studentcc.BuildConfig;
import com.salmanmalvasi.studentcc.R;
import com.salmanmalvasi.studentcc.fragments.dialogs.UpdateDialogFragment;

/** Coordinates GitHub release checks, Remote Config minimum versions, and update dialogs. */
public final class AppUpdateCoordinator {
    public static final String UPDATE_DIALOG_TAG = "github_release_update";
    public static final long UPDATE_CHECK_INTERVAL_MS = 60 * 60 * 1000L;

    public static final class SessionState {
        public long lastUpdateCheckElapsed = -UPDATE_CHECK_INTERVAL_MS;
        public boolean updateCheckRunning = false;
        public String promptedRelease = "";
        public JSONObject pendingRelease = null;
    }

    public interface CompletionCallback {
        void onCheckCompleted(boolean updateDialogActive, boolean mandatoryBlocking);
    }

    private AppUpdateCoordinator() {}

    public static void checkForUpdate(
            AppCompatActivity activity,
            CompositeDisposable disposables,
            SessionState state,
            boolean forceRefresh,
            boolean fromNotification,
            CompletionCallback callback) {
        long elapsed = android.os.SystemClock.elapsedRealtime();
        if (!forceRefresh && (state.updateCheckRunning
                || elapsed - state.lastUpdateCheckElapsed < UPDATE_CHECK_INTERVAL_MS)) {
            return;
        }
        state.updateCheckRunning = true;
        state.lastUpdateCheckElapsed = elapsed;
        if (forceRefresh) {
            state.promptedRelease = "";
        }

        FirebaseConfigHelper.fetchAndActivate(forceRefresh, () -> {
            if (activity.isFinishing() || activity.isDestroyed()) {
                state.updateCheckRunning = false;
                return;
            }
            disposables.add(SettingsRepository.fetchLatestReleaseStrict().subscribe(
                    about -> onReleaseMetadataLoaded(activity, state, about, true, fromNotification, callback),
                    error -> onReleaseMetadataLoaded(activity, state, null, false, fromNotification, callback)
            ));
        });
    }

    private static void onReleaseMetadataLoaded(
            AppCompatActivity activity,
            SessionState state,
            JSONObject fetchedAbout,
            boolean fetchSucceeded,
            boolean fromNotification,
            CompletionCallback callback) {
        state.updateCheckRunning = false;
        if (activity.isFinishing() || activity.isDestroyed()) {
            return;
        }

        JSONObject candidate = fetchedAbout;
        if (candidate == null || candidate.length() == 0) {
            candidate = SettingsRepository.getCachedReleaseFallback(activity);
        }

        long remoteMin = FirebaseConfigHelper.getLong(FirebaseConfigHelper.Keys.MINIMUM_SUPPORTED_VERSION_CODE);
        boolean mandatory = GitHubReleaseMetadata.isMandatoryUpdate(
                candidate, BuildConfig.VERSION_CODE, BuildConfig.VERSION_NAME, remoteMin);
        if (mandatory && candidate == null) {
            candidate = new JSONObject();
        }
        state.pendingRelease = candidate;

        boolean updateActive = showAvailableUpdate(activity, state);

        if (fromNotification && !updateActive && !mandatory) {
            Toast.makeText(
                    activity,
                    fetchSucceeded ? R.string.update_already_up_to_date : R.string.update_download_failed,
                    Toast.LENGTH_SHORT
            ).show();
        }

        if (callback != null) {
            callback.onCheckCompleted(updateActive, mandatory);
        }
    }

    public static boolean showAvailableUpdate(AppCompatActivity activity, SessionState state) {
        long remoteMin = FirebaseConfigHelper.getLong(FirebaseConfigHelper.Keys.MINIMUM_SUPPORTED_VERSION_CODE);
        if (state.pendingRelease == null && remoteMin > BuildConfig.VERSION_CODE) {
            JSONObject cached = SettingsRepository.getCachedReleaseFallback(activity);
            state.pendingRelease = cached != null ? cached : new JSONObject();
        }

        boolean mandatory = GitHubReleaseMetadata.isMandatoryUpdate(
                state.pendingRelease, BuildConfig.VERSION_CODE, BuildConfig.VERSION_NAME, remoteMin);
        boolean newer = state.pendingRelease != null && GitHubReleaseMetadata.isNewer(
                state.pendingRelease, BuildConfig.VERSION_CODE, BuildConfig.VERSION_NAME);

        FragmentManager fragmentManager = activity.getSupportFragmentManager();
        Fragment existing = fragmentManager.findFragmentByTag(UPDATE_DIALOG_TAG);
        if (!mandatory && !newer) {
            if (existing instanceof UpdateDialogFragment && ((UpdateDialogFragment) existing).isMandatory()) {
                ((UpdateDialogFragment) existing).dismissAllowingStateLoss();
            }
            return false;
        }

        if (activity.isFinishing() || activity.isDestroyed() || fragmentManager.isStateSaved()
                || !activity.getLifecycle().getCurrentState().isAtLeast(Lifecycle.State.RESUMED)) {
            return true;
        }

        String versionDisplay = state.pendingRelease != null
                ? state.pendingRelease.optString("tagName", state.pendingRelease.optString("versionName"))
                : "";
        String notes = state.pendingRelease != null ? state.pendingRelease.optString("releaseNotes", "") : "";
        String downloadUrl = state.pendingRelease != null ? state.pendingRelease.optString("downloadUrl", "") : "";
        String sha256 = state.pendingRelease != null ? state.pendingRelease.optString("sha256", "") : "";
        String releaseKey = state.pendingRelease != null
                ? state.pendingRelease.optString("tagName", state.pendingRelease.optString("downloadUrl", "mandatory"))
                : "mandatory";

        if (existing instanceof UpdateDialogFragment) {
            UpdateDialogFragment dialog = (UpdateDialogFragment) existing;
            if (mandatory || !dialog.isMandatory()) {
                dialog.updateReleaseState(versionDisplay, notes, downloadUrl, sha256, mandatory);
            }
            return true;
        }

        if (mandatory || !releaseKey.equals(state.promptedRelease)) {
            state.promptedRelease = releaseKey;
            UpdateDialogFragment.newInstance(versionDisplay, notes, downloadUrl, sha256, mandatory)
                    .show(fragmentManager, UPDATE_DIALOG_TAG);
        }
        return true;
    }

    public static boolean isMandatoryBlocking(AppCompatActivity activity, SessionState state) {
        long remoteMin = FirebaseConfigHelper.getLong(FirebaseConfigHelper.Keys.MINIMUM_SUPPORTED_VERSION_CODE);
        return GitHubReleaseMetadata.isMandatoryUpdate(
                state.pendingRelease, BuildConfig.VERSION_CODE, BuildConfig.VERSION_NAME, remoteMin);
    }
}
