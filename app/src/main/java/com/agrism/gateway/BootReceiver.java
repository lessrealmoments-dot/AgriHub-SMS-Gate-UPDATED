package com.agrism.gateway;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.os.Build;
import android.text.TextUtils;

public class BootReceiver extends BroadcastReceiver {
    @Override
    public void onReceive(Context context, Intent intent) {
        try {
            if (intent == null || intent.getAction() == null) return;
            String action = intent.getAction();
            if (!Intent.ACTION_BOOT_COMPLETED.equals(action)
                    && !Intent.ACTION_LOCKED_BOOT_COMPLETED.equals(action)) {
                return;
            }
            String token = GatewayPrefs.getToken(context);
            boolean hasCreds = GatewayPrefs.hasCredentials(context);
            if (TextUtils.isEmpty(token) && !hasCreds) return;
            Context app = context.getApplicationContext();
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                app.startForegroundService(new Intent(app, SmsGatewayService.class));
            } else {
                app.startService(new Intent(app, SmsGatewayService.class));
            }
        } catch (Exception ignored) {
        }
    }
}
