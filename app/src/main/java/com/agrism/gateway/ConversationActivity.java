package com.agrism.gateway;

import android.os.Bundle;
import android.text.TextUtils;
import android.widget.EditText;
import android.widget.Toast;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.IntentFilter;

import androidx.annotation.Nullable;
import androidx.appcompat.app.AppCompatActivity;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import com.google.android.material.appbar.MaterialToolbar;
import com.google.android.material.button.MaterialButton;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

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
                saveManualMessageLocal(msg);
                send.setEnabled(false);
                SmsApiClient.postManualSend(this, phone, customerName, msg, customerId, branchId,
                        new SmsApiClient.StringCallback() {
                            @Override
                            public void onSuccess(String body) {
                                runOnUiThread(() -> {
                                    send.setEnabled(true);
                                    editMessage.setText("");
                                    loadMessages();
                                });
                            }

                            @Override
                            public void onFailure(String message) {
                                runOnUiThread(() -> {
                                    send.setEnabled(true);
                                    Toast.makeText(ConversationActivity.this, message,
                                            Toast.LENGTH_LONG).show();
                                    SmsGatewayService.addLogLine("Manual send: " + message);
                                });
                            }
                        });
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
                if (isFinishing() || isDestroyed()) return;
                loadMessages();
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
        if (refreshReceiver == null) return;
        IntentFilter f = new IntentFilter(GatewayIntents.ACTION_REFRESH_CONVERSATIONS);
        if (android.os.Build.VERSION.SDK_INT >= 33) {
            registerReceiver(refreshReceiver, f, Context.RECEIVER_NOT_EXPORTED);
        } else {
            registerReceiver(refreshReceiver, f);
        }
    }

    @Override
    protected void onStop() {
        try {
            if (refreshReceiver != null) unregisterReceiver(refreshReceiver);
        } catch (Exception ignored) {
        }
        super.onStop();
    }

    private void loadMessages() {
        try {
            loadLocalMessages();
            // IMPORTANT: use the exact phone key provided by the backend conversation summary.
            // Server-side routing expects the same key.
            String path = SmsApiClient.encodePhoneForPath(phone);
            SmsApiClient.fetchConversationMessages(getApplicationContext(), path,
                    new SmsApiClient.StringCallback() {
                        @Override
                        public void onSuccess(String body) {
                            runOnUiThread(() -> mergeServerMessages(body));
                        }

                        @Override
                        public void onFailure(String message) {
                            runOnUiThread(() -> {
                                SmsGatewayService.addLogLine("Conversation load: " + message);
                                adapter.notifyDataSetChanged();
                            });
                        }
                    });
        } catch (Exception e) {
            SmsGatewayService.addLogLine("loadMessages: " + e.getMessage());
        }
    }

    private void loadLocalMessages() {
        new Thread(() -> {
            try {
                LocalMessageDatabase db = SmsGatewayService.getLocalDb();
                if (db == null) return;
                List<LocalMessage> localRows = db.localMessageDao().getByPhone(phoneKey);
                List<SmsApiClient.ChatMessage> local = new ArrayList<>();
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
                runOnUiThread(() -> applyLocalMessages(local));
            } catch (Exception e) {
                SmsGatewayService.addLogLine("loadLocalMessages: " + e.getMessage());
            }
        }, "conversation-local-load").start();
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

    private void saveManualMessageLocal(String msg) {
        try {
            LocalMessageDatabase db = SmsGatewayService.getLocalDb();
            if (db == null) return;
            new Thread(() -> {
                try {
                    LocalMessage m = new LocalMessage();
                    m.id = java.util.UUID.randomUUID().toString();
                    m.phone = phoneKey;
                    m.message = msg;
                    m.direction = "out";
                    m.source = "device";
                    m.status = LocalMessage.Status.SYNCED;
                    m.createdAt = System.currentTimeMillis();
                    m.syncedAt = m.createdAt;
                    m.retryCount = 0;
                    db.localMessageDao().insert(m);
                } catch (Exception ignored) {
                }
            }, "save-manual-local").start();
        } catch (Exception ignored) {
        }
    }
}
