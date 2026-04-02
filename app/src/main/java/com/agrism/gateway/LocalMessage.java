package com.agrism.gateway;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.room.Entity;
import androidx.room.PrimaryKey;

@Entity(tableName = "local_messages")
public class LocalMessage {
    @PrimaryKey
    @NonNull
    public String id = "";

    @NonNull
    public String phone = "";

    @NonNull
    public String message = "";

    @NonNull
    public String direction = ""; // in | out

    @NonNull
    public String source = ""; // queue | inbox | device

    @NonNull
    public String status = Status.PENDING_SYNC;

    @Nullable
    public String queueId;

    public long createdAt;
    public long syncedAt;
    public int retryCount;

    @Nullable
    public String errorMsg;

    public static final class Status {
        public static final String PENDING_SEND = "pending_send";
        public static final String SENT_PENDING_SYNC = "sent_pending_sync";
        public static final String PENDING_SYNC = "pending_sync";
        public static final String SYNCED = "synced";
        public static final String SYNC_FAILED = "sync_failed";
        public static final String FAILED_SEND = "failed_send";

        private Status() {}
    }
}

