package com.smartsmsplus.data.telephony

import android.Manifest
import android.app.Application
import android.graphics.Bitmap
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class ContactResolverPhotoTest {

    @Test
    fun computeInSampleSizeScalesLargeImagesDown() {
        assertEquals(1, ContactResolver.computeInSampleSize(96, 96, 192))
        assertEquals(1, ContactResolver.computeInSampleSize(192, 120, 192))
        assertEquals(2, ContactResolver.computeInSampleSize(384, 384, 192))
        assertEquals(4, ContactResolver.computeInSampleSize(768, 400, 192))
        assertEquals(1, ContactResolver.computeInSampleSize(0, 100, 192))
    }

    @Test
    fun nonNumericSendersAreImmediatelySkipped() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        shadowOf(app).grantPermissions(Manifest.permission.READ_CONTACTS)
        val resolver = ContactResolver(app)

        assertNull(resolver.loadContactPhotoSync("VK-HDFCBK-S"))
        assertTrue(resolver.isPhotoLookupKnownMissing("VK-HDFCBK-S"))
        assertTrue(resolver.isPhotoLookupKnownMissing("   "))
    }

    @Test
    fun missingPermissionDoesNotPoisonNegativeCache() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        shadowOf(app).denyPermissions(Manifest.permission.READ_CONTACTS)
        val resolver = ContactResolver(app)

        assertNull(resolver.loadContactPhotoSync("+919876543210"))
        // Once permission is granted, the sender must be eligible to query again.
        shadowOf(app).grantPermissions(Manifest.permission.READ_CONTACTS)
        assertFalse(resolver.isPhotoLookupKnownMissing("+919876543210"))
    }

    @Test
    fun photoCacheNormalizesPhoneNumbersAndClearCacheBumpsVersion() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        shadowOf(app).grantPermissions(Manifest.permission.READ_CONTACTS)
        val resolver = ContactResolver(app)
        val bitmap = Bitmap.createBitmap(48, 48, Bitmap.Config.ARGB_8888)

        resolver.cachePhotoForTesting("+91 98765 43210", bitmap)
        assertNotNull(resolver.getCachedPhoto("9876543210"))
        assertEquals(bitmap, resolver.getCachedPhoto("+919876543210"))

        val beforeVersion = resolver.photoCacheVersion.value
        resolver.clearCache()
        assertEquals(beforeVersion + 1, resolver.photoCacheVersion.value)
        assertNull(resolver.getCachedPhoto("9876543210"))
    }
}
