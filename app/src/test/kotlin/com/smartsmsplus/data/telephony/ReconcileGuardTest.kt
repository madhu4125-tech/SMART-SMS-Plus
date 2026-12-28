package com.smartsmsplus.data.telephony

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ReconcileGuardTest {

    @Test
    fun noDeletionsIsNeverSkipped() {
        assertFalse(TelephonySmsSync.shouldSkipReconcileDeletes(providerCount = 0, roomCount = 0, deleteCount = 0))
        assertFalse(TelephonySmsSync.shouldSkipReconcileDeletes(providerCount = 10, roomCount = 10, deleteCount = 0))
    }

    @Test
    fun emptyProviderWithLocalRowsIsSkipped() {
        assertTrue(TelephonySmsSync.shouldSkipReconcileDeletes(providerCount = 0, roomCount = 3, deleteCount = 3))
    }

    @Test
    fun smallExternalDeletionsAreApplied() {
        assertFalse(TelephonySmsSync.shouldSkipReconcileDeletes(providerCount = 990, roomCount = 1_000, deleteCount = 10))
        // Even a majority is fine while it stays under the absolute threshold.
        assertFalse(TelephonySmsSync.shouldSkipReconcileDeletes(providerCount = 20, roomCount = 100, deleteCount = 80))
    }

    @Test
    fun hugeMajorityDeletionsAreSkipped() {
        val limit = TelephonySmsSync.MAX_RECONCILE_DELETES
        assertTrue(
            TelephonySmsSync.shouldSkipReconcileDeletes(
                providerCount = 100,
                roomCount = limit + 101,
                deleteCount = limit + 1
            )
        )
    }

    @Test
    fun largeDeletionsThatAreAMinorityAreApplied() {
        val limit = TelephonySmsSync.MAX_RECONCILE_DELETES
        assertFalse(
            TelephonySmsSync.shouldSkipReconcileDeletes(
                providerCount = 10_000,
                roomCount = 10_000 + limit + 1,
                deleteCount = limit + 1
            )
        )
    }
}
