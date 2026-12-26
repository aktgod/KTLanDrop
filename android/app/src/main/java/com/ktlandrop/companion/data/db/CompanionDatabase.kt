package com.ktlandrop.companion.data.db

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase

@Database(
    entities = [SyncedMediaEntity::class, TransferTaskEntity::class],
    version = 2,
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
                ).addMigrations(object : androidx.room.migration.Migration(1, 2) {
                    override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
                        db.execSQL("ALTER TABLE transfer_tasks ADD COLUMN downloadKey TEXT")
                        db.execSQL("ALTER TABLE transfer_tasks ADD COLUMN quickShare INTEGER NOT NULL DEFAULT 0")
                    }
                }).build().also { instance = it }
            }
        }
    }
}
