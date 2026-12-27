package com.smartsmsplus.data.updater

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class VersionComparatorTest {
    @Test
    fun detectsNewerReleaseTags() {
        assertTrue(VersionComparator.isNewerVersion("v0.2.0", "0.1.0"))
        assertTrue(VersionComparator.isNewerVersion("v0.1.1", "0.1.0-debug"))
        assertTrue(VersionComparator.isNewerVersion("1.0.0", "0.9.9"))
        assertTrue(VersionComparator.isNewerVersion("v1.0.1", "v1.0"))
    }

    @Test
    fun rejectsEqualOrOlderTags() {
        assertFalse(VersionComparator.isNewerVersion("v0.1.0", "0.1.0"))
        assertFalse(VersionComparator.isNewerVersion("v0.1.0", "0.1.0-debug"))
        assertFalse(VersionComparator.isNewerVersion("v0.0.9", "0.1.0"))
        assertFalse(VersionComparator.isNewerVersion("", "0.1.0"))
    }
}
