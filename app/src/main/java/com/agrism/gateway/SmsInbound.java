package com.agrism.gateway;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.provider.Telephony;
import android.telephony.SmsMessage;

import androidx.core.app.NotificationCompat;
import androidx.core.app.NotificationManagerCompat;
import androidx.core.content.ContextCompat;

import java.time.Instant;

/**
 * Shared handler for {@code SMS_DELIVER} (default SMS app) and {@code SMS_RECEIVED} (fallback).
 */
public final class SmsInbound {
    public static final String INBOX_CHANNEL = "sms_inbox_v2";

    private static final int MAX_INBOX_POST_RETRIES = 3;
    private static final long INBOX_POST_RETRY_DELAY_MS = 5000L;

    private static volatile String lastDedupeKey = "";
    private static volatile long lastDedupeAt;

    private SmsInbound() {
    }

    public static void handle(Context context, Intent intent) {
        try {
            if (intent == null || intent.getAction() == null) return;
            String action = intent.getAction();

            if (Telephony.Sms.Intents.SMS_RECEIVED_ACTION.equals(action)) {
                if (SmsRoleHelper.isDefaultSmsApp(context)) {
                    return;
                }
            } else if (!Telephony.Sms.Intents.SMS_DELIVER_ACTION.equals(action)) {
                return;
            }

            SmsMessage[] msgs = Telephony.Sms.Intents.getMessagesFromIntent(intent);
            if (msgs == null || msgs.length == 0) return;

            StringBuilder body = new StringBuilder();
            String rawFrom = "";
            String displayFrom = "";
            for (SmsMessage m : msgs) {
                if (m == null) continue;
                if (rawFrom.isEmpty()) rawFrom = m.getOriginatingAddress();
                if (displayFrom.isEmpty()) displayFrom = m.getDisplayOriginatingAddress();
                body.append(m.getMessageBody());
            }
            // For private/CLIR senders, originating address can be empty while display name is present.
            // Prefer digits when available; otherwise fall back to display.
            String rawPhone = rawFrom != null ? rawFrom : "";
            if (rawPhone.trim().isEmpty() && displayFrom != null) {
                rawPhone = displayFrom;
            }
            String phoneDisplay = displayFrom != null ? displayFrom : rawPhone;
            String message = body.toString();
            String phoneKey = PhoneNormalizer.normalizeForUiKey(rawPhone);
            SmsGatewayService.addLogLine("Inbound SMS -> from=" + (phoneDisplay != null ? phoneDisplay : phoneKey)
                    + " msg=" + message.substring(0, Math.min(120, message.length())));
            if (isDuplicate(phoneKey, message)) return;

            String isoTime = Instant.now().toString();
            final Context app = context.getApplicationContext();

            if (Telephony.Sms.Intents.SMS_RECEIVED_ACTION.equals(action)) {
                SmsGatewayService.addLogLine("Inbound SMS via SMS_RECEIVED (not default app?)");
            }
            String token = GatewayPrefs.getToken(app);
            showLocalNotification(app, phoneKey, phoneDisplay, message);
            saveInboundLocalAndTriggerSync(app, phoneKey, message, isoTime);
            if (token.isEmpty()) {
                SmsGatewayService.addLogLine("Inbox saved locally without token; will sync after login");
            }
        } catch (Exception e) {
            SmsGatewayService.addLogLine("SmsInbound: " + e.getMessage());
        }
    }

    private static void saveInboundLocalAndTriggerSync(Context app, String phoneKey, String message, String isoTime) {
        String from = phoneKey != null ? phoneKey : "";
        new Thread(() -> {
            try {
                LocalMessageDatabase db = LocalMessageDatabase.getInstance(app);
                LocalMessage m = new LocalMessage();
                m.id = java.util.UUID.randomUUID().toString();
                m.phone = from;
                m.message = message != null ? message : "";
                m.direction = "in";
                m.source = "inbox";
                m.status = LocalMessage.Status.PENDING_SYNC;
                m.queueId = null;
                m.createdAt = System.currentTimeMillis();
                m.syncedAt = 0L;
                m.retryCount = 0;
                m.errorMsg = null;
                db.localMessageDao().insert(m);
                SmsGatewayService.addLogLine("Inbox saved: " + from);
                Intent bc = new Intent(GatewayIntents.ACTION_REFRESH_CONVERSATIONS);
                bc.setPackage(app.getPackageName());
                app.sendBroadcast(bc);
                SmsGatewayService.triggerSyncNow();
            } catch (Exception e) {
                SmsGatewayService.addLogLine("Inbox save error: " + e.getMessage());
            }
        }, "inbox-save-" + from).start();
    }

    private static void postInboxWithRetry(Context app, String phoneKey, String message,
                                             String isoTime, int attempt) {
        try {
            SmsApiClient.postInbox(app, phoneKey, message, isoTime, new SmsApiClient.StringCallback() {
                @Override
                public void onSuccess(String body) {
                    SmsGatewayService.addLogLine("Inbox sync ok (attempt " + attempt + "): " + phoneKey);
                    Intent bc = new Intent(GatewayIntents.ACTION_REFRESH_CONVERSATIONS);
                    bc.setPackage(app.getPackageName());
                    app.sendBroadcast(bc);
                }

                @Override
                public void onFailure(String msg) {
                    SmsGatewayService.addLogLine("Inbox sync failed (attempt " + attempt + "): " + msg);
                    if (attempt >= MAX_INBOX_POST_RETRIES) {
                        return;
                    }
                    new Handler(Looper.getMainLooper()).postDelayed(() -> {
                        postInboxWithRetry(app, phoneKey, message, isoTime, attempt + 1);
                    }, INBOX_POST_RETRY_DELAY_MS);
                }
            });
        } catch (Exception e) {
            SmsGatewayService.addLogLine("Inbox sync exception: " + (e.getMessage() != null ? e.getMessage() : ""));
        }
    }

    private static boolean isDuplicate(String phone, String message) {
        String key = (phone != null ? phone : "") + "\u0000" + (message != null ? message : "");
        long now = System.currentTimeMillis();
        synchronized (SmsInbound.class) {
            if (key.equals(lastDedupeKey) && (now - lastDedupeAt) < 4000L) {
                return true;
            }
            lastDedupeKey = key;
            lastDedupeAt = now;
        }
        return false;
    }

    private static void showLocalNotification(Context ctx, String phoneKey, String displayName, String message) {
        try {
            createInboxChannel(ctx);
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                if (ContextCompat.checkSelfPermission(ctx, android.Manifest.permission.POST_NOTIFICATIONS)
                        != android.content.pm.PackageManager.PERMISSION_GRANTED) {
                    return;
                }
            }
            String preview = message != null && message.length() > 120
                    ? message.substring(0, 120) + "…" : (message != null ? message : "");
            Intent open = new Intent(ctx, MainActivity.class);
            PendingIntent pi = PendingIntent.getActivity(
                    ctx, (phoneKey + preview).hashCode(), open,
                    PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
            NotificationCompat.Builder b = new NotificationCompat.Builder(ctx, INBOX_CHANNEL)
                    .setSmallIcon(android.R.drawable.ic_dialog_email)
                    .setContentTitle("Reply from " + (displayName != null ? displayName : phoneKey))
                    .setContentText(preview)
                    .setStyle(new NotificationCompat.BigTextStyle().bigText(message))
                    .setContentIntent(pi)
                    .setAutoCancel(true);
            NotificationManagerCompat.from(ctx).notify((int) System.currentTimeMillis(), b.build());
        } catch (Exception e) {
            SmsGatewayService.addLogLine("Notification: " + e.getMessage());
        }
    }

    private static void createInboxChannel(Context ctx) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            NotificationChannel ch = new NotificationChannel(
                    INBOX_CHANNEL,
                    ctx.getString(R.string.notification_channel_inbox),
                    NotificationManager.IMPORTANCE_DEFAULT);
            ch.setLockscreenVisibility(Notification.VISIBILITY_PUBLIC);
            NotificationManager nm = ctx.getSystemService(NotificationManager.class);
            if (nm != null) nm.createNotificationChannel(ch);
        }
    }
}
