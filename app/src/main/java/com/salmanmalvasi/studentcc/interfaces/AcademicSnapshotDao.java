package com.salmanmalvasi.studentcc.interfaces;

import androidx.room.*;
import com.salmanmalvasi.studentcc.models.*;
import com.salmanmalvasi.studentcc.planning.AcademicSnapshot;
import java.util.List;

@Dao
public interface AcademicSnapshotDao {
  @Query("SELECT * FROM courses")
  List<Course> courses();

  @Query("SELECT * FROM slots")
  List<Slot> slots();

  @Query("SELECT * FROM timetable")
  List<Timetable> timetable();

  @Query("SELECT * FROM attendance")
  List<Attendance> attendance();

  @Query("SELECT * FROM attendance_records")
  List<AttendanceRecord> records();

  @Query("SELECT * FROM calendar_events")
  List<CalendarEvent> calendar();

  @Query("SELECT * FROM exams")
  List<Exam> exams();

  @Transaction
  default AcademicSnapshot.Raw read() {
    return new AcademicSnapshot.Raw(
        courses(), slots(), timetable(), attendance(), records(), calendar(), exams());
  }
}
