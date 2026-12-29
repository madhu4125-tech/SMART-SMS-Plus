package com.smartsmsplus.data.repository

import android.app.Application
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.smartsmsplus.data.db.MessageEntity
import com.smartsmsplus.data.db.SmartSmsDatabase
import com.smartsmsplus.data.db.ThreadEntity
import com.smartsmsplus.domain.model.Category
import com.smartsmsplus.domain.model.DeliveryStatus
import com.smartsmsplus.domain.model.ReminderStatus
import com.smartsmsplus.domain.model.SmsDirection
import com.smartsmsplus.domain.reminder.ReminderParser
import com.smartsmsplus.reminder.ReminderScheduler
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.LocalDateTime
import java.time.ZoneId

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class ReminderDeletedOriginalTest {

    private lateinit var app: Application
    private lateinit var db: SmartSmsDatabase
    private lateinit var repo: ReminderRepository

    @Before
    fun setUp() {
        app = ApplicationProvider.getApplicationContext()
        db = Room.inMemoryDatabaseBuilder(app, SmartSmsDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        repo = ReminderRepository(
            reminderDao = db.reminderDao(),
            messageDao = db.messageDao(),
            parser = ReminderParser(),
            scheduler = ReminderScheduler(app)
        )
    }

    @After
    fun tearDown() {
        db.close()
    }

    @Test
    fun deletedOriginalReminderUpdatesForSameSenderAndBlocksDifferentSender() = runBlocking {
        val ist = ZoneId.of("Asia/Kolkata")
        val received = LocalDateTime.of(2026, 12, 27, 10, 0).atZone(ist).toInstant().toEpochMilli()

        db.threadDao().upsert(
            ThreadEntity(
                threadId = 30L,
                rawAddress = "VM-IRCTCS-S",
                normalizedSender = "IRCTCS",
                displayName = "IRCTCS",
                category = Category.TRANSACTIONS.name,
                snippet = "PNR",
                lastMessageAt = received,
                unreadCount = 0
            )
        )
        db.messageDao().upsert(
            MessageEntity(
                smsId = 301L,
                threadId = 30L,
                address = "VM-IRCTCS-S",
                body = "PNR: 9988776655, Train No: 12727, DOJ: 06 Jan 2027, Dep: 18:30. Ticket confirmed.",
                timestamp = received,
                direction = SmsDirection.INCOMING.code,
                status = DeliveryStatus.NONE.code,
                isRead = true,
                isStarred = false,
                subId = 1,
                category = Category.TRANSACTIONS.name,
                otpCode = null,
                matchReason = "Rule"
            )
        )

        assertTrue(
            repo.processIncomingSms(
                smsId = 301L,
                threadId = 30L,
                rawAddress = "VM-IRCTCS-S",
                body = "PNR: 9988776655, Train No: 12727, DOJ: 06 Jan 2027, Dep: 18:30. Ticket confirmed.",
                timestamp = received
            )
        )
        val initial = db.reminderDao().getAll().single()
        assertEquals("IRCTCS", initial.normalizedSender)

        // Delete the original SMS while keeping the reminder active.
        db.messageDao().deleteById(301L)
        assertNull(db.messageDao().getById(301L))

        // Identical duplicate from same sender (nothing changed) -> dropped cleanly.
        val unchangedDup = repo.processIncomingSms(
            smsId = 302L,
            threadId = 30L,
            rawAddress = "AD-IRCTCS-T",
            body = "PNR: 9988776655, Train No: 12727, DOJ: 06 Jan 2027, Dep: 18:30. Ticket confirmed.",
            timestamp = received + 60_000L
        )
        assertFalse(unchangedDup)
        assertEquals(1, db.reminderDao().getAll().size)

        // Different sender with same PNR must NOT update OR cancel the reminder.
        val spoofUpdate = repo.processIncomingSms(
            smsId = 303L,
            threadId = 31L,
            rawAddress = "JK-SCAM-P",
            body = "PNR: 9988776655, Train No: 12727, DOJ: 06 Jan 2027, Dep: 22:00. Ticket confirmed.",
            timestamp = received + 90_000L
        )
        assertFalse(spoofUpdate)
        assertEquals(initial.eventTimeMillis, db.reminderDao().getById(initial.id)?.eventTimeMillis)

        val spoofCancel = repo.processIncomingSms(
            smsId = 304L,
            threadId = 31L,
            rawAddress = "JK-SCAM-P",
            body = "PNR: 9988776655 has been cancelled.",
            timestamp = received + 100_000L
        )
        assertFalse(spoofCancel)
        assertEquals(ReminderStatus.ACTIVE.name, db.reminderDao().getById(initial.id)?.status)

        // Same sender (different DLT header) with updated departure time MUST update the existing reminder.
        val updated = repo.processIncomingSms(
            smsId = 305L,
            threadId = 30L,
            rawAddress = "AD-IRCTCS-T",
            body = "PNR: 9988776655, Train No: 12727, DOJ: 06 Jan 2027, Dep: 19:45. Ticket confirmed.",
            timestamp = received + 120_000L
        )
        assertTrue(updated)
        val all = db.reminderDao().getAll()
        assertEquals(1, all.size)
        assertTrue(all.single().eventTimeMillis > initial.eventTimeMillis)
        assertEquals(ReminderStatus.ACTIVE.name, all.single().status)
    }
}
