package com.salmanmalvasi.studentcc.sync;

import com.salmanmalvasi.studentcc.models.OfficialOdSummary;
import org.junit.Test;
import static org.junit.Assert.*;

public class OfficialOdParserTest {
    public static final String PAGE = "<div id='Details'><table id='example1'><thead><tr><th>Sl.No</th><th>Type</th>"
            + "<th>Reason</th><th>Basis</th><th>Date</th><th>Time</th><th>Remarks</th></tr></thead><tbody>"
            + "<tr><td>1</td><td>On Duty</td><td>Workshop</td><td>Hours in a Day</td>"
            + "<td>25-Jul-2026 to 25-Jul-2026</td><td>14:00 Hrs to 16:45 Hrs</td><td>Example &amp; workshop</td></tr>"
            + "<tr><td>2</td><td>On Duty</td><td>Placement Activity-Instructional days</td><td>Full Day</td>"
            + "<td>21-Sep-2026 to 21-Sep-2026</td><td>00:00 Hrs</td><td>Placement process</td></tr></tbody></table>"
            + "<h5>OD Count (excluding Sectional Holidays and Placement Activities) is calculated irrespective of faculty attendance posting.</h5>"
            + "<span>Total Count : 39</span></div>";

    @Test public void officialCountIsNotCalculatedFromRowsHoursOrPlacementEntries() {
        OfficialOdSummary result = OfficialOdParser.parse(PAGE, 1234);
        assertEquals(39, result.totalCount); assertEquals(2, result.entries.size());
        assertEquals("Workshop", result.entries.get(0).reason);
        assertEquals("Example & workshop", result.entries.get(0).remarks);
        assertEquals("Hours in a Day", result.entries.get(0).basis);
        assertEquals("14:00 Hrs to 16:45 Hrs", result.entries.get(0).times);
        assertEquals("Placement Activity-Instructional days", result.entries.get(1).reason);
        assertTrue(result.countExplanation.contains("excluding Sectional Holidays"));
    }
    @Test public void legitimateZeroIsDifferentFromAnUnavailablePage() {
        String page = PAGE.substring(0, PAGE.indexOf("<tbody>")) + "<tbody><tr><td colspan='7'>No records</td></tr></tbody></table>"
                + "<span>Total Count : 0</span></div>";
        OfficialOdSummary result = OfficialOdParser.parse(page, 1234);
        assertEquals(0, result.totalCount); assertTrue(result.entries.isEmpty());
    }
    @Test public void countAboveAllowanceIsNotClamped() {
        assertEquals(44, OfficialOdParser.parse(PAGE.replace("Count : 39", "Count : 44"), 1234).totalCount);
    }
    @Test public void headingsCanBeTdAndReordered() {
        String page = "<div id='Details'><table><tr><td>Reason</td><td>Type</td><td>Remarks</td><td>Date</td><td>Time</td><td>Basis</td></tr>"
                + "<tr><td>Workshop</td><td>On Duty</td><td>Example</td><td>20-Nov-2026</td><td>14:00</td><td>Full Day</td></tr></table>"
                + "<span>Total Count: 1</span></div>";
        assertEquals("Full Day", OfficialOdParser.parse(page, 1234).entries.get(0).basis);
    }
    @Test(expected = IllegalArgumentException.class) public void missingOfficialTotalIsRejected() {
        OfficialOdParser.parse(PAGE.replace("Total Count : 39", "Count unavailable"), 1234);
    }
    @Test(expected = IllegalArgumentException.class) public void loginPageDoesNotBecomeZeroOd() {
        OfficialOdParser.parse("<form id='vtopLoginForm'><input name='username'/></form>", 1234);
    }
    @Test(expected = IllegalArgumentException.class) public void conflictingCountsAreRejected() {
        OfficialOdParser.parse(PAGE.replace("</div>", "<span>Total Count: 10</span></div>"), 1234);
    }
}
