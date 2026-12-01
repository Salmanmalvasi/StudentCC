package com.salmanmalvasi.studentcc.fragments;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.Bundle;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ProgressBar;
import android.widget.RelativeLayout;
import android.widget.Toast;

import androidx.annotation.DrawableRes;
import androidx.annotation.StringRes;
import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.app.AppCompatDelegate;
import androidx.fragment.app.Fragment;
import androidx.fragment.app.FragmentActivity;
import androidx.recyclerview.widget.RecyclerView;

import com.google.android.material.bottomsheet.BottomSheetDialog;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.google.android.material.materialswitch.MaterialSwitch;

import com.salmanmalvasi.studentcc.R;
import com.salmanmalvasi.studentcc.activities.LoginActivity;
import com.salmanmalvasi.studentcc.adapters.AnnouncementItemAdapter;
import com.salmanmalvasi.studentcc.adapters.ProfileGroupAdapter;
import com.salmanmalvasi.studentcc.adapters.StudentCCStatisticsSharingAdapter;
import com.salmanmalvasi.studentcc.helpers.SettingsRepository;

public class ProfileFragment extends Fragment {
    private StudentCCStatisticsSharingAdapter sharingAdapter;
    private RecyclerView sharingRecycler;

    private final ItemData[] personalProfileItems = {
            new ItemData(
                    R.drawable.ic_courses,
                    R.string.courses,
                    context -> {
                        if (!isAdded())
                            return;
                        SettingsRepository.openViewPagerFragment(
                                requireActivity(),
                                R.string.courses,
                                ViewPagerFragment.TYPE_COURSES);
                    },
                    null),
            new ItemData(
                    R.drawable.ic_exams,
                    R.string.exam_schedule,
                    context -> {
                        if (!isAdded())
                            return;
                        SettingsRepository.openViewPagerFragment(
                                requireActivity(),
                                R.string.exam_schedule,
                                ViewPagerFragment.TYPE_EXAMS);
                    },
                    null),

            new ItemData(
                    R.drawable.ic_sync,
                    R.string.sync_data,
                    context -> {
                        if (!isAdded())
                            return;
                        getParentFragmentManager().setFragmentResult("syncData", new Bundle());
                    },
                    profileItem -> {
                        ProgressBar progressBar = new ProgressBar(profileItem.getContext());
                        RelativeLayout extraContainer = profileItem.findViewById(R.id.relative_layout_extra_container);
                        extraContainer.addView(progressBar);

                        getParentFragmentManager().setFragmentResultListener("syncDataState", this,
                                (requestKey, result) -> {
                                    if (result.getBoolean("isLoading")) {
                                        profileItem.setEnabled(false);
                                        extraContainer.setVisibility(View.VISIBLE);
                                    } else {
                                        profileItem.setEnabled(true);
                                        extraContainer.setVisibility(View.GONE);
                                    }
                                });
                    }),
            new ItemData(
                    R.drawable.ic_timetable,
                    R.string.change_semester,
                    context -> {
                        if (!isAdded())
                            return;
                        changeSemester();
                    },
                    null),
            new ItemData(
                    R.drawable.ic_link,
                    "StudentCC Website",
                    "Visit the official StudentCC website",
                    context -> {
                        if (!isAdded())
                            return;
                        SettingsRepository.openBrowser(context,
                                "https://salmanmalvasi.github.io/studentcc-landing.html");
                    }),
            new ItemData(
                    R.drawable.ic_link,
                    R.string.vhelp,
                    context -> {
                        if (!isAdded())
                            return;
                        // Create dialog with VHelp links
                        String[] links = {
                                context.getString(R.string.vhelp_home),
                                context.getString(R.string.vhelp_pyqs),
                                context.getString(R.string.vhelp_study_material)
                        };

                        String[] urls = {
                                "https://www.vhelpcc.com/",
                                "https://www.vhelpcc.com/pyqs",
                                "https://www.vhelpcc.com/study-material"
                        };

                        new MaterialAlertDialogBuilder(requireContext())
                                .setTitle(R.string.vhelp)
                                .setItems(links, (dialog, which) -> {
                                    if (!isAdded())
                                        return;
                                    SettingsRepository.openBrowser(requireContext(), urls[which]);
                                })
                                .setNegativeButton(R.string.cancel, (dialog, which) -> dialog.dismiss())
                                .show();
                    },
                    null),
            new ItemData(
                    R.drawable.ic_link,
                    R.string.important_links,
                    context -> {
                        if (!isAdded())
                            return;
                        // Create dialog with important links
                        String[] links = {
                                context.getString(R.string.vitol_freshers),
                                context.getString(R.string.vitol_seniors),
                                context.getString(R.string.lms),
                                context.getString(R.string.ffcs)
                        };

                        String[] urls = {
                                "https://vitolcc1.vit.ac.in/",
                                "https://vitolcc.vit.ac.in/",
                                "https://lms.vit.ac.in/login/index.php",
                                "https://vtopregcc.vit.ac.in/RegistrationNew/"
                        };

                        new MaterialAlertDialogBuilder(requireContext())
                                .setTitle(R.string.important_links)
                                .setItems(links, (dialog, which) -> {
                                    if (!isAdded())
                                        return;
                                    SettingsRepository.openBrowser(requireContext(), urls[which]);
                                })
                                .setNegativeButton(R.string.cancel, (dialog, which) -> dialog.dismiss())
                                .show();
                    },
                    null)
    };

    // VHelp group removed; handled via single dialog item in Personal section

    private final ItemData[] thingProfileItems = {
            new ItemData(
                    R.drawable.ic_staff,
                    R.string.faculty_details,
                    context -> {
                        if (!isAdded())
                            return;
                        FragmentActivity activity = requireActivity();
                        FacultyDetailsFragment fragment = new FacultyDetailsFragment();
                        activity.getSupportFragmentManager().beginTransaction()
                                .setCustomAnimations(R.anim.slide_in_right, 0, 0, R.anim.slide_out_right)
                                .add(android.R.id.content, fragment)
                                .addToBackStack(null)
                                .commit();
                    },
                    null),
            new ItemData(
                    R.drawable.ic_calendar,
                    R.string.skip_advisor,
                    context -> {
                        if (!isAdded())
                            return;
                        FragmentActivity activity = requireActivity();
                        SkipAdvisorFragment fragment = new SkipAdvisorFragment();
                        activity.getSupportFragmentManager().beginTransaction()
                                .setCustomAnimations(R.anim.slide_in_right, 0, 0, R.anim.slide_out_right)
                                .add(android.R.id.content, fragment)
                                .addToBackStack(null)
                                .commit();
                    },
                    null),
            new ItemData(
                    R.drawable.ic_gpa_calculator,
                    R.string.attendance_calculator,
                    context -> {
                        if (!isAdded())
                            return;

                        FragmentActivity activity = requireActivity();
                        AttendanceCalculatorFragment fragment = new AttendanceCalculatorFragment();
                        activity.getSupportFragmentManager().beginTransaction()
                                .setCustomAnimations(R.anim.slide_in_right, 0, 0, R.anim.slide_out_right)
                                .add(android.R.id.content, fragment)
                                .addToBackStack(null)
                                .commit();
                    },
                    null),
            new ItemData(
                    R.drawable.ic_event,
                    "Events",
                    "View upcoming campus events",
                    context -> {
                        if (!isAdded())
                            return;
                        FragmentActivity activity = requireActivity();
                        EventsFragment fragment = new EventsFragment();
                        activity.getSupportFragmentManager().beginTransaction()
                                .setCustomAnimations(R.anim.slide_in_right, 0, 0, R.anim.slide_out_right)
                                .add(android.R.id.content, fragment)
                                .addToBackStack(null)
                                .commit();
                    }),
            new ItemData(
                    R.drawable.ic_widgets,
                    "Home Screen Widgets",
                    "Add timetable or attendance widget to your home screen",
                    context -> {
                        if (!isAdded())
                            return;
                        com.salmanmalvasi.studentcc.helpers.WidgetHelper.showWidgetPickerDialog(requireContext());
                    })
    };

    private final ItemData[] themesProfileItems = {
            new ItemData(
                    R.drawable.ic_appearance,
                    R.string.appearance,
                    context -> {
                        if (!isAdded())
                            return;
                        String[] themes = {
                                context.getString(R.string.light),
                                context.getString(R.string.dark),
                                context.getString(R.string.system)
                        };

                        SharedPreferences sharedPreferences = SettingsRepository.getSharedPreferences(requireContext());

                        int checkedItem = 2;
                        String theme = sharedPreferences.getString("appearance", "system");

                        if (theme.equals("light")) {
                            checkedItem = 0;
                        } else if (theme.equals("dark")) {
                            checkedItem = 1;
                        }

                        View appearanceView = getLayoutInflater().inflate(R.layout.layout_dialog_apperance, null);
                        MaterialSwitch amoledSwitch = appearanceView.findViewById(R.id.switch_amoled_mode);
                        amoledSwitch.setChecked(sharedPreferences.getBoolean("amoledMode", false));
                        amoledSwitch.setOnCheckedChangeListener((compoundButton, isAmoledModeEnabled) -> {
                            sharedPreferences.edit().putBoolean("amoledMode", isAmoledModeEnabled).apply();

                        });

                        new MaterialAlertDialogBuilder(requireContext())
                                .setNegativeButton(R.string.cancel, (dialogInterface, i) -> dialogInterface.cancel())
                                .setSingleChoiceItems(themes, checkedItem, (dialogInterface, i) -> {
                                    if (i == 0) {
                                        sharedPreferences.edit().putString("appearance", "light").apply();
                                        AppCompatDelegate.setDefaultNightMode(AppCompatDelegate.MODE_NIGHT_NO);
                                    } else if (i == 1) {
                                        sharedPreferences.edit().putString("appearance", "dark").apply();
                                        AppCompatDelegate.setDefaultNightMode(AppCompatDelegate.MODE_NIGHT_YES);
                                    } else {
                                        sharedPreferences.edit().remove("appearance").apply();
                                        AppCompatDelegate
                                                .setDefaultNightMode(AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM);
                                    }

                                    dialogInterface.dismiss();
                                })
                                .setView(appearanceView)
                                .setTitle(R.string.appearance)
                                .show();
                    },
                    null),
            new ItemData(
                    R.drawable.ic_gpa_calculator,
                    R.string.select_theme,
                    context -> {
                        if (!isAdded())
                            return;

                        Intent intent = new Intent(requireContext(),
                                com.salmanmalvasi.studentcc.activities.ThemeSelectorActivity.class);
                        requireContext().startActivity(intent);
                    },
                    null)
    };

    private final ItemData[] otherProfileItems = {
            new ItemData(
                    R.drawable.ic_receipts,
                    R.string.receipts,
                    context -> {
                        if (!isAdded())
                            return;
                        SettingsRepository.openRecyclerViewFragment(
                                requireActivity(),
                                R.string.receipts,
                                RecyclerViewFragment.TYPE_RECEIPTS);
                    },
                    null),
            new ItemData(
                    R.drawable.ic_staff,
                    R.string.staff,
                    context -> {
                        if (!isAdded())
                            return;
                        SettingsRepository.openViewPagerFragment(
                                requireActivity(),
                                R.string.staff,
                                ViewPagerFragment.TYPE_STAFF);
                    },
                    null),
            new ItemData(
                    R.drawable.ic_notifications,
                    R.string.notifications,
                    context -> {
                        if (!isAdded())
                            return;

                        Intent intent = new Intent();
                        intent.setAction("android.settings.APP_NOTIFICATION_SETTINGS");
                        intent.putExtra("app_package", context.getPackageName());
                        intent.putExtra("app_uid", context.getApplicationInfo().uid);
                        intent.putExtra("android.provider.extra.APP_PACKAGE", context.getPackageName());

                        requireContext().startActivity(intent);
                    },
                    null),
            new ItemData(
                    R.drawable.ic_feedback,
                    R.string.send_feedback,
                    context -> {
                        if (!isAdded())
                            return;

                        View bottomSheetLayout = View.inflate(context, R.layout.layout_bottom_sheet_feedback, null);
                        bottomSheetLayout.findViewById(R.id.text_view_contact_developer).setOnClickListener(
                                view -> SettingsRepository.openBrowser(context, SettingsRepository.DEVELOPER_BASE_URL));
                        bottomSheetLayout.findViewById(R.id.text_view_open_issue).setOnClickListener(
                                view -> SettingsRepository.openBrowser(context, SettingsRepository.GITHUB_ISSUE_URL));
                        bottomSheetLayout.findViewById(R.id.text_view_request_feature).setOnClickListener(
                                view -> SettingsRepository.openBrowser(context, SettingsRepository.GITHUB_FEATURE_URL));

                        BottomSheetDialog bottomSheetDialog = new BottomSheetDialog(requireContext());
                        bottomSheetDialog.setContentView(bottomSheetLayout);
                        bottomSheetDialog.show();
                    },
                    null),
            new ItemData(
                    R.drawable.ic_share,
                    R.string.share,
                    context -> {
                        if (!isAdded())
                            return;

                        Intent intent = new Intent();
                        intent.setAction(Intent.ACTION_SEND);
                        intent.putExtra(Intent.EXTRA_SUBJECT, getString(R.string.share_subject));
                        intent.putExtra(Intent.EXTRA_TEXT,
                                getString(R.string.share_text, SettingsRepository.APP_BASE_URL));
                        intent.setType("text/plain");

                        Intent shareIntent = Intent.createChooser(intent, getString(R.string.share_title));
                        requireContext().startActivity(shareIntent);
                    },
                    null),
            new ItemData(
                    R.drawable.ic_whats_new,
                    "Code",
                    "View the source code",
                    context -> {
                        if (!isAdded())
                            return;
                        SettingsRepository.openBrowser(context, SettingsRepository.GITHUB_BASE_URL);
                    }),
            new ItemData(
                    R.drawable.ic_link,
                    "Unmessify",
                    "Visit kaffeine.tech/unmessify",
                    context -> {
                        if (!isAdded())
                            return;
                        SettingsRepository.openBrowser(context, "https://kaffeine.tech/unmessify");
                    }),
            new ItemData(
                    R.drawable.ic_feedback,
                    "StudentCC Community",
                    "Join our WhatsApp community",
                    context -> {
                        if (!isAdded())
                            return;
                        SettingsRepository.openBrowser(context, "https://chat.whatsapp.com/HgXMjKomvYyCSCrmbWFcbG");
                    }),
            new ItemData(
                    R.drawable.ic_flappy_bird,
                    "3k Special",
                    "Thanks for 3K downloads! Share with friends! 🚀",
                    context -> {
                        if (!isAdded())
                            return;
                        Intent intent = new Intent(requireContext(),
                                com.salmanmalvasi.studentcc.activities.FlappyGameActivity.class);
                        requireContext().startActivity(intent);
                    }),
            new ItemData(
                    R.drawable.ic_sign_out,
                    R.string.sign_out,
                    context -> {
                        if (!isAdded())
                            return;

                        new MaterialAlertDialogBuilder(requireContext())
                                .setMessage(R.string.sign_out_text)
                                .setNegativeButton(R.string.cancel, (dialogInterface, i) -> dialogInterface.cancel())
                                .setPositiveButton(R.string.sign_out, (dialogInterface, i) -> {
                                    if (!isAdded())
                                        return;
                                    com.salmanmalvasi.studentcc.helpers.FirebaseAnalyticsHelper
                                            .trackLogout(requireContext());
                                    SettingsRepository.signOut(requireContext());
                                    Intent loginIntent = new Intent(requireContext(), LoginActivity.class);
                                    loginIntent
                                            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TASK);
                                    requireActivity().startActivity(loginIntent);
                                    requireActivity().finish();
                                })
                                .setTitle(R.string.sign_out)
                                .show();
                    },
                    null)
    };

    private final ItemData[][] profileItems = {
            personalProfileItems,
            thingProfileItems,
            themesProfileItems,
            otherProfileItems
    };

    private final int[] profileGroups = {
            R.string.personal,
            R.string.features,
            R.string.themes,
            R.string.other
    };

    private final ItemData[] announcementItems = {};

    public ProfileFragment() {

    }

    @Override
    public void onResume() {
        super.onResume();

        getParentFragmentManager().setFragmentResultListener("launchSubFragment", this, (requestKey, result) -> {
            String subFragment = result.getString("subFragment");

            if ("ExamSchedule".equals(subFragment) && isAdded()) {
                SettingsRepository.openViewPagerFragment(
                        requireActivity(),
                        R.string.exam_schedule,
                        ViewPagerFragment.TYPE_EXAMS);
            }
        });
    }

    @Override
    public View onCreateView(LayoutInflater inflater, ViewGroup container, Bundle savedInstanceState) {
        View profileFragment = inflater.inflate(R.layout.fragment_profile, container, false);

        View appBarLayout = profileFragment.findViewById(R.id.app_bar);
        View profileView = profileFragment.findViewById(R.id.nested_scroll_view_profile);

        getParentFragmentManager().setFragmentResultListener("customInsets", this, (requestKey, result) -> {
            int systemWindowInsetLeft = result.getInt("systemWindowInsetLeft");
            int systemWindowInsetTop = result.getInt("systemWindowInsetTop");
            int systemWindowInsetRight = result.getInt("systemWindowInsetRight");
            int bottomNavigationHeight = result.getInt("bottomNavigationHeight");
            float pixelDensity = getResources().getDisplayMetrics().density;

            appBarLayout.setPadding(
                    systemWindowInsetLeft,
                    systemWindowInsetTop,
                    systemWindowInsetRight,
                    0);

            profileView.setPaddingRelative(
                    systemWindowInsetLeft,
                    0,
                    systemWindowInsetRight,
                    (int) (bottomNavigationHeight + 20 * pixelDensity));

        });

        RecyclerView announcements = profileFragment.findViewById(R.id.recycler_view_announcements);
        RecyclerView profileGroups = profileFragment.findViewById(R.id.recycler_view_profile_groups);
        sharingRecycler = profileFragment.findViewById(R.id.recycler_view_profile_sharing);
        sharingRecycler.setItemAnimator(null);
        sharingAdapter = new StudentCCStatisticsSharingAdapter();
        sharingRecycler.setAdapter(sharingAdapter);

        announcements.setAdapter(new AnnouncementItemAdapter(announcementItems));
        profileGroups.setAdapter(new ProfileGroupAdapter(this.profileGroups, this.profileItems));

        // Set user details
        SharedPreferences encryptedPrefs = SettingsRepository.getEncryptedSharedPreferences(requireContext());
        String regNo = encryptedPrefs.getString("username", "Student");

        android.widget.TextView nameView = profileFragment.findViewById(R.id.text_view_name);
        android.widget.TextView regNoView = profileFragment.findViewById(R.id.text_view_reg_no);

        if (nameView != null)
            nameView.setText("Student"); // Placeholder as name is not stored
        if (regNoView != null)
            regNoView.setText(regNo);

        return profileFragment;
    }

    @Override
    public void onDestroyView() {
        if (sharingAdapter != null)
            sharingAdapter.release();
        if (sharingRecycler != null)
            sharingRecycler.setAdapter(null);
        sharingAdapter = null;
        sharingRecycler = null;
        super.onDestroyView();
    }

    public static class ItemData {
        public final int iconId, titleId;
        public final String title, description;
        public final OnClickListener onClickListener;
        public final OnInitListener onInitListener;

        public ItemData(@DrawableRes int iconId, @StringRes int titleId, OnClickListener onClickListener,
                OnInitListener onInitListener) {
            this.iconId = iconId;
            this.titleId = titleId;
            this.onClickListener = onClickListener;
            this.onInitListener = onInitListener;

            this.title = null;
            this.description = null;
        }

        public ItemData(@DrawableRes int iconId, String title, String description, OnClickListener onClickListener) {
            this.iconId = iconId;
            this.title = title;
            this.description = description;
            this.onClickListener = onClickListener;

            this.titleId = 0;
            this.onInitListener = null;
        }

        public interface OnClickListener {
            void onClick(Context context);
        }

        public interface OnInitListener {
            void onInit(View profileItem);
        }
    }

    private void changeSemester() {
        SharedPreferences sharedPreferences = SettingsRepository.getSharedPreferences(requireContext());

        // Get available semesters from shared preferences (stored during last sync)
        String availableSemesters = sharedPreferences.getString("availableSemesters", "");
        String currentSemester = sharedPreferences.getString("semester", "");

        if (availableSemesters.isEmpty()) {
            Toast.makeText(requireContext(), "No semesters available. Please sync data first.", Toast.LENGTH_SHORT)
                    .show();
            return;
        }

        String[] rawSemesters = availableSemesters.split(",");
        java.util.List<String> cleaned = new java.util.ArrayList<>();
        for (String s : rawSemesters) {
            if (s != null && !s.trim().isEmpty()) {
                cleaned.add(s.trim());
            }
        }
        if (cleaned.isEmpty()) {
            Toast.makeText(requireContext(), "No semesters available. Please sync data first.", Toast.LENGTH_SHORT)
                    .show();
            return;
        }
        String[] semesters = cleaned.toArray(new String[0]);
        final int[] checkedItem = { 0 };

        // Find current semester index
        String currentTrimmed = currentSemester != null ? currentSemester.trim() : "";
        for (int i = 0; i < semesters.length; i++) {
            if (semesters[i].equalsIgnoreCase(currentTrimmed)) {
                checkedItem[0] = i;
                break;
            }
        }

        new MaterialAlertDialogBuilder(requireContext())
                .setTitle(R.string.change_semester)
                .setSingleChoiceItems(semesters, checkedItem[0], (dialog, which) -> {
                    checkedItem[0] = which;
                })
                .setNegativeButton(R.string.cancel, (dialog, which) -> dialog.dismiss())
                .setPositiveButton(R.string.select, (dialog, which) -> {
                    String selectedSemester = semesters[checkedItem[0]];

                    boolean changed = SettingsRepository.switchSemester(requireContext(), selectedSemester);
                    getParentFragmentManager().setFragmentResult("dataUpdated", new Bundle());

                    Toast.makeText(requireContext(),
                            changed ? "Semester changed to: " + selectedSemester
                                    : "Current semester: " + selectedSemester,
                            Toast.LENGTH_SHORT)
                            .show();

                    new MaterialAlertDialogBuilder(requireContext())
                            .setTitle("Semester Changed")
                            .setMessage("Would you like to sync data for the new semester?")
                            .setNegativeButton("Later", (dialogInterface, i) -> dialogInterface.dismiss())
                            .setPositiveButton("Sync Now", (dialogInterface, i) -> {
                                // Trigger sync
                                getParentFragmentManager().setFragmentResult("syncData", new Bundle());
                            })
                            .show();
                })
                .show();
    }
}
