package com.salmanmalvasi.studentcc.sync;

import com.salmanmalvasi.studentcc.models.AttendanceRecord;
import com.salmanmalvasi.studentcc.models.Course;
import com.salmanmalvasi.studentcc.models.Slot;
import org.junit.Test;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import static org.junit.Assert.*;

public class VTOPAttendanceLayoutTest {
    // Synthetic values with the table IDs, td headings and combined cells observed on VTOP.
    private static final String HEADINGS = "<tr><td>Sl.No.</td><td>Class Group</td><td>Course Detail</td>"
            + "<td>Class Detail</td><td>Faculty Detail</td><td>Attended Classes/Days</td>"
            + "<td>Total Classes</td><td>Attendance Percentage</td><td>Debar Status</td><td>Attendance Detail</td></tr>";
    private static final String SUMMARY = "<table id='AttendanceDetailDataTable'>" + HEADINGS
            + "<tr><td>1</td><td>General</td><td><span>BCSE101E - Example Course - Theory Only</span></td>"
            + "<td><span>CH202627010001 - A2+TA2 - AB1-101</span></td><td>Example Faculty</td>"
            + "<td><span>23</span></td><td><span>30</span></td><td><span>76.67</span></td><td>No</td>"
            + "<td><button onclick=\"javascript: callStudentAttendanceDetailDisplay('CH20262701','SYNTHETIC_STUDENT','101','TH');\">View</button></td></tr>"
            + "<tr><td>2</td><td>General</td><td>BCSE101E - Example Course - Lab Only</td>"
            + "<td>CH202627010002 - L31+L32 - LAB-101</td><td>Example Faculty</td>"
            + "<td>8</td><td>10</td><td>80</td><td>No</td>"
            + "<td><a onclick=\"callStudentAttendanceDetailDisplay( 'CH20262701', 'SYNTHETIC_STUDENT', '102', 'LO' )\">View</a></td></tr></table>";

    private static Course course(int id, String type) {
        Course course = new Course(); course.id = id; course.code = "BCSE101E"; course.type = type;
        return course;
    }
    private static List<Course> courses() { return Arrays.asList(course(7, "Theory"), course(9, "Lab")); }
    private static List<Slot> slots() {
        Slot theory = new Slot(); theory.courseId = 7; theory.slot = "A2";
        Slot lab = new Slot(); lab.courseId = 9; lab.slot = "L31";
        return Arrays.asList(theory, lab);
    }

    @Test public void newSummaryResolvesCombinedCellsAndTheoryLabComponents() {
        VTOPHtmlParsers.AttendanceSummaryResult result = VTOPHtmlParsers.parseAttendanceSummary(
                "<table><tr><td>Unrelated summary</td></tr></table>" + SUMMARY, courses(), slots());
        assertEquals(2, result.attendances.size());
        assertEquals(Integer.valueOf(7), result.attendances.get(0).courseId);
        assertEquals(Integer.valueOf(9), result.attendances.get(1).courseId);
        assertEquals(Integer.valueOf(76), result.attendances.get(0).percentage);
        assertEquals(31, result.attendedClasses); assertEquals(40, result.totalClasses);
        assertEquals(77.5f, result.overallAttendance, 0.01f);
    }

    @Test public void newDetailActionSendsCourseAndSemesterParameters() {
        List<VTOPHtmlParsers.DetailedAttendanceLink> links = VTOPHtmlParsers.parseDetailedAttendanceLinks(SUMMARY);
        assertEquals(2, links.size());
        VTOPHtmlParsers.DetailedAttendanceLink link = links.get(0);
        assertEquals("BCSE101E", link.courseCode); assertEquals("A2", link.slot); assertEquals("A2+TA2", link.slotName);
        Map<String, String> params = link.requestParameters("test-csrf", "SYNTHETIC_STUDENT", "fallback-semester");
        assertEquals("CH20262701", params.get("semesterSubId"));
        assertEquals("SYNTHETIC_STUDENT", params.get("registerNumber"));
        assertEquals("101", params.get("courseId")); assertEquals("TH", params.get("courseType"));
        assertFalse(params.containsKey("classId")); assertFalse(params.containsKey("slotName"));
        assertEquals("Lab", links.get(1).courseType);
    }

    @Test public void multiSemesterAttendanceUsesTheSameNewLayout() {
        com.salmanmalvasi.studentcc.models.SemesterSummary summary =
                new com.salmanmalvasi.studentcc.models.SemesterSummary("CH20262701", "Synthetic Semester");
        com.salmanmalvasi.studentcc.helpers.FastScraper.parseAttendanceIntoSummary(SUMMARY, summary);
        assertEquals(31, summary.attendedClasses); assertEquals(40, summary.totalClasses);
        assertEquals(77.5f, summary.attendancePercentage, 0.01f);
        assertEquals("BCSE101E", summary.subjects.get(0).courseCode);
        assertEquals("Example Course", summary.subjects.get(0).courseTitle);
    }

    @Test public void newDetailSkipsMetadataAndInvalidDates() {
        String html = "<table id='StudentCourseDetailDataTable'><tr><td>Course Detail</td><td>Class Detail</td>"
                + "<td>Registered Date &amp; Time</td><td>Attendance Status</td><td>Debar Status</td></tr>"
                + "<tr><td>Example Course</td><td>01-Nov-2026</td><td>02-Nov-2026</td><td>Active</td><td>No</td></tr></table>"
                + "<table id='StudentAttendanceDetailDataTable'><tr><td>Sl.No.</td><td>Date</td><td>Slot</td><td>Day / Time</td><td>Status</td></tr>"
                + "<tr><td>1</td><td>20-Nov-2026</td><td>A2</td><td>Friday / 08:00</td><td><span>Present</span></td></tr>"
                + "<tr><td>2</td><td>21-Nov-2026</td><td>A2</td><td>Saturday / 08:00</td><td>OD</td></tr>"
                + "<tr><td>3</td><td>31-Nov-2026</td><td>A2</td><td>Invalid</td><td>Absent</td></tr></table>";
        List<AttendanceRecord> records = VTOPHtmlParsers.parseDetailedAttendanceRecords(html, 7, "A2+TA2");
        assertEquals(2, records.size()); assertEquals("Present", records.get(0).status);
        assertEquals("OD", records.get(1).status); assertEquals("A2+TA2", records.get(0).remarks);
        assertEquals("Class", records.get(0).session);
    }

    @Test public void legacyActionsAcceptEitherQuoteStyleWithoutFixedColumn() {
        String html = "<table><tr><th>Sl.No.</th><th>Course Code</th><th>Course Title</th><th>Course Type</th><th>Slot</th><th>Detail</th></tr>"
                + "<tr><td>1</td><td>BCSE101E</td><td>Example</td><td>Lab</td><td>L31</td>"
                + "<td><button onclick='processViewAttendanceDetail( \"CLASS_1\", \"L31\" )'>View</button></td></tr></table>";
        VTOPHtmlParsers.DetailedAttendanceLink link = VTOPHtmlParsers.parseDetailedAttendanceLinks(html).get(0);
        Map<String, String> params = link.requestParameters("test-csrf", "SYNTHETIC_STUDENT", "test-semester");
        assertEquals("CLASS_1", params.get("classId")); assertEquals("L31", params.get("slotName"));
        assertFalse(params.containsKey("courseId")); assertEquals("Lab", link.courseType);
    }

    @Test public void unavailableAndUnmatchedRowsDoNotGenerateZeroAttendance() {
        assertTrue(VTOPHtmlParsers.parseAttendanceSummary("<div>This menu is not available</div>", courses(), slots()).attendances.isEmpty());
        Course unrelated = course(40, "Theory"); unrelated.code = "BMAT999L";
        assertTrue(VTOPHtmlParsers.parseAttendanceSummary(SUMMARY, Collections.singletonList(unrelated),
                Collections.emptyList()).attendances.isEmpty());
        assertTrue(VTOPHtmlParsers.parseDetailedAttendanceRecords("<table><tr><td>1</td><td>Not a date</td>"
                + "<td>A2</td><td>Monday</td><td>Present</td></tr></table>", 7, "A2").isEmpty());
    }

    @Test public void multiSemesterSeparatesTheoryLabAndWorksWithoutTableId() {
        com.salmanmalvasi.studentcc.models.SemesterSummary summary =
                new com.salmanmalvasi.studentcc.models.SemesterSummary("CH20262701", "Synthetic Semester");
        String renamedTable = SUMMARY.replace("id='AttendanceDetailDataTable'", "id='studentDetailsList'");
        com.salmanmalvasi.studentcc.helpers.FastScraper.parseAttendanceIntoSummary(renamedTable, summary);
        assertEquals(2, summary.subjects.size());
        assertEquals(23, summary.subjects.get(0).attended);
        assertEquals(8, summary.subjects.get(1).attended);
        assertEquals(31, summary.attendedClasses);
        assertEquals(40, summary.totalClasses);
    }
}
