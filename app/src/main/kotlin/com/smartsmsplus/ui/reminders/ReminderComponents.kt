package com.smartsmsplus.ui.reminders

import android.app.DatePickerDialog
import android.app.TimePickerDialog
import android.content.Context
import android.content.Intent
import android.provider.CalendarContract
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.OpenInNew
import androidx.compose.material.icons.automirrored.outlined.ReceiptLong
import androidx.compose.material.icons.outlined.CalendarMonth
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.DirectionsBus
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.Event
import androidx.compose.material.icons.outlined.Flight
import androidx.compose.material.icons.outlined.Movie
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Schedule
import androidx.compose.material.icons.outlined.Train
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.smartsmsplus.domain.model.ReminderItem
import com.smartsmsplus.domain.model.ReminderLeadTime
import com.smartsmsplus.domain.model.ReminderStatus
import com.smartsmsplus.domain.model.ReminderTimeHints
import com.smartsmsplus.domain.model.ReminderType
import com.smartsmsplus.ui.theme.LocalExtraColors
import java.text.DateFormat
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

data class ReminderDraftInput(
    val existingId: Long? = null,
    val smsId: Long? = null,
    val threadId: Long? = null,
    val type: ReminderType = ReminderType.MOVIE,
    val title: String = "",
    val details: String = "",
    val referenceId: String? = null,
    val location: String? = null,
    val eventTimeMillis: Long = defaultTomorrowMillis(),
    val leadMinutes: Int = type.defaultLeadMinutes,
    val hasExplicitTime: Boolean = false,
    val hasAmbiguousDate: Boolean = false,
    val ambiguityReason: String? = null,
    val alternateEventTimeMillis: Long? = null
)

fun defaultTomorrowMillis(): Long =
    Calendar.getInstance().apply {
        add(Calendar.DAY_OF_YEAR, 1)
        set(Calendar.HOUR_OF_DAY, 9)
        set(Calendar.MINUTE, 0)
        set(Calendar.SECOND, 0)
        set(Calendar.MILLISECOND, 0)
    }.timeInMillis

fun isUpcomingReminder(item: ReminderItem, nowMillis: Long): Boolean =
    (item.status == ReminderStatus.ACTIVE || item.status == ReminderStatus.NEEDS_CONFIRMATION) &&
        item.eventTimeMillis >= nowMillis - 2 * 60 * 60_000L

@Composable
fun RemindersTabContent(
    reminders: List<ReminderItem>,
    onOpenSms: (threadId: Long, smsId: Long?) -> Unit,
    onEdit: (ReminderItem) -> Unit,
    onToggleDone: (ReminderItem) -> Unit,
    onDelete: (ReminderItem) -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val now = remember(reminders) { System.currentTimeMillis() }
    val upcoming = remember(reminders, now) {
        reminders.filter { isUpcomingReminder(it, now) }.sortedBy { it.eventTimeMillis }
    }
    val past = remember(reminders, now) {
        reminders.filterNot { isUpcomingReminder(it, now) }.sortedByDescending { it.eventTimeMillis }
    }

    var showPast by remember { mutableStateOf(false) }
    var pendingDelete by remember { mutableStateOf<ReminderItem?>(null) }
    val visibleList = if (showPast) past else upcoming

    Column(modifier = modifier.fillMaxSize()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            SegmentToggleChip(
                label = "Upcoming (${upcoming.size})",
                selected = !showPast,
                onClick = { showPast = false }
            )
            SegmentToggleChip(
                label = "Past (${past.size})",
                selected = showPast,
                onClick = { showPast = true }
            )
        }

        if (visibleList.isEmpty()) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(32.dp),
                contentAlignment = Alignment.Center
            ) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Icon(
                        imageVector = Icons.Outlined.Event,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(40.dp)
                    )
                    Spacer(modifier = Modifier.height(10.dp))
                    Text(
                        text = if (showPast) "No past reminders yet." else "No upcoming reminders.",
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = if (showPast) {
                            "Completed, expired, and cancelled reminders show up here."
                        } else {
                            "Movie, train, bus, flight, and bill due reminders from your SMS appear automatically."
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        } else {
            LazyColumn(
                contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 6.dp, bottom = 92.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier.fillMaxSize()
            ) {
                items(visibleList, key = { it.id }) { item ->
                    ReminderCard(
                        item = item,
                        nowMillis = now,
                        onAddToCalendar = { launchCalendarInsert(context, item) },
                        onOpenSms = item.threadId?.let { tid -> { onOpenSms(tid, item.smsId) } },
                        onEdit = { onEdit(item) },
                        onToggleDone = { onToggleDone(item) },
                        onDelete = { pendingDelete = item }
                    )
                }
            }
        }
    }

    pendingDelete?.let { target ->
        AlertDialog(
            onDismissRequest = { pendingDelete = null },
            containerColor = MaterialTheme.colorScheme.surfaceContainer,
            title = { Text("Delete reminder?") },
            text = { Text("Remove \"${target.title}\" and cancel its notification? Your SMS won't be deleted.") },
            confirmButton = {
                TextButton(
                    onClick = {
                        pendingDelete = null
                        onDelete(target)
                    }
                ) {
                    Text("Delete", color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = {
                TextButton(onClick = { pendingDelete = null }) {
                    Text("Cancel")
                }
            }
        )
    }
}

@Composable
private fun SegmentToggleChip(
    label: String,
    selected: Boolean,
    onClick: () -> Unit
) {
    val bg = if (selected) {
        MaterialTheme.colorScheme.primaryContainer
    } else {
        MaterialTheme.colorScheme.surfaceContainer
    }
    val fg = if (selected) {
        MaterialTheme.colorScheme.onPrimaryContainer
    } else {
        MaterialTheme.colorScheme.onSurfaceVariant
    }
    val border = if (selected) {
        MaterialTheme.colorScheme.primary
    } else {
        MaterialTheme.colorScheme.outlineVariant
    }

    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(18.dp))
            .background(bg)
            .border(1.dp, border, RoundedCornerShape(18.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 7.dp)
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
            color = fg
        )
    }
}

@Composable
private fun ReminderCard(
    item: ReminderItem,
    nowMillis: Long,
    onAddToCalendar: () -> Unit,
    onOpenSms: (() -> Unit)?,
    onEdit: () -> Unit,
    onToggleDone: () -> Unit,
    onDelete: () -> Unit
) {
    val isDark = LocalExtraColors.current.isDark
    val (tintBg, tintFg, icon) = reminderVisualStyle(item.type, isDark)
    val isMuted = item.status != ReminderStatus.ACTIVE
    val dateFormat = remember { SimpleDateFormat("EEE, dd MMM · h:mm a", Locale.getDefault()) }
    val relativeLabel = remember(item, nowMillis) { formatRelativeBadge(item, nowMillis) }

    Surface(
        shape = RoundedCornerShape(18.dp),
        color = MaterialTheme.colorScheme.surfaceContainer,
        modifier = Modifier
            .fillMaxWidth()
            .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(18.dp))
    ) {
        Column(modifier = Modifier.padding(14.dp)) {
            Row(verticalAlignment = Alignment.Top) {
                Box(
                    modifier = Modifier
                        .size(40.dp)
                        .clip(CircleShape)
                        .background(tintBg),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = icon,
                        contentDescription = item.type.displayName,
                        tint = tintFg,
                        modifier = Modifier.size(20.dp)
                    )
                }
                Spacer(modifier = Modifier.width(12.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = item.type.displayName.uppercase(Locale.getDefault()),
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.SemiBold,
                            color = tintFg
                        )
                        Text(
                            text = relativeLabel,
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.Medium,
                            color = when (item.status) {
                                ReminderStatus.CANCELLED -> MaterialTheme.colorScheme.error
                                ReminderStatus.NEEDS_CONFIRMATION -> MaterialTheme.colorScheme.tertiary
                                ReminderStatus.DONE -> MaterialTheme.colorScheme.onSurfaceVariant
                                ReminderStatus.ACTIVE -> MaterialTheme.colorScheme.primary
                            }
                        )
                    }
                    Spacer(modifier = Modifier.height(2.dp))
                    Text(
                        text = item.title,
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        textDecoration = if (item.status == ReminderStatus.CANCELLED) {
                            TextDecoration.LineThrough
                        } else {
                            TextDecoration.None
                        },
                        color = if (isMuted && item.status != ReminderStatus.NEEDS_CONFIRMATION) {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        } else {
                            MaterialTheme.colorScheme.onSurface
                        },
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                    Spacer(modifier = Modifier.height(4.dp))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            imageVector = Icons.Outlined.Schedule,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(14.dp)
                        )
                        Spacer(modifier = Modifier.width(5.dp))
                        val missingTime = ReminderTimeHints.hasMissingTimeNote(item.details)
                        val timeText = if (missingTime) {
                            val dateOnlyFormat = remember {
                                SimpleDateFormat("EEE, dd MMM yyyy", Locale.getDefault())
                            }
                            "${dateOnlyFormat.format(Date(item.eventTimeMillis))} · Time not found — tap to set"
                        } else {
                            dateFormat.format(Date(item.eventTimeMillis))
                        }
                        Text(
                            text = timeText,
                            style = MaterialTheme.typography.bodySmall,
                            color = if (missingTime) {
                                MaterialTheme.colorScheme.tertiary
                            } else {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            }
                        )
                    }
                    if (item.details.isNotBlank()) {
                        Spacer(modifier = Modifier.height(3.dp))
                        Text(
                            text = item.details,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(10.dp))
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant, thickness = 0.5.dp)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 4.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = onAddToCalendar, modifier = Modifier.size(36.dp)) {
                        Icon(
                            imageVector = Icons.Outlined.CalendarMonth,
                            contentDescription = "Add to Calendar",
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(19.dp)
                        )
                    }
                    if (onOpenSms != null) {
                        IconButton(onClick = onOpenSms, modifier = Modifier.size(36.dp)) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Outlined.OpenInNew,
                                contentDescription = "Open SMS",
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(18.dp)
                            )
                        }
                    }
                    IconButton(onClick = onEdit, modifier = Modifier.size(36.dp)) {
                        Icon(
                            imageVector = Icons.Outlined.Edit,
                            contentDescription = "Edit reminder",
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }

                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (item.status != ReminderStatus.CANCELLED) {
                        IconButton(
                            onClick = {
                                if (item.status == ReminderStatus.NEEDS_CONFIRMATION) onEdit()
                                else onToggleDone()
                            },
                            modifier = Modifier.size(36.dp)
                        ) {
                            Icon(
                                imageVector = if (item.status == ReminderStatus.DONE) {
                                    Icons.Outlined.Refresh
                                } else {
                                    Icons.Outlined.CheckCircle
                                },
                                contentDescription = when (item.status) {
                                    ReminderStatus.DONE -> "Restore reminder"
                                    ReminderStatus.NEEDS_CONFIRMATION -> "Confirm date and enable reminder"
                                    else -> "Mark done"
                                },
                                tint = when (item.status) {
                                    ReminderStatus.DONE -> MaterialTheme.colorScheme.onSurfaceVariant
                                    ReminderStatus.NEEDS_CONFIRMATION -> MaterialTheme.colorScheme.tertiary
                                    else -> MaterialTheme.colorScheme.primary
                                },
                                modifier = Modifier.size(19.dp)
                            )
                        }
                    }
                    IconButton(onClick = onDelete, modifier = Modifier.size(36.dp)) {
                        Icon(
                            imageVector = Icons.Outlined.DeleteOutline,
                            contentDescription = "Delete reminder",
                            tint = MaterialTheme.colorScheme.error,
                            modifier = Modifier.size(19.dp)
                        )
                    }
                }
            }
        }
    }
}

@Composable
fun ReminderEditorDialog(
    initial: ReminderDraftInput,
    dialogTitle: String,
    onDismiss: () -> Unit,
    onSave: (ReminderDraftInput) -> Unit
) {
    val context = LocalContext.current
    var type by remember(initial) { mutableStateOf(initial.type) }
    var title by remember(initial) { mutableStateOf(initial.title) }
    var details by remember(initial) { mutableStateOf(initial.details) }
    var location by remember(initial) { mutableStateOf(initial.location.orEmpty()) }
    var eventMillis by remember(initial) { mutableLongStateOf(initial.eventTimeMillis) }
    var leadMinutes by remember(initial) { mutableIntStateOf(initial.leadMinutes) }
    var hasExplicitTime by remember(initial) { mutableStateOf(initial.hasExplicitTime) }

    val dateFormatter = remember { DateFormat.getDateInstance(DateFormat.MEDIUM) }
    val timeFormatter = remember { DateFormat.getTimeInstance(DateFormat.SHORT) }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = MaterialTheme.colorScheme.surfaceContainer,
        title = { Text(dialogTitle) },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Row(
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    ReminderType.entries.forEach { candidate ->
                        FilterChip(
                            selected = type == candidate,
                            onClick = {
                                val prevDefault = type.defaultLeadMinutes
                                type = candidate
                                if (leadMinutes == prevDefault) {
                                    leadMinutes = candidate.defaultLeadMinutes
                                }
                            },
                            label = { Text(candidate.displayName) }
                        )
                    }
                }

                OutlinedTextField(
                    value = title,
                    onValueChange = { title = it },
                    label = { Text("Title") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )

                OutlinedTextField(
                    value = details,
                    onValueChange = { details = it },
                    label = { Text("Details (PNR, seat, amount)") },
                    maxLines = 2,
                    modifier = Modifier.fillMaxWidth()
                )

                OutlinedTextField(
                    value = location,
                    onValueChange = { location = it },
                    label = { Text("Location / venue (optional)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )

                if (initial.hasAmbiguousDate) {
                    Text(
                        text = initial.ambiguityReason ?: "Date may be ambiguous — please confirm before saving.",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.tertiary
                    )
                    initial.alternateEventTimeMillis?.let { altMillis ->
                        Row(
                            modifier = Modifier.horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            FilterChip(
                                selected = eventMillis == initial.eventTimeMillis,
                                onClick = { eventMillis = initial.eventTimeMillis },
                                label = { Text(dateFormatter.format(Date(initial.eventTimeMillis))) }
                            )
                            FilterChip(
                                selected = eventMillis == altMillis,
                                onClick = { eventMillis = altMillis },
                                label = { Text(dateFormatter.format(Date(altMillis))) }
                            )
                        }
                    }
                }

                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    SegmentToggleChip(
                        label = dateFormatter.format(Date(eventMillis)),
                        selected = false,
                        onClick = {
                            val cal = Calendar.getInstance().apply { timeInMillis = eventMillis }
                            DatePickerDialog(
                                context,
                                { _, y, m, d ->
                                    cal.set(Calendar.YEAR, y)
                                    cal.set(Calendar.MONTH, m)
                                    cal.set(Calendar.DAY_OF_MONTH, d)
                                    eventMillis = cal.timeInMillis
                                },
                                cal.get(Calendar.YEAR),
                                cal.get(Calendar.MONTH),
                                cal.get(Calendar.DAY_OF_MONTH)
                            ).show()
                        }
                    )
                    SegmentToggleChip(
                        label = if (hasExplicitTime) timeFormatter.format(Date(eventMillis)) else "Set time",
                        selected = !hasExplicitTime,
                        onClick = {
                            val cal = Calendar.getInstance().apply { timeInMillis = eventMillis }
                            TimePickerDialog(
                                context,
                                { _, h, min ->
                                    cal.set(Calendar.HOUR_OF_DAY, h)
                                    cal.set(Calendar.MINUTE, min)
                                    cal.set(Calendar.SECOND, 0)
                                    cal.set(Calendar.MILLISECOND, 0)
                                    eventMillis = cal.timeInMillis
                                    hasExplicitTime = true
                                },
                                cal.get(Calendar.HOUR_OF_DAY),
                                cal.get(Calendar.MINUTE),
                                false
                            ).show()
                        }
                    )
                }

                Text(
                    text = if (hasExplicitTime) {
                        "Time confirmed"
                    } else {
                        "Time not found — tap Set time to choose"
                    },
                    style = MaterialTheme.typography.labelSmall,
                    color = if (hasExplicitTime) {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    } else {
                        MaterialTheme.colorScheme.tertiary
                    }
                )

                Text(
                    text = "Notify before event",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Row(
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    ReminderLeadTime.presets.forEach { (mins, label) ->
                        FilterChip(
                            selected = leadMinutes == mins,
                            onClick = { leadMinutes = mins },
                            label = { Text(label) }
                        )
                    }
                }
            }
        },
        confirmButton = {
            val requiresExplicitTime = initial.existingId != null && !initial.hasExplicitTime
            TextButton(
                enabled = !requiresExplicitTime || hasExplicitTime,
                onClick = {
                    val cleanedDetails = if (hasExplicitTime) {
                        ReminderTimeHints.stripDefaultTimeNote(details)
                    } else {
                        ReminderTimeHints.appendMissingTimeNote(details)
                    }
                    onSave(
                        initial.copy(
                            type = type,
                            title = title.trim().ifEmpty { "${type.displayName} reminder" },
                            details = cleanedDetails,
                            location = location.trim().takeIf { it.isNotEmpty() },
                            eventTimeMillis = eventMillis,
                            leadMinutes = leadMinutes,
                            hasExplicitTime = hasExplicitTime,
                            hasAmbiguousDate = false
                        )
                    )
                }
            ) {
                Text(if (initial.hasAmbiguousDate) "Confirm & Save" else "Save")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Cancel")
            }
        }
    )
}

private fun reminderVisualStyle(
    type: ReminderType,
    isDark: Boolean
): Triple<Color, Color, ImageVector> = when (type) {
    ReminderType.MOVIE -> Triple(
        if (isDark) Color(0xFF3F1D2E) else Color(0xFFFCE7F3),
        if (isDark) Color(0xFFF472B6) else Color(0xFFBE185D),
        Icons.Outlined.Movie
    )
    ReminderType.TRAIN -> Triple(
        if (isDark) Color(0xFF133330) else Color(0xFFCCFBF1),
        if (isDark) Color(0xFF2DD4BF) else Color(0xFF0F766E),
        Icons.Outlined.Train
    )
    ReminderType.BUS -> Triple(
        if (isDark) Color(0xFF3B2811) else Color(0xFFFEF3C7),
        if (isDark) Color(0xFFFBBF24) else Color(0xFFB45309),
        Icons.Outlined.DirectionsBus
    )
    ReminderType.FLIGHT -> Triple(
        if (isDark) Color(0xFF122C44) else Color(0xFFE0F2FE),
        if (isDark) Color(0xFF38BDF8) else Color(0xFF0369A1),
        Icons.Outlined.Flight
    )
    ReminderType.BILL -> Triple(
        if (isDark) Color(0xFF2A1E46) else Color(0xFFEDE9FE),
        if (isDark) Color(0xFFA78BFA) else Color(0xFF6D28D9),
        Icons.AutoMirrored.Outlined.ReceiptLong
    )
}

private fun formatRelativeBadge(item: ReminderItem, nowMillis: Long): String {
    if (item.status == ReminderStatus.CANCELLED) return "Cancelled"
    if (item.status == ReminderStatus.DONE) return "Done"
    if (item.status == ReminderStatus.NEEDS_CONFIRMATION) {
        return if (ReminderTimeHints.hasMissingTimeNote(item.details)) "Set time" else "Confirm date"
    }

    val diffMinutes = (item.eventTimeMillis - nowMillis) / 60_000L
    return when {
        diffMinutes < -120 -> "Past"
        diffMinutes < 0 -> "Happening now"
        diffMinutes < 60 -> "In ${diffMinutes.coerceAtLeast(1)}m"
        diffMinutes < 24 * 60 -> "In ${diffMinutes / 60}h"
        diffMinutes < 48 * 60 -> "Tomorrow"
        else -> "In ${diffMinutes / (24 * 60)}d"
    }
}

private fun launchCalendarInsert(context: Context, item: ReminderItem) {
    val durationMillis = if (item.type == ReminderType.BILL) 30 * 60_000L else 2 * 60 * 60_000L
    val intent = Intent(Intent.ACTION_INSERT).apply {
        data = CalendarContract.Events.CONTENT_URI
        putExtra(CalendarContract.Events.TITLE, "${item.type.displayName}: ${item.title}")
        if (item.details.isNotBlank()) {
            putExtra(CalendarContract.Events.DESCRIPTION, item.details)
        }
        if (!item.location.isNullOrBlank()) {
            putExtra(CalendarContract.Events.EVENT_LOCATION, item.location)
        }
        putExtra(CalendarContract.EXTRA_EVENT_BEGIN_TIME, item.eventTimeMillis)
        putExtra(CalendarContract.EXTRA_EVENT_END_TIME, item.eventTimeMillis + durationMillis)
    }
    runCatching { context.startActivity(intent) }
}
