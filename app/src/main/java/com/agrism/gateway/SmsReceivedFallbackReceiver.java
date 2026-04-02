package com.agrism.gateway;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

/**
 * Fallback for {@link android.provider.Telephony.Sms.Intents#SMS_RECEIVED_ACTION}. On many devices
 * only the default SMS app receives inbound SMS; when this app is default, {@link SmsDeliverReceiver}
 * handles delivery and we skip duplicates here.
 */
public class SmsReceivedFallbackReceiver extends BroadcastReceiver {
    @Override
    public void onReceive(Context context, Intent intent) {
        SmsInbound.handle(context, intent);
    }
}
