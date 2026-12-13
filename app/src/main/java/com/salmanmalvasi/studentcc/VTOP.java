package com.salmanmalvasi.studentcc;

import com.salmanmalvasi.studentcc.helpers.AppContextProvider;
import com.salmanmalvasi.studentcc.helpers.FirebaseHelper;
import com.salmanmalvasi.studentcc.helpers.FirebaseCrashlyticsHelper;
import com.salmanmalvasi.studentcc.helpers.FirebaseConfigHelper;

import io.reactivex.rxjava3.exceptions.UndeliverableException;
import io.reactivex.rxjava3.plugins.RxJavaPlugins;

public class VTOP extends AppContextProvider {
    @Override
    public void onCreate() {
        super.onCreate();

        // Prevent RxJava UndeliverableException from crashing the app when an async
        // sync/DB/network task finishes or errors after its consumer has disposed.
        RxJavaPlugins.setErrorHandler(e -> {
            Throwable cause = e instanceof UndeliverableException ? e.getCause() : e;
            android.util.Log.w("VTOP", "Unhandled RxJava error suppressed", cause);
            try {
                if (cause != null) {
                    FirebaseCrashlyticsHelper.recordException(cause);
                }
            } catch (Throwable ignored) {
            }
        });

        // Initialize Firebase services
        FirebaseHelper.getInstance().initializeFirebase(this);

        // Initialize Firebase Crashlytics
        FirebaseCrashlyticsHelper.initialize(this);

        // Initialize Firebase Remote Config
        FirebaseConfigHelper.initialize(this);

        // Log that Firebase In-App Messaging is ready
        android.util.Log.d("VTOP", "Firebase In-App Messaging initialized and ready");
    }
}
