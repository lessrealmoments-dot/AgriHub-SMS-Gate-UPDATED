package com.agrism.gateway;

import android.app.Service;
import android.content.Intent;
import android.net.Uri;
import android.os.IBinder;
import android.telephony.SmsManager;

import androidx.annotation.Nullable;

public class HeadlessSmsSendService extends Service {
    @Override
    public int onStartCommand(Intent intent, int flags, final int startId) {
        try {
            if (intent != null) {
                new Thread(() -> {
                    try {
                        handle(intent);
                    } finally {
                        stopSelf(startId);
                    }
                }, "headless-sms").start();
            } else {
                stopSelf(startId);
            }
        } catch (Exception e) {
            stopSelf(startId);
        }
        return START_NOT_STICKY;
    }

    private void handle(Intent intent) {
        try {
            Uri uri = intent.getData();
            String phone = extractPhone(uri);
            String body = intent.getStringExtra(Intent.EXTRA_TEXT);
            if (body == null) body = intent.getStringExtra("android.intent.extra.TEXT");
            if (phone == null || phone.isEmpty() || body == null || body.isEmpty()) return;

            SmsManager sm = getSmsManager();
            if (sm == null) return;
            java.util.ArrayList<String> parts = sm.divideMessage(body);
            if (parts.size() > 1) {
                sm.sendMultipartTextMessage(phone, null, parts, null, null);
            } else {
                sm.sendTextMessage(phone, null, body, null, null);
            }
        } catch (Exception e) {
            SmsGatewayService.addLogLine("HeadlessSmsSend: " + e.getMessage());
        }
    }

    @Nullable
    private SmsManager getSmsManager() {
        try {
            if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.S) {
                SmsManager sm = getSystemService(SmsManager.class);
                if (sm != null) return sm;
            }
            return SmsManager.getDefault();
        } catch (Exception e) {
            return SmsManager.getDefault();
        }
    }

    @Nullable
    private static String extractPhone(Uri uri) {
        if (uri == null) return null;
        String ssp = uri.getSchemeSpecificPart();
        if (ssp == null) return null;
        int q = ssp.indexOf('?');
        if (q >= 0) ssp = ssp.substring(0, q);
        return ssp;
    }

    @Nullable
    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }
}
