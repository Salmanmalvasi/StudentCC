package com.salmanmalvasi.studentcc.planning;

import android.os.Bundle;
import android.widget.FrameLayout;
import androidx.fragment.app.FragmentActivity;
import com.salmanmalvasi.studentcc.R;

/** Debug-only host for offline calculator/calendar regression tests; absent from release builds. */
public class PlanningTestActivity extends FragmentActivity {
  @Override
  public void onCreate(Bundle saved) {
    setTheme(R.style.Theme_VTOP);
    super.onCreate(saved);
    FrameLayout root = new FrameLayout(this);
    root.setId(R.id.frame_layout_fragment_container);
    setContentView(root);
    if (saved == null) {
      String mode = getIntent().getStringExtra("fragment");
      androidx.fragment.app.Fragment fragment =
          "calendar".equals(mode)
              ? new com.salmanmalvasi.studentcc.fragments.CalendarFragment()
              : "skip".equals(mode)
                  ? new com.salmanmalvasi.studentcc.fragments.SkipAdvisorFragment()
                  : new com.salmanmalvasi.studentcc.fragments.AttendanceCalculatorFragment();
      getSupportFragmentManager().beginTransaction().replace(root.getId(), fragment).commit();
    }
  }
}
