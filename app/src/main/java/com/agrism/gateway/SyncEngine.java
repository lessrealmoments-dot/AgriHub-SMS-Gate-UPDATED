package com.agrism.gateway;

import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.telephony.SmsManager;

import androidx.annotation.Nullable;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

public class SyncEngine {
    public static final int MAX_RETRIES = 5;

    private final Context appCtx;
    private final LocalMessageDatabase db;
    private final LocalMessageDao dao;
    private final SentQueueRecordDao sentQueueRecordDao;
    @Nullable
    private final SentSmsObserver sentSmsObserver;
    private final AtomicBoolean running = new AtomicBoolean(false);

    public SyncEngine(Context ctx, LocalMessageDatabase db, @Nullable SentSmsObserver sentSmsObserver) {
        this.appCtx = ctx.getApplicationContext();
        this.db = db;
        this.dao = db.localMessageDao();
        this.sentQueueRecordDao = db.sentQueueRecordDao();
        this.sentSmsObserver = sentSmsObserver;
    }

    public void syncAll() {
        if (!running.compareAndSet(false, true)) return;
        new Thread(() -> {
            try {
                fetchAndQueueOutgoing();
                sendPendingOutgoing();
                scanDeviceSentBox();
                syncPendingInbound();
                retryFailedSyncs();
                RemoteLogger rl = SmsGatewayService.getRemoteLogger();
                if (rl != null) {
                    rl.flush();
                }
            } catch (Exception e) {
                SmsGatewayService.addLogLine("SyncEngine.syncAll: " + e.getMessage());
            } finally {
                running.set(false);
            }
        }, "sync-engine").start();
    }

    public void fetchAndQueueOutgoing() {
        CountDownLatch latch = new CountDownLatch(1);
        final int[] inserted = {0};
        try {
            SmsApiClient.fetchPendingQueue(appCtx, new SmsApiClient.StringCallback() {
                @Override
                public void onSuccess(String body) {
                    try {
                        List<SmsApiClient.QueueItem> items = SmsApiClient.parseQueueItems(body);
                        for (SmsApiClient.QueueItem item : items) {
                            if (item == null || item.id == null || item.id.trim().isEmpty()) continue;
                            LocalMessage existing = dao.getByQueueId(item.id);
                            if (existing != null && LocalMessage.Status.SYNCED.equals(existing.status)) {
                                continue;
                            }
                            if (existing == null) {
                                LocalMessage m = new LocalMessage();
                                m.id = UUID.randomUUID().toString();
                                m.phone = PhoneNormalizer.normalizeForUiKey(item.phone);
                                m.message = item.message != null ? item.message : "";
                                m.direction = "out";
                                m.source = "queue";
                                m.status = LocalMessage.Status.PENDING_SEND;
                                m.queueId = item.id;
                                m.createdAt = System.currentTimeMillis();
                                m.syncedAt = 0L;
                                m.retryCount = 0;
                                dao.insert(m);
                                inserted[0]++;
                            }
                        }
                    } catch (Exception e) {
                        SmsGatewayService.addLogLine("fetchAndQueueOutgoing parse: " + e.getMessage());
                    } finally {
                        latch.countDown();
                    }
                }

                @Override
                public void onFailure(String message) {
                    SmsGatewayService.addLogLine("fetchAndQueueOutgoing API failed: " + message);
                    latch.countDown();
                }
            });
            latch.await(20, TimeUnit.SECONDS);
            SmsGatewayService.addLogLine("fetchAndQueueOutgoing: " + inserted[0] + " new items queued locally");
            if (inserted[0] > 0) {
                Intent bc = new Intent(GatewayIntents.ACTION_REFRESH_CONVERSATIONS);
                bc.setPackage(appCtx.getPackageName());
                appCtx.sendBroadcast(bc);
            }
        } catch (Exception e) {
            SmsGatewayService.addLogLine("fetchAndQueueOutgoing: " + e.getMessage());
        }
    }

    public void sendPendingOutgoing() {
        try {
            List<LocalMessage> pending = dao.getByStatus(LocalMessage.Status.PENDING_SEND);
            SmsManager sm = getSmsManager();
            if (sm == null) {
                SmsGatewayService.addLogLine("sendPendingOutgoing: SmsManager null");
                return;
            }
            for (LocalMessage m : pending) {
                try {
                    String phone = m.phone != null ? m.phone : "";
                    String msg = m.message != null ? m.message : "";
                    if (phone.isEmpty() || msg.isEmpty()) continue;
                    ArrayList<String> parts = sm.divideMessage(msg);
                    int partCount = parts != null ? parts.size() : 1;
                    if (partCount < 1) partCount = 1;

                    if (m.queueId != null) {
                        SentSmsBackendGuard.recordBackendSend(m.queueId, phone, msg);
                        SmsSentReceiver.initState(m.queueId, partCount);
                    }

                    ArrayList<PendingIntent> sentIntents = new ArrayList<>(partCount);
                    for (int i = 0; i < partCount; i++) {
                        Intent sentIntent = new Intent(appCtx, SmsSentReceiver.class);
                        sentIntent.setAction(SmsSentReceiver.ACTION_SMS_SENT);
                        sentIntent.putExtra(SmsSentReceiver.EXTRA_QUEUE_ID, m.queueId);
                        sentIntent.putExtra(SmsSentReceiver.EXTRA_PART_INDEX, i);
                        sentIntent.putExtra(SmsSentReceiver.EXTRA_PART_COUNT, partCount);
                        sentIntent.putExtra(SmsSentReceiver.EXTRA_PHONE, phone);
                        int reqCode = (m.queueId != null ? m.queueId.hashCode() : 0) + (i * 31);
                        PendingIntent pi = PendingIntent.getBroadcast(
                                appCtx, reqCode, sentIntent,
                                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
                        sentIntents.add(pi);
                    }

                    SmsGatewayService.addLogLine("Outbound WEB/queue -> to=" + phone
                            + " msg=" + msg.substring(0, Math.min(120, msg.length()))
                            + " queueId=" + m.queueId);
                    if (m.queueId != null && !m.queueId.trim().isEmpty()) {
                        SentQueueRecord r = new SentQueueRecord();
                        r.queueId = m.queueId;
                        r.phone = normalizeQueueMatchPhone(phone);
                        r.bodyPrefix = msg.substring(0, Math.min(30, msg.length()));
                        r.sentAt = System.currentTimeMillis();
                        sentQueueRecordDao.insert(r);
                    }
                    if (parts != null && parts.size() > 1) {
                        sm.sendMultipartTextMessage(phone, null, parts, sentIntents, null);
                    } else {
                        sm.sendTextMessage(phone, null, msg, sentIntents.get(0), null);
                    }
                } catch (Exception e) {
                    m.status = LocalMessage.Status.FAILED_SEND;
                    m.errorMsg = e.getMessage();
                    dao.update(m);
                }
            }
        } catch (Exception e) {
            SmsGatewayService.addLogLine("sendPendingOutgoing: " + e.getMessage());
        }
    }

    public void syncPendingInbound() {
        try {
            List<LocalMessage> pending = dao.getPendingSync(
                    LocalMessage.Status.PENDING_SYNC,
                    LocalMessage.Status.SENT_PENDING_SYNC,
                    LocalMessage.Status.SYNC_FAILED,
                    MAX_RETRIES
            );
            for (LocalMessage m : pending) {
                syncOne(m);
            }
        } catch (Exception e) {
            SmsGatewayService.addLogLine("syncPendingInbound: " + e.getMessage());
        }
    }

    public void scanDeviceSentBox() {
        try {
            if (sentSmsObserver != null) {
                // Blocking poll scan ensures newly found device-sent rows are
                // inserted before syncPendingInbound() runs in this same cycle.
                sentSmsObserver.scanIfNeededBlocking();
            }
        } catch (Exception e) {
            SmsGatewayService.addLogLine("scanDeviceSentBox: " + e.getMessage());
        }
    }

    public void retryFailedSyncs() {
        try {
            List<LocalMessage> failed = dao.getByStatus(LocalMessage.Status.SYNC_FAILED);
            for (LocalMessage m : failed) {
                if (m.retryCount < MAX_RETRIES) {
                    m.status = LocalMessage.Status.PENDING_SYNC;
                    dao.update(m);
                }
            }
            sentQueueRecordDao.deleteOld(System.currentTimeMillis() - 600_000L);
        } catch (Exception e) {
            SmsGatewayService.addLogLine("retryFailedSyncs: " + e.getMessage());
        }
    }

    private String normalizeQueueMatchPhone(String raw) {
        String p = PhoneNormalizer.normalizeForBackend(raw);
        if (p == null || p.isEmpty()) {
            p = PhoneNormalizer.normalizeForUiKey(raw);
        }
        return p != null ? p : "";
    }

    private void syncOne(LocalMessage m) {
        CountDownLatch latch = new CountDownLatch(1);
        try {
            String iso = Instant.ofEpochMilli(m.createdAt > 0 ? m.createdAt : System.currentTimeMillis()).toString();
            SmsApiClient.StringCallback cb = new SmsApiClient.StringCallback() {
                @Override
                public void onSuccess(String body) {
                    m.status = LocalMessage.Status.SYNCED;
                    m.syncedAt = System.currentTimeMillis();
                    m.errorMsg = null;
                    dao.update(m);
                    SmsGatewayService.addLogLine("Synced " + m.source + " -> " + m.phone);
                    latch.countDown();
                }

                @Override
                public void onFailure(String message) {
                    m.retryCount = m.retryCount + 1;
                    m.errorMsg = message;
                    if (m.retryCount >= MAX_RETRIES) {
                        m.status = LocalMessage.Status.SYNC_FAILED;
                    } else if (LocalMessage.Status.SENT_PENDING_SYNC.equals(m.status)) {
                        m.status = LocalMessage.Status.SENT_PENDING_SYNC;
                    } else {
                        m.status = LocalMessage.Status.PENDING_SYNC;
                    }
                    dao.update(m);
                    SmsGatewayService.addLogLine("Sync failed " + m.source + " -> " + m.phone
                            + ", retry " + m.retryCount + "/" + MAX_RETRIES);
                    latch.countDown();
                }
            };

            if ("inbox".equalsIgnoreCase(m.source)) {
                SmsApiClient.postInbox(appCtx, m.phone, m.message, iso, cb);
            } else if ("device".equalsIgnoreCase(m.source)) {
                SmsApiClient.postSentFromDevice(appCtx, m.phone, m.message, iso, cb);
            } else if ("queue".equalsIgnoreCase(m.source) && m.queueId != null) {
                SmsApiClient.markSent(appCtx, m.queueId, cb);
            } else {
                latch.countDown();
            }
            latch.await(15, TimeUnit.SECONDS);
        } catch (Exception e) {
            SmsGatewayService.addLogLine("syncOne: " + e.getMessage());
        }
    }

    @Nullable
    private SmsManager getSmsManager() {
        try {
            if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.S) {
                SmsManager sm = appCtx.getSystemService(SmsManager.class);
                if (sm != null) return sm;
            }
            return SmsManager.getDefault();
        } catch (Exception e) {
            return SmsManager.getDefault();
        }
    }
}

