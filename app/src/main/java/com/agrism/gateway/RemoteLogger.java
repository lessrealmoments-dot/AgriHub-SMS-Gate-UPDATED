package com.agrism.gateway;

import android.content.Context;
import android.os.Build;

import org.json.JSONArray;
import org.json.JSONObject;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

public class RemoteLogger {
    private static volatile RemoteLogger instance;
    private static final String DEVICE_ID = Build.MANUFACTURER + " " + Build.MODEL;

    private final Context appCtx;
    private final LogEntryDao dao;

    private RemoteLogger(Context ctx, LocalMessageDatabase db) {
        this.appCtx = ctx.getApplicationContext();
        this.dao = db.logEntryDao();
    }

    public static RemoteLogger getInstance(Context ctx, LocalMessageDatabase db) {
        if (instance == null) {
            synchronized (RemoteLogger.class) {
                if (instance == null) {
                    instance = new RemoteLogger(ctx, db);
                }
            }
        }
        return instance;
    }

    public void log(String level, String eventType, String message, String phone, String queueId) {
        SmsGatewayService.addLogLine(message);
        enqueue(level, eventType, message, phone, queueId);
    }

    public void info(String eventType, String message) {
        enqueue("INFO", eventType, message, null, null);
    }

    public void warn(String eventType, String message) {
        enqueue("WARN", eventType, message, null, null);
    }

    public void error(String eventType, String message) {
        enqueue("ERROR", eventType, message, null, null);
    }

    public void captureLegacyLog(String message) {
        enqueue("INFO", "legacy", message, null, null);
    }

    private void enqueue(String level, String eventType, String message, String phone, String queueId) {
        new Thread(() -> {
            try {
                LogEntry entry = new LogEntry();
                entry.id = UUID.randomUUID().toString();
                entry.level = level != null ? level : "INFO";
                entry.eventType = eventType != null ? eventType : "generic";
                entry.message = message != null ? message : "";
                entry.phone = phone != null ? phone : "";
                entry.queueId = queueId != null ? queueId : "";
                entry.deviceId = DEVICE_ID;
                entry.createdAt = Instant.now().toString();
                entry.synced = false;
                dao.insert(entry);
            } catch (Exception ignored) {
            }
        }, "remote-log-write").start();
    }

    public void flush() {
        String token = GatewayPrefs.getToken(appCtx);
        if (token == null || token.isEmpty()) return;
        new Thread(() -> {
            try {
                List<LogEntry> pending = dao.getPending();
                if (pending.isEmpty()) return;
                JSONArray entries = new JSONArray();
                List<String> ids = new ArrayList<>();
                for (LogEntry e : pending) {
                    JSONObject o = new JSONObject();
                    o.put("level", e.level);
                    o.put("event_type", e.eventType);
                    o.put("message", e.message);
                    o.put("phone", e.phone);
                    o.put("queue_id", e.queueId);
                    o.put("device_id", e.deviceId);
                    o.put("created_at", e.createdAt);
                    entries.put(o);
                    ids.add(e.id);
                }
                JSONObject body = new JSONObject();
                body.put("entries", entries);
                SmsApiClient.postGatewayLogsBatch(appCtx, body.toString(), new SmsApiClient.StringCallback() {
                    @Override
                    public void onSuccess(String responseBody) {
                        try {
                            dao.markSynced(ids);
                            String before = Instant.now().minusSeconds(48L * 3600L).toString();
                            dao.deleteOldSynced(before);
                        } catch (Exception ignored) {
                        }
                    }

                    @Override
                    public void onFailure(String message) {
                        // Silent by design
                    }
                });
            } catch (Exception ignored) {
            }
        }, "remote-log-flush").start();
    }
}

