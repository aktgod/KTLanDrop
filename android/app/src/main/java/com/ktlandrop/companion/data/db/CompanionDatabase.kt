package com.ktlandrop.companion.data.db

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase

@Database(
    entities = [SyncedMediaEntity::class, TransferTaskEntity::class],
    version = 1,
    exportSchema = false
)
abstract class CompanionDatabase : RoomDatabase() {
    abstract fun syncedMediaDao(): SyncedMediaDao
    abstract fun transferTaskDao(): TransferTaskDao

    companion object {
        @Volatile
        private var instance: CompanionDatabase? = null

        fun get(context: Context): CompanionDatabase {
            return instance ?: synchronized(this) {
                instance ?: Room.databaseBuilder(
                    context.applicationContext,
                    CompanionDatabase::class.java,
                    "ktlandrop_companion.db"
                ).fallbackToDestructiveMigration().build().also { instance = it }
            }
        }
    }
}
