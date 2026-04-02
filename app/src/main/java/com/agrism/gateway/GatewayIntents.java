package com.agrism.gateway;

import android.content.Context;
import android.content.Intent;

public final class GatewayIntents {
    public static final String ACTION_REFRESH_CONVERSATIONS = "com.agrism.gateway.REFRESH_CONVERSATIONS";
    public static final String ACTION_MAIN_TABS_SYNCED = "com.agrism.gateway.MAIN_TABS_SYNCED";

    private GatewayIntents() {
    }

    /** Marks server as reachable; first call sends {@link #ACTION_MAIN_TABS_SYNCED} so MainActivity can reorder tabs. */
    public static void markMainTabsServerSynced(Context ctx) {
        try {
            Context app = ctx.getApplicationContext();
            if (GatewayPrefs.isMainTabsServerSynced(app)) {
                return;
            }
            GatewayPrefs.setMainTabsServerSynced(app, true);
            Intent i = new Intent(ACTION_MAIN_TABS_SYNCED);
            i.setPackage(app.getPackageName());
            app.sendBroadcast(i);
        } catch (Exception ignored) {
        }
    }
}
