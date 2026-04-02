package com.agrism.gateway;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

/**
 * Receives {@link android.provider.Telephony.Sms.Intents#SMS_DELIVER_ACTION} — only sent when this
 * app is the default SMS app.
 */
public class SmsDeliverReceiver extends BroadcastReceiver {
    @Override
    public void onReceive(Context context, Intent intent) {
        SmsInbound.handle(context, intent);
    }
}
