package com.agrism.gateway;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.os.Build;
import android.os.Bundle;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.ProgressBar;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.fragment.app.Fragment;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

public class ConversationsFragment extends Fragment {
    private RecyclerView recycler;
    private TextView empty;
    private ProgressBar progress;
    private EditText editSearch;
    private ConversationAdapter adapter;
    private final List<SmsApiClient.ConversationSummary> allItems = new ArrayList<>();
    private final List<SmsApiClient.ConversationSummary> items = new ArrayList<>();
    private String searchQuery = "";

    private final BroadcastReceiver refreshReceiver = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            loadConversations();
        }
    };

    @Nullable
    @Override
    public View onCreateView(@NonNull LayoutInflater inflater, @Nullable ViewGroup container,
                             @Nullable Bundle savedInstanceState) {
        return inflater.inflate(R.layout.fragment_conversations, container, false);
    }

    @Override
    public void onViewCreated(@NonNull View v, @Nullable Bundle savedInstanceState) {
        super.onViewCreated(v, savedInstanceState);
        recycler = v.findViewById(R.id.recyclerConversations);
        empty = v.findViewById(R.id.textEmpty);
        progress = v.findViewById(R.id.progress);
        editSearch = v.findViewById(R.id.editSearchConversation);
        recycler.setLayoutManager(new LinearLayoutManager(requireContext()));
        adapter = new ConversationAdapter(items, summary -> {
            Intent i = new Intent(requireContext(), ConversationActivity.class);
            i.putExtra(ConversationActivity.EXTRA_PHONE, summary.phone);
            i.putExtra(ConversationActivity.EXTRA_CUSTOMER_NAME, summary.customerName);
            startActivity(i);
        });
        recycler.setAdapter(adapter);

        editSearch.addTextChangedListener(new TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence s, int start, int count, int after) {
            }

            @Override
            public void onTextChanged(CharSequence s, int start, int before, int count) {
                searchQuery = s != null ? s.toString() : "";
                applyFilterAndSort();
            }

            @Override
            public void afterTextChanged(Editable s) {
            }
        });
    }

    @Override
    public void onStart() {
        super.onStart();
        IntentFilter f = new IntentFilter(GatewayIntents.ACTION_REFRESH_CONVERSATIONS);
        if (Build.VERSION.SDK_INT >= 33) {
            requireContext().registerReceiver(refreshReceiver, f, Context.RECEIVER_NOT_EXPORTED);
        } else {
            requireContext().registerReceiver(refreshReceiver, f);
        }
        loadConversations();
    }

    @Override
    public void onStop() {
        try {
            requireContext().unregisterReceiver(refreshReceiver);
        } catch (Exception ignored) {
        }
        super.onStop();
    }

    private void loadConversations() {
        try {
            progress.setVisibility(View.VISIBLE);
            loadLocalConversations();
            SmsApiClient.fetchConversations(requireContext().getApplicationContext(),
                    new SmsApiClient.StringCallback() {
                        @Override
                        public void onSuccess(String body) {
                            if (getActivity() == null) return;
                            requireActivity().runOnUiThread(() -> {
                                try {
                                    progress.setVisibility(View.GONE);
                                    mergeServerConversationMeta(SmsApiClient.parseConversations(body));
                                    applyFilterAndSort();
                                    GatewayIntents.markMainTabsServerSynced(requireContext());
                                } catch (Exception e) {
                                    SmsGatewayService.addLogLine("Conversations UI: " + e.getMessage());
                                }
                            });
                        }

                        @Override
                        public void onFailure(String message) {
                            if (getActivity() == null) return;
                            requireActivity().runOnUiThread(() -> {
                                progress.setVisibility(View.GONE);
                                SmsGatewayService.addLogLine("Conversations: " + message);
                                empty.setVisibility(items.isEmpty() ? View.VISIBLE : View.GONE);
                            });
                        }
                    });
        } catch (Exception e) {
            progress.setVisibility(View.GONE);
            SmsGatewayService.addLogLine("loadConversations: " + e.getMessage());
        }
    }

    private void loadLocalConversations() {
        new Thread(() -> {
            try {
                LocalMessageDatabase db = SmsGatewayService.getLocalDb();
                if (db == null) return;
                List<LocalMessage> locals = db.localMessageDao().getAllConversations();
                Map<String, SmsApiClient.ConversationSummary> byCanonicalPhone = new HashMap<>();
                for (LocalMessage m : locals) {
                    if (m == null || m.phone == null || m.phone.trim().isEmpty()) continue;
                    String canonical = PhoneNormalizer.normalizeForUiKey(m.phone);
                    SmsApiClient.ConversationSummary current = byCanonicalPhone.get(canonical);
                    SmsApiClient.ConversationSummary candidate = new SmsApiClient.ConversationSummary(
                            canonical,
                            canonical,
                            m.message != null ? m.message : "",
                            String.valueOf(m.createdAt),
                            0
                    );
                    if (current == null || parseTimeMillisSafe(candidate.lastTime) >= parseTimeMillisSafe(current.lastTime)) {
                        byCanonicalPhone.put(canonical, candidate);
                    }
                }
                List<SmsApiClient.ConversationSummary> localSummaries = new ArrayList<>(byCanonicalPhone.values());
                if (getActivity() == null) return;
                requireActivity().runOnUiThread(() -> {
                    allItems.clear();
                    allItems.addAll(localSummaries);
                    applyFilterAndSort();
                });
            } catch (Exception e) {
                SmsGatewayService.addLogLine("loadLocalConversations: " + e.getMessage());
            }
        }, "load-local-conversations").start();
    }

    private void mergeServerConversationMeta(List<SmsApiClient.ConversationSummary> serverList) {
        Map<String, SmsApiClient.ConversationSummary> serverByPhone = new HashMap<>();
        for (SmsApiClient.ConversationSummary s : serverList) {
            if (s == null || s.phone == null) continue;
            serverByPhone.put(PhoneNormalizer.normalizeForUiKey(s.phone), s);
        }
        List<SmsApiClient.ConversationSummary> merged = new ArrayList<>();
        for (SmsApiClient.ConversationSummary local : allItems) {
            String localKey = PhoneNormalizer.normalizeForUiKey(local.phone);
            SmsApiClient.ConversationSummary srv = serverByPhone.get(localKey);
            if (srv != null) {
                merged.add(new SmsApiClient.ConversationSummary(
                        localKey,
                        (srv.customerName != null && !srv.customerName.trim().isEmpty()) ? srv.customerName : local.customerName,
                        local.lastMessage,
                        local.lastTime,
                        srv.unreadCount
                ));
                serverByPhone.remove(localKey);
            } else {
                merged.add(local);
            }
        }
        // Include server-only conversations too.
        merged.addAll(serverByPhone.values());
        allItems.clear();
        allItems.addAll(merged);
    }

    private void applyFilterAndSort() {
        try {
            String q = searchQuery != null ? searchQuery.trim().toLowerCase(Locale.US) : "";
            items.clear();
            for (SmsApiClient.ConversationSummary s : allItems) {
                if (s == null) continue;
                if (q.isEmpty() || matchesQuery(s, q)) {
                    items.add(s);
                }
            }
            Collections.sort(items, (a, b) -> Long.compare(parseTimeMillisSafe(b.lastTime), parseTimeMillisSafe(a.lastTime)));
            adapter.notifyDataSetChanged();
            empty.setVisibility(items.isEmpty() ? View.VISIBLE : View.GONE);
        } catch (Exception e) {
            SmsGatewayService.addLogLine("Conversation filter/sort: " + e.getMessage());
        }
    }

    private boolean matchesQuery(SmsApiClient.ConversationSummary s, String q) {
        String phone = s.phone != null ? s.phone.toLowerCase(Locale.US) : "";
        String name = s.customerName != null ? s.customerName.toLowerCase(Locale.US) : "";
        String normalizedPhone = normalizeDigits(phone);
        String normalizedQueryDigits = normalizeDigits(q);
        return phone.contains(q)
                || name.contains(q)
                || (!normalizedQueryDigits.isEmpty() && normalizedPhone.contains(normalizedQueryDigits));
    }

    private static String normalizeDigits(String value) {
        if (value == null) return "";
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < value.length(); i++) {
            char ch = value.charAt(i);
            if (Character.isDigit(ch)) {
                sb.append(ch);
            }
        }
        return sb.toString();
    }

    private static long parseTimeMillisSafe(String rawValue) {
        try {
            if (rawValue == null) return Long.MIN_VALUE;
            String raw = rawValue.trim();
            if (raw.isEmpty()) return Long.MIN_VALUE;

            try {
                return Long.parseLong(raw);
            } catch (NumberFormatException ignored) {
            }
            try {
                return Instant.parse(raw).toEpochMilli();
            } catch (DateTimeParseException ignored) {
            }
            try {
                return OffsetDateTime.parse(raw).toInstant().toEpochMilli();
            } catch (DateTimeParseException ignored) {
            }
            try {
                return LocalDateTime.parse(raw, DateTimeFormatter.ISO_LOCAL_DATE_TIME)
                        .atZone(ZoneId.systemDefault())
                        .toInstant()
                        .toEpochMilli();
            } catch (DateTimeParseException ignored) {
            }
            DateTimeFormatter fallback = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss", Locale.US);
            return LocalDateTime.parse(raw.replace('T', ' '), fallback)
                    .atZone(ZoneId.systemDefault())
                    .toInstant()
                    .toEpochMilli();
        } catch (Exception ignored) {
            return Long.MIN_VALUE;
        }
    }
}
