package com.agrism.gateway;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.AlarmManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.os.Build;
import android.os.BatteryManager;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.SystemClock;
import android.telephony.SmsManager;

import androidx.annotation.Nullable;
import androidx.core.app.NotificationCompat;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

public class SmsGatewayService extends Service {
    public static final int NOTIFICATION_ID = 42001;
    public static final String CHANNEL_ID = "sms_gateway_fg_v2";
    private static final int NOTIFICATION_ID_LOGIN_FAILED = 42002;
    private static final String CHANNEL_ID_LOGIN_FAILED = "sms_gateway_login_failed";
    private static final int NOTIFICATION_ID_NOT_DEFAULT = 42003;
    private static final String CHANNEL_ID_NOT_DEFAULT = "sms_gateway_not_default";

    private static final Handler RETRY_HANDLER = new Handler(Looper.getMainLooper());
    private static volatile boolean loginRetryScheduled = false;

    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static final long POLL_CHARGING_MS = 15_000L;
    private static final long POLL_ON_BATTERY_MS = 60_000L;
    private static final int MAX_LOG = 400;

    public static final String ACTION_POLL_TICK = "com.agrism.gateway.ACTION_POLL_TICK";
    private static final int POLL_ALARM_REQUEST_CODE = 7007;
    private final AtomicBoolean pollInFlight = new AtomicBoolean(false);

    public static final AtomicInteger sentCount = new AtomicInteger(0);
    public static final AtomicInteger failedCount = new AtomicInteger(0);
    public static final AtomicBoolean isServiceRunning = new AtomicBoolean(false);
    public static volatile int pendingCount = 0;
    public static volatile String lastCheck = "-";
    private static final CopyOnWriteArrayList<String> logLines = new CopyOnWriteArrayList<>();
    private static volatile LocalMessageDatabase localDb;
    private static volatile SyncEngine syncEngine;
    private static volatile RemoteLogger remoteLogger;

    private SentSmsObserver sentSmsObserver;
    private AlarmManager alarmManager;

    public static LocalMessageDatabase getLocalDb() {
        return localDb;
    }

    public static void triggerSyncNow() {
        try {
            if (syncEngine != null) syncEngine.syncAll();
        } catch (Exception ignored) {
        }
    }

    public static void addLogLine(String line) {
        try {
            String ts = new SimpleDateFormat("HH:mm:ss", Locale.US).format(new Date());
            logLines.add(ts + " " + line);
            while (logLines.size() > MAX_LOG) {
                logLines.remove(0);
            }
            RemoteLogger rl = remoteLogger;
            if (rl != null) {
                rl.captureLegacyLog(line);
            }
        } catch (Exception ignored) {
        }
    }

    public static RemoteLogger getRemoteLogger() {
        return remoteLogger;
    }

    public static String getLogText() {
        try {
            StringBuilder sb = new StringBuilder();
            for (String s : logLines) {
                sb.append(s).append('\n');
            }
            return sb.toString().trim();
        } catch (Exception e) {
            return "";
        }
    }

    public static void start(Context ctx) {
        Intent i = new Intent(ctx, SmsGatewayService.class);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            ctx.startForegroundService(i);
        } else {
            ctx.startService(i);
        }
    }

    public static void stop(Context ctx) {
        ctx.stopService(new Intent(ctx, SmsGatewayService.class));
    }

    @Override
    public void onCreate() {
        super.onCreate();
        createChannel();
        alarmManager = (AlarmManager) getSystemService(ALARM_SERVICE);
        localDb = LocalMessageDatabase.getInstance(this);
        remoteLogger = RemoteLogger.getInstance(this, localDb);
        try {
            sentSmsObserver = new SentSmsObserver(this);
            sentSmsObserver.start();
        } catch (Exception e) {
            addLogLine("SentSmsObserver start error: " + (e.getMessage() != null ? e.getMessage() : ""));
        }
        syncEngine = new SyncEngine(this, localDb, sentSmsObserver);
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        try {
            isServiceRunning.set(true);
            startForegroundWithType();
            if (!SmsRoleHelper.isDefaultSmsApp(this)) {
                addLogLine("Not default SMS app — set AgriSMS as default to receive replies");
                showNotDefaultNotification();
            } else {
                clearNotDefaultNotification();
            }
            String action = intent != null ? intent.getAction() : null;
            if (ACTION_POLL_TICK.equals(action)) {
                pollTick();
                schedulePoll();
                return START_STICKY;
            }
            loginAndStartIfNeeded();
            pollTick();
            schedulePoll();
        } catch (Exception e) {
            addLogLine("Start error: " + e.getMessage());
        }
        return START_STICKY;
    }

    private void startForegroundWithType() {
        Notification n = buildNotification("Gateway running", "Syncing SMS queue…");
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            int type = Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE
                    ? ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
                    : ServiceInfo.FOREGROUND_SERVICE_TYPE_NONE;
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                startForeground(NOTIFICATION_ID, n, type);
            } else {
                startForeground(NOTIFICATION_ID, n);
            }
        } else {
            startForeground(NOTIFICATION_ID, n);
        }
    }

    private void createChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            NotificationChannel ch = new NotificationChannel(
                    CHANNEL_ID,
                    getString(R.string.notification_channel_gateway),
                    NotificationManager.IMPORTANCE_LOW);
            ch.setLockscreenVisibility(Notification.VISIBILITY_SECRET);
            NotificationManager nm = getSystemService(NotificationManager.class);
            if (nm != null) nm.createNotificationChannel(ch);
        }
    }

    private Notification buildNotification(String title, String text) {
        Intent open = new Intent(this, MainActivity.class);
        PendingIntent pi = PendingIntent.getActivity(
                this, 0, open, PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        return new NotificationCompat.Builder(this, CHANNEL_ID)
                .setContentTitle(title)
                .setContentText(text)
                .setSmallIcon(android.R.drawable.ic_dialog_email)
                .setContentIntent(pi)
                .setOngoing(true)
                .build();
    }

    private void loginAndStartIfNeeded() {
        try {
            String token = GatewayPrefs.getToken(this);
            if (!token.isEmpty()) {
                addLogLine("Loaded session token");
                updateNotification("Gateway running", "Logged in");
                return;
            }
            if (GatewayPrefs.hasCredentials(this)) {
                addLogLine("No token; attempting auto-login…");
                loginAndStart();
            } else {
                addLogLine("No saved credentials; open app to log in");
            }
        } catch (Exception e) {
            addLogLine("loginAndStartIfNeeded: " + e.getMessage());
        }
    }

    private void loginAndStart() {
        String url = GatewayPrefs.getServerUrl(this);
        String email = GatewayPrefs.getEmail(this);
        String pass = GatewayPrefs.getPassword(this);
        SmsApiClient.login(this, url, email, pass, new SmsApiClient.LoginCallback() {
            @Override
            public void onSuccess(String token, @Nullable String orgId) {
                GatewayPrefs.saveCredentials(SmsGatewayService.this, url, email, pass, token,
                        orgId != null ? orgId : "");
                MAIN.post(() -> {
                    addLogLine("Auto-login successful");
                    updateNotification("Gateway running", "Logged in");
                });
            }

            @Override
            public void onFailure(String message) {
                MAIN.post(() -> addLogLine("Auto-login failed: " + message));
                onLoginFailedAndScheduleRetry(SmsGatewayService.this, message);
            }
        });
    }

    public static void onLoginFailedAndScheduleRetry(Context ctx, String reason) {
        try {
            if (loginRetryScheduled) return;
            loginRetryScheduled = true;
            showLoginFailedNotification(ctx, reason);
            RETRY_HANDLER.postDelayed(() -> {
                loginRetryScheduled = false;
                SmsGatewayService.start(ctx.getApplicationContext());
            }, 60_000L);
        } catch (Exception ignored) {
        }
    }

    private static void showLoginFailedNotification(Context ctx, String reason) {
        try {
            NotificationManager nm = ctx.getSystemService(NotificationManager.class);
            if (nm != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                NotificationChannel ch = new NotificationChannel(
                        CHANNEL_ID_LOGIN_FAILED,
                        "Gateway authentication",
                        NotificationManager.IMPORTANCE_HIGH);
                nm.createNotificationChannel(ch);
            }
            Notification n = new NotificationCompat.Builder(ctx, CHANNEL_ID_LOGIN_FAILED)
                    .setContentTitle("AgriSMS Gateway authentication failed")
                    .setContentText(reason != null ? reason : "Login failed")
                    .setSmallIcon(android.R.drawable.ic_dialog_alert)
                    .setAutoCancel(true)
                    .build();
            if (nm != null) nm.notify(NOTIFICATION_ID_LOGIN_FAILED, n);
        } catch (Exception ignored) {
        }
    }

    private void showNotDefaultNotification() {
        try {
            NotificationManager nm = getSystemService(NotificationManager.class);
            if (nm != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                NotificationChannel ch = new NotificationChannel(
                        CHANNEL_ID_NOT_DEFAULT,
                        "Gateway setup",
                        NotificationManager.IMPORTANCE_HIGH);
                nm.createNotificationChannel(ch);
            }
            Intent open = new Intent(this, MainActivity.class);
            PendingIntent pi = PendingIntent.getActivity(
                    this, 30303, open, PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
            Notification n = new NotificationCompat.Builder(this, CHANNEL_ID_NOT_DEFAULT)
                    .setContentTitle("AgriSMS is not the default SMS app")
                    .setContentText("Incoming customer replies won't be received. Tap to fix.")
                    .setSmallIcon(android.R.drawable.ic_dialog_alert)
                    .setContentIntent(pi)
                    .setOngoing(true)
                    .setAutoCancel(false)
                    .build();
            if (nm != null) nm.notify(NOTIFICATION_ID_NOT_DEFAULT, n);
        } catch (Exception ignored) {
        }
    }

    private void clearNotDefaultNotification() {
        try {
            NotificationManager nm = getSystemService(NotificationManager.class);
            if (nm != null) nm.cancel(NOTIFICATION_ID_NOT_DEFAULT);
        } catch (Exception ignored) {
        }
    }

    private void schedulePoll() {
        try {
            if (alarmManager == null) return;
            long delayMs = getNextPollDelayMs();
            long triggerAtElapsed = SystemClock.elapsedRealtime() + delayMs;

            PendingIntent pi = buildPollPendingIntent();

            boolean charging = isCharging();
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M && !charging) {
                alarmManager.setExactAndAllowWhileIdle(
                        AlarmManager.ELAPSED_REALTIME_WAKEUP,
                        triggerAtElapsed,
                        pi);
            } else {
                alarmManager.setExact(
                        AlarmManager.ELAPSED_REALTIME_WAKEUP,
                        triggerAtElapsed,
                        pi);
            }
        } catch (Exception e) {
            addLogLine("schedulePoll: " + e.getMessage());
        }
    }

    private PendingIntent buildPollPendingIntent() {
        Intent i = new Intent(this, PollAlarmReceiver.class);
        return PendingIntent.getBroadcast(
                this,
                POLL_ALARM_REQUEST_CODE,
                i,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
    }

    private boolean isCharging() {
        try {
            BatteryManager bm = (BatteryManager) getSystemService(BATTERY_SERVICE);
            if (bm == null) return false;
            int status = bm.getIntProperty(BatteryManager.BATTERY_PROPERTY_STATUS);
            return status == BatteryManager.BATTERY_STATUS_CHARGING
                    || status == BatteryManager.BATTERY_STATUS_FULL;
        } catch (Exception ignored) {
            return false;
        }
    }

    private void pollTick() {
        try {
            if (!pollInFlight.compareAndSet(false, true)) {
                return;
            }

            lastCheck = new SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(new Date());
            String tok = GatewayPrefs.getToken(this);

            if (tok.isEmpty() && GatewayPrefs.hasCredentials(this)) {
                loginAndStart();
                pollInFlight.set(false);
                return;
            }
            if (tok.isEmpty()) {
                addLogLine("Poll skipped: not authenticated");
                pollInFlight.set(false);
                return;
            }
            if (syncEngine != null) {
                syncEngine.syncAll();
            }
            pollInFlight.set(false);
        } catch (Exception e) {
            MAIN.post(() -> addLogLine("Poll error: " + e.getMessage()));
            pollInFlight.set(false);
        }
    }

    private long getNextPollDelayMs() {
        try {
            BatteryManager bm = (BatteryManager) getSystemService(BATTERY_SERVICE);
            if (bm != null) {
                int status = bm.getIntProperty(BatteryManager.BATTERY_PROPERTY_STATUS);
                if (status == BatteryManager.BATTERY_STATUS_CHARGING
                        || status == BatteryManager.BATTERY_STATUS_FULL) {
                    return POLL_CHARGING_MS;
                }
            }
        } catch (Exception ignored) {
        }
        return POLL_ON_BATTERY_MS;
    }

    private void reportFailed(String id, String err) {
        try {
            failedCount.incrementAndGet();
            MAIN.post(() -> addLogLine("Failed queue " + id + ": " + err));
            SmsApiClient.markFailed(this, id, err, new SmsApiClient.StringCallback() {
                @Override
                public void onSuccess(String body) {
                }

                @Override
                public void onFailure(String message) {
                    MAIN.post(() -> addLogLine("mark-failed API: " + message));
                }
            });
        } catch (Exception e) {
            MAIN.post(() -> addLogLine("reportFailed: " + e.getMessage()));
        }
    }

    @Nullable
    private SmsManager getSmsManager() {
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                SmsManager sm = getSystemService(SmsManager.class);
                if (sm != null) return sm;
            }
            return SmsManager.getDefault();
        } catch (Exception e) {
            return SmsManager.getDefault();
        }
    }

    private void updateNotification(String title, String text) {
        try {
            NotificationManager nm = getSystemService(NotificationManager.class);
            if (nm != null) {
                nm.notify(NOTIFICATION_ID, buildNotification(title, text));
            }
        } catch (Exception ignored) {
        }
    }

    @Override
    public void onDestroy() {
        addLogLine("SmsGatewayService: onDestroy()");
        isServiceRunning.set(false);
        try {
            clearNotDefaultNotification();
            if (alarmManager != null) {
                alarmManager.cancel(buildPollPendingIntent());
            }
            if (sentSmsObserver != null) {
                sentSmsObserver.stop("SmsGatewayService.onDestroy");
            }
        } catch (Exception ignored) {
        }
        super.onDestroy();
    }

    @Nullable
    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }
}
