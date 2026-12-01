package com.salmanmalvasi.studentcc.sync;

import org.json.JSONObject;
import org.json.JSONTokener;

/** Safe, credential-free inspection of the WebView login page and its challenge readiness. */
public final class VTOPLoginPage {
    public enum Challenge { DEFAULT, GRECAPTCHA, NOT_READY }
    private VTOPLoginPage() {}

    public static String challengeScript() {
        return "(function(){try{"
                + "var form=document.getElementById('vtopLoginForm');"
                + "var result={captcha_type:'NOT_READY',scripts_ready:typeof window.jQuery==='function'};"
                + "if(!form || document.readyState==='loading') return result;"
                + "if(form.querySelector('#gResponse,input[name=gResponse],.g-recaptcha')) result.captcha_type='GRECAPTCHA';"
                + "else {var image=document.querySelector('#captchaBlock img');"
                + "if(form.querySelector('input[name=captchaStr]') && image && image.complete && image.naturalWidth>0) result.captcha_type='DEFAULT';}"
                + "return result;}catch(e){return {captcha_type:'NOT_READY',scripts_ready:false};}})();";
    }

    public static JSONObject decodeObject(String response) {
        if (response == null || response.trim().isEmpty()) return null;
        try {
            Object value = new JSONTokener(response).nextValue();
            if (value instanceof String) value = new JSONTokener((String) value).nextValue();
            return value instanceof JSONObject ? (JSONObject) value : null;
        } catch (Exception invalid) { return null; }
    }

    public static Challenge challenge(String response) {
        JSONObject value = decodeObject(response);
        if (value == null || !value.optBoolean("scripts_ready", false)) return Challenge.NOT_READY;
        if ("DEFAULT".equals(value.opt("captcha_type"))) return Challenge.DEFAULT;
        if ("GRECAPTCHA".equals(value.opt("captcha_type"))) return Challenge.GRECAPTCHA;
        return Challenge.NOT_READY;
    }

    /** A JSESSIONID also exists before login; only a previously signed-in account may resume it. */
    public static boolean canResumeSession(boolean signedIn, String cookies) {
        if (!signedIn || cookies == null) return false;
        for (String cookie : cookies.split(";")) {
            String value = cookie.trim();
            if (value.startsWith("JSESSIONID=") && !value.substring("JSESSIONID=".length()).trim().isEmpty()) return true;
        }
        return false;
    }
}
