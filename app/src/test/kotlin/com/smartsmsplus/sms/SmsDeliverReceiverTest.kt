package com.smartsmsplus.sms

import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SmsDeliverReceiverTest {

    @Test
    fun notifierFailureStillSavesToRoomAndRunsReminders() = runTest {
        val events = mutableListOf<String>()

        SmsDeliverReceiver.processIncomingSms(
            notify = {
                events.add("notify")
                error("Simulated notification failure")
            },
            saveToRoom = {
                events.add("save")
            },
            processReminder = {
                events.add("reminder")
            }
        )

        assertEquals(listOf("notify", "save", "reminder"), events)
    }

    @Test
    fun reminderFailureDoesNotDiscardSavedMessage() = runTest {
        var saved = false

        SmsDeliverReceiver.processIncomingSms(
            notify = {},
            saveToRoom = { saved = true },
            processReminder = { throw IllegalStateException("Simulated reminder failure") }
        )

        assertTrue(saved)
    }
}
