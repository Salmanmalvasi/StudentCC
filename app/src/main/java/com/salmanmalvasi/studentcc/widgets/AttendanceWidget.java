package com.salmanmalvasi.studentcc.widgets;

import android.app.PendingIntent;
import android.appwidget.AppWidgetManager;
import android.appwidget.AppWidgetProvider;
import android.content.Context;
import android.content.Intent;
import android.widget.RemoteViews;

import io.reactivex.rxjava3.android.schedulers.AndroidSchedulers;
import io.reactivex.rxjava3.schedulers.Schedulers;
import com.salmanmalvasi.studentcc.R;
import com.salmanmalvasi.studentcc.activities.MainActivity;
import com.salmanmalvasi.studentcc.helpers.AppDatabase;
import com.salmanmalvasi.studentcc.models.Attendance;

public class AttendanceWidget extends AppWidgetProvider {

    @Override
    public void onUpdate(Context context, AppWidgetManager appWidgetManager, int[] appWidgetIds) {
        if (appWidgetIds == null || appWidgetIds.length == 0) return;
        PendingResult pending = goAsync();
        Context appContext = context.getApplicationContext();
        io.reactivex.rxjava3.core.Completable.fromAction(() -> {
                    for (int appWidgetId : appWidgetIds) {
                        renderAppWidget(appContext, appWidgetManager, appWidgetId);
                    }
                })
                .subscribeOn(Schedulers.io())
                .doFinally(pending::finish)
                .subscribe(() -> {}, e -> android.util.Log.w("AttendanceWidget", "Unable to update attendance widget", e));
    }

    static void updateAppWidget(Context context, AppWidgetManager appWidgetManager, int appWidgetId) {
        Context appContext = context.getApplicationContext();
        io.reactivex.rxjava3.core.Completable.fromAction(() -> renderAppWidget(appContext, appWidgetManager, appWidgetId))
                .subscribeOn(Schedulers.io())
                .subscribe(() -> {}, e -> android.util.Log.w("AttendanceWidget", "Unable to update attendance widget", e));
    }

    private static void renderAppWidget(Context context, AppWidgetManager appWidgetManager, int appWidgetId) {
        RemoteViews views = new RemoteViews(context.getPackageName(), R.layout.widget_attendance);

        // Open app on click
        Intent intent = new Intent(context, MainActivity.class);
        intent.putExtra("target_tab", "attendance");
        intent.setFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP);
        PendingIntent pendingIntent = PendingIntent.getActivity(context, appWidgetId, intent,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        views.setOnClickPendingIntent(R.id.widget_container, pendingIntent);
        views.setOnClickPendingIntent(R.id.widget_title, pendingIntent);
        views.setOnClickPendingIntent(R.id.widget_percentage, pendingIntent);
        views.setOnClickPendingIntent(R.id.widget_status, pendingIntent);

        try {
            AppDatabase db = AppDatabase.getInstance(context);
            java.util.List<Attendance> attendanceList = db.attendanceDao().getAll().blockingGet();
            if (attendanceList != null && !attendanceList.isEmpty()) {
                int totalAttended = 0;
                int totalClasses = 0;

                for (Attendance att : attendanceList) {
                    if (att.attended != null && att.total != null) {
                        totalAttended += att.attended;
                        totalClasses += att.total;
                    }
                }

                if (totalClasses > 0) {
                    float percentage = ((float) totalAttended / totalClasses) * 100f;
                    views.setTextViewText(R.id.widget_percentage, String.format(java.util.Locale.US, "%.1f%%", percentage));
                    views.setTextViewText(R.id.widget_status, "Overall Attendance");
                } else {
                    views.setTextViewText(R.id.widget_percentage, "--%");
                    views.setTextViewText(R.id.widget_status, "No Data");
                }
            } else {
                views.setTextViewText(R.id.widget_percentage, "--%");
                views.setTextViewText(R.id.widget_status, "No Data");
            }
        } catch (Throwable error) {
            android.util.Log.w("AttendanceWidget", "Error loading attendance for widget", error);
            views.setTextViewText(R.id.widget_percentage, "--%");
            views.setTextViewText(R.id.widget_status, "Sync Needed");
        }

        appWidgetManager.updateAppWidget(appWidgetId, views);
    }

    public static void updateAllWidgets(Context context) {
        if (context == null) return;
        try {
            android.appwidget.AppWidgetManager mgr = android.appwidget.AppWidgetManager.getInstance(context);
            android.content.ComponentName cn = new android.content.ComponentName(context, AttendanceWidget.class);
            int[] ids = mgr.getAppWidgetIds(cn);
            if (ids != null && ids.length > 0) {
                for (int id : ids) {
                    updateAppWidget(context, mgr, id);
                }
            }
        } catch (Throwable ignored) {
        }
    }
}
