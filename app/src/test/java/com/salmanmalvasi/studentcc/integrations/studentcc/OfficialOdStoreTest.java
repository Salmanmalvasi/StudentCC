package com.salmanmalvasi.studentcc.integrations.studentcc;

import com.salmanmalvasi.studentcc.helpers.OfficialOdStore;
import com.salmanmalvasi.studentcc.models.OfficialOdSummary;
import com.salmanmalvasi.studentcc.sync.OfficialOdParser;
import com.salmanmalvasi.studentcc.sync.OfficialOdParserTest;
import org.junit.Test;
import static org.junit.Assert.*;

public class OfficialOdStoreTest {
    @Test public void exactCountAndReasonsSurviveStoreRecreation() {
        StudentCCSharingStoreTest.TestPreferences prefs = new StudentCCSharingStoreTest.TestPreferences();
        OfficialOdStore store = new OfficialOdStore(prefs);
        OfficialOdSummary original = OfficialOdParser.parse(OfficialOdParserTest.PAGE, 1234);
        assertTrue(store.saveIfCurrent("ACCOUNT_A", "SEM_A", original, "account_a", "SEM_A"));
        OfficialOdSummary restored = new OfficialOdStore(prefs).read("account_a", "SEM_A");
        assertEquals(39, restored.totalCount); assertEquals(original.entries.get(0).remarks, restored.entries.get(0).remarks);
        assertEquals(original.countExplanation, restored.countExplanation); assertEquals(1234, restored.fetchedAtMillis);
    }
    @Test public void accountsSemestersAndLateResponsesStaySeparate() {
        OfficialOdStore store = new OfficialOdStore(new StudentCCSharingStoreTest.TestPreferences());
        OfficialOdSummary result = OfficialOdParser.parse(OfficialOdParserTest.PAGE, 1234);
        assertTrue(store.saveIfCurrent("ACCOUNT_A", "SEM_A", result, "ACCOUNT_A", "SEM_A"));
        assertNull(store.read("ACCOUNT_B", "SEM_A")); assertNull(store.read("ACCOUNT_A", "SEM_B"));
        assertFalse(store.saveIfCurrent("ACCOUNT_A", "SEM_A", result, "ACCOUNT_B", "SEM_A"));
        assertFalse(store.saveIfCurrent("ACCOUNT_A", "SEM_A", result, "ACCOUNT_A", "SEM_B"));
        assertEquals(39, store.read("ACCOUNT_A", "SEM_A").totalCount);
    }
    @Test public void invalidResponseCannotReplaceTheSavedOfficialTotal() {
        OfficialOdStore store = new OfficialOdStore(new StudentCCSharingStoreTest.TestPreferences());
        assertTrue(store.saveIfCurrent("ACCOUNT_A", "SEM_A", OfficialOdParser.parse(OfficialOdParserTest.PAGE, 1234), "ACCOUNT_A", "SEM_A"));
        try { OfficialOdParser.parse("<div id='Details'>Unavailable</div>", 5678); fail("Invalid response accepted"); }
        catch (IllegalArgumentException expected) { }
        assertEquals(39, store.read("ACCOUNT_A", "SEM_A").totalCount);
        assertEquals(1234, store.read("ACCOUNT_A", "SEM_A").fetchedAtMillis);
    }
}
