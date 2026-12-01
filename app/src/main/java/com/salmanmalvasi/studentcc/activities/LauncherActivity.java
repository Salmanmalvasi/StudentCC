package com.salmanmalvasi.studentcc.activities;

import android.content.Intent;
import android.os.Bundle;

import androidx.appcompat.app.AppCompatActivity;

import com.salmanmalvasi.studentcc.helpers.SettingsRepository;

/**
 * A trampoline activity to navigate the user to the right screen
 */
public class LauncherActivity extends AppCompatActivity {

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        Intent incoming = this.getIntent();
        Intent intent = new Intent();
        intent.setFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP);

        if (incoming != null) {
            if (incoming.getAction() != null) {
                intent.setAction(incoming.getAction());
            }
            if (incoming.getExtras() != null) {
                intent.putExtras(incoming.getExtras());
            }
        }

        if (SettingsRepository.isSignedIn(this.getApplicationContext())) {
            intent.setClass(LauncherActivity.this, MainActivity.class);
        } else {
            intent.setClass(LauncherActivity.this, LoginActivity.class);
        }

        startActivity(intent);
        finish();
    }
}
