package com.smartsmsplus.notification

import android.app.Application
import android.app.NotificationManager
import android.Manifest
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class SmsNotifierBackupNotificationTest {

    @Test
    fun clearBackupNotificationRemovesStuckOngoingNotification() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        shadowOf(app).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        val manager = app.getSystemService(NotificationManager::class.java)
        val notifier = SmsNotifier(app)

        notifier.showBackupProgress("Exporting SMS backup…", processed = 10, total = 50)
        val activeBefore = shadowOf(manager).allNotifications.map { shadowOf(manager).getNotification(SmsNotifier.BACKUP_NOTIFICATION_ID) }
        assertTrue(activeBefore.any { it != null })

        notifier.clearBackupNotification()
        assertFalse(shadowOf(manager).getNotification(SmsNotifier.BACKUP_NOTIFICATION_ID) != null)
    }
}
