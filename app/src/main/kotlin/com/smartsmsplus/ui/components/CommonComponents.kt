package com.smartsmsplus.ui.components

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.Notifications
import androidx.compose.material.icons.outlined.PushPin
import androidx.compose.material.icons.outlined.Sms
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.smartsmsplus.R
import com.smartsmsplus.data.telephony.ContactResolver
import com.smartsmsplus.domain.model.Category
import com.smartsmsplus.domain.model.DisplayFormatters
import com.smartsmsplus.domain.model.SyncState
import com.smartsmsplus.ui.theme.LocalExtraColors
import com.smartsmsplus.ui.theme.OtpCodeTextStyle
import com.smartsmsplus.ui.theme.categoryAvatarColors

val LocalContactResolver = staticCompositionLocalOf<ContactResolver?> { null }

@Composable
fun MonogramAvatar(
    displayName: String,
    category: Category,
    modifier: Modifier = Modifier,
    size: Dp = 44.dp,
    isPinned: Boolean = false,
    rawAddress: String? = null
) {
    val isDark = LocalExtraColors.current.isDark
    val colors = categoryAvatarColors(category, isDark)
    val initial = DisplayFormatters.monogramInitial(displayName)
    val contactResolver = LocalContactResolver.current
    val cacheVersion = contactResolver?.photoCacheVersion?.collectAsState()?.value ?: 0
    val address = rawAddress?.takeIf { it.isNotBlank() }

    var contactPhoto by remember(contactResolver, address, cacheVersion) {
        mutableStateOf(
            if (contactResolver != null && address != null) {
                contactResolver.getCachedPhoto(address)
            } else {
                null
            }
        )
    }

    LaunchedEffect(contactResolver, address, cacheVersion) {
        if (contactResolver != null && address != null && contactPhoto == null && !contactResolver.isPhotoLookupKnownMissing(address)) {
            contactPhoto = contactResolver.loadContactPhoto(address)
        }
    }

    Box(modifier = modifier.size(size)) {
        val bitmap = contactPhoto
        if (bitmap != null) {
            Image(
                bitmap = bitmap.asImageBitmap(),
                contentDescription = displayName,
                contentScale = ContentScale.Crop,
                modifier = Modifier
                    .size(size)
                    .clip(CircleShape)
            )
        } else {
            Box(
                modifier = Modifier
                    .size(size)
                    .clip(CircleShape)
                    .background(colors.fill),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = initial,
                    color = colors.glyph,
                    fontSize = (size.value * 0.41f).sp,
                    fontWeight = FontWeight.SemiBold
                )
            }
        }
        if (isPinned) {
            Box(
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .size(16.dp)
                    .clip(CircleShape)
                    .background(MaterialTheme.colorScheme.surfaceContainer)
                    .border(1.dp, MaterialTheme.colorScheme.background, CircleShape),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = Icons.Outlined.PushPin,
                    contentDescription = "Pinned",
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(10.dp)
                )
            }
        }
    }
}

@Composable
fun SimBadge(
    label: String,
    modifier: Modifier = Modifier,
    slotIndex: Int = -1
) {
    val isDark = LocalExtraColors.current.isDark
    val dotColor = when (slotIndex) {
        0 -> if (isDark) androidx.compose.ui.graphics.Color(0xFF2DD4BF) else androidx.compose.ui.graphics.Color(0xFF0D9488)
        1 -> if (isDark) androidx.compose.ui.graphics.Color(0xFFFBBF24) else androidx.compose.ui.graphics.Color(0xFFD97706)
        else -> null
    }

    Row(
        modifier = modifier
            .clip(RoundedCornerShape(6.dp))
            .background(MaterialTheme.colorScheme.surfaceContainer)
            .border(
                width = 0.5.dp,
                color = MaterialTheme.colorScheme.outlineVariant,
                shape = RoundedCornerShape(6.dp)
            )
            .padding(horizontal = 6.dp, vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        if (dotColor != null) {
            Box(
                modifier = Modifier
                    .size(5.dp)
                    .clip(CircleShape)
                    .background(dotColor)
            )
            Spacer(modifier = Modifier.width(4.dp))
        }
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

@Composable
fun OtpCopyChip(
    code: String,
    onCopy: () -> Unit,
    modifier: Modifier = Modifier
) {
    val isDark = LocalExtraColors.current.isDark
    val otpColors = categoryAvatarColors(Category.OTP, isDark)

    Row(
        modifier = modifier
            .clip(RoundedCornerShape(16.dp))
            .background(otpColors.fill)
            .border(0.75.dp, otpColors.glyph.copy(alpha = 0.45f), RoundedCornerShape(16.dp))
            .clickable(onClick = onCopy)
            .padding(horizontal = 10.dp, vertical = 5.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(
            imageVector = Icons.Outlined.ContentCopy,
            contentDescription = "Copy OTP",
            tint = otpColors.glyph,
            modifier = Modifier.size(14.dp)
        )
        Spacer(modifier = Modifier.width(6.dp))
        Text(
            text = "Copy $code",
            style = OtpCodeTextStyle.copy(fontSize = 13.sp, lineHeight = 16.sp),
            color = otpColors.glyph
        )
    }
}

@Composable
fun MoveToCategoryDialog(
    title: String,
    initialCategory: Category,
    showApplyToExisting: Boolean = true,
    onDismiss: () -> Unit,
    onConfirm: (category: Category, applyToExisting: Boolean) -> Unit
) {
    var selected by remember { mutableStateOf(initialCategory) }
    var applyToExisting by remember { mutableStateOf(true) }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = MaterialTheme.colorScheme.surfaceContainer,
        title = { Text(title) },
        text = {
            Column {
                Category.entries.forEach { cat ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { selected = cat }
                            .padding(vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        RadioButton(
                            selected = selected == cat,
                            onClick = { selected = cat }
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(cat.displayName, style = MaterialTheme.typography.bodyLarge)
                    }
                }
                if (showApplyToExisting) {
                    Spacer(modifier = Modifier.height(8.dp))
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { applyToExisting = !applyToExisting },
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Checkbox(
                            checked = applyToExisting,
                            onCheckedChange = { applyToExisting = it }
                        )
                        Text(
                            text = "Also move existing messages from this sender",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
        },
        confirmButton = {
            Button(onClick = { onConfirm(selected, applyToExisting) }) {
                Text("Move")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Cancel")
            }
        }
    )
}

@Composable
fun OnboardingChecklistCard(
    isDefaultSms: Boolean,
    hasNotifications: Boolean,
    onRequestDefaultSms: () -> Unit,
    onRequestNotifications: () -> Unit,
    onOpenBatterySettings: () -> Unit,
    modifier: Modifier = Modifier
) {
    if (isDefaultSms && hasNotifications) return

    Card(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(18.dp),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceContainer
        )
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Text(
                text = "Finish quick setup",
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onSurface
            )
            Spacer(modifier = Modifier.height(12.dp))

            ChecklistRow(
                done = isDefaultSms,
                icon = Icons.Outlined.Sms,
                title = stringResource(R.string.default_sms_title),
                subtitle = stringResource(R.string.default_sms_subtitle),
                actionLabel = "Set default",
                onAction = onRequestDefaultSms
            )

            Spacer(modifier = Modifier.height(10.dp))

            ChecklistRow(
                done = hasNotifications,
                icon = Icons.Outlined.Notifications,
                title = stringResource(R.string.notifications_title),
                subtitle = stringResource(R.string.notifications_subtitle),
                actionLabel = "Allow",
                onAction = onRequestNotifications
            )

            Spacer(modifier = Modifier.height(12.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = stringResource(R.string.battery_tip),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.weight(1f)
                )
                Spacer(modifier = Modifier.width(8.dp))
                OutlinedButton(onClick = onOpenBatterySettings) {
                    Text("Settings", style = MaterialTheme.typography.labelMedium)
                }
            }
        }
    }
}

@Composable
private fun ChecklistRow(
    done: Boolean,
    icon: ImageVector,
    title: String,
    subtitle: String,
    actionLabel: String,
    onAction: () -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(
            imageVector = if (done) Icons.Outlined.CheckCircle else icon,
            contentDescription = null,
            tint = if (done) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(22.dp)
        )
        Spacer(modifier = Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.Medium,
                color = MaterialTheme.colorScheme.onSurface
            )
            Text(
                text = subtitle,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        if (!done) {
            Spacer(modifier = Modifier.width(8.dp))
            Button(onClick = onAction) {
                Text(actionLabel, style = MaterialTheme.typography.labelMedium)
            }
        }
    }
}

@Composable
fun SyncProgressBanner(
    syncState: SyncState,
    modifier: Modifier = Modifier
) {
    if (!syncState.isSyncing) return
    val progress = if (syncState.totalCount > 0) {
        syncState.importedCount.toFloat() / syncState.totalCount.toFloat()
    } else {
        0f
    }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 8.dp)
    ) {
        Text(
            text = "Importing messages… ${syncState.importedCount} / ${syncState.totalCount}",
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Spacer(modifier = Modifier.height(6.dp))
        LinearProgressIndicator(
            progress = { progress.coerceIn(0f, 1f) },
            modifier = Modifier.fillMaxWidth()
        )
    }
}
