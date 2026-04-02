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
import java.util.List;
import java.util.Locale;

public class MessagesAdapter extends RecyclerView.Adapter<RecyclerView.ViewHolder> {
    private static final int TYPE_IN = 0;
    private static final int TYPE_OUT = 1;

    private final List<SmsApiClient.ChatMessage> messages;

    public MessagesAdapter(List<SmsApiClient.ChatMessage> messages) {
        this.messages = messages;
    }

    @Override
    public int getItemViewType(int position) {
        return messages.get(position).isOutgoing() ? TYPE_OUT : TYPE_IN;
    }

    @NonNull
    @Override
    public RecyclerView.ViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
        LayoutInflater inf = LayoutInflater.from(parent.getContext());
        if (viewType == TYPE_OUT) {
            View v = inf.inflate(R.layout.item_message_out, parent, false);
            return new OutHolder(v);
        }
        View v = inf.inflate(R.layout.item_message_in, parent, false);
        return new InHolder(v);
    }

    @Override
    public void onBindViewHolder(@NonNull RecyclerView.ViewHolder h, int position) {
        SmsApiClient.ChatMessage m = messages.get(position);
        if (h instanceof OutHolder) {
            ((OutHolder) h).body.setText(m.message);
            ((OutHolder) h).time.setText(formatTime(m));
        } else if (h instanceof InHolder) {
            ((InHolder) h).body.setText(m.message);
            ((InHolder) h).time.setText(formatTime(m));
        }
    }

    private static String formatTime(SmsApiClient.ChatMessage m) {
        String formatted = formatCreatedAt(m != null ? m.createdAt : null);
        String status = m.status != null ? m.status.trim() : "";
        String localIndicator = localIndicator(m != null ? m.localStatus : null);
        if (!localIndicator.isEmpty()) {
            status = status.isEmpty() ? localIndicator : (status + " " + localIndicator);
        }
        if (!status.isEmpty()) {
            return (formatted.isEmpty() ? status : formatted + " · " + status);
        }
        return formatted.isEmpty() ? "" : formatted;
    }

    private static String localIndicator(String localStatus) {
        if (localStatus == null) return "";
        if (LocalMessage.Status.PENDING_SYNC.equals(localStatus)
                || LocalMessage.Status.SENT_PENDING_SYNC.equals(localStatus)) {
            return "\u23f3";
        }
        if (LocalMessage.Status.SYNC_FAILED.equals(localStatus)) {
            return "\u26a0";
        }
        if (LocalMessage.Status.FAILED_SEND.equals(localStatus)) {
            return "\u274c";
        }
        return "";
    }

    private static String formatCreatedAt(String createdAtRaw) {
        try {
            if (createdAtRaw == null) return "";
            String raw = createdAtRaw.trim();
            if (raw.isEmpty()) return "";

            ZoneId zone = ZoneId.systemDefault();

            // Backend sometimes returns epoch millis as a string.
            try {
                long epochMs = Long.parseLong(raw);
                return formatInstant(Instant.ofEpochMilli(epochMs), zone);
            } catch (NumberFormatException ignored) {
            }

            // ISO 8601 variants.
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

            try {
                LocalDateTime ldt = LocalDateTime.parse(raw, DateTimeFormatter.ISO_LOCAL_DATE_TIME);
                return formatInstant(ldt.atZone(zone).toInstant(), zone);
            } catch (DateTimeParseException ignored) {
            }

            // Common fallback without timezone.
            DateTimeFormatter fallback = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss", Locale.US);
            LocalDateTime ldt = LocalDateTime.parse(raw.replace('T', ' '), fallback);
            return formatInstant(ldt.atZone(zone).toInstant(), zone);
        } catch (Exception ignored) {
            // If parsing fails, return the raw timestamp so the user doesn't lose info.
            return createdAtRaw != null ? createdAtRaw : "";
        }
    }

    private static String formatInstant(Instant inst, ZoneId zone) {
        DateTimeFormatter dateFmt = DateTimeFormatter.ofPattern("MMM d, yyyy", Locale.US);
        DateTimeFormatter timeFmt = DateTimeFormatter.ofPattern("h:mm a", Locale.US);
        String date = dateFmt.format(inst.atZone(zone));
        String time = timeFmt.format(inst.atZone(zone));
        return date + " • " + time;
    }

    @Override
    public int getItemCount() {
        return messages.size();
    }

    static class OutHolder extends RecyclerView.ViewHolder {
        final TextView body;
        final TextView time;

        OutHolder(@NonNull View v) {
            super(v);
            body = v.findViewById(R.id.textBody);
            time = v.findViewById(R.id.textTime);
        }
    }

    static class InHolder extends RecyclerView.ViewHolder {
        final TextView body;
        final TextView time;

        InHolder(@NonNull View v) {
            super(v);
            body = v.findViewById(R.id.textBody);
            time = v.findViewById(R.id.textTime);
        }
    }
}
