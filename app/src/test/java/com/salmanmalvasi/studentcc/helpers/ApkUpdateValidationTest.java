package com.salmanmalvasi.studentcc.helpers;

import org.junit.Test;

import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.Set;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class ApkUpdateValidationTest {
    private static final String EXPECTED_PACKAGE = "tk.therealsuji.vtopchennai";
    private static final String PROD_CERT = "0f2168120cc06fe144cff387f3b4f43cabc51b6f3c3f5e2a5a8a0eb26a1e2608";
    private static final String OTHER_CERT = "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa";

    @Test
    public void packageValidationRejectsWrongIdAndDowngrades() {
        assertTrue(ApkUpdateManager.isCandidatePackageValid(EXPECTED_PACKAGE, EXPECTED_PACKAGE, 22, 21));
        assertFalse(ApkUpdateManager.isCandidatePackageValid(EXPECTED_PACKAGE, EXPECTED_PACKAGE, 21, 21));
        assertFalse(ApkUpdateManager.isCandidatePackageValid(EXPECTED_PACKAGE, EXPECTED_PACKAGE, 20, 21));
        assertFalse(ApkUpdateManager.isCandidatePackageValid("com.example.other", EXPECTED_PACKAGE, 22, 21));
        assertFalse(ApkUpdateManager.isCandidatePackageValid(null, EXPECTED_PACKAGE, 22, 21));
    }

    @Test
    public void signingCertValidationRequiresCompatibleCertificate() {
        Set<String> installed = new HashSet<>(Collections.singletonList(PROD_CERT));
        Set<String> matchingUpper = new HashSet<>(Collections.singletonList(PROD_CERT.toUpperCase()));
        Set<String> rotatedLineage = new HashSet<>(Arrays.asList(OTHER_CERT, PROD_CERT));
        Set<String> mismatched = new HashSet<>(Collections.singletonList(OTHER_CERT));

        assertTrue(ApkUpdateManager.haveCompatibleSigningCerts(installed, matchingUpper));
        assertTrue(ApkUpdateManager.haveCompatibleSigningCerts(installed, rotatedLineage));
        assertFalse(ApkUpdateManager.haveCompatibleSigningCerts(installed, mismatched));
        assertFalse(ApkUpdateManager.haveCompatibleSigningCerts(installed, Collections.emptySet()));
        assertFalse(ApkUpdateManager.haveCompatibleSigningCerts(Collections.emptySet(), matchingUpper));
        assertFalse(ApkUpdateManager.haveCompatibleSigningCerts(null, matchingUpper));
    }
}
