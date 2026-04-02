package com.agrism.gateway;

import android.content.ContentResolver;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.database.ContentObserver;
import android.database.Cursor;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.provider.BaseColumns;
import android.content.pm.PackageManager;

import androidx.annotation.Nullable;
import androidx.core.content.ContextCompat;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;

import android.provider.Telephony;

/**
 * Observes native SMS sent entries (content://sms/sent) so we can sync
 * admin messages typed on the phone directly into the backend thread.
 */
public final class SentSmsObserver {

    private static final Uri SENT_URI = Telephony.Sms.Sent.CONTENT_URI;
    /** Dedicated prefs so sent-cursor state is isolated from other app prefs. */
    private static final String PREFS = "agrisms_sent_prefs";
    private static final String KEY_ID = "last_processed_sms_id";
    /** Legacy keys (migrate once into {@link #PREFS}). */
    private static final String LEGACY_PREFS = "agrisms_prefs";
    private static final String LEGACY_KEY_ID = "sent_last_processed_id";

    private final Context appCtx;
    private final ContentResolver resolver;
    private final Handler handler;

    private final AtomicBoolean scanning = new AtomicBoolean(false);

    private volatile boolean registered = false;
    private volatile long lastProcessedSmsId = -1;

    private final ContentObserver observer = new ContentObserver(new Handler(Looper.getMainLooper())) {
        @Override
        public void onChange(boolean selfChange, @Nullable Uri uri) {
            SmsGatewayService.addLogLine("SentObserver: onChange fired uri=" + uri);
            SmsGatewayService.addLogLine("SentObserver: onChange self=" + selfChange + " uri=" + String.valueOf(uri));
            scanIfNeeded(false);
        }
    };

    public SentSmsObserver(Context ctx) {
        this.appCtx = ctx.getApplicationContext();
        this.resolver = appCtx.getContentResolver();
        this.handler = new Handler(Looper.getMainLooper());
    }

    public void start() {
        try {
            if (registered) {
                SmsGatewayService.addLogLine("SentObserver: start skipped (already registered)");
                return;
            }
            boolean hasReadSms = ContextCompat.checkSelfPermission(appCtx, android.Manifest.permission.READ_SMS)
                    == PackageManager.PERMISSION_GRANTED;
            SmsGatewayService.addLogLine("SentObserver: start requested, READ_SMS=" + hasReadSms
                    + ", defaultSmsApp=" + SmsRoleHelper.isDefaultSmsApp(appCtx));
            // Initialize to the latest SMS row to avoid syncing history.
            initLastProcessedId();
            resolver.registerContentObserver(SENT_URI, true, observer);
            registered = true;
            SmsGatewayService.addLogLine("SentObserver: registered on " + SENT_URI + ", lastId=" + lastProcessedSmsId);
            // Diagnostic kick: perform one scan immediately at startup so we can confirm query access.
            scanIfNeeded(false);
        } catch (Exception e) {
            SmsGatewayService.addLogLine("SentSmsObserver start: " + e.getMessage());
        }
    }

    public void stop() {
        stop("unknown");
    }

    public void stop(String caller) {
        try {
            if (!registered) return;
            resolver.unregisterContentObserver(observer);
            registered = false;
            SmsGatewayService.addLogLine("SentObserver: unregistered [caller=" + caller + "]");
        } catch (Exception ignored) {
        }
    }

    private void initLastProcessedId() {
        try {
            long saved = loadLastId();
            if (saved > 0L) {
                lastProcessedSmsId = saved;
                SmsGatewayService.addLogLine("SentObserver: lastId restored from prefs=" + saved);
                return;
            }
            String[] projection = new String[]{
                    BaseColumns._ID,
                    Telephony.Sms.Sent.ADDRESS,
                    Telephony.Sms.Sent.BODY,
                    Telephony.Sms.Sent.DATE
            };
            Cursor c = resolver.query(SENT_URI, projection, null, null, BaseColumns._ID + " DESC");
            if (c != null) {
                try {
                    if (c.moveToFirst()) {
                        lastProcessedSmsId = c.getLong(c.getColumnIndexOrThrow(BaseColumns._ID));
                        saveLastId(lastProcessedSmsId);
                        SmsGatewayService.addLogLine(
                                "SentObserver: lastId initialized (first run)=" + lastProcessedSmsId);
                    }
                } finally {
                    c.close();
                }
            }
        } catch (Exception e) {
            SmsGatewayService.addLogLine("SentObserver: initLastProcessedId failed: " + e.getMessage());
            lastProcessedSmsId = -1;
        }
    }

    private void saveLastId(long id) {
        try {
            appCtx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                    .edit()
                    .putLong(KEY_ID, id)
                    .apply();
        } catch (Exception ignored) {
        }
    }

    private long loadLastId() {
        try {
            SharedPreferences p = appCtx.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
            long v = p.getLong(KEY_ID, -1L);
            if (v > 0L) {
                return v;
            }
            long legacy = appCtx.getSharedPreferences(LEGACY_PREFS, Context.MODE_PRIVATE)
                    .getLong(LEGACY_KEY_ID, -1L);
            if (legacy > 0L) {
                p.edit().putLong(KEY_ID, legacy).apply();
                return legacy;
            }
            return -1L;
        } catch (Exception ignored) {
            return -1L;
        }
    }

    public void scanIfNeeded() {
        scanIfNeeded(true);
    }

    public void scanIfNeededBlocking() {
        if (!scanning.compareAndSet(false, true)) {
            SmsGatewayService.addLogLine("SentObserver: scan already running, skipping POLL-BLOCKING");
            return;
        }
        try {
            scanNewSentSms(true);
        } catch (Exception e) {
            SmsGatewayService.addLogLine("SentObserver poll blocking scan error: " + e.getMessage());
        } finally {
            scanning.set(false);
        }
    }

    private void scanIfNeeded(boolean polled) {
        if (!scanning.compareAndSet(false, true)) {
            SmsGatewayService.addLogLine("SentObserver: scan already running, skipping "
                    + (polled ? "POLL" : "onChange"));
            return;
        }
        new Thread(() -> {
            try {
                scanNewSentSms(polled);
            } catch (Exception e) {
                SmsGatewayService.addLogLine("SentObserver " + (polled ? "poll" : "onChange")
                        + " scan error: " + e.getMessage());
            } finally {
                scanning.set(false);
            }
        }, polled ? "sent-sms-poll-scan" : "sent-sms-observer").start();
    }

    private void scanNewSentSms(boolean polled) {
        SmsGatewayService.addLogLine("SentObserver: scan [" + (polled ? "POLL" : "onChange")
                + "] lastId=" + lastProcessedSmsId);
        // Query rows newer than lastProcessedSmsId.
        String[] projection = new String[]{
                BaseColumns._ID,
                Telephony.Sms.Sent.ADDRESS,
                Telephony.Sms.Sent.BODY,
                Telephony.Sms.Sent.DATE
        };

        String selection = BaseColumns._ID + " > ?";
        String[] selectionArgs = new String[]{String.valueOf(lastProcessedSmsId)};
        Cursor cursor = null;
        try {
            cursor = resolver.query(SENT_URI, projection, selection, selectionArgs, Telephony.Sms.Sent.DEFAULT_SORT_ORDER);
            if (cursor == null) {
                SmsGatewayService.addLogLine("SentObserver: cursor null — possible READ_SMS permission denied");
                return;
            }

            List<Long> processedIds = new ArrayList<>();
            if (!cursor.moveToFirst()) {
                SmsGatewayService.addLogLine("SentObserver: no rows newer than lastId=" + lastProcessedSmsId);
                return;
            }
            do {
                long id = cursor.getLong(cursor.getColumnIndexOrThrow(BaseColumns._ID));
                String address = cursor.getString(cursor.getColumnIndexOrThrow(Telephony.Sms.Sent.ADDRESS));
                String body = cursor.getString(cursor.getColumnIndexOrThrow(Telephony.Sms.Sent.BODY));
                long dateMs = cursor.getLong(cursor.getColumnIndexOrThrow(Telephony.Sms.Sent.DATE));
                SmsGatewayService.addLogLine("SentObserver: found row id=" + id + " to=" + address
                        + " bodyLen=" + (body != null ? body.length() : 0));

                // Ignore backend-queued sends so we don't double-sync.
                if (SentSmsBackendGuard.shouldSkipBecauseBackendSend(address, body, dateMs)) {
                    SmsGatewayService.addLogLine("SentObserver: SKIPPED by guard — id=" + id);
                    lastProcessedSmsId = id;
                    saveLastId(id);
                    processedIds.add(id);
                    continue;
                }

                if (address == null) address = "";
                if (body == null) body = "";
                String rawAddress = address == null ? "" : address.trim();
                String phoneKey = PhoneNormalizer.normalizeForUiKey(rawAddress);
                String queueMatchPhone = normalizeQueueMatchPhone(rawAddress);
                String msg = body.trim();
                if (phoneKey.isEmpty() || msg.isEmpty()) {
                    SmsGatewayService.addLogLine("SentObserver: SKIPPED empty phone/body — id=" + id);
                    lastProcessedSmsId = id;
                    saveLastId(id);
                    processedIds.add(id);
                    continue;
                }
                String bodyPrefix = msg.substring(0, Math.min(30, msg.length()));
                long tenMinutesAgo = System.currentTimeMillis() - 600_000L;
                try {
                    LocalMessageDatabase checkDb = LocalMessageDatabase.getInstance(appCtx);
                    int matches = checkDb.sentQueueRecordDao().countMatch(queueMatchPhone, bodyPrefix, tenMinutesAgo);
                    if (matches > 0) {
                        RemoteLogger rl = SmsGatewayService.getRemoteLogger();
                        if (rl != null) {
                            rl.info("poll", "SentObserver: skipped queue-sent row id=" + id + " to=" + rawAddress);
                        } else {
                            SmsGatewayService.addLogLine("SentObserver: skipped queue-sent row id=" + id + " to=" + rawAddress);
                        }
                        lastProcessedSmsId = id;
                        saveLastId(id);
                        processedIds.add(id);
                        continue;
                    }
                } catch (Exception matchErr) {
                    SmsGatewayService.addLogLine("SentObserver: queue-match check failed id=" + id + " err=" + matchErr.getMessage());
                }

                long isoEpoch = dateMs > 0 ? dateMs : System.currentTimeMillis();
                String isoTime = Instant.ofEpochMilli(isoEpoch).toString();
                SmsGatewayService.addLogLine("SentObserver: POSTING to backend — phone=" + phoneKey
                        + " body=" + msg.substring(0, Math.min(30, msg.length())));
                SmsGatewayService.addLogLine("Outbound LOCAL/native -> to=" + phoneKey
                        + " msg=" + msg.substring(0, Math.min(120, msg.length())));
                RemoteLogger logger = SmsGatewayService.getRemoteLogger();
                if (logger != null) {
                    logger.log("INFO", "device_sent", "SentObserver: found native send id=" + id + " to=" + rawAddress, rawAddress, null);
                }
                try {
                    LocalMessageDatabase db = SmsGatewayService.getLocalDb();
                    if (db == null) {
                        SmsGatewayService.addLogLine("SentObserver: local DB not ready; id=" + id);
                        continue;
                    }
                    LocalMessage m = new LocalMessage();
                    m.id = java.util.UUID.randomUUID().toString();
                    m.phone = phoneKey;
                    m.message = msg;
                    m.direction = "out";
                    m.source = "device";
                    m.status = LocalMessage.Status.PENDING_SYNC;
                    m.createdAt = isoEpoch;
                    m.syncedAt = 0L;
                    m.retryCount = 0;
                    m.errorMsg = null;
                    m.queueId = null;
                    db.localMessageDao().insert(m);
                    SmsGatewayService.addLogLine("Device-sent saved locally: " + phoneKey);
                    SmsGatewayService.addLogLine("Device-sent synced: " + phoneKey);
                    Intent bc = new Intent(GatewayIntents.ACTION_REFRESH_CONVERSATIONS);
                    bc.setPackage(appCtx.getPackageName());
                    appCtx.sendBroadcast(bc);
                    SmsGatewayService.triggerSyncNow();

                    lastProcessedSmsId = id;
                    saveLastId(id);
                    processedIds.add(id);
                } catch (Exception saveErr) {
                    SmsGatewayService.addLogLine("SentObserver: local save failed id=" + id + " err=" + saveErr.getMessage());
                    continue;
                }

                // Prevent huge bursts from overwhelming the backend.
                if (processedIds.size() >= 10) break;
            } while (cursor.moveToNext());
        } catch (Exception e) {
            SmsGatewayService.addLogLine("SentSmsObserver scan error: " + e.getMessage());
        } finally {
            if (cursor != null) cursor.close();
        }
    }

    private String normalizeQueueMatchPhone(String raw) {
        String p = PhoneNormalizer.normalizeForBackend(raw);
        if (p == null || p.isEmpty()) {
            p = PhoneNormalizer.normalizeForUiKey(raw);
        }
        return p != null ? p : "";
    }
}

