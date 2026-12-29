package com.smartsmsplus.data.repository

import android.Manifest
import android.app.AlarmManager
import android.app.Application
import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import android.provider.Telephony
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.smartsmsplus.data.db.MessageEntity
import com.smartsmsplus.data.db.SmartSmsDatabase
import com.smartsmsplus.data.db.ThreadEntity
import com.smartsmsplus.data.telephony.ContactResolver
import com.smartsmsplus.data.telephony.SimManager
import com.smartsmsplus.data.telephony.TelephonySmsSync
import com.smartsmsplus.domain.categorizer.RuleEngine
import com.smartsmsplus.domain.cleanup.RetentionConfig
import com.smartsmsplus.domain.model.Category
import com.smartsmsplus.domain.model.InboxFilter
import com.smartsmsplus.domain.model.ReminderStatus
import com.smartsmsplus.domain.model.ReminderTimeHints
import com.smartsmsplus.domain.reminder.ReminderParser
import com.smartsmsplus.reminder.ReminderScheduler
import com.smartsmsplus.sms.SmsSender
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowContentResolver
import java.time.LocalDateTime
import java.time.ZoneId
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class SmsRepositoryRegressionTest {
    private lateinit var app: Application
    private lateinit var db: SmartSmsDatabase
    private lateinit var fakeProvider: FakeSmsContentProvider
    private lateinit var contactResolver: ContactResolver
    private lateinit var simManager: SimManager
    private lateinit var smsSender: SmsSender
    private lateinit var smsSync: TelephonySmsSync

    private var fakeNowMs: Long = 1_800_000_000_000L
    private var defaultSmsFlag: Boolean = true
    private lateinit var otpTicker: MutableSharedFlow<Unit>
    private lateinit var repository: SmsRepository

    @Before
    fun setup() {
        app = ApplicationProvider.getApplicationContext()
        shadowOf(app).grantPermissions(Manifest.permission.READ_SMS)

        fakeProvider = FakeSmsContentProvider()
        fakeProvider.attachInfo(app, null)
        ShadowContentResolver.registerProviderInternal("sms", fakeProvider)

        db = Room.inMemoryDatabaseBuilder(app, SmartSmsDatabase::class.java)
            .allowMainThreadQueries()
            .build()

        contactResolver = ContactResolver(app)
        simManager = SimManager(app)
        smsSender = SmsSender(app, db.threadDao(), db.messageDao(), contactResolver, simManager)
        smsSync = TelephonySmsSync(
            context = app,
            threadDao = db.threadDao(),
            messageDao = db.messageDao(),
            ruleDao = db.ruleDao(),
            contactResolver = contactResolver,
            ruleEngine = RuleEngine()
        )
        otpTicker = MutableSharedFlow(replay = 1, extraBufferCapacity = 4)
        otpTicker.tryEmit(Unit)

        repository = SmsRepository(
            context = app,
            threadDao = db.threadDao(),
            messageDao = db.messageDao(),
            ruleDao = db.ruleDao(),
            smsSync = smsSync,
            simManager = simManager,
            smsSender = smsSender,
            nowProvider = { fakeNowMs },
            otpRefreshTicker = otpTicker,
            isDefaultSmsApp = { defaultSmsFlag }
        )
    }

    @After
    fun teardown() {
        db.close()
    }

    @Test
    fun deleteMessageAndThreadFailClosedWhenProviderThrowsOrReturnsZero() = runBlocking {
        seedThread(1L, "HDFCBK", "PERSONAL")
        seedMessage(10L, 1L, "HDFCBK", "Hello", fakeNowMs - 1_000L, "PERSONAL")
        fakeProvider.rows[10L] = FakeSmsRow(10L, 1L, "HDFCBK", "Hello", fakeNowMs - 1_000L, isRead = true)

        // Case 1: Provider throws SecurityException
        fakeProvider.deleteBehavior = { _, _, _ -> throw SecurityException("denied") }
        val msgThrow = repository.deleteMessagePermanently(10L, 1L)
        assertTrue(msgThrow.isFailure)
        assertNotNull(db.messageDao().getById(10L))

        val threadThrow = repository.deleteThreadsPermanently(listOf(1L))
        assertTrue(threadThrow.isFailure)
        assertNotNull(db.threadDao().getById(1L))

        // Case 2: Provider silently returns 0 while row still exists
        fakeProvider.deleteBehavior = { _, _, _ -> 0 }
        val msgZero = repository.deleteMessagePermanently(10L, 1L)
        assertTrue(msgZero.isFailure)
        assertNotNull(db.messageDao().getById(10L))

        val threadZero = repository.deleteThreadsPermanently(listOf(1L))
        assertTrue(threadZero.isFailure)
        assertNotNull(db.threadDao().getById(1L))
    }

    @Test
    fun partialBatchDeletionRemovesOnlyConfirmedGoneRowsAndReportsAccurateCounts() = runBlocking {
        seedThread(1L, "PROMO", "PROMOTIONS")
        seedMessage(101L, 1L, "PROMO", "Sale 1", fakeNowMs - 500_000L, "PROMOTIONS", isRead = true)
        seedMessage(102L, 1L, "PROMO", "Sale 2", fakeNowMs - 400_000L, "PROMOTIONS", isRead = true)
        fakeProvider.rows[101L] = FakeSmsRow(101L, 1L, "PROMO", "Sale 1", fakeNowMs - 500_000L, isRead = true)
        fakeProvider.rows[102L] = FakeSmsRow(102L, 1L, "PROMO", "Sale 2", fakeNowMs - 400_000L, isRead = true)

        // Delete only removes smsId 101 and leaves 102 intact in provider.
        fakeProvider.deleteBehavior = { _, _, _ ->
            fakeProvider.rows.remove(101L)
            1
        }

        val outcome = repository.cleanupCategoryNow(Category.PROMOTIONS)
        assertTrue(outcome.isFailure)
        assertTrue(outcome.exceptionOrNull()?.message?.contains("Deleted 1 message(s); 1 could not be deleted") == true)
        assertNull(db.messageDao().getById(101L))
        assertNotNull(db.messageDao().getById(102L))

        // Partial multi-thread deletion: thread 2 succeeds completely, thread 1 retains row 102.
        seedThread(2L, "SPAM", "SPAM")
        seedMessage(201L, 2L, "SPAM", "Win prize", fakeNowMs - 300_000L, "SPAM", isRead = true)
        fakeProvider.rows[201L] = FakeSmsRow(201L, 2L, "SPAM", "Win prize", fakeNowMs - 300_000L, isRead = true)
        fakeProvider.deleteBehavior = { _, _, args ->
            if (args?.firstOrNull() == "2") {
                fakeProvider.rows.remove(201L)
                1
            } else {
                0
            }
        }

        val threadOutcome = repository.deleteThreadsPermanently(listOf(1L, 2L))
        assertTrue(threadOutcome.isFailure)
        assertTrue(threadOutcome.exceptionOrNull()?.message?.contains("Deleted 1 conversation(s); 1 could not be deleted") == true)
        assertNotNull(db.threadDao().getById(1L))
        assertNull(db.threadDao().getById(2L))
    }

    @Test
    fun batchMessageStarAndDeleteWorkWithPartialFailureVerification() = runBlocking {
        seedThread(1L, "HDFCBK", "PERSONAL")
        seedMessage(11L, 1L, "HDFCBK", "First", fakeNowMs - 3_000L, "PERSONAL", isRead = true)
        seedMessage(12L, 1L, "HDFCBK", "Second", fakeNowMs - 2_000L, "PERSONAL", isRead = true)
        seedMessage(13L, 1L, "HDFCBK", "Third", fakeNowMs - 1_000L, "PERSONAL", isRead = true)
        listOf(11L, 12L, 13L).forEach { id ->
            fakeProvider.rows[id] = FakeSmsRow(id, 1L, "HDFCBK", "msg $id", fakeNowMs, isRead = true)
        }

        // Batch star & unstar
        repository.setMessagesStarred(listOf(11L, 12L), starred = true)
        assertEquals(true, db.messageDao().getById(11L)?.isStarred)
        assertEquals(true, db.messageDao().getById(12L)?.isStarred)
        assertEquals(false, db.messageDao().getById(13L)?.isStarred)

        repository.setMessagesStarred(listOf(11L, 12L), starred = false)
        assertEquals(false, db.messageDao().getById(11L)?.isStarred)
        assertEquals(false, db.messageDao().getById(12L)?.isStarred)

        // Partial batch delete removes only confirmed-gone message (11L) and keeps 12L and 13L.
        fakeProvider.deleteBehavior = { _, _, _ ->
            fakeProvider.rows.remove(11L)
            1
        }
        val partial = repository.deleteMessagesPermanently(listOf(11L, 12L), threadId = 1L)
        assertTrue(partial.isFailure)
        assertTrue(partial.exceptionOrNull()?.message?.contains("Deleted 1 message(s); 1 could not be deleted") == true)
        assertNull(db.messageDao().getById(11L))
        assertNotNull(db.messageDao().getById(12L))
        assertNotNull(db.messageDao().getById(13L))

        // Deleting remaining messages clears the empty thread row.
        fakeProvider.deleteBehavior = null
        val rest = repository.deleteMessagesPermanently(listOf(12L, 13L), threadId = 1L)
        assertEquals(Result.success(2), rest)
        assertNull(db.threadDao().getById(1L))
    }

    @Test
    fun autoCleanupRechecksEligibilityAndProtectsSensitiveMessages() = runBlocking {
        val oldTs = fakeNowMs - 10L * 24L * 60L * 60L * 1000L
        seedThread(1L, "PROMO", "PROMOTIONS", isPinned = false)
        seedThread(2L, "PINNED", "PROMOTIONS", isPinned = true)

        seedMessage(1L, 1L, "PROMO", "Old read promo", oldTs, "PROMOTIONS", isRead = true, isStarred = false)
        seedMessage(2L, 1L, "PROMO", "Unread promo", oldTs, "PROMOTIONS", isRead = false, isStarred = false)
        seedMessage(3L, 1L, "PROMO", "Starred promo", oldTs, "PROMOTIONS", isRead = true, isStarred = true)
        seedMessage(4L, 1L, "HDFCBK", "Rs 500 debited", oldTs, "TRANSACTIONS", isRead = true, isStarred = false)
        seedMessage(5L, 2L, "PINNED", "Pinned promo", oldTs, "PROMOTIONS", isRead = true, isStarred = false)
        seedMessage(6L, 1L, "PROMO", "Protected just before delete", oldTs, "PROMOTIONS", isRead = true, isStarred = false)

        listOf(1L, 2L, 3L, 4L, 5L, 6L).forEach { id ->
            fakeProvider.rows[id] = FakeSmsRow(id, if (id == 5L) 2L else 1L, "PROMO", "body", oldTs, isRead = id != 2L)
        }

        // Verify recheck excludes a message that gets starred before deletion.
        db.messageDao().setStarred(6L, true)
        val result = repository.runAutoCleanup(RetentionConfig(promoRetentionDays = 7))
        assertEquals(Result.success(1), result)
        assertNull(db.messageDao().getById(1L))
        assertNotNull(db.messageDao().getById(2L))
        assertNotNull(db.messageDao().getById(3L))
        assertNotNull(db.messageDao().getById(4L))
        assertNotNull(db.messageDao().getById(5L))
        assertNotNull(db.messageDao().getById(6L))
    }

    @Test
    fun markReadReportsProviderFailureAndLeavesRoomStateUnchanged() = runBlocking {
        seedThread(1L, "HDFCBK", "PERSONAL", unreadCount = 1)
        seedMessage(11L, 1L, "HDFCBK", "Hello", fakeNowMs - 1_000L, "PERSONAL", isRead = false)
        fakeProvider.rows[11L] = FakeSmsRow(11L, 1L, "HDFCBK", "Hello", fakeNowMs - 1_000L, isRead = false)
        fakeProvider.updateBehavior = { _, _, _, _ -> throw SecurityException("provider write denied") }

        val result = repository.markThreadRead(1L)
        assertTrue(result.isFailure)
        assertEquals(false, db.messageDao().getById(11L)?.isRead)
        assertEquals(1, db.threadDao().getById(1L)?.unreadCount)
    }

    @Test
    fun localReadMarksSurviveReconcileWhenNotDefaultSmsApp() = runBlocking {
        seedThread(1L, "HDFCBK", "PERSONAL", unreadCount = 1)
        seedMessage(11L, 1L, "HDFCBK", "Hello", fakeNowMs - 1_000L, "PERSONAL", isRead = false)
        fakeProvider.rows[11L] = FakeSmsRow(11L, 1L, "HDFCBK", "Hello", fakeNowMs - 1_000L, isRead = false)

        seedThread(2L, "MOM", "PERSONAL", unreadCount = 1)
        seedMessage(21L, 2L, "MOM", "Call me", fakeNowMs - 500L, "PERSONAL", isRead = false)
        fakeProvider.rows[21L] = FakeSmsRow(21L, 2L, "MOM", "Call me", fakeNowMs - 500L, isRead = true)

        defaultSmsFlag = false
        assertTrue(repository.markThreadRead(1L, isRead = true).isSuccess)
        assertEquals(true, db.messageDao().getById(11L)?.isRead)
        assertEquals(0, db.threadDao().getById(1L)?.unreadCount)

        // Simulate app restart with a fresh TelephonySmsSync instance.
        val restartedSync = TelephonySmsSync(
            context = app,
            threadDao = db.threadDao(),
            messageDao = db.messageDao(),
            ruleDao = db.ruleDao(),
            contactResolver = contactResolver,
            ruleEngine = RuleEngine()
        )
        assertTrue(restartedSync.reconcileWithProvider())

        // Thread 1 stays read locally even though provider still says unread.
        assertEquals(true, db.messageDao().getById(11L)?.isRead)
        assertEquals(0, db.threadDao().getById(1L)?.unreadCount)
        // Thread 2 (no local override) still adopts external read state from provider.
        assertEquals(true, db.messageDao().getById(21L)?.isRead)
        assertEquals(0, db.threadDao().getById(2L)?.unreadCount)

        // Once the provider catches up, the override clears and later external unread flips sync normally.
        fakeProvider.rows[11L] = fakeProvider.rows[11L]!!.copy(isRead = true)
        assertTrue(restartedSync.reconcileWithProvider())
        fakeProvider.rows[11L] = fakeProvider.rows[11L]!!.copy(isRead = false)
        assertTrue(restartedSync.reconcileWithProvider())
        assertEquals(false, db.messageDao().getById(11L)?.isRead)
        assertEquals(1, db.threadDao().getById(1L)?.unreadCount)
    }

    @Test
    fun bulkMarkReadHandlesMixedOtpThreadsAndRespectsDefaultSmsRole() = runBlocking {
        val recentOtpTs = fakeNowMs - 60_000L
        // Mixed thread: latest message is TRANSACTIONS, but contains a recent OTP message.
        seedThread(1L, "HDFCBK", "TRANSACTIONS", unreadCount = 2)
        seedMessage(11L, 1L, "HDFCBK", "123456 is your OTP", recentOtpTs, "OTP", isRead = false, otpCode = "123456")
        seedMessage(12L, 1L, "HDFCBK", "Rs 100 debited", fakeNowMs - 10_000L, "TRANSACTIONS", isRead = false)
        // Pure personal unread thread (not in OTP tab).
        seedThread(2L, "MOM", "PERSONAL", unreadCount = 1)
        seedMessage(21L, 2L, "MOM", "Call me", fakeNowMs - 5_000L, "PERSONAL", isRead = false)

        // When NOT default SMS app: Room updates, provider update is NOT invoked.
        defaultSmsFlag = false
        fakeProvider.updateCount.set(0)
        repository.markFilterRead(InboxFilter.OTP)
        assertEquals(0, fakeProvider.updateCount.get())
        assertEquals(0, db.threadDao().getById(1L)?.unreadCount)
        assertEquals(true, db.messageDao().getById(11L)?.isRead)
        assertEquals(1, db.threadDao().getById(2L)?.unreadCount)

        // Reset to unread, switch to default SMS app: both Room and provider update.
        repository.markThreadRead(1L, isRead = false)
        assertEquals(2, db.threadDao().getById(1L)?.unreadCount)
        defaultSmsFlag = true
        fakeProvider.updateCount.set(0)
        repository.markFilterRead(InboxFilter.OTP)
        assertEquals(1, fakeProvider.updateCount.get())
        assertEquals(0, db.threadDao().getById(1L)?.unreadCount)
        assertEquals(1, db.threadDao().getById(2L)?.unreadCount)
    }

    @Test
    fun overrideSenderCategoryWithApplyFalseOnlySavesFutureRule() = runBlocking {
        seedThread(1L, "POWERCO", "PERSONAL")
        seedMessage(1L, 1L, "POWERCO", "Bill due", fakeNowMs - 1_000L, "PERSONAL")

        repository.overrideSenderCategory(
            normalizedSender = "POWERCO",
            category = Category.OTHERS,
            applyToExisting = false,
            fallbackThreadIds = listOf(1L)
        )

        assertEquals("OTHERS", db.ruleDao().getSenderRule("POWERCO")?.category)
        assertEquals("PERSONAL", db.threadDao().getById(1L)?.category)
        assertEquals("PERSONAL", db.messageDao().getById(1L)?.category)

        repository.overrideSenderCategory(
            normalizedSender = "POWERCO",
            category = Category.OTHERS,
            applyToExisting = true,
            fallbackThreadIds = listOf(1L)
        )
        assertEquals("OTHERS", db.threadDao().getById(1L)?.category)
        assertEquals("OTHERS", db.messageDao().getById(1L)?.category)
    }

    @Test
    fun futureOnlySenderRuleDoesNotRecategorizeHistoricalMessagesOnFullSync() = runBlocking {
        seedThread(1L, "POWERCO", "PROMOTIONS")
        seedMessage(1L, 1L, "POWERCO", "Hello old", fakeNowMs - 1_000L, "PROMOTIONS", isRead = true)
        fakeProvider.rows[1L] = FakeSmsRow(
            1L, 1L, "POWERCO", "Hello old", fakeNowMs - 1_000L, isRead = true
        )

        repository.overrideSenderCategory(
            normalizedSender = "POWERCO",
            category = Category.OTHERS,
            applyToExisting = false,
            fallbackThreadIds = listOf(1L)
        )
        fakeProvider.rows[2L] = FakeSmsRow(
            2L, 1L, "POWERCO", "Hello new", fakeNowMs + 1_000L, isRead = true
        )

        assertTrue(smsSync.syncInbox(forceFull = true))
        assertEquals("PROMOTIONS", db.messageDao().getById(1L)?.category)
        assertEquals("OTHERS", db.messageDao().getById(2L)?.category)
    }

    @Test
    fun searchAppliesCategoryBeforeLimitingToHundredResults() = runBlocking {
        seedThread(1L, "PROMO", "PROMOTIONS")
        seedThread(2L, "HDFCBK", "TRANSACTIONS")

        val promoMessages = (1L..110L).map { idx ->
            MessageEntity(
                smsId = idx,
                threadId = 1L,
                address = "PROMO",
                body = "Special invoice offer $idx",
                timestamp = fakeNowMs + idx,
                direction = 1,
                status = 0,
                isRead = true,
                category = "PROMOTIONS"
            )
        }
        val olderTx = MessageEntity(
            smsId = 500L,
            threadId = 2L,
            address = "HDFCBK",
            body = "Older invoice paid Rs 900",
            timestamp = fakeNowMs - 1_000L,
            direction = 1,
            status = 0,
            isRead = true,
            category = "TRANSACTIONS"
        )
        db.messageDao().upsertAll(promoMessages + olderTx)

        val txResults = repository.searchMessages("invoice", InboxFilter.TRANSACTIONS)
        assertEquals(listOf(500L), txResults.map { it.smsId })
    }

    @Test
    fun openOtpTabDropsExpiredMixedThreadWhenTickerEmits() = runBlocking {
        val otpTs = fakeNowMs - TelephonySmsSync.RECENT_OTP_WINDOW_MS + 30_000L
        seedThread(1L, "HDFCBK", "TRANSACTIONS")
        seedMessage(1L, 1L, "HDFCBK", "654321 is your OTP", otpTs, "OTP", otpCode = "654321")

        val emissions = CopyOnWriteArrayList<List<Long>>()
        val job = launch {
            repository.observeThreads(InboxFilter.OTP).collect { list ->
                emissions.add(list.map { it.threadId })
            }
        }

        // Wait until initial emission includes the mixed thread with recent OTP.
        assertTrue(repository.observeThreads(InboxFilter.OTP).first().any { it.threadId == 1L })

        // Advance clock past the 24h expiry window and emit a refresh tick.
        fakeNowMs += 120_000L
        otpTicker.tryEmit(Unit)

        var sawEmpty = false
        val deadline = System.currentTimeMillis() + 2_000L
        while (System.currentTimeMillis() < deadline) {
            if (emissions.any { it.isEmpty() }) {
                sawEmpty = true
                break
            }
            kotlinx.coroutines.delay(25L)
        }
        job.cancel()
        assertTrue("Expected open OTP tab to drop expired mixed thread after tick", sawEmpty)
    }

    @Test
    fun overlappingSyncRequestsAreQueuedAndNotDropped() = runBlocking {
        fakeProvider.rows[1L] = FakeSmsRow(1L, 1L, "HDFCBK", "Msg 1", fakeNowMs, isRead = true)
        val firstQueryEntered = CountDownLatch(1)
        val allowFirstQueryFinish = CountDownLatch(1)
        val queryCount = AtomicInteger(0)

        fakeProvider.onQuery = { projection ->
            // Only gate the sync queries (which ask for BODY), not reconcile queries.
            if (projection?.contains(Telephony.Sms.BODY) == true) {
                val n = queryCount.incrementAndGet()
                if (n == 1) {
                    firstQueryEntered.countDown()
                    allowFirstQueryFinish.await(3, TimeUnit.SECONDS)
                } else {
                    // Second pass sees a newly arrived message.
                    fakeProvider.rows[2L] = FakeSmsRow(2L, 1L, "HDFCBK", "Msg 2", fakeNowMs + 100L, isRead = true)
                }
            }
        }

        val first = async(kotlinx.coroutines.Dispatchers.Default) { smsSync.syncInbox(forceFull = false) }
        assertTrue(firstQueryEntered.await(3, TimeUnit.SECONDS))

        val second = async(kotlinx.coroutines.Dispatchers.Default) { smsSync.syncInbox(forceFull = true) }
        // Give the second coroutine a moment to enqueue while the first holds the worker.
        kotlinx.coroutines.delay(100L)
        allowFirstQueryFinish.countDown()

        assertTrue(first.await())
        assertTrue(second.await())
        assertTrue("Expected a follow-up sync pass, saw ${queryCount.get()}", queryCount.get() >= 2)
        assertNotNull(db.messageDao().getById(2L))
    }

    @Test
    fun reminderRepositoryHoldsAmbiguousDateWithoutAlarmAndNotesDefaultTime() = runBlocking {
        val ist = ZoneId.of("Asia/Kolkata")
        val received = LocalDateTime.of(2026, 12, 27, 10, 0).atZone(ist).toInstant().toEpochMilli()
        val repo = ReminderRepository(
            reminderDao = db.reminderDao(),
            messageDao = db.messageDao(),
            parser = ReminderParser(),
            scheduler = ReminderScheduler(app)
        )

        val alarmManager = shadowOf(app.getSystemService(AlarmManager::class.java))
        val initialAlarms = alarmManager.scheduledAlarms.size

        // Ambiguous numeric date 03/04/2027 (no alarm scheduled until confirmed)
        repo.processIncomingSms(
            smsId = 1L,
            threadId = 1L,
            rawAddress = "VM-IRCTCS-S",
            body = "PNR: 4521893041, Train No: 12727, DOJ: 03/04/2027, Dep: 17:15. Ticket confirmed.",
            timestamp = received
        )
        val ambiguous = db.reminderDao().getBySmsId(1L)
        assertNotNull(ambiguous)
        assertEquals(ReminderStatus.NEEDS_CONFIRMATION.name, ambiguous?.status)
        assertEquals(initialAlarms, alarmManager.scheduledAlarms.size)

        // Bill due date with no time -> held in NEEDS_CONFIRMATION with no alarm scheduled
        repo.processIncomingSms(
            smsId = 2L,
            threadId = 2L,
            rawAddress = "HDFCBK-T",
            body = "HDFC Credit Card ending XX1234 bill due on 05 Jan 2027. Total amount due Rs. 4,500.",
            timestamp = received
        )
        val missingTimeBill = db.reminderDao().getBySmsId(2L)
        assertNotNull(missingTimeBill)
        assertEquals(ReminderStatus.NEEDS_CONFIRMATION.name, missingTimeBill?.status)
        assertTrue(ReminderTimeHints.hasMissingTimeNote(missingTimeBill!!.details))
        assertEquals(ReminderTimeHints.TIME_NOT_FOUND_NOTE, missingTimeBill.details.substringAfterLast("· ").trim())
        assertFalse(missingTimeBill.details.contains(ReminderTimeHints.DEFAULT_TIME_NOTE, ignoreCase = true))
        assertEquals(initialAlarms, alarmManager.scheduledAlarms.size)
    }

    @Test
    fun reminderCancellationRequiresOriginalSender() = runBlocking {
        val ist = ZoneId.of("Asia/Kolkata")
        val received = LocalDateTime.of(2026, 12, 27, 10, 0).atZone(ist).toInstant().toEpochMilli()
        val repo = ReminderRepository(
            reminderDao = db.reminderDao(),
            messageDao = db.messageDao(),
            parser = ReminderParser(),
            scheduler = ReminderScheduler(app)
        )

        // Seed original thread & message so sender lookup can resolve smsId = 10L
        seedThread(threadId = 10L, sender = "IRCTCS", category = Category.TRANSACTIONS.name)
        seedMessage(
            smsId = 10L,
            threadId = 10L,
            address = "VM-IRCTCS-S",
            body = "PNR: 4521893041, Train No: 12727, DOJ: 05 Jan 2027, Dep: 17:15. Ticket confirmed.",
            timestamp = received,
            category = Category.TRANSACTIONS.name
        )
        repo.processIncomingSms(
            smsId = 10L,
            threadId = 10L,
            rawAddress = "VM-IRCTCS-S",
            body = "PNR: 4521893041, Train No: 12727, DOJ: 05 Jan 2027, Dep: 17:15. Ticket confirmed.",
            timestamp = received
        )
        assertEquals(ReminderStatus.ACTIVE.name, db.reminderDao().getBySmsId(10L)?.status)

        // Spoofed/different sender with same PNR must NOT cancel the reminder
        val spoofCancelled = repo.processIncomingSms(
            smsId = 11L,
            threadId = 11L,
            rawAddress = "JK-SCAM-P",
            body = "PNR: 4521893041 has been cancelled.",
            timestamp = received + 60_000L
        )
        assertFalse(spoofCancelled)
        assertEquals(ReminderStatus.ACTIVE.name, db.reminderDao().getBySmsId(10L)?.status)

        // Same sender under a different DLT header SHOULD cancel the reminder
        val legitCancelled = repo.processIncomingSms(
            smsId = 12L,
            threadId = 10L,
            rawAddress = "AD-IRCTCS-T",
            body = "PNR: 4521893041 has been cancelled.",
            timestamp = received + 120_000L
        )
        assertTrue(legitCancelled)
        assertEquals(ReminderStatus.CANCELLED.name, db.reminderDao().getBySmsId(10L)?.status)
    }

    @Test
    fun reconcilePrunesStaleOverridesAndDeleteClearsOverrides() = runBlocking {
        seedThread(threadId = 20L, sender = "HDFCBK", category = Category.TRANSACTIONS.name, unreadCount = 1)
        seedMessage(
            smsId = 201L,
            threadId = 20L,
            address = "HDFCBK",
            body = "Live msg",
            timestamp = fakeNowMs,
            category = Category.TRANSACTIONS.name,
            isRead = false
        )
        fakeProvider.rows[201L] = FakeSmsRow(201L, 20L, "HDFCBK", "Live msg", fakeNowMs, isRead = false)

        // Record an override for a live message and a stale override for a deleted/missing message (999L)
        smsSync.recordLocalReadOverrides(listOf(201L, 999L), isRead = true)
        val prefs = app.getSharedPreferences("local_read_overrides", android.content.Context.MODE_PRIVATE)
        assertTrue(prefs.contains("201"))
        assertTrue(prefs.contains("999"))

        assertTrue(smsSync.reconcileWithProvider())
        // Live override stays (provider is still unread), stale override is pruned
        assertTrue(prefs.contains("201"))
        assertFalse(prefs.contains("999"))

        // Permanent deletion clears the live message's override too
        val deleted = repository.deleteMessagePermanently(201L, 20L)
        assertTrue(deleted.isSuccess)
        assertFalse(prefs.contains("201"))
    }

    @Test
    fun repeatBookingWithSameReferenceDoesNotDuplicateWhenOriginalSmsDeleted() = runBlocking {
        val ist = ZoneId.of("Asia/Kolkata")
        val received = LocalDateTime.of(2026, 12, 27, 10, 0).atZone(ist).toInstant().toEpochMilli()
        val repo = ReminderRepository(
            reminderDao = db.reminderDao(),
            messageDao = db.messageDao(),
            parser = ReminderParser(),
            scheduler = ReminderScheduler(app)
        )

        seedThread(threadId = 30L, sender = "IRCTCS", category = Category.TRANSACTIONS.name)
        seedMessage(
            smsId = 301L,
            threadId = 30L,
            address = "VM-IRCTCS-S",
            body = "PNR: 9988776655, Train No: 12727, DOJ: 06 Jan 2027, Dep: 18:30. Ticket confirmed.",
            timestamp = received,
            category = Category.TRANSACTIONS.name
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
        assertEquals(1, db.reminderDao().getAll().size)

        // Simulate user deleting the original SMS while keeping the reminder active.
        db.messageDao().deleteById(301L)
        assertNull(db.messageDao().getById(301L))

        // Repeat booking SMS with same PNR must NOT create a duplicate reminder.
        val createdDuplicate = repo.processIncomingSms(
            smsId = 302L,
            threadId = 30L,
            rawAddress = "AD-IRCTCS-T",
            body = "PNR: 9988776655, Train No: 12727, DOJ: 06 Jan 2027, Dep: 18:30. Ticket confirmed.",
            timestamp = received + 60_000L
        )
        assertFalse(createdDuplicate)
        assertEquals(1, db.reminderDao().getAll().size)
    }

    @Test
    fun duplicateDeliveryPreservesStarReadAndUnreadCount() = runBlocking {
        seedThread(threadId = 40L, sender = "9876543210", category = Category.PERSONAL.name, unreadCount = 0)
        seedMessage(
            smsId = 401L,
            threadId = 40L,
            address = "9876543210",
            body = "Important message",
            timestamp = fakeNowMs,
            category = Category.PERSONAL.name,
            isRead = true,
            isStarred = true
        )

        com.smartsmsplus.sms.SmsDeliverReceiver.upsertIncomingPreservingState(
            db = db,
            threadId = 40L,
            address = "9876543210",
            normalizedSender = "9876543210",
            displayName = "Alex",
            body = "Important message",
            timestamp = fakeNowMs,
            subId = 1,
            smsId = 401L,
            category = Category.PERSONAL,
            otpCode = null,
            matchReason = "Personal"
        )

        val saved = db.messageDao().getById(401L)
        assertNotNull(saved)
        assertTrue(saved!!.isStarred)
        assertTrue(saved.isRead)
        assertEquals(0, db.threadDao().getById(40L)?.unreadCount)
    }

    private suspend fun seedThread(
        threadId: Long,
        sender: String,
        category: String,
        isPinned: Boolean = false,
        unreadCount: Int = 0
    ) {
        db.threadDao().upsert(
            ThreadEntity(
                threadId = threadId,
                rawAddress = sender,
                normalizedSender = sender,
                displayName = sender,
                category = category,
                snippet = "snippet",
                lastMessageAt = fakeNowMs,
                unreadCount = unreadCount,
                isPinned = isPinned
            )
        )
    }

    private suspend fun seedMessage(
        smsId: Long,
        threadId: Long,
        address: String,
        body: String,
        timestamp: Long,
        category: String,
        isRead: Boolean = false,
        isStarred: Boolean = false,
        otpCode: String? = null
    ) {
        db.messageDao().upsert(
            MessageEntity(
                smsId = smsId,
                threadId = threadId,
                address = address,
                body = body,
                timestamp = timestamp,
                direction = 1,
                status = 0,
                isRead = isRead,
                isStarred = isStarred,
                category = category,
                otpCode = otpCode
            )
        )
    }

    private data class FakeSmsRow(
        val id: Long,
        val threadId: Long,
        val address: String,
        val body: String,
        val date: Long,
        val isRead: Boolean
    )

    private class FakeSmsContentProvider : ContentProvider() {
        val rows = LinkedHashMap<Long, FakeSmsRow>()
        val updateCount = AtomicInteger(0)
        var deleteBehavior: ((Uri, String?, Array<out String>?) -> Int)? = null
        var updateBehavior: ((Uri, ContentValues?, String?, Array<out String>?) -> Int)? = null
        var onQuery: ((Array<out String>?) -> Unit)? = null

        override fun onCreate(): Boolean = true

        override fun query(
            uri: Uri,
            projection: Array<out String>?,
            selection: String?,
            selectionArgs: Array<out String>?,
            sortOrder: String?
        ): Cursor {
            onQuery?.invoke(projection)
            val cols = projection ?: arrayOf(
                Telephony.Sms._ID,
                Telephony.Sms.THREAD_ID,
                Telephony.Sms.ADDRESS,
                Telephony.Sms.BODY,
                Telephony.Sms.DATE,
                Telephony.Sms.TYPE,
                Telephony.Sms.STATUS,
                Telephony.Sms.READ,
                Telephony.Sms.SUBSCRIPTION_ID
            )
            val cursor = MatrixCursor(cols)
            val filtered = synchronized(rows) {
                rows.values.filter { row -> matchesSelection(row, uri, selection, selectionArgs) }
            }
            filtered.forEach { row ->
                val values = cols.map { col ->
                    when (col) {
                        Telephony.Sms._ID -> row.id
                        Telephony.Sms.THREAD_ID -> row.threadId
                        Telephony.Sms.ADDRESS -> row.address
                        Telephony.Sms.BODY -> row.body
                        Telephony.Sms.DATE -> row.date
                        Telephony.Sms.TYPE -> Telephony.Sms.MESSAGE_TYPE_INBOX
                        Telephony.Sms.STATUS -> Telephony.Sms.STATUS_NONE
                        Telephony.Sms.READ -> if (row.isRead) 1 else 0
                        Telephony.Sms.SUBSCRIPTION_ID -> -1
                        else -> null
                    }
                }.toTypedArray()
                cursor.addRow(values)
            }
            return cursor
        }

        override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int {
            deleteBehavior?.let { return it(uri, selection, selectionArgs) }
            synchronized(rows) {
                val toRemove = rows.values
                    .filter { matchesSelection(it, uri, selection, selectionArgs) }
                    .map { it.id }
                toRemove.forEach { rows.remove(it) }
                return toRemove.size
            }
        }

        override fun update(
            uri: Uri,
            values: ContentValues?,
            selection: String?,
            selectionArgs: Array<out String>?
        ): Int {
            updateCount.incrementAndGet()
            updateBehavior?.let { behavior -> return behavior(uri, values, selection, selectionArgs) }
            return selectionArgs?.size ?: 1
        }

        override fun getType(uri: Uri): String = "vnd.android.cursor.dir/sms"

        override fun insert(uri: Uri, values: ContentValues?): Uri? = null

        private fun matchesSelection(
            row: FakeSmsRow,
            uri: Uri,
            selection: String?,
            selectionArgs: Array<out String>?
        ): Boolean {
            val pathId = uri.lastPathSegment?.toLongOrNull()
            if (pathId != null) return row.id == pathId
            if (selection.isNullOrBlank()) return true
            val args = selectionArgs.orEmpty().mapNotNull { it.toLongOrNull() }.toSet()
            return when {
                selection.contains("${Telephony.Sms.THREAD_ID} = ?") -> row.threadId in args
                selection.contains("${Telephony.Sms._ID} IN") -> row.id in args
                selection.contains("${Telephony.Sms.DATE} >=") -> args.firstOrNull()?.let { row.date >= it } ?: true
                else -> true
            }
        }
    }
}
