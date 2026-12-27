package com.smartsmsplus.ui.components

import android.telephony.SmsMessage
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import com.smartsmsplus.domain.model.SmsSegmentHelper
import com.smartsmsplus.domain.model.SmsSegmentInfo

fun calculateSmsSegmentInfo(text: String): SmsSegmentInfo {
    if (text.isEmpty()) return SmsSegmentHelper.estimateFallback(text)
    return runCatching {
        val result = SmsMessage.calculateLength(text, false)
        SmsSegmentHelper.fromCalculateLength(
            msgCount = result[0],
            codeUnitCount = result[1],
            codeUnitsRemaining = result[2]
        )
    }.getOrElse {
        SmsSegmentHelper.estimateFallback(text)
    }
}

@Composable
fun SmsSegmentLabel(
    text: String,
    modifier: Modifier = Modifier
) {
    val info = remember(text) { calculateSmsSegmentInfo(text) }
    val isMultipart = info.count > 1
    Text(
        text = info.label,
        style = MaterialTheme.typography.labelSmall,
        fontWeight = if (isMultipart) FontWeight.SemiBold else FontWeight.Normal,
        color = if (isMultipart) {
            MaterialTheme.colorScheme.primary
        } else {
            MaterialTheme.colorScheme.onSurfaceVariant
        },
        modifier = modifier
    )
}
