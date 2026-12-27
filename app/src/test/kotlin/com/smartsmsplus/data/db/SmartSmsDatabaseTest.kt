package com.smartsmsplus.data.db

import android.app.Application
import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.smartsmsplus.data.repository.SmsRepository
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class SmartSmsDatabaseTest {
    private lateinit var db: SmartSmsDatabase

    @Before
    fun setup() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        db = Room.inMemoryDatabaseBuilder(context, SmartSmsDatabase::class.java)
            .allowMainThreadQueries()
            .build()
    }

    @After
    fun teardown() {
        db.close()
    }

    @Test
    fun ftsSearchAndEscapedDisplayNameLookupWorkCorrectly() = runTest {
        db.threadDao().upsert(
            ThreadEntity(
                threadId = 10L,
                rawAddress = "+919876543210",
                normalizedSender = "9876543210",
                displayName = "Home",
                category = "PERSONAL",
                snippet = "Reach safely",
                lastMessageAt = 1_000L,
                unreadCount = 1
            )
        )
        db.threadDao().upsert(
            ThreadEntity(
                threadId = 20L,
                rawAddress = "VM-TEST",
                normalizedSender = "TEST",
                displayName = "Offer_100%",
                category = "PROMOTIONS",
                snippet = "Special deal",
                lastMessageAt = 2_000L,
                unreadCount = 0
            )
        )
        db.messageDao().upsertAll(
            listOf(
                MessageEntity(
                    smsId = 1L,
                    threadId = 10L,
                    address = "+919876543210",
                    body = "Please buy milk on the way home",
                    timestamp = 1_000L,
                    direction = 1,
                    status = 0,
                    isRead = false,
                    category = "PERSONAL"
                ),
                MessageEntity(
                    smsId = 2L,
                    threadId = 20L,
                    address = "VM-TEST",
                    body = "Flat discount voucher",
                    timestamp = 2_000L,
                    direction = 1,
                    status = 0,
                    isRead = true,
                    category = "PROMOTIONS"
                )
            )
        )

        val ftsHits = db.messageDao().search("milk*")
        assertEquals(listOf(1L), ftsHits.map { it.smsId })

        val homeHits = db.messageDao().searchByDisplayName("%${SmsRepository.escapeLikePattern("Home")}%")
        assertEquals(listOf(1L), homeHits.map { it.smsId })

        // Literal % and _ must NOT behave as SQL wildcards.
        val literalWildcardHits = db.messageDao().searchByDisplayName("%${SmsRepository.escapeLikePattern("Offer_100%")}%")
        assertEquals(listOf(2L), literalWildcardHits.map { it.smsId })

        val names = db.threadDao().getDisplayNamesByIds(listOf(10L, 20L))
            .associate { it.threadId to it.displayName }
        assertEquals("Home", names[10L])
        assertEquals("Offer_100%", names[20L])
    }

    @Test
    fun cleanupAndReminderDaoQueriesBehaveAsExpected() = runTest {
        db.threadDao().upsert(
            ThreadEntity(
                threadId = 1L,
                rawAddress = "VK-OTP",
                normalizedSender = "OTP",
                displayName = "OTP",
                category = "OTP",
                snippet = "code",
                lastMessageAt = 100L,
                unreadCount = 1
            )
        )
        db.messageDao().upsertAll(
            listOf(
                MessageEntity(1L, 1L, "VK-OTP", "111111 is your OTP", 100L, 1, 0, isRead = true, isStarred = false, category = "OTP"),
                MessageEntity(2L, 1L, "VK-OTP", "222222 is your OTP", 200L, 1, 0, isRead = false, isStarred = false, category = "OTP"),
                MessageEntity(3L, 1L, "VK-OTP", "333333 is your OTP", 300L, 1, 0, isRead = true, isStarred = true, category = "OTP")
            )
        )

        assertEquals(3, db.messageDao().countInThread(1L))
        assertEquals(1, db.messageDao().countUnreadInThread(1L))
        assertEquals(1, db.messageDao().countDeletableOlderThan("OTP", 500L))
        assertEquals(listOf(1L), db.messageDao().getDeletableSmsIdsOlderThan("OTP", 500L))
        // Transactions are never auto-deleted even when read, unstarred, and unpinned.
        db.messageDao().upsert(
            MessageEntity(4L, 1L, "HDFCBK", "Rs. 500 debited", 100L, 1, 0, isRead = true, isStarred = false, category = "TRANSACTIONS")
        )
        assertEquals(0, db.messageDao().countDeletableOlderThan("TRANSACTIONS", 500L))
        db.messageDao().deleteByIds(listOf(1L))
        assertEquals(3, db.messageDao().countInThread(1L))

        val rId = db.reminderDao().insert(
            ReminderEntity(
                type = "TRAIN",
                status = "ACTIVE",
                title = "Train 12727",
                details = "PNR: 4521893041",
                referenceId = "4521893041",
                eventTimeMillis = 50_000L,
                remindAtMillis = 40_000L,
                leadMinutes = 180,
                createdAt = 10_000L
            )
        )
        assertEquals(1, db.reminderDao().findActiveByReferenceId("4521893041").size)
        db.reminderDao().updateStatus(rId, "CANCELLED")
        assertTrue(db.reminderDao().findActiveByReferenceId("4521893041").isEmpty())
    }
}
