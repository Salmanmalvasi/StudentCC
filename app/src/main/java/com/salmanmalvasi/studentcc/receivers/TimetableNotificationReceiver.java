package com.salmanmalvasi.studentcc.receivers;
import android.content.*;
import com.salmanmalvasi.studentcc.helpers.*;
import com.salmanmalvasi.studentcc.planning.*;
import com.salmanmalvasi.studentcc.models.Timetable;
import java.time.*;
/** Resolve again at delivery so a changed holiday/semester cannot emit a stale class reminder. */
public class TimetableNotificationReceiver extends BroadcastReceiver {
 @Override public void onReceive(Context context,Intent intent){PendingResult pending=goAsync();io.reactivex.rxjava3.core.Completable.fromAction(()->{LocalDate today=LocalDate.now(AcademicSnapshot.CAMPUS_ZONE);long begin=today.atStartOfDay(AcademicSnapshot.CAMPUS_ZONE).toInstant().toEpochMilli(),end=today.plusDays(1).atStartOfDay(AcademicSnapshot.CAMPUS_ZONE).toInstant().toEpochMilli()-1;if(AppDatabase.getInstance(context).examsDao().isExamsOngoing(begin,end).blockingGet())return;LocalTime now=LocalTime.now(AcademicSnapshot.CAMPUS_ZONE);for(Timetable.AllData row:TimetableRepository.onDate(context,today)){LocalTime start=LocalTime.parse(row.startTime),finish=LocalTime.parse(row.endTime);boolean upcoming=!start.isBefore(now)&&!start.isAfter(now.plusMinutes(30));boolean ongoing=!now.isBefore(start)&&now.isBefore(finish);if(upcoming||ongoing){NotificationHelper helper=new NotificationHelper(context);helper.getManager().notify(SettingsRepository.NOTIFICATION_ID_TIMETABLE,(upcoming?helper.notifyUpcoming(row):helper.notifyOngoing(row)).build());break;}}}).subscribeOn(io.reactivex.rxjava3.schedulers.Schedulers.io()).doFinally(pending::finish).subscribe(()->{},e->android.util.Log.w("ClassReminder","Dated class unavailable",e));}
}
