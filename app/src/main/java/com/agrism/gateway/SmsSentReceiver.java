package com.agrism.gateway;

import android.app.Activity;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

import java.util.concurrent.ConcurrentHashMap;

/**
 * Receives SmsManager SENT callbacks for queued outgoing messages.
 * For multipart messages we wait until all parts report RESULT_OK.
 */
public class SmsSentReceiver extends BroadcastReceiver {

    public static final String ACTION_SMS_SENT = "com.agrism.gateway.ACTION_SMS_SENT";

    public static final String EXTRA_QUEUE_ID = "queue_id";
    public static final String EXTRA_PART_INDEX = "part_index";
    public static final String EXTRA_PART_COUNT = "part_count";
    public static final String EXTRA_PHONE = "phone";

    private static final ConcurrentHashMap<String, PartState> states = new ConcurrentHashMap<>();

    @Override
    public void onReceive(Context context, Intent intent) {
        try {
            if (intent == null) return;
            String queueId = intent.getStringExtra(EXTRA_QUEUE_ID);
            if (queueId == null || queueId.trim().isEmpty()) return;
            int partCount = intent.getIntExtra(EXTRA_PART_COUNT, 1);

            int resultCode = getResultCode();
            String phone = intent.getStringExtra(EXTRA_PHONE);

            if (resultCode == Activity.RESULT_OK) {
                PartState st = states.get(queueId);
                if (st == null) return;
                st.successParts++;
                if (st.successParts >= st.partCount) {
                    states.remove(queueId);
                    updateLocalAfterSendSuccess(context, queueId);
                    SmsApiClient.markSent(context, queueId, new SmsApiClient.StringCallback() {
                        @Override
                        public void onSuccess(String body) {
                            SmsGatewayService.sentCount.incrementAndGet();
                            SmsGatewayService.addLogLine("Sent → " + (phone != null ? phone : queueId));
                            markLocalSynced(context, queueId);
                        }

                        @Override
                        public void onFailure(String message) {
                            SmsGatewayService.addLogLine("mark-sent failed: " + message);
                        }
                    });
                }
            } else {
                PartState st = states.remove(queueId);
                String reason = "SMS SENT failed (code " + resultCode + ")";
                updateLocalAfterSendFailed(context, queueId, reason);
                SmsApiClient.markFailed(context, queueId, reason, new SmsApiClient.StringCallback() {
                    @Override
                    public void onSuccess(String body) {
                        SmsGatewayService.failedCount.incrementAndGet();
                        SmsGatewayService.addLogLine("Failed queue " + queueId + ": " + reason);
                    }

                    @Override
                    public void onFailure(String message) {
                        SmsGatewayService.addLogLine("mark-failed failed: " + message);
                    }
                });
            }
        } catch (Exception ignored) {
        }
    }

    private static final class PartState {
        final int partCount;
        volatile int successParts = 0;

        PartState(int partCount) {
            this.partCount = partCount;
        }
    }

    public static void initState(String queueId, int partCount) {
        if (queueId == null) return;
        if (partCount < 1) partCount = 1;
        states.put(queueId, new PartState(partCount));
    }

    private static void updateLocalAfterSendSuccess(Context context, String queueId) {
        try {
            LocalMessageDatabase db = LocalMessageDatabase.getInstance(context.getApplicationContext());
            LocalMessage m = db.localMessageDao().getByQueueId(queueId);
            if (m == null) return;
            m.status = LocalMessage.Status.SENT_PENDING_SYNC;
            m.errorMsg = null;
            db.localMessageDao().update(m);
        } catch (Exception ignored) {
        }
    }

    private static void markLocalSynced(Context context, String queueId) {
        try {
            LocalMessageDatabase db = LocalMessageDatabase.getInstance(context.getApplicationContext());
            LocalMessage m = db.localMessageDao().getByQueueId(queueId);
            if (m == null) return;
            m.status = LocalMessage.Status.SYNCED;
            m.syncedAt = System.currentTimeMillis();
            m.errorMsg = null;
            db.localMessageDao().update(m);
        } catch (Exception ignored) {
        }
    }

    private static void updateLocalAfterSendFailed(Context context, String queueId, String reason) {
        try {
            LocalMessageDatabase db = LocalMessageDatabase.getInstance(context.getApplicationContext());
            LocalMessage m = db.localMessageDao().getByQueueId(queueId);
            if (m == null) return;
            m.status = LocalMessage.Status.FAILED_SEND;
            m.errorMsg = reason;
            db.localMessageDao().update(m);
        } catch (Exception ignored) {
        }
    }
}

