package com.agrism.gateway;

import android.app.Application;
import android.content.Context;

public class GatewayApplication extends Application {
    @Override
    protected void attachBaseContext(Context base) {
        super.attachBaseContext(base);
        GatewayPrefs.migrateCredentialStorageToDeviceProtected(base);
    }
}
