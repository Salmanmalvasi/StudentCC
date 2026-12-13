package com.salmanmalvasi.studentcc.helpers;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import com.salmanmalvasi.studentcc.models.BiometricRecord;

import org.junit.Test;

import java.util.List;

public class BiometricParserTest {

    @Test
    public void parseBiometricHtml_parsesLiveVtopTableRows() {
        String html = "<div class=\" form-groups\" id=\"getStudBioList\">"
                + "<div style=\"float:left;width:100%\"><div class=\"col-sm-8\">"
                + "<table class=\"table table-bordered\" style=\"border-color: #3c8dbc;\">"
                + "<tr style=\"background-color: #3c8dbc; color: #fff;\">"
                + "<td><b>Sl.No</b></td><td><b>Venue</b></td><td><b>Punch Time</b></td><td><b>Status</b></td>"
                + "</tr>"
                + "<tr><td>1</td><td>AB3-408</td><td>04-Dec-2026 15:02:43</td><td>Posted</td></tr>"
                + "<tr><td>2</td><td>AB3-406</td><td>04-Dec-2026 15:51:59</td><td>Posted</td></tr>"
                + "<tr><td>3</td><td>AB3-507</td><td>04-Dec-2026 16:49:52</td><td>Posted</td></tr>"
                + "</table></div></div></div>";

        List<BiometricRecord> records = BiometricRepository.parseBiometricHtml(html, "04-Dec-2026");
        assertEquals(3, records.size());

        assertEquals(1, records.get(0).slNo);
        assertEquals("AB3-408", records.get(0).venue);
        assertEquals("04-Dec-2026 15:02:43", records.get(0).punchTime);
        assertEquals("Posted", records.get(0).status);
        assertEquals("3:02 PM", records.get(0).getFormattedTime());

        assertEquals("AB3-507", records.get(2).venue);
        assertEquals("4:49 PM", records.get(2).getFormattedTime());
    }

    @Test
    public void parseBiometricHtml_handlesNoRecordsFound() {
        String html = "<div class=\" form-groups\" id=\"getStudBioList\">"
                + "<div><strong id=\"infomsg\">No Record(S) Found</strong></div>"
                + "</div>";

        List<BiometricRecord> records = BiometricRepository.parseBiometricHtml(html, "13-Dec-2026");
        assertTrue(records.isEmpty());
    }

    @Test
    public void parseBiometricHtml_handlesNullAndEmpty() {
        assertTrue(BiometricRepository.parseBiometricHtml(null, "13-Dec-2026").isEmpty());
        assertTrue(BiometricRepository.parseBiometricHtml("", "13-Dec-2026").isEmpty());
    }
}
