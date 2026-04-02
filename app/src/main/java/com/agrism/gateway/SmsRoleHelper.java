package com.agrism.gateway;

import android.app.role.RoleManager;
import android.content.Context;
import android.content.Intent;
import android.os.Build;
import android.provider.Telephony;

import androidx.annotation.Nullable;

/**
 * Incoming {@code SMS_DELIVER} is only delivered to the user's default SMS app.
 * Use {@link #buildRequestDefaultSmsIntent(Context)} so the user can grant that role to this app.
 */
public final class SmsRoleHelper {
    private SmsRoleHelper() {
    }

    public static boolean isDefaultSmsApp(Context ctx) {
        try {
            Context app = ctx.getApplicationContext();
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                RoleManager rm = app.getSystemService(RoleManager.class);
                if (rm != null) {
                    return rm.isRoleHeld(RoleManager.ROLE_SMS);
                }
            }
            String pkg = Telephony.Sms.getDefaultSmsPackage(app);
            return pkg != null && pkg.equals(app.getPackageName());
        } catch (Exception e) {
            return false;
        }
    }

    @Nullable
    public static Intent buildRequestDefaultSmsIntent(Context ctx) {
        try {
            Context app = ctx.getApplicationContext();
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                RoleManager rm = app.getSystemService(RoleManager.class);
                if (rm != null && rm.isRoleAvailable(RoleManager.ROLE_SMS)) {
                    return rm.createRequestRoleIntent(RoleManager.ROLE_SMS);
                }
            }
            Intent i = new Intent(Telephony.Sms.Intents.ACTION_CHANGE_DEFAULT);
            i.putExtra(Telephony.Sms.Intents.EXTRA_PACKAGE_NAME, app.getPackageName());
            return i;
        } catch (Exception e) {
            return null;
        }
    }
}
