package com.smartsmsplus.data.telephony

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.telephony.SmsManager
import android.telephony.SubscriptionManager
import androidx.core.content.ContextCompat
import com.smartsmsplus.domain.model.DisplayFormatters
import com.smartsmsplus.domain.model.SimInfo

class SimManager(private val context: Context) {
    fun hasPhoneStatePermission(): Boolean =
        ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.READ_PHONE_STATE
        ) == PackageManager.PERMISSION_GRANTED

    fun getActiveSims(): List<SimInfo> {
        if (!hasPhoneStatePermission()) return emptyList()
        val subManager = context.getSystemService(SubscriptionManager::class.java) ?: return emptyList()
        return runCatching {
            val sims = subManager.activeSubscriptionInfoList.orEmpty()
                .sortedBy { it.simSlotIndex }
                .map { info ->
                    val slot = info.simSlotIndex + 1
                    val rawCarrier = info.carrierName?.toString()?.takeIf { it.isNotBlank() }
                    val rawDisplay = info.displayName?.toString()?.takeIf { it.isNotBlank() }
                    val shortLabel = DisplayFormatters.shortCarrierLabel(
                        carrierName = rawCarrier,
                        displayName = rawDisplay,
                        slotNumber = slot
                    )
                    SimInfo(
                        subId = info.subscriptionId,
                        slotIndex = info.simSlotIndex,
                        displayLabel = shortLabel,
                        carrierName = rawCarrier ?: rawDisplay ?: "SIM $slot"
                    )
                }
            DisplayFormatters.disambiguateSimLabels(sims)
        }.getOrDefault(emptyList())
    }

    fun getDefaultSmsSubId(): Int {
        val id = SmsManager.getDefaultSmsSubscriptionId()
        return if (id != SubscriptionManager.INVALID_SUBSCRIPTION_ID) id else -1
    }

    fun labelForSubId(subId: Int, sims: List<SimInfo>): String? {
        if (subId <= 0) return null
        return sims.firstOrNull { it.subId == subId }?.displayLabel
    }

    /**
     * Ensures outgoing SMS and retries target a currently active SIM subscription ID,
     * falling back safely if a saved SIM slot was removed or its subscription ID changed.
     */
    fun resolveActiveSubId(requestedSubId: Int): Result<Int> {
        val defaultSubId = getDefaultSmsSubId()
        if (!hasPhoneStatePermission()) {
            return Result.success(if (requestedSubId > 0) requestedSubId else defaultSubId)
        }
        val activeIds = getActiveSims().map { it.subId }
        val resolved = chooseActiveSubId(
            requestedSubId = requestedSubId,
            defaultSubId = defaultSubId,
            activeSubIds = activeIds
        ) ?: return Result.failure(
            IllegalStateException("No active SIM card available to send SMS.")
        )
        return Result.success(resolved)
    }

    companion object {
        fun chooseActiveSubId(
            requestedSubId: Int,
            defaultSubId: Int,
            activeSubIds: List<Int>
        ): Int? {
            if (activeSubIds.isEmpty()) return null
            if (requestedSubId > 0 && requestedSubId in activeSubIds) return requestedSubId
            if (defaultSubId > 0 && defaultSubId in activeSubIds) return defaultSubId
            return activeSubIds.first()
        }
    }
}
