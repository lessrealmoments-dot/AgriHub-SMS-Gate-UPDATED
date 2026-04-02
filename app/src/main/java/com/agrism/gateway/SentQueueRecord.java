package com.agrism.gateway;

import androidx.annotation.NonNull;
import androidx.room.Entity;
import androidx.room.PrimaryKey;

@Entity(tableName = "sent_queue_records")
public class SentQueueRecord {
    @PrimaryKey
    @NonNull
    public String queueId = "";

    public String phone = "";
    public String bodyPrefix = "";
    public long sentAt;
}

