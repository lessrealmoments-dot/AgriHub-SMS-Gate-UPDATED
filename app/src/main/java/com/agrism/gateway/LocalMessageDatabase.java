package com.agrism.gateway;

import android.content.Context;

import androidx.room.Database;
import androidx.room.Room;
import androidx.room.RoomDatabase;

@Database(entities = {LocalMessage.class, LogEntry.class, SentQueueRecord.class}, version = 3, exportSchema = false)
public abstract class LocalMessageDatabase extends RoomDatabase {
    private static volatile LocalMessageDatabase instance;

    public abstract LocalMessageDao localMessageDao();
    public abstract LogEntryDao logEntryDao();
    public abstract SentQueueRecordDao sentQueueRecordDao();

    public static LocalMessageDatabase getInstance(Context ctx) {
        if (instance == null) {
            synchronized (LocalMessageDatabase.class) {
                if (instance == null) {
                    instance = Room.databaseBuilder(
                            ctx.getApplicationContext(),
                            LocalMessageDatabase.class,
                            "agrisms_local.db"
                    ).fallbackToDestructiveMigration().build();
                }
            }
        }
        return instance;
    }
}

