package com.agrism.gateway;

import android.Manifest;
import android.content.pm.PackageManager;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.telephony.SmsManager;
import android.text.TextUtils;
import android.widget.EditText;
import android.widget.Toast;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.IntentFilter;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.content.ContextCompat;
import androidx.room.InvalidationTracker;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import com.google.android.material.appbar.MaterialToolbar;
import com.google.android.material.button.MaterialButton;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

public class ConversationActivity extends AppCompatActivity {
    public static final String EXTRA_PHONE = "phone";
    public static final String EXTRA_CUSTOMER_NAME = "customer_name";
    public static final String EXTRA_CUSTOMER_ID = "customer_id";
    public static final String EXTRA_BRANCH_ID = "branch_id";

    private String phone;
    private String phoneKey;
    private String customerName;
    private Long customerId;
    private Long branchId;

    private final List<SmsApiClient.ChatMessage> messages = new ArrayList<>();
    private MessagesAdapter adapter;
    private RecyclerView recycler;
    private EditText editMessage;
    private BroadcastReceiver refreshReceiver;
    private final Handler refreshHandler = new Handler(Looper.getMainLooper());
    private final Runnable debouncedReload = new Runnable() {
        @Override
        public void run() {
            if (isFinishing() || isDestroyed()) return;
            loadMessages();
        }
    };
    private InvalidationTracker.Observer localMessagesObserver;
    private boolean refreshReceiverRegistered;

    @Override
    protected void onCreate(@Nullable Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_conversation);

        phone = getIntent().getStringExtra(EXTRA_PHONE);
        phoneKey = PhoneNormalizer.normalizeForUiKey(phone);
        customerName = getIntent().getStringExtra(EXTRA_CUSTOMER_NAME);
        customerId = null;
        branchId = null;
        if (getIntent().hasExtra(EXTRA_CUSTOMER_ID)) {
            long cid = getIntent().getLongExtra(EXTRA_CUSTOMER_ID, -1L);
            if (cid >= 0) customerId = cid;
        }
        if (getIntent().hasExtra(EXTRA_BRANCH_ID)) {
            long bid = getIntent().getLongExtra(EXTRA_BRANCH_ID, -1L);
            if (bid >= 0) branchId = bid;
        }

        if (TextUtils.isEmpty(phone)) {
            Toast.makeText(this, "Missing phone", Toast.LENGTH_SHORT).show();
            finish();
            return;
        }

        MaterialToolbar toolbar = findViewById(R.id.toolbar);
        setSupportActionBar(toolbar);
        if (getSupportActionBar() != null) {
            getSupportActionBar().setDisplayHomeAsUpEnabled(true);
        }
        toolbar.setNavigationOnClickListener(v -> finish());
        String title = !TextUtils.isEmpty(customerName) ? customerName : phone;
        toolbar.setTitle(title);
        toolbar.setSubtitle(phone);

        recycler = findViewById(R.id.recyclerMessages);
        editMessage = findViewById(R.id.editMessage);
        MaterialButton send = findViewById(R.id.btnSend);

        recycler.setLayoutManager(new LinearLayoutManager(this));
        adapter = new MessagesAdapter(messages);
        recycler.setAdapter(adapter);

        send.setOnClickListener(v -> {
            try {
                String msg = String.valueOf(editMessage.getText()).trim();
                if (msg.isEmpty()) return;
                if (TextUtils.isEmpty(GatewayPrefs.getToken(this))) {
                    Toast.makeText(this, "Not logged in", Toast.LENGTH_SHORT).show();
                    return;
                }
                if (ContextCompat.checkSelfPermission(this, Manifest.permission.SEND_SMS)
                        != PackageManager.PERMISSION_GRANTED) {
                    Toast.makeText(this, "SEND_SMS permission is required to send messages",
                            Toast.LENGTH_LONG).show();
                    return;
                }
                if (!SmsRoleHelper.isDefaultSmsApp(this)) {
                    SmsGatewayService.addLogLine("Conversation send: not default SMS app — sent box sync may be unreliable");
                }

                String dest = phoneKey;
                if (TextUtils.isEmpty(dest)) {
                    dest = PhoneNormalizer.normalizeForBackend(phone);
                }
                if (TextUtils.isEmpty(dest)) {
                    Toast.makeText(this, "Invalid phone number", Toast.LENGTH_SHORT).show();
                    return;
                }

                SmsManager sm = getSmsManager();
                if (sm == null) {
                    Toast.makeText(this, "SMS not available on this device", Toast.LENGTH_SHORT).show();
                    return;
                }

                send.setEnabled(false);
                try {
                    ArrayList<String> parts = sm.divideMessage(msg);
                    int n = parts != null ? parts.size() : 1;
                    if (n < 1) n = 1;
                    if (parts != null && parts.size() > 1) {
                        sm.sendMultipartTextMessage(dest, null, parts, null, null);
                    } else {
                        sm.sendTextMessage(dest, null, msg, null, null);
                    }
                    SmsGatewayService.addLogLine("Conversation send via SmsManager to=" + dest);
                    editMessage.setText("");
                    // Fingerprint so SentSmsObserver skips the matching content://sms/sent row (no duplicate LocalMessage).
                    SentSmsBackendGuard.recordBackendSend(null, dest, msg);
                    final long sentAt = System.currentTimeMillis();
                    new Thread(() -> {
                        try {
                            LocalMessageDatabase db = SmsGatewayService.getLocalDb();
                            if (db == null) {
                                runOnUiThread(() -> {
                                    if (!isFinishing() && !isDestroyed()) loadMessages();
                                });
                                return;
                            }
                            LocalMessage m = new LocalMessage();
                            m.id = UUID.randomUUID().toString();
                            m.phone = phoneKey;
                            m.message = msg;
                            m.direction = "out";
                            m.source = "device";
                            m.status = LocalMessage.Status.PENDING_SYNC;
                            m.createdAt = sentAt;
                            m.syncedAt = 0L;
                            m.retryCount = 0;
                            m.errorMsg = null;
                            m.queueId = null;
                            db.localMessageDao().insert(m);
                        } catch (Exception e) {
                            SmsGatewayService.addLogLine("Conversation save local: " + e.getMessage());
                        }
                        runOnUiThread(() -> {
                            if (!isFinishing() && !isDestroyed()) loadMessages();
                        });
                    }, "conversation-save-sent").start();

                    android.content.Intent refresh = new android.content.Intent(GatewayIntents.ACTION_REFRESH_CONVERSATIONS);
                    refresh.setPackage(getPackageName());
                    sendBroadcast(refresh);

                    SmsGatewayService.triggerSyncNow();
                    new Handler(Looper.getMainLooper()).postDelayed(
                            () -> SmsGatewayService.triggerSyncNow(), 600);
                } catch (Exception e) {
                    Toast.makeText(this,
                            e.getMessage() != null ? e.getMessage() : "Send failed",
                            Toast.LENGTH_LONG).show();
                    SmsGatewayService.addLogLine("Conversation send failed: " + e.getMessage());
                } finally {
                    send.setEnabled(true);
                }
            } catch (Exception e) {
                send.setEnabled(true);
                Toast.makeText(this, e.getMessage(), Toast.LENGTH_SHORT).show();
            }
        });

        loadMessages();

        // When an inbound message is successfully synced, SmsInbound broadcasts:
        // `GatewayIntents.ACTION_REFRESH_CONVERSATIONS`.
        // This activity listens and reloads the currently open thread automatically.
        refreshReceiver = new BroadcastReceiver() {
            @Override
            public void onReceive(android.content.Context context, android.content.Intent intent) {
                scheduleConversationReload();
            }
        };
    }

    @Override
    protected void onResume() {
        super.onResume();
        loadMessages();
    }

    @Override
    protected void onStart() {
        super.onStart();
        registerConversationRefreshPipeline();
    }

    @Override
    protected void onStop() {
        unregisterConversationRefreshPipeline();
        super.onStop();
    }

    /**
     * Coalesces rapid DB/broadcast events; reload still merges local + server like {@link #loadMessages()}.
     */
    private void scheduleConversationReload() {
        refreshHandler.removeCallbacks(debouncedReload);
        refreshHandler.postDelayed(debouncedReload, 200);
    }

    private void registerConversationRefreshPipeline() {
        if (refreshReceiver != null && !refreshReceiverRegistered) {
            IntentFilter f = new IntentFilter(GatewayIntents.ACTION_REFRESH_CONVERSATIONS);
            try {
                if (Build.VERSION.SDK_INT >= 33) {
                    getApplicationContext().registerReceiver(refreshReceiver, f, Context.RECEIVER_NOT_EXPORTED);
                } else {
                    getApplicationContext().registerReceiver(refreshReceiver, f);
                }
                refreshReceiverRegistered = true;
            } catch (Exception e) {
                SmsGatewayService.addLogLine("Conversation refresh receiver: " + e.getMessage());
            }
        }
        if (localMessagesObserver == null) {
            localMessagesObserver = new InvalidationTracker.Observer("local_messages") {
                @Override
                public void onInvalidated(@NonNull Set<String> tables) {
                    scheduleConversationReload();
                }
            };
            try {
                LocalMessageDatabase db = LocalMessageDatabase.getInstance(getApplicationContext());
                db.getInvalidationTracker().addObserver(localMessagesObserver);
            } catch (Exception e) {
                localMessagesObserver = null;
                SmsGatewayService.addLogLine("Conversation room observer: " + e.getMessage());
            }
        }
    }

    private void unregisterConversationRefreshPipeline() {
        refreshHandler.removeCallbacks(debouncedReload);
        if (refreshReceiver != null && refreshReceiverRegistered) {
            try {
                getApplicationContext().unregisterReceiver(refreshReceiver);
            } catch (Exception ignored) {
            }
            refreshReceiverRegistered = false;
        }
        if (localMessagesObserver != null) {
            try {
                LocalMessageDatabase db = LocalMessageDatabase.getInstance(getApplicationContext());
                db.getInvalidationTracker().removeObserver(localMessagesObserver);
            } catch (Exception ignored) {
            }
            localMessagesObserver = null;
        }
    }

    /**
     * Loads local Room rows first, applies them on the UI thread, then fetches server messages and merges.
     * Avoids a race where an early server response merged into {@code messages} was wiped when
     * {@link #applyLocalMessages} ran later and called {@code messages.clear()}.
     */
    private void loadMessages() {
        try {
            new Thread(() -> {
                List<SmsApiClient.ChatMessage> local = new ArrayList<>();
                try {
                    LocalMessageDatabase db = SmsGatewayService.getLocalDb();
                    if (db != null) {
                        List<LocalMessage> localRows = db.localMessageDao().getByPhone(phoneKey);
                        for (LocalMessage m : localRows) {
                            local.add(new SmsApiClient.ChatMessage(
                                    m.createdAt,
                                    m.phone,
                                    m.message,
                                    "out".equalsIgnoreCase(m.direction) ? "out" : "in",
                                    String.valueOf(m.createdAt),
                                    "",
                                    m.status
                            ));
                        }
                    }
                } catch (Exception e) {
                    SmsGatewayService.addLogLine("loadMessages local: " + e.getMessage());
                }
                runOnUiThread(() -> {
                    if (isFinishing() || isDestroyed()) return;
                    applyLocalMessages(local);
                    String path = SmsApiClient.encodePhoneForPath(phone);
                    SmsApiClient.fetchConversationMessages(getApplicationContext(), path,
                            new SmsApiClient.StringCallback() {
                                @Override
                                public void onSuccess(String body) {
                                    runOnUiThread(() -> {
                                        if (isFinishing() || isDestroyed()) return;
                                        mergeServerMessages(body);
                                    });
                                }

                                @Override
                                public void onFailure(String message) {
                                    runOnUiThread(() -> {
                                        if (isFinishing() || isDestroyed()) return;
                                        SmsGatewayService.addLogLine("Conversation load: " + message);
                                        adapter.notifyDataSetChanged();
                                    });
                                }
                            });
                });
            }, "conversation-load").start();
        } catch (Exception e) {
            SmsGatewayService.addLogLine("loadMessages: " + e.getMessage());
        }
    }

    private void applyLocalMessages(List<SmsApiClient.ChatMessage> local) {
        try {
            messages.clear();
            messages.addAll(local);
            Collections.sort(messages, (a, b) -> {
                String x = a.createdAt != null ? a.createdAt : "";
                String y = b.createdAt != null ? b.createdAt : "";
                int c = x.compareTo(y);
                if (c != 0) return c;
                return Long.compare(a.id, b.id);
            });
            adapter.notifyDataSetChanged();
            if (!messages.isEmpty()) {
                recycler.scrollToPosition(messages.size() - 1);
            }
        } catch (Exception e) {
            SmsGatewayService.addLogLine("applyLocalMessages: " + e.getMessage());
        }
    }

    private void mergeServerMessages(String body) {
        try {
            List<SmsApiClient.ChatMessage> server = SmsApiClient.parseConversationMessages(body);
            Set<String> seen = new HashSet<>();
            for (SmsApiClient.ChatMessage m : messages) {
                seen.add((m.message != null ? m.message : "") + "|" + (m.createdAt != null ? m.createdAt : ""));
            }
            for (SmsApiClient.ChatMessage s : server) {
                String key = (s.message != null ? s.message : "") + "|" + (s.createdAt != null ? s.createdAt : "");
                if (!seen.contains(key)) {
                    messages.add(s);
                }
            }
            Collections.sort(messages, (a, b) -> {
                String x = a.createdAt != null ? a.createdAt : "";
                String y = b.createdAt != null ? b.createdAt : "";
                int c = x.compareTo(y);
                if (c != 0) return c;
                return Long.compare(a.id, b.id);
            });
            adapter.notifyDataSetChanged();
            if (!messages.isEmpty()) {
                recycler.scrollToPosition(messages.size() - 1);
            }
        } catch (Exception e) {
            SmsGatewayService.addLogLine("mergeServerMessages: " + e.getMessage());
        }
    }

    @Nullable
    private SmsManager getSmsManager() {
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                SmsManager sm = getSystemService(SmsManager.class);
                if (sm != null) return sm;
            }
            return SmsManager.getDefault();
        } catch (Exception e) {
            return SmsManager.getDefault();
        }
    }
}
