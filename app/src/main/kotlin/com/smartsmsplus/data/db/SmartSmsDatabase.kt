package com.smartsmsplus.data.db

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

@Database(
    entities = [
        ThreadEntity::class,
        MessageEntity::class,
        MessageFtsEntity::class,
        SenderRuleEntity::class,
        BlockedKeywordEntity::class,
        ReminderEntity::class
    ],
    version = 4,
    exportSchema = true
)
abstract class SmartSmsDatabase : RoomDatabase() {
    abstract fun threadDao(): ThreadDao
    abstract fun messageDao(): MessageDao
    abstract fun ruleDao(): RuleDao
    abstract fun reminderDao(): ReminderDao

    companion object {
        const val DB_NAME = "smart_sms.db"

        val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `reminders` (
                        `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                        `smsId` INTEGER,
                        `threadId` INTEGER,
                        `type` TEXT NOT NULL,
                        `status` TEXT NOT NULL,
                        `title` TEXT NOT NULL,
                        `details` TEXT NOT NULL,
                        `referenceId` TEXT,
                        `location` TEXT,
                        `eventTimeMillis` INTEGER NOT NULL,
                        `remindAtMillis` INTEGER NOT NULL,
                        `leadMinutes` INTEGER NOT NULL,
                        `isManual` INTEGER NOT NULL,
                        `createdAt` INTEGER NOT NULL,
                        `notifiedAt` INTEGER
                    )
                    """.trimIndent()
                )
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS `index_reminders_eventTimeMillis` ON `reminders` (`eventTimeMillis`)"
                )
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS `index_reminders_smsId` ON `reminders` (`smsId`)"
                )
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS `index_reminders_referenceId` ON `reminders` (`referenceId`)"
                )
            }
        }

        val MIGRATION_2_3 = object : Migration(2, 3) {
            override fun migrate(db: SupportSQLiteDatabase) {
                // Existing manual rules historically applied to every message.
                db.execSQL(
                    "ALTER TABLE `sender_rules` ADD COLUMN `applyToExisting` INTEGER NOT NULL DEFAULT 1"
                )
            }
        }

        val MIGRATION_3_4 = object : Migration(3, 4) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "ALTER TABLE `reminders` ADD COLUMN `normalizedSender` TEXT"
                )
                val updates = ArrayList<Pair<Long, String>>()
                db.query(
                    """
                    SELECT r.`id`, m.`address`
                    FROM `reminders` r
                    INNER JOIN `messages` m ON r.`smsId` = m.`smsId`
                    """.trimIndent()
                ).use { cursor ->
                    while (cursor.moveToNext()) {
                        val id = cursor.getLong(0)
                        val address = cursor.getString(1).orEmpty()
                        val normalized = com.smartsmsplus.domain.model.DisplayFormatters.normalizeSenderKey(address)
                        if (normalized.isNotEmpty()) {
                            updates.add(id to normalized)
                        }
                    }
                }
                updates.forEach { (id, normalized) ->
                    db.execSQL(
                        "UPDATE `reminders` SET `normalizedSender` = ? WHERE `id` = ?",
                        arrayOf<Any>(normalized, id)
                    )
                }
            }
        }

        fun create(context: Context): SmartSmsDatabase =
            Room.databaseBuilder(
                context.applicationContext,
                SmartSmsDatabase::class.java,
                DB_NAME
            )
                .addMigrations(MIGRATION_1_2, MIGRATION_2_3, MIGRATION_3_4)
                .build()
    }
}
