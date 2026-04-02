package com.agrism.gateway;

import androidx.annotation.NonNull;
import androidx.room.Entity;
import androidx.room.PrimaryKey;

@Entity(tableName = "log_entries")
public class LogEntry {
    @PrimaryKey
    @NonNull
    public String id = "";

    public String level = "INFO";
    public String eventType = "generic";
    public String message = "";
    public String phone = "";
    public String queueId = "";
    public String deviceId = "";
    public String createdAt = "";
    public boolean synced = false;
}

