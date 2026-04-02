package com.agrism.gateway;

import androidx.room.Dao;
import androidx.room.Insert;
import androidx.room.OnConflictStrategy;
import androidx.room.Query;

@Dao
public interface SentQueueRecordDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    void insert(SentQueueRecord r);

    @Query("SELECT COUNT(*) FROM sent_queue_records WHERE phone = :phone AND bodyPrefix = :prefix AND sentAt > :since")
    int countMatch(String phone, String prefix, long since);

    @Query("DELETE FROM sent_queue_records WHERE sentAt < :before")
    void deleteOld(long before);
}

