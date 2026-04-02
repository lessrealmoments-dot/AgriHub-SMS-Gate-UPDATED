package com.agrism.gateway;

import androidx.room.Dao;
import androidx.room.Insert;
import androidx.room.OnConflictStrategy;
import androidx.room.Query;
import androidx.room.Update;

import java.util.List;

@Dao
public interface LocalMessageDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    void insert(LocalMessage msg);

    @Update
    void update(LocalMessage msg);

    @Query("SELECT * FROM local_messages WHERE status = :status ORDER BY createdAt ASC")
    List<LocalMessage> getByStatus(String status);

    @Query("SELECT * FROM local_messages WHERE phone = :phone ORDER BY createdAt ASC")
    List<LocalMessage> getByPhone(String phone);

    @Query("SELECT * FROM local_messages WHERE queueId = :queueId LIMIT 1")
    LocalMessage getByQueueId(String queueId);

    @Query("SELECT lm.* FROM local_messages lm INNER JOIN (" +
            "SELECT phone, MAX(createdAt) AS maxCreatedAt FROM local_messages GROUP BY phone" +
            ") g ON lm.phone = g.phone AND lm.createdAt = g.maxCreatedAt ORDER BY lm.createdAt DESC")
    List<LocalMessage> getAllConversations();

    @Query("SELECT * FROM local_messages WHERE status IN (:pendingSync, :sentPendingSync) " +
            "OR (status = :syncFailed AND retryCount < :maxRetries) ORDER BY createdAt ASC")
    List<LocalMessage> getPendingSync(String pendingSync, String sentPendingSync, String syncFailed, int maxRetries);

    @Query("DELETE FROM local_messages WHERE createdAt < :epochMillis")
    void deleteOlderThan(long epochMillis);

    @Query("SELECT COUNT(*) FROM local_messages")
    int countAll();

    @Query("SELECT COUNT(*) FROM local_messages WHERE status IN (:pendingSync, :sentPendingSync, :pendingSend)")
    int countPending(String pendingSync, String sentPendingSync, String pendingSend);

    @Query("SELECT COUNT(*) FROM local_messages WHERE status IN (:syncFailed, :failedSend)")
    int countFailed(String syncFailed, String failedSend);
}

