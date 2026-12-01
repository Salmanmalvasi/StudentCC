package com.salmanmalvasi.studentcc.services;

import android.util.Log;

import androidx.annotation.NonNull;

import com.google.firebase.messaging.FirebaseMessagingService;
import com.google.firebase.messaging.RemoteMessage;

import com.salmanmalvasi.studentcc.helpers.FirebaseMessagingHelper;

/**
 * Firebase Cloud Messaging Service
 * Handles incoming FCM messages
 */
public class VTOPFirebaseMessagingService extends FirebaseMessagingService {
    private static final String TAG = "VTOPFCMService";

    @Override
    public void onMessageReceived(RemoteMessage remoteMessage) {
        super.onMessageReceived(remoteMessage);

        Log.d(TAG, "📱 MESSAGE RECEIVED! From: " + remoteMessage.getFrom());
        Log.d(TAG, "📱 Message ID: " + remoteMessage.getMessageId());

        FirebaseMessagingHelper helper = FirebaseMessagingHelper.getInstance(this);

        if ((remoteMessage.getData() != null && !remoteMessage.getData().isEmpty())
                || remoteMessage.getNotification() != null) {
            Log.d(TAG, "📊 Message payload received");
            helper.handleIncomingMessage(remoteMessage);
        }
    }

    @Override
    public void onNewToken(@NonNull String token) {
        super.onNewToken(token);
        Log.d(TAG, "🔄 Refreshed token: " + token);

        // Send token to your app server if needed
        FirebaseMessagingHelper helper = FirebaseMessagingHelper.getInstance(this);
        helper.updateFCMToken(token);
    }

    /**
     * Called when a message is sent to Firebase and it needs to be deleted
     * @param msgId The message ID
     */
    @Override
    public void onDeletedMessages() {
        super.onDeletedMessages();
        Log.d(TAG, "Messages deleted on server");
    }

    /**
     * Called when an upstream message has been successfully sent to the FCM connection server
     * @param msgId The message ID
     */
    @Override
    public void onMessageSent(@NonNull String msgId) {
        super.onMessageSent(msgId);
        Log.d(TAG, "Message sent: " + msgId);
    }

    /**
     * Called when there was an error sending an upstream message
     * @param msgId The message ID
     * @param exception Exception details
     */
    @Override
    public void onSendError(@NonNull String msgId, @NonNull Exception exception) {
        super.onSendError(msgId, exception);
        Log.e(TAG, "Message send error: " + msgId, exception);
    }
}
