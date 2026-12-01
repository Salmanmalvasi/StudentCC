package com.salmanmalvasi.studentcc.sync;

import org.json.JSONObject;
import org.junit.Test;
import static org.junit.Assert.*;

public class VTOPLoginPageTest {
    @Test public void nullWebViewResultDoesNotThrowError104() {
        for (String value : new String[]{null, "null", "", "\"null\"", "undefined", "[]"}) {
            assertEquals(VTOPLoginPage.Challenge.NOT_READY, VTOPLoginPage.challenge(value));
            assertNull(VTOPLoginPage.decodeObject(value));
        }
    }
    @Test public void delayedPortalScriptsAreRetriedRatherThanMisclassified() {
        assertEquals(VTOPLoginPage.Challenge.NOT_READY,
                VTOPLoginPage.challenge("{\"captcha_type\":\"DEFAULT\",\"scripts_ready\":false}"));
        assertEquals(VTOPLoginPage.Challenge.NOT_READY,
                VTOPLoginPage.challenge("{\"captcha_type\":null,\"scripts_ready\":true}"));
    }
    @Test public void defaultAndGoogleChallengesHandleBothWebViewEncodings() {
        String normal = "{\"captcha_type\":\"DEFAULT\",\"scripts_ready\":true}";
        assertEquals(VTOPLoginPage.Challenge.DEFAULT, VTOPLoginPage.challenge(normal));
        assertEquals(VTOPLoginPage.Challenge.DEFAULT, VTOPLoginPage.challenge(JSONObject.quote(normal)));
        assertEquals(VTOPLoginPage.Challenge.GRECAPTCHA,
                VTOPLoginPage.challenge(normal.replace("DEFAULT", "GRECAPTCHA")));
    }
    @Test public void explicitLogoutDoesNotResumeOldOrAnonymousPortalCookies() {
        assertFalse(VTOPLoginPage.canResumeSession(false, "JSESSIONID=old-session"));
        assertFalse(VTOPLoginPage.canResumeSession(true, "google_cookie=example"));
        assertFalse(VTOPLoginPage.canResumeSession(true, "JSESSIONID="));
        assertTrue(VTOPLoginPage.canResumeSession(true, "other=value; JSESSIONID=existing-session"));
    }
}
