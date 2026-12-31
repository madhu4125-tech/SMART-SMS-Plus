package com.smartsmsplus.notification

import android.Manifest
import android.app.Application
import android.app.Notification
import android.app.NotificationManager
import android.content.ClipData
import android.content.ClipDescription
import android.content.ClipboardManager
import android.os.Looper
import androidx.test.core.app.ApplicationProvider
import com.smartsmsplus.domain.model.ReminderItem
import com.smartsmsplus.domain.model.ReminderStatus
import com.smartsmsplus.domain.model.ReminderType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.util.concurrent.TimeUnit

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class SmsNotifierSecurityTest {

    @Test
    fun reminderNotificationIsPrivateWithRedactedPublicVersion() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        shadowOf(app).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        val manager = app.getSystemService(NotificationManager::class.java)
        val notifier = SmsNotifier(app)

        notifier.showReminderNotification(
            ReminderItem(
                id = 12L,
                smsId = 34L,
                threadId = 56L,
                type = ReminderType.TRAIN,
                status = ReminderStatus.ACTIVE,
                title = "Rajdhani Express",
                details = "PNR 1234567890 · Coach B2",
                referenceId = "1234567890",
                location = "NDLS",
                eventTimeMillis = System.currentTimeMillis() + 3_600_000L,
                remindAtMillis = System.currentTimeMillis() + 1_800_000L,
                leadMinutes = 30,
                isManual = false,
                createdAt = System.currentTimeMillis(),
                notifiedAt = null
            )
        )

        val posted = shadowOf(manager).allNotifications.single()
        assertEquals(Notification.VISIBILITY_PRIVATE, posted.visibility)
        assertNotNull(posted.publicVersion)
        assertEquals("Upcoming reminder", posted.publicVersion.extras.getString(Notification.EXTRA_TEXT))
    }

    @Test
    fun otpClipboardMarksSensitiveAndAutoClearsOnlyIfUnchanged() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val cm = app.getSystemService(ClipboardManager::class.java)

        OtpClipboardHelper.copyOtp(app, "482910", autoClearDelayMs = 5_000L)
        assertTrue(cm.primaryClipDescription?.extras?.getBoolean(ClipDescription.EXTRA_IS_SENSITIVE) == true)
        assertEquals("482910", cm.primaryClip?.getItemAt(0)?.text?.toString())

        shadowOf(Looper.getMainLooper()).idleFor(6, TimeUnit.SECONDS)
        val afterClear = cm.primaryClip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.text?.toString()
        assertNull(afterClear)

        // Ensure a newer unrelated clipboard entry is NOT wiped by an older OTP timer.
        OtpClipboardHelper.copyOtp(app, "111222", autoClearDelayMs = 5_000L)
        cm.setPrimaryClip(ClipData.newPlainText("note", "keep me"))
        shadowOf(Looper.getMainLooper()).idleFor(6, TimeUnit.SECONDS)
        assertEquals("keep me", cm.primaryClip?.getItemAt(0)?.text?.toString())
    }
}
