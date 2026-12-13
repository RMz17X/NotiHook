package com.hijilabs.notihook.data

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

@Database(
    entities = [
        NotificationRecordEntity::class,
        AppConfigEntity::class,
        GlobalSettingsEntity::class,
    ],
    version = 4,
    exportSchema = false
)
abstract class AppDatabase : RoomDatabase() {
    abstract fun notificationCatcherDao(): NotificationCatcherDao

    companion object {
        @Volatile
        private var INSTANCE: AppDatabase? = null

        /** v2 -> v3: adds the per-app expected response validation column. */
        val MIGRATION_2_3 = object : Migration(2, 3) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "ALTER TABLE app_configs ADD COLUMN expectedResponse TEXT NOT NULL DEFAULT 'DONE'"
                )
            }
        }

        /** v3 -> v4: adds the global default expected response column. */
        val MIGRATION_3_4 = object : Migration(3, 4) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "ALTER TABLE global_settings ADD COLUMN defaultExpectedResponse TEXT NOT NULL DEFAULT 'DONE'"
                )
            }
        }

        fun getInstance(context: Context): AppDatabase {
            return INSTANCE ?: synchronized(this) {
                INSTANCE ?: Room.databaseBuilder(
                    context.applicationContext,
                    AppDatabase::class.java,
                    "notification_catcher.db"
                )
                    .addMigrations(MIGRATION_2_3, MIGRATION_3_4)
                    // NOTE: the v1 schema is unknown, so the existing v1->v2
                    // upgrade could not be written as a Migration and relies on
                    // this fallback. Any FUTURE schema change MUST ship an
                    // explicit Migration instead, otherwise all user data
                    // (app configs + notification history) is silently wiped.
                    .fallbackToDestructiveMigration(dropAllTables = true)
                    .build()
                    .also { INSTANCE = it }
            }
        }
    }
}
