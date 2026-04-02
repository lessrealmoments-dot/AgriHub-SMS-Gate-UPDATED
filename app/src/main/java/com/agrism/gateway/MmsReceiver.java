package com.agrism.gateway;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

public class MmsReceiver extends BroadcastReceiver {
    @Override
    public void onReceive(Context context, Intent intent) {
        try {
            // Default SMS app component; MMS delivery can be extended to sync as needed.
        } catch (Exception ignored) {
        }
    }
}
