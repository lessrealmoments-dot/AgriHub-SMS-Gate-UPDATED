package com.agrism.gateway;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.Build;

import java.util.Map;
import java.util.Set;

public final class GatewayPrefs {
    // Required by spec
    public static final String KEY_EMAIL = "login_email";
    public static final String KEY_PASSWORD = "login_password";
    // Backward-compat for older installs
    public static final String KEY_EMAIL_LEGACY = "email";
    public static final String KEY_PASSWORD_LEGACY = "password";
    public static final String KEY_AUTH_TOKEN = "auth_token";
    public static final String KEY_ORG_ID = "org_id";
    /** After at least one successful server API call; controls main tab order (Settings-first vs Conversations-first). */
    public static final String KEY_MAIN_TABS_SERVER_SYNCED = "main_tabs_server_synced";

    /**
     * Dual server config:
     * - required preference key: {@code base_url}
     * - keep legacy preference key {@code server_url} for backward compatibility.
     */
    public static final String KEY_BASE_URL = "base_url";
    public static final String KEY_SERVER_URL_LEGACY = "server_url";

    public static final String SERVER_LIVE = "https://agri-books.com";
    public static final String SERVER_PREVIEW = "https://sms-sync-debug.preview.emergentagent.com";

    /** Used to request IGNORE_BATTERY_OPTIMIZATIONS only once (dedicated store phone flow). */
    public static final String KEY_BATTERY_OPT_PROMPTED = "battery_opt_prompted";

    private static final String PREFS = "agrisms_gateway";

    private GatewayPrefs() {
    }

    /**
     * Device-protected storage (API 24+) so token and URL are readable after reboot
     * before the user unlocks the device (Direct Boot) — required for default SMS + gateway.
     */
    public static SharedPreferences prefs(Context ctx) {
        Context app = ctx.getApplicationContext();
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            return app.createDeviceProtectedStorageContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        }
        return app.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    /**
     * One-time copy from credential-encrypted prefs to device-encrypted prefs (existing installs).
     */
    public static void migrateCredentialStorageToDeviceProtected(Context ctx) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.N) {
            return;
        }
        try {
            Context app = ctx.getApplicationContext();
            SharedPreferences cePrefs = app.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
            SharedPreferences dePrefs = app.createDeviceProtectedStorageContext()
                    .getSharedPreferences(PREFS, Context.MODE_PRIVATE);
            if (!dePrefs.getAll().isEmpty()) {
                return;
            }
            if (cePrefs.getAll().isEmpty()) {
                return;
            }
            SharedPreferences.Editor ed = dePrefs.edit();
            for (Map.Entry<String, ?> e : cePrefs.getAll().entrySet()) {
                String k = e.getKey();
                Object v = e.getValue();
                if (v instanceof String) {
                    ed.putString(k, (String) v);
                } else if (v instanceof Boolean) {
                    ed.putBoolean(k, (Boolean) v);
                } else if (v instanceof Integer) {
                    ed.putInt(k, (Integer) v);
                } else if (v instanceof Long) {
                    ed.putLong(k, (Long) v);
                } else if (v instanceof Float) {
                    ed.putFloat(k, (Float) v);
                } else if (v instanceof Set) {
                    @SuppressWarnings("unchecked")
                    Set<String> set = (Set<String>) v;
                    ed.putStringSet(k, set);
                }
            }
            ed.apply();
            cePrefs.edit().clear().apply();
        } catch (Exception ignored) {
        }
    }

    public static String getServerUrl(Context ctx) {
        return getBaseUrl(ctx);
    }

    public static void setServerUrl(Context ctx, String url) {
        setBaseUrl(ctx, url);
    }

    public static String getBaseUrl(Context ctx) {
        SharedPreferences p = prefs(ctx);
        String base = p.getString(KEY_BASE_URL, "").trim();
        if (base.isEmpty()) {
            // Backward compat: migrate legacy server_url (if present) or default to SERVER_LIVE.
            String legacy = p.getString(KEY_SERVER_URL_LEGACY, "").trim();
            if (!legacy.isEmpty()) {
                base = legacy;
            } else {
                base = SERVER_LIVE;
            }
            p.edit().putString(KEY_BASE_URL, trimTrailingSlash(base)).apply();
        }
        return trimTrailingSlash(base);
    }

    public static void setBaseUrl(Context ctx, String url) {
        String v = trimTrailingSlash(url);
        SharedPreferences p = prefs(ctx);
        p.edit().putString(KEY_BASE_URL, v).apply();
        // Keep legacy key in sync so older parts (or devices with older installs) keep working.
        p.edit().putString(KEY_SERVER_URL_LEGACY, v).apply();
    }

    public static String getEmail(Context ctx) {
        SharedPreferences p = prefs(ctx);
        String v = p.getString(KEY_EMAIL, "");
        if (v != null && !v.trim().isEmpty()) return v;
        String legacy = p.getString(KEY_EMAIL_LEGACY, "");
        return legacy != null ? legacy : "";
    }

    public static String getPassword(Context ctx) {
        SharedPreferences p = prefs(ctx);
        String v = p.getString(KEY_PASSWORD, "");
        if (v != null && !v.trim().isEmpty()) return v;
        String legacy = p.getString(KEY_PASSWORD_LEGACY, "");
        return legacy != null ? legacy : "";
    }

    public static String getToken(Context ctx) {
        return prefs(ctx).getString(KEY_AUTH_TOKEN, "");
    }

    public static void saveCredentials(Context ctx, String serverUrl, String email, String password,
                                       String token, String orgId) {
        prefs(ctx).edit()
                .putString(KEY_BASE_URL, trimTrailingSlash(serverUrl))
                .putString(KEY_SERVER_URL_LEGACY, trimTrailingSlash(serverUrl))
                .putString(KEY_EMAIL, email != null ? email : "")
                .putString(KEY_PASSWORD, password != null ? password : "")
                .putString(KEY_EMAIL_LEGACY, email != null ? email : "")
                .putString(KEY_PASSWORD_LEGACY, password != null ? password : "")
                .putString(KEY_AUTH_TOKEN, token != null ? token : "")
                .putString(KEY_ORG_ID, orgId != null ? orgId : "")
                .apply();
    }

    public static void setToken(Context ctx, String token) {
        prefs(ctx).edit().putString(KEY_AUTH_TOKEN, token != null ? token : "").apply();
    }

    public static void clearSession(Context ctx) {
        prefs(ctx).edit()
                .remove(KEY_AUTH_TOKEN)
                .remove(KEY_ORG_ID)
                .apply();
    }

    /** Clears auth token and stored credentials; keeps server URL. */
    public static void logout(Context ctx) {
        prefs(ctx).edit()
                .remove(KEY_AUTH_TOKEN)
                .remove(KEY_ORG_ID)
                .remove(KEY_EMAIL)
                .remove(KEY_PASSWORD)
                .remove(KEY_EMAIL_LEGACY)
                .remove(KEY_PASSWORD_LEGACY)
                .putBoolean(KEY_MAIN_TABS_SERVER_SYNCED, false)
                .apply();
    }

    public static String getServerName(Context ctx) {
        String base = getBaseUrl(ctx);
        if (base.equalsIgnoreCase(SERVER_LIVE)) return "Live";
        if (base.equalsIgnoreCase(SERVER_PREVIEW)) return "Preview";
        return "Custom";
    }

    public static void clearAll(Context ctx) {
        prefs(ctx).edit().clear().apply();
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            try {
                Context app = ctx.getApplicationContext();
                app.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().clear().apply();
            } catch (Exception ignored) {
            }
        }
    }

    public static boolean hasCredentials(Context ctx) {
        String url = getServerUrl(ctx);
        String email = getEmail(ctx);
        String pass = getPassword(ctx);
        return !url.isEmpty() && !email.isEmpty() && !pass.isEmpty();
    }

    public static boolean isMainTabsServerSynced(Context ctx) {
        return prefs(ctx).getBoolean(KEY_MAIN_TABS_SERVER_SYNCED, false);
    }

    public static void setMainTabsServerSynced(Context ctx, boolean synced) {
        prefs(ctx).edit().putBoolean(KEY_MAIN_TABS_SERVER_SYNCED, synced).apply();
    }

    public static boolean isBatteryOptPrompted(Context ctx) {
        return prefs(ctx).getBoolean(KEY_BATTERY_OPT_PROMPTED, false);
    }

    public static void setBatteryOptPrompted(Context ctx, boolean prompted) {
        prefs(ctx).edit().putBoolean(KEY_BATTERY_OPT_PROMPTED, prompted).apply();
    }

    private static String trimTrailingSlash(String url) {
        if (url == null || url.isEmpty()) return "";
        String u = url.trim();
        while (u.endsWith("/")) {
            u = u.substring(0, u.length() - 1);
        }
        return u;
    }
}
