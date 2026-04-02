package com.agrism.gateway;

import android.content.Context;
import android.net.Uri;

import androidx.annotation.Nullable;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.IOException;
import java.io.UnsupportedEncodingException;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;

import okhttp3.Call;
import okhttp3.Callback;
import okhttp3.MediaType;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.RequestBody;
import okhttp3.Response;
import okhttp3.ResponseBody;

/**
 * Async OkHttp client with 401 re-login using saved email/password.
 */
public final class SmsApiClient {
    public static final MediaType JSON = MediaType.parse("application/json; charset=utf-8");

    private static final OkHttpClient CLIENT = new OkHttpClient.Builder()
            .retryOnConnectionFailure(true)
            .build();

    private static final AtomicBoolean reloginInFlight = new AtomicBoolean(false);

    private SmsApiClient() {
    }

    public static String encodePhoneForPath(String phone) {
        if (phone == null) return "";
        try {
            return URLEncoder.encode(phone, StandardCharsets.UTF_8.name());
        } catch (UnsupportedEncodingException e) {
            return phone;
        }
    }

    public interface StringCallback {
        void onSuccess(String body);

        void onFailure(String message);
    }

    public interface LoginCallback {
        void onSuccess(String token, @Nullable String orgId);

        void onFailure(String message);
    }


    public static void login(Context appCtx, String serverUrl, String email, String password,
                           LoginCallback cb) {
        try {
            JSONObject body = new JSONObject();
            body.put("email", email);
            body.put("password", password);
            Request req = new Request.Builder()
                    .url(serverUrl + "/api/auth/login")
                    .post(RequestBody.create(body.toString(), JSON))
                    .build();
            CLIENT.newCall(req).enqueue(new Callback() {
                @Override
                public void onFailure(Call call, IOException e) {
                    cb.onFailure(e.getMessage() != null ? e.getMessage() : "Network error");
                }

                @Override
                public void onResponse(Call call, Response response) {
                    try (Response resp = response) {
                        String b = bodyString(resp);
                        if (!resp.isSuccessful()) {
                            cb.onFailure("Login failed: " + resp.code());
                            return;
                        }
                        JSONObject o = new JSONObject(b);
                        String token = o.optString("token", "");
                        if (token.isEmpty()) {
                            cb.onFailure("No token in response");
                            return;
                        }
                        String orgId = o.has("org_id") ? o.optString("org_id", null) : null;
                        cb.onSuccess(token, orgId);
                    } catch (Exception e) {
                        cb.onFailure(e.getMessage() != null ? e.getMessage() : "Parse error");
                    }
                }
            });
        } catch (Exception e) {
            cb.onFailure(e.getMessage() != null ? e.getMessage() : "Error");
        }
    }

    private static void authorizedGet(Context ctx, String path, StringCallback cb) {
        authorizedRequest(ctx, new Request.Builder()
                .url(GatewayPrefs.getServerUrl(ctx) + path)
                .get()
                .build(), true, cb);
    }

    private static void authorizedPostJson(Context ctx, String path, String json, StringCallback cb) {
        authorizedRequest(ctx, new Request.Builder()
                .url(GatewayPrefs.getServerUrl(ctx) + path)
                .post(RequestBody.create(json, JSON))
                .build(), true, cb);
    }

    private static void authorizedPatchJson(Context ctx, String path, String json, StringCallback cb) {
        authorizedRequest(ctx, new Request.Builder()
                .url(GatewayPrefs.getServerUrl(ctx) + path)
                .patch(RequestBody.create(json, JSON))
                .build(), true, cb);
    }

    private static void authorizedRequest(Context appCtx, Request request, boolean allowRetry,
                                          StringCallback cb) {
        String token = GatewayPrefs.getToken(appCtx);
        Request authed = request.newBuilder()
                .header("Authorization", "Bearer " + token)
                .build();
        CLIENT.newCall(authed).enqueue(new Callback() {
            @Override
            public void onFailure(Call call, IOException e) {
                cb.onFailure(e.getMessage() != null ? e.getMessage() : "Server offline");
            }

            @Override
            public void onResponse(Call call, Response response) {
                try (Response resp = response) {
                    if (resp.code() == 401 && allowRetry) {
                        tryRelogin(appCtx, () -> authorizedRequest(appCtx, request, false, cb));
                        return;
                    }
                    String b = bodyString(resp);
                    if (!resp.isSuccessful()) {
                        cb.onFailure("HTTP " + resp.code() + ": " + truncate(b));
                        return;
                    }
                    cb.onSuccess(b);
                } catch (Exception e) {
                    cb.onFailure(e.getMessage() != null ? e.getMessage() : "Error");
                }
            }
        });
    }

    private static void tryRelogin(Context appCtx, Runnable retry) {
        if (!GatewayPrefs.hasCredentials(appCtx)) {
            SmsGatewayService.addLogLine("401: cannot re-login (missing saved credentials)");
            return;
        }
        if (!reloginInFlight.compareAndSet(false, true)) {
            return;
        }
        String url = GatewayPrefs.getServerUrl(appCtx);
        String email = GatewayPrefs.getEmail(appCtx);
        String pass = GatewayPrefs.getPassword(appCtx);
        login(appCtx, url, email, pass, new LoginCallback() {
            @Override
            public void onSuccess(String token, @Nullable String orgId) {
                GatewayPrefs.saveCredentials(appCtx, url, email, pass, token,
                        orgId != null ? orgId : "");
                reloginInFlight.set(false);
                SmsGatewayService.addLogLine("Session refreshed (re-login ok)");
                retry.run();
            }

            @Override
            public void onFailure(String message) {
                reloginInFlight.set(false);
                SmsGatewayService.addLogLine("Re-login failed: " + message);
                SmsGatewayService.onLoginFailedAndScheduleRetry(appCtx, message);
            }
        });
    }

    private static String bodyString(Response resp) throws IOException {
        ResponseBody rb = resp.body();
        if (rb == null) return "";
        return new String(rb.bytes(), StandardCharsets.UTF_8);
    }

    private static String truncate(String s) {
        if (s == null) return "";
        return s.length() > 200 ? s.substring(0, 200) + "…" : s;
    }

    public static void fetchPendingQueue(Context ctx, StringCallback cb) {
        authorizedGet(ctx, "/api/sms/queue/pending?limit=10", cb);
    }

    public static void markSent(Context ctx, String id, StringCallback cb) {
        String eid = Uri.encode(id, "/");
        authorizedPatchJson(ctx, "/api/sms/queue/" + eid + "/mark-sent", "{}", cb);
    }

    public static void markFailed(Context ctx, String id, String error, StringCallback cb) {
        try {
            JSONObject o = new JSONObject();
            o.put("error", error != null ? error : "unknown");
            String eid = Uri.encode(id, "/");
            authorizedPatchJson(ctx, "/api/sms/queue/" + eid + "/mark-failed", o.toString(), cb);
        } catch (JSONException e) {
            cb.onFailure(e.getMessage());
        }
    }

    public static void postInbox(Context ctx, String phone, String message, String isoTime,
                                 StringCallback cb) {
        try {
            String backend = PhoneNormalizer.normalizeForBackend(phone);
            String normalized = backend != null && !backend.isEmpty()
                    ? backend
                    : PhoneNormalizer.normalizeForUiKey(phone);
            JSONObject o = new JSONObject();
            o.put("phone", normalized);
            o.put("message", message);
            o.put("received_at", isoTime);
            authorizedPostJson(ctx, "/api/sms/inbox", o.toString(), cb);
        } catch (JSONException e) {
            cb.onFailure(e.getMessage());
        }
    }

    public static void postSentFromDevice(Context ctx,
                                           String phone,
                                           String message,
                                           String sentAtIso,
                                           StringCallback cb) {
        try {
            String backend = PhoneNormalizer.normalizeForBackend(phone);
            String normalized = backend != null && !backend.isEmpty()
                    ? backend
                    : PhoneNormalizer.normalizeForUiKey(phone);
            JSONObject o = new JSONObject();
            o.put("phone", normalized);
            o.put("message", message);
            if (sentAtIso != null && !sentAtIso.isEmpty()) {
                o.put("sent_at", sentAtIso);
            }
            authorizedPostJson(ctx, "/api/sms/sent-from-device", o.toString(), cb);
        } catch (JSONException e) {
            cb.onFailure(e.getMessage());
        }
    }

    public static void postGatewayLogsBatch(Context ctx, String jsonBody, StringCallback cb) {
        authorizedPostJson(ctx, "/api/sms/gateway/logs/batch", jsonBody, cb);
    }

    public static void fetchConversations(Context ctx, StringCallback cb) {
        authorizedGet(ctx, "/api/sms/conversations", cb);
    }

    public static void fetchConversationMessages(Context ctx, String encodedPhonePath,
                                                 StringCallback cb) {
        authorizedGet(ctx, "/api/sms/conversation/" + encodedPhonePath, cb);
    }

    public static void postManualSend(Context ctx, String phone, @Nullable String customerName,
                                      String message, @Nullable Long customerId,
                                      @Nullable Long branchId, StringCallback cb) {
        try {
            String backend = PhoneNormalizer.normalizeForBackend(phone);
            String normalized = backend != null && !backend.isEmpty()
                    ? backend
                    : PhoneNormalizer.normalizeForUiKey(phone);
            JSONObject o = new JSONObject();
            o.put("phone", normalized);
            o.put("message", message);
            if (customerName != null) o.put("customer_name", customerName);
            if (customerId != null) o.put("customer_id", customerId);
            if (branchId != null) o.put("branch_id", branchId);
            authorizedPostJson(ctx, "/api/sms/send", o.toString(), cb);
        } catch (JSONException e) {
            cb.onFailure(e.getMessage());
        }
    }

    private static String optNullString(JSONObject o, String key) {
        if (o == null || key == null) return null;
        if (!o.has(key) || o.isNull(key)) return null;
        String v = o.optString(key, null);
        if (v == null) return null;
        v = v.trim();
        return v.isEmpty() ? null : v;
    }

    public static List<QueueItem> parseQueueItems(String body) {
        if (body == null || body.isEmpty()) return Collections.emptyList();
        try {
            String t = body.trim();
            if (t.startsWith("[")) {
                return parseQueueArray(new JSONArray(t));
            }
            JSONObject o = new JSONObject(t);
            if (o.has("items")) return parseQueueArray(o.getJSONArray("items"));
            if (o.has("data")) return parseQueueArray(o.getJSONArray("data"));
            if (o.has("pending")) return parseQueueArray(o.getJSONArray("pending"));
            if (o.has("results")) return parseQueueArray(o.getJSONArray("results"));
        } catch (JSONException ignored) {
        }
        return Collections.emptyList();
    }

    private static List<QueueItem> parseQueueArray(JSONArray arr) throws JSONException {
        List<QueueItem> out = new ArrayList<>();
        for (int i = 0; i < arr.length(); i++) {
            JSONObject x = arr.getJSONObject(i);
            String id = "";
            if (x.has("id") && !x.isNull("id")) {
                id = String.valueOf(x.get("id"));
            } else if (x.has("queue_id") && !x.isNull("queue_id")) {
                id = String.valueOf(x.get("queue_id"));
            }
            if ("null".equalsIgnoreCase(id)) id = "";
            String phone = x.optString("phone", x.optString("to", ""));
            String msg = x.optString("message", x.optString("body", ""));
            if (!id.isEmpty() && !phone.isEmpty()) {
                out.add(new QueueItem(id, phone, msg));
            }
        }
        return out;
    }

    public static List<ConversationSummary> parseConversations(String body) {
        if (body == null || body.isEmpty()) return Collections.emptyList();
        try {
            String t = body.trim();
            JSONArray arr;
            if (t.startsWith("[")) {
                arr = new JSONArray(t);
            } else {
                JSONObject o = new JSONObject(t);
                if (o.has("data")) arr = o.getJSONArray("data");
                else if (o.has("conversations")) arr = o.getJSONArray("conversations");
                else if (o.has("items")) arr = o.getJSONArray("items");
                else return Collections.emptyList();
            }
            List<ConversationSummary> out = new ArrayList<>();
            for (int i = 0; i < arr.length(); i++) {
                JSONObject x = arr.getJSONObject(i);
                out.add(new ConversationSummary(
                        x.optString("phone", ""),
                        x.optString("customer_name", x.optString("name", "")),
                        x.optString("last_message", x.optString("preview", "")),
                        x.optString("last_time", x.optString("updated_at", "")),
                        x.optInt("unread_count", x.optInt("unread", 0))
                ));
            }
            return out;
        } catch (JSONException e) {
            return Collections.emptyList();
        }
    }

    public static List<ChatMessage> parseConversationMessages(String body) {
        if (body == null || body.isEmpty()) return Collections.emptyList();
        try {
            String t = body.trim();
            JSONArray arr;
            if (t.startsWith("[")) {
                arr = new JSONArray(t);
            } else {
                JSONObject o = new JSONObject(t);
                if (o.has("data")) arr = o.getJSONArray("data");
                else if (o.has("messages")) arr = o.getJSONArray("messages");
                else if (o.has("items")) arr = o.getJSONArray("items");
                else return Collections.emptyList();
            }
            List<ChatMessage> out = new ArrayList<>();
            for (int i = 0; i < arr.length(); i++) {
                JSONObject x = arr.getJSONObject(i);
                long id = x.optLong("id", i);
                String phone = x.optString("phone", "");
                String message = x.optString("message", x.optString("body", ""));
                String direction = x.optString("direction", "out");
                String created = x.optString("created_at", x.optString("time", ""));
                String status = x.optString("status", "");
                out.add(new ChatMessage(id, phone, message, direction, created, status));
            }
            return out;
        } catch (JSONException e) {
            return Collections.emptyList();
        }
    }

    public static final class QueueItem {
        public final String id;
        public final String phone;
        public final String message;

        QueueItem(String id, String phone, String message) {
            this.id = id;
            this.phone = phone;
            this.message = message;
        }
    }

    public static final class ConversationSummary {
        public final String phone;
        public final String customerName;
        public final String lastMessage;
        public final String lastTime;
        public final int unreadCount;

        public ConversationSummary(String phone, String customerName, String lastMessage,
                                   String lastTime, int unreadCount) {
            this.phone = phone;
            this.customerName = customerName;
            this.lastMessage = lastMessage;
            this.lastTime = lastTime;
            this.unreadCount = unreadCount;
        }
    }

    public static final class ChatMessage {
        public final long id;
        public final String phone;
        public final String message;
        public final String direction;
        public final String createdAt;
        public final String status;
        @Nullable
        public final String localStatus;

        public ChatMessage(long id, String phone, String message, String direction,
                           String createdAt, String status) {
            this(id, phone, message, direction, createdAt, status, null);
        }

        public ChatMessage(long id, String phone, String message, String direction,
                           String createdAt, String status, @Nullable String localStatus) {
            this.id = id;
            this.phone = phone;
            this.message = message;
            this.direction = direction;
            this.createdAt = createdAt;
            this.status = status;
            this.localStatus = localStatus;
        }

        public boolean isOutgoing() {
            return "out".equalsIgnoreCase(direction) || "sent".equalsIgnoreCase(direction);
        }
    }
}
