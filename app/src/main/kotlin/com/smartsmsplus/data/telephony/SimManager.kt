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
}
