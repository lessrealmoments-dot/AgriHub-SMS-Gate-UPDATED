package com.agrism.gateway;

import androidx.room.Dao;
import androidx.room.Insert;
import androidx.room.OnConflictStrategy;
import androidx.room.Query;

import java.util.List;

@Dao
public interface LogEntryDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    void insert(LogEntry entry);

    @Query("SELECT * FROM log_entries WHERE synced = 0 ORDER BY createdAt ASC LIMIT 100")
    List<LogEntry> getPending();

    @Query("UPDATE log_entries SET synced = 1 WHERE id IN (:ids)")
    void markSynced(List<String> ids);

    @Query("DELETE FROM log_entries WHERE synced = 1 AND createdAt < :before")
    void deleteOldSynced(String before);
}

