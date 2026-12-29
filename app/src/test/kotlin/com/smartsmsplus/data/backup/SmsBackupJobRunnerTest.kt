package com.smartsmsplus.data.backup

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SmsBackupJobRunnerTest {

    @Test
    fun runsOnAppScopeIndependentlyAndBlocksConcurrentJobs() = runBlocking {
        val appScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            val started = CompletableDeferred<Unit>()
            val finish = CompletableDeferred<Unit>()
            val finishedNotifications = mutableListOf<Triple<String, String, Boolean>>()

            val runner = SmsBackupJobRunner(
                appScope = appScope,
                onFinishedNotify = { title, msg, isErr ->
                    finishedNotifications.add(Triple(title, msg, isErr))
                }
            )

            val firstStarted = runner.start(
                kind = SmsBackupJobKind.RESTORE,
                label = "Restoring SMS backup…"
            ) { onProgress ->
                started.complete(Unit)
                onProgress(SmsBackupProgress(1, 2))
                finish.await()
                onProgress(SmsBackupProgress(2, 2))
                Result.success("Restored 2 SMS")
            }
            assertTrue(firstStarted)
            started.await()

            // Overlapping job must be rejected while first is still running
            val secondStarted = runner.start(
                kind = SmsBackupJobKind.EXPORT,
                label = "Exporting SMS backup…"
            ) {
                Result.success("Should not run")
            }
            assertFalse(secondStarted)
            assertTrue(runner.state.value is SmsBackupJobState.Running)

            finish.complete(Unit)
            var attempts = 0
            while (runner.state.value is SmsBackupJobState.Running && attempts < 100) {
                kotlinx.coroutines.delay(10L)
                attempts++
            }

            assertEquals(
                SmsBackupJobState.Completed(SmsBackupJobKind.RESTORE, "Restored 2 SMS"),
                runner.state.value
            )
            assertEquals(1, finishedNotifications.size)
            assertEquals(false, finishedNotifications.first().third)

            runner.clearFinished()
            assertEquals(SmsBackupJobState.Idle, runner.state.value)
        } finally {
            appScope.cancel()
        }
    }

    @Test
    fun failureUpdatesStateAndNotifiesError() = runBlocking {
        val appScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            val errors = mutableListOf<Triple<String, String, Boolean>>()
            val runner = SmsBackupJobRunner(
                appScope = appScope,
                onFinishedNotify = { title, msg, isErr ->
                    errors.add(Triple(title, msg, isErr))
                }
            )

            assertTrue(
                runner.start(SmsBackupJobKind.EXPORT, "Exporting…") {
                    Result.failure(IllegalStateException("Disk full"))
                }
            )

            var attempts = 0
            while (runner.state.value is SmsBackupJobState.Running && attempts < 100) {
                kotlinx.coroutines.delay(10L)
                attempts++
            }

            assertEquals(
                SmsBackupJobState.Failed(SmsBackupJobKind.EXPORT, "Disk full"),
                runner.state.value
            )
            assertEquals(1, errors.size)
            assertTrue(errors.first().third)
        } finally {
            appScope.cancel()
        }
    }
}
