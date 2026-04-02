package com.agrism.gateway;

import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.RecyclerView;

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.Locale;
import java.util.List;

public class ConversationAdapter extends RecyclerView.Adapter<ConversationAdapter.Holder> {
    public interface Listener {
        void onOpen(SmsApiClient.ConversationSummary s);
    }

    private final List<SmsApiClient.ConversationSummary> items;
    private final Listener listener;

    public ConversationAdapter(List<SmsApiClient.ConversationSummary> items, Listener listener) {
        this.items = items;
        this.listener = listener;
    }

    @NonNull
    @Override
    public Holder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
        View v = LayoutInflater.from(parent.getContext()).inflate(R.layout.item_conversation, parent, false);
        return new Holder(v);
    }

    @Override
    public void onBindViewHolder(@NonNull Holder h, int position) {
        SmsApiClient.ConversationSummary s = items.get(position);
        String name = s.customerName != null && !s.customerName.isEmpty() ? s.customerName : s.phone;
        h.name.setText(name);
        h.phone.setText(s.phone);
        h.preview.setText(s.lastMessage != null ? s.lastMessage : "");
        h.time.setText(formatLastTime(s.lastTime));
        if (s.unreadCount > 0) {
            h.badge.setVisibility(View.VISIBLE);
            h.badge.setText(String.valueOf(s.unreadCount));
        } else {
            h.badge.setVisibility(View.GONE);
        }
        h.itemView.setOnClickListener(v -> listener.onOpen(s));
    }

    @Override
    public int getItemCount() {
        return items.size();
    }

    private static String formatLastTime(String lastTimeRaw) {
        try {
            if (lastTimeRaw == null) return "";
            String raw = lastTimeRaw.trim();
            if (raw.isEmpty()) return "";

            ZoneId zone = ZoneId.systemDefault();

            try {
                long epochMs = Long.parseLong(raw);
                return formatInstant(Instant.ofEpochMilli(epochMs), zone);
            } catch (NumberFormatException ignored) {
            }

            try {
                Instant inst = Instant.parse(raw);
                return formatInstant(inst, zone);
            } catch (DateTimeParseException ignored) {
            }

            try {
                OffsetDateTime odt = OffsetDateTime.parse(raw);
                return formatInstant(odt.toInstant(), zone);
            } catch (DateTimeParseException ignored) {
            }

            DateTimeFormatter fallback = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss", Locale.US);
            LocalDateTime ldt = LocalDateTime.parse(raw.replace('T', ' '), fallback);
            return formatInstant(ldt.atZone(zone).toInstant(), zone);
        } catch (Exception ignored) {
            return lastTimeRaw != null ? lastTimeRaw : "";
        }
    }

    private static String formatInstant(Instant inst, ZoneId zone) {
        DateTimeFormatter dateFmt = DateTimeFormatter.ofPattern("MMM d, yyyy", Locale.US);
        DateTimeFormatter timeFmt = DateTimeFormatter.ofPattern("h:mm a", Locale.US);
        return dateFmt.format(inst.atZone(zone)) + " • " + timeFmt.format(inst.atZone(zone));
    }

    static class Holder extends RecyclerView.ViewHolder {
        final TextView name;
        final TextView phone;
        final TextView preview;
        final TextView time;
        final TextView badge;

        Holder(@NonNull View itemView) {
            super(itemView);
            name = itemView.findViewById(R.id.textName);
            phone = itemView.findViewById(R.id.textPhone);
            preview = itemView.findViewById(R.id.textPreview);
            time = itemView.findViewById(R.id.textTime);
            badge = itemView.findViewById(R.id.badgeUnread);
        }
    }
}
