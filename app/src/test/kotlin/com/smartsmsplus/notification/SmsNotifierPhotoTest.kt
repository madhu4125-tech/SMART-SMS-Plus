package com.smartsmsplus.notification

import android.Manifest
import android.app.Application
import android.app.Notification
import android.app.NotificationManager
import android.graphics.Bitmap
import android.graphics.Color
import androidx.test.core.app.ApplicationProvider
import com.smartsmsplus.domain.model.Category
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class SmsNotifierPhotoTest {

    @Test
    fun cropToCircleProducesSquareBitmapWithoutRecyclingSource() {
        val source = Bitmap.createBitmap(120, 80, Bitmap.Config.ARGB_8888).apply {
            eraseColor(Color.BLUE)
        }

        val cropped = SmsNotifier.cropToCircle(source)
        assertEquals(80, cropped.width)
        assertEquals(80, cropped.height)
        assertEquals(false, source.isRecycled)
    }

    @Test
    fun contactPhotoIsAttachedToMainNotificationButNotRedactedPublicVersion() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        shadowOf(app).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        val manager = app.getSystemService(NotificationManager::class.java)
        val notifier = SmsNotifier(app)
        val photo = Bitmap.createBitmap(64, 64, Bitmap.Config.ARGB_8888).apply {
            eraseColor(Color.GREEN)
        }

        notifier.showIncomingSms(
            smsId = 101L,
            threadId = 202L,
            displayName = "Home",
            body = "Reached safely",
            category = Category.PERSONAL,
            otpCode = null,
            autoCopyOtp = false,
            contactPhoto = photo
        )

        val posted = shadowOf(manager).allNotifications.single()
        assertNotNull(posted.getLargeIcon())
        assertEquals(Notification.VISIBILITY_PRIVATE, posted.visibility)
        assertNotNull(posted.publicVersion)
        assertNull(posted.publicVersion.getLargeIcon())
    }

    @Test
    fun nullContactPhotoLeavesLargeIconUnset() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        shadowOf(app).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        val manager = app.getSystemService(NotificationManager::class.java)
        val notifier = SmsNotifier(app)

        notifier.showIncomingSms(
            smsId = 303L,
            threadId = 404L,
            displayName = "HDFCBK",
            body = "Your statement is ready",
            category = Category.OTHERS,
            otpCode = null,
            autoCopyOtp = false,
            contactPhoto = null
        )

        val posted = shadowOf(manager).allNotifications.single()
        assertNull(posted.getLargeIcon())
    }
}
