package com.smartsmsplus.data.db

import android.app.Application
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class MigrationTest {

    @Test
    fun migrate1To3PreservesExistingDataAndCreatesRemindersTable() = runTest {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val dbFile = context.getDatabasePath("migration_test_1_2.db")
        dbFile.parentFile?.mkdirs()
        if (dbFile.exists()) dbFile.delete()

        // Build exact schema v1 matching exported app/schemas/.../1.json
        SQLiteDatabase.openOrCreateDatabase(dbFile, null).use { sqlite ->
            sqlite.execSQL(
                """
                CREATE TABLE IF NOT EXISTS `threads` (
                    `threadId` INTEGER NOT NULL,
                    `rawAddress` TEXT NOT NULL,
                    `normalizedSender` TEXT NOT NULL,
                    `displayName` TEXT NOT NULL,
                    `category` TEXT NOT NULL,
                    `snippet` TEXT NOT NULL,
                    `lastMessageAt` INTEGER NOT NULL,
                    `unreadCount` INTEGER NOT NULL,
                    `isPinned` INTEGER NOT NULL,
                    `preferredSubId` INTEGER NOT NULL,
                    `lastOtpCode` TEXT,
                    PRIMARY KEY(`threadId`)
                )
                """.trimIndent()
            )
            sqlite.execSQL(
                """
                CREATE TABLE IF NOT EXISTS `messages` (
                    `smsId` INTEGER NOT NULL,
                    `threadId` INTEGER NOT NULL,
                    `address` TEXT NOT NULL,
                    `body` TEXT NOT NULL,
                    `timestamp` INTEGER NOT NULL,
                    `direction` INTEGER NOT NULL,
                    `status` INTEGER NOT NULL,
                    `isRead` INTEGER NOT NULL,
                    `isStarred` INTEGER NOT NULL,
                    `subId` INTEGER NOT NULL,
                    `category` TEXT NOT NULL,
                    `otpCode` TEXT,
                    `matchReason` TEXT NOT NULL,
                    PRIMARY KEY(`smsId`),
                    FOREIGN KEY(`threadId`) REFERENCES `threads`(`threadId`) ON UPDATE NO ACTION ON DELETE CASCADE
                )
                """.trimIndent()
            )
            sqlite.execSQL("CREATE INDEX IF NOT EXISTS `index_messages_threadId_timestamp` ON `messages` (`threadId`, `timestamp`)")
            sqlite.execSQL("CREATE INDEX IF NOT EXISTS `index_messages_category_timestamp` ON `messages` (`category`, `timestamp`)")
            sqlite.execSQL(
                """
                CREATE VIRTUAL TABLE IF NOT EXISTS `messages_fts`
                USING FTS4(`address` TEXT NOT NULL, `body` TEXT NOT NULL, content=`messages`)
                """.trimIndent()
            )
            sqlite.execSQL(
                """
                CREATE TABLE IF NOT EXISTS `sender_rules` (
                    `normalizedSender` TEXT NOT NULL,
                    `category` TEXT NOT NULL,
                    `updatedAt` INTEGER NOT NULL,
                    PRIMARY KEY(`normalizedSender`)
                )
                """.trimIndent()
            )
            sqlite.execSQL(
                """
                CREATE TABLE IF NOT EXISTS `blocked_keywords` (
                    `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                    `keyword` TEXT NOT NULL,
                    `isRegex` INTEGER NOT NULL,
                    `createdAt` INTEGER NOT NULL
                )
                """.trimIndent()
            )

            // Seed v1 rows (pinned thread, starred message, rule, blocked keyword)
            sqlite.execSQL(
                "INSERT INTO `threads` VALUES (42, '+919876543210', '9876543210', 'Home', 'PERSONAL', 'Call me', 1700000000000, 1, 1, 2, NULL)"
            )
            sqlite.execSQL(
                "INSERT INTO `messages` VALUES (101, 42, '+919876543210', 'Call me when free', 1700000000000, 1, 0, 0, 1, 2, 'PERSONAL', NULL, 'Saved contact')"
            )
            sqlite.execSQL(
                "INSERT INTO `sender_rules` VALUES ('HDFCBK', 'TRANSACTIONS', 1700000000000)"
            )
            sqlite.execSQL(
                "INSERT INTO `blocked_keywords` VALUES (1, 'casino', 0, 1700000000000)"
            )
            sqlite.version = 1
        }

        val migrated = Room.databaseBuilder(context, SmartSmsDatabase::class.java, dbFile.absolutePath)
            .addMigrations(
                SmartSmsDatabase.MIGRATION_1_2,
                SmartSmsDatabase.MIGRATION_2_3,
                SmartSmsDatabase.MIGRATION_3_4
            )
            .allowMainThreadQueries()
            .build()

        try {
            val thread = migrated.threadDao().getById(42L)
            assertEquals("Home", thread?.displayName)
            assertTrue(thread?.isPinned == true)
            assertEquals(2, thread?.preferredSubId)

            val starred = migrated.messageDao().getStarredIds()
            assertEquals(listOf(101L), starred)

            val rules = migrated.ruleDao().getAllSenderRules()
            assertEquals(1, rules.size)
            assertEquals("HDFCBK", rules[0].normalizedSender)
            // v1 rules must retain their historical all-messages behavior after all migrations.
            assertTrue(rules[0].applyToExisting)

            val keywords = migrated.ruleDao().getAllBlockedKeywords()
            assertEquals(1, keywords.size)
            assertEquals("casino", keywords[0].keyword)

            val reminderId = migrated.reminderDao().insert(
                ReminderEntity(
                    type = "MOVIE",
                    status = "ACTIVE",
                    title = "Interstellar",
                    details = "Seats: F10",
                    eventTimeMillis = 1800000000000L,
                    remindAtMillis = 1799992800000L,
                    leadMinutes = 120,
                    createdAt = 1700000000000L,
                    normalizedSender = "BMSHOW"
                )
            )
            assertTrue(reminderId > 0L)
            val saved = migrated.reminderDao().getAll()
            assertEquals(1, saved.size)
            assertEquals("BMSHOW", saved[0].normalizedSender)
        } finally {
            migrated.close()
            dbFile.delete()
        }
    }

    @Test
    fun migrate3To4BackfillsNormalizedSenderFromLinkedMessages() = runTest {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val dbFile = context.getDatabasePath("migration_test_3_4.db")
        dbFile.parentFile?.mkdirs()
        if (dbFile.exists()) dbFile.delete()

        SQLiteDatabase.openOrCreateDatabase(dbFile, null).use { sqlite ->
            sqlite.execSQL(
                """
                CREATE TABLE IF NOT EXISTS `threads` (
                    `threadId` INTEGER NOT NULL,
                    `rawAddress` TEXT NOT NULL,
                    `normalizedSender` TEXT NOT NULL,
                    `displayName` TEXT NOT NULL,
                    `category` TEXT NOT NULL,
                    `snippet` TEXT NOT NULL,
                    `lastMessageAt` INTEGER NOT NULL,
                    `unreadCount` INTEGER NOT NULL,
                    `isPinned` INTEGER NOT NULL,
                    `preferredSubId` INTEGER NOT NULL,
                    `lastOtpCode` TEXT,
                    PRIMARY KEY(`threadId`)
                )
                """.trimIndent()
            )
            sqlite.execSQL(
                """
                CREATE TABLE IF NOT EXISTS `messages` (
                    `smsId` INTEGER NOT NULL,
                    `threadId` INTEGER NOT NULL,
                    `address` TEXT NOT NULL,
                    `body` TEXT NOT NULL,
                    `timestamp` INTEGER NOT NULL,
                    `direction` INTEGER NOT NULL,
                    `status` INTEGER NOT NULL,
                    `isRead` INTEGER NOT NULL,
                    `isStarred` INTEGER NOT NULL,
                    `subId` INTEGER NOT NULL,
                    `category` TEXT NOT NULL,
                    `otpCode` TEXT,
                    `matchReason` TEXT NOT NULL,
                    PRIMARY KEY(`smsId`),
                    FOREIGN KEY(`threadId`) REFERENCES `threads`(`threadId`) ON UPDATE NO ACTION ON DELETE CASCADE
                )
                """.trimIndent()
            )
            sqlite.execSQL("CREATE INDEX IF NOT EXISTS `index_messages_threadId_timestamp` ON `messages` (`threadId`, `timestamp`)")
            sqlite.execSQL("CREATE INDEX IF NOT EXISTS `index_messages_category_timestamp` ON `messages` (`category`, `timestamp`)")
            sqlite.execSQL(
                """
                CREATE VIRTUAL TABLE IF NOT EXISTS `messages_fts`
                USING FTS4(`address` TEXT NOT NULL, `body` TEXT NOT NULL, content=`messages`)
                """.trimIndent()
            )
            sqlite.execSQL(
                """
                CREATE TABLE IF NOT EXISTS `sender_rules` (
                    `normalizedSender` TEXT NOT NULL,
                    `category` TEXT NOT NULL,
                    `updatedAt` INTEGER NOT NULL,
                    `applyToExisting` INTEGER NOT NULL DEFAULT 1,
                    PRIMARY KEY(`normalizedSender`)
                )
                """.trimIndent()
            )
            sqlite.execSQL(
                """
                CREATE TABLE IF NOT EXISTS `blocked_keywords` (
                    `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                    `keyword` TEXT NOT NULL,
                    `isRegex` INTEGER NOT NULL,
                    `createdAt` INTEGER NOT NULL
                )
                """.trimIndent()
            )
            sqlite.execSQL(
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
            sqlite.execSQL("CREATE INDEX IF NOT EXISTS `index_reminders_eventTimeMillis` ON `reminders` (`eventTimeMillis`)")
            sqlite.execSQL("CREATE INDEX IF NOT EXISTS `index_reminders_smsId` ON `reminders` (`smsId`)")
            sqlite.execSQL("CREATE INDEX IF NOT EXISTS `index_reminders_referenceId` ON `reminders` (`referenceId`)")

            sqlite.execSQL(
                "INSERT INTO `threads` VALUES (1, 'VM-IRCTCS-S', 'IRCTCS', 'IRCTCS', 'TRANSACTIONS', 'PNR', 1700000000000, 0, 0, 1, NULL)"
            )
            sqlite.execSQL(
                "INSERT INTO `messages` VALUES (10, 1, 'VM-IRCTCS-S', 'PNR 1234567890', 1700000000000, 1, 0, 1, 0, 1, 'TRANSACTIONS', NULL, 'Rule')"
            )
            sqlite.execSQL(
                "INSERT INTO `reminders` VALUES (1, 10, 1, 'TRAIN', 'ACTIVE', 'Train 12727', '', '1234567890', NULL, 1800000000000, 1799992800000, 180, 0, 1700000000000, NULL)"
            )
            sqlite.execSQL(
                "INSERT INTO `reminders` VALUES (2, 999, 1, 'BUS', 'ACTIVE', 'Orphaned bus', '', 'BUS123', NULL, 1800000000000, 1799992800000, 120, 0, 1700000000000, NULL)"
            )
            sqlite.version = 3
        }

        val migrated = Room.databaseBuilder(context, SmartSmsDatabase::class.java, dbFile.absolutePath)
            .addMigrations(SmartSmsDatabase.MIGRATION_3_4)
            .allowMainThreadQueries()
            .build()

        try {
            val linked = migrated.reminderDao().getById(1L)
            val orphaned = migrated.reminderDao().getById(2L)
            assertEquals("IRCTCS", linked?.normalizedSender)
            assertEquals(null, orphaned?.normalizedSender)
        } finally {
            migrated.close()
            dbFile.delete()
        }
    }
}
