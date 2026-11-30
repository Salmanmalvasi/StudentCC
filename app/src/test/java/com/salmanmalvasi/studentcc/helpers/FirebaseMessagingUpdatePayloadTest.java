package com.salmanmalvasi.studentcc.helpers;

import org.junit.Test;

import java.util.HashMap;
import java.util.Map;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class FirebaseMessagingUpdatePayloadTest {

    @Test
    public void detectsReleaseNotificationDataPayloadsAndFormatsDynamicVersions() {
        Map<String, String> payload = new HashMap<>();
        payload.put("type", "app_update");
        payload.put("action", "open_app_update");
        payload.put("version_name", "1.7.0");
        payload.put("version_code", "22");
        payload.put("tag_name", "v1.7.0");

        assertTrue(FirebaseMessagingHelper.isAppUpdateMessage(payload));
        assertEquals(
                "StudentCC v1.7.0 Available!",
                FirebaseMessagingHelper.resolveUpdateTitle(payload, null)
        );
        assertEquals(
                "A new version of StudentCC (v1.7.0) is available. Update now to get the latest features, improvements and bug fixes.",
                FirebaseMessagingHelper.resolveUpdateBody(payload, null)
        );
    }

    @Test
    public void recognizesLegacyUpdateTypesAndClickAction() {
        Map<String, String> available = new HashMap<>();
        available.put("type", "update_available");
        assertTrue(FirebaseMessagingHelper.isAppUpdateMessage(available));

        Map<String, String> required = new HashMap<>();
        required.put("type", "update_required");
        assertTrue(FirebaseMessagingHelper.isAppUpdateMessage(required));

        Map<String, String> clickActionOnly = new HashMap<>();
        clickActionOnly.put("click_action", FirebaseMessagingHelper.ACTION_APP_UPDATE);
        assertTrue(FirebaseMessagingHelper.isAppUpdateMessage(clickActionOnly));
    }

    @Test
    public void preservesNormalAnnouncementLinkExtractionWithoutMisclassifyingUpdates() {
        Map<String, String> announcement = new HashMap<>();
        announcement.put("type", "announcement");
        announcement.put("title", "VTOP Notice");
        announcement.put("body", "Check calendar");
        announcement.put("url", "https://example.org/notice");

        assertFalse(FirebaseMessagingHelper.isAppUpdateMessage(announcement));
        assertEquals("https://example.org/notice", FirebaseMessagingHelper.extractFirstValidUrl(announcement));
    }

    @Test
    public void handlesTestModePayloadAndNotificationClickRouting() {
        Map<String, String> testPayload = new HashMap<>();
        testPayload.put("type", "app_update");
        testPayload.put("action", "open_app_update");
        testPayload.put("test_mode", "true");
        testPayload.put("version_name", "1.7.0");
        testPayload.put("version_code", "22");
        testPayload.put("tag_name", "v1.7.0");
        testPayload.put("title", "[Test] StudentCC v1.7.0 Available!");
        testPayload.put("body", "Test update notification");

        assertTrue(FirebaseMessagingHelper.isAppUpdateMessage(testPayload));
        assertTrue(FirebaseMessagingHelper.shouldOpenAppUpdate(FirebaseMessagingHelper.ACTION_APP_UPDATE, false, false));
        assertTrue(FirebaseMessagingHelper.shouldOpenAppUpdate(null, true, false));
        assertTrue(FirebaseMessagingHelper.shouldOpenAppUpdate(null, false, true));
        assertFalse(FirebaseMessagingHelper.shouldOpenAppUpdate("android.intent.action.MAIN", false, false));
        assertFalse(FirebaseMessagingHelper.shouldOpenAppUpdate(null, false, false));
    }

    @Test
    public void onlyTestBuildsOrOptedInDevicesSubscribeToTestTopic() {
        FirebaseMessagingHelper.TopicSubscriptionPlan releaseDefault =
                FirebaseMessagingHelper.resolveTopicSubscriptionPlan("release", false);
        assertEquals(java.util.Collections.singletonList("update_notifications"), releaseDefault.subscribeTopics);
        assertEquals(java.util.Collections.singletonList("update_notifications_test"), releaseDefault.unsubscribeTopics);

        FirebaseMessagingHelper.TopicSubscriptionPlan releaseTestOptIn =
                FirebaseMessagingHelper.resolveTopicSubscriptionPlan("release", true);
        assertTrue(releaseTestOptIn.subscribeTopics.contains("update_notifications"));
        assertTrue(releaseTestOptIn.subscribeTopics.contains("update_notifications_test"));
        assertTrue(releaseTestOptIn.unsubscribeTopics.isEmpty());

        for (String buildType : new String[] { "debug", "qa", "local" }) {
            FirebaseMessagingHelper.TopicSubscriptionPlan testPlan =
                    FirebaseMessagingHelper.resolveTopicSubscriptionPlan(buildType, false);
            assertEquals(java.util.Collections.singletonList("update_notifications_test"), testPlan.subscribeTopics);
            assertEquals(java.util.Collections.singletonList("update_notifications"), testPlan.unsubscribeTopics);
        }
    }

    @Test
    public void notificationPermissionPolicyAvoidsRepeatedPromptingAndSkipsWhenMandatory() {
        long dayMs = 24L * 60L * 60L * 1000L;
        long t0 = 1_700_000_000_000L;

        // First prompt allowed on Android 13+ when not granted and not blocked by mandatory update
        assertTrue(SettingsRepository.shouldRequestNotificationPermissionOnLaunch(true, false, false, 0, 0L, false, t0));
        // Never prompt below Android 13, when already granted, during mandatory update, or when suppressed
        assertFalse(SettingsRepository.shouldRequestNotificationPermissionOnLaunch(false, false, false, 0, 0L, false, t0));
        assertFalse(SettingsRepository.shouldRequestNotificationPermissionOnLaunch(true, true, false, 0, 0L, false, t0));
        assertFalse(SettingsRepository.shouldRequestNotificationPermissionOnLaunch(true, false, true, 0, 0L, false, t0));
        assertFalse(SettingsRepository.shouldRequestNotificationPermissionOnLaunch(true, false, false, 0, 0L, true, t0));

        // Do not nag within 7 days after first prompt
        assertFalse(SettingsRepository.shouldRequestNotificationPermissionOnLaunch(true, false, false, 1, t0, false, t0 + 2 * dayMs));
        // Allow at most one follow-up reminder after 7+ days if not permanently dismissed
        assertTrue(SettingsRepository.shouldRequestNotificationPermissionOnLaunch(true, false, false, 1, t0, false, t0 + 8 * dayMs));
        // Stop prompting automatically after second prompt
        assertFalse(SettingsRepository.shouldRequestNotificationPermissionOnLaunch(true, false, false, 2, t0, false, t0 + 30 * dayMs));
    }
}
