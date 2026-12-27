package com.rusydiana.adzantime.ui

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.rusydiana.adzantime.R
import com.rusydiana.adzantime.alarm.AdzanScheduler
import com.rusydiana.adzantime.data.CalendarEvent
import com.rusydiana.adzantime.data.CalendarEvents
import com.rusydiana.adzantime.data.EventFile
import com.rusydiana.adzantime.data.EventGroup
import com.rusydiana.adzantime.data.ParsedCalendar
import com.rusydiana.adzantime.data.Settings
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** The event groups with their colours, and everything that moves events in and out. */
@Composable
fun EventGroupsCard(
    settings: Settings,
    groups: List<EventGroup>,
    events: List<CalendarEvent>,
    incomingFile: Uri?,
    onFileTaken: () -> Unit,
    onDownloadHolidays: () -> Unit,
    onChanged: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var editing by remember { mutableStateOf<EventGroup?>(null) }
    var pending by remember { mutableStateOf<PendingImport?>(null) }
    var notifyHolidays by remember { mutableStateOf(settings.notifyHijriHolidays) }

    fun toast(message: String) = Toast.makeText(context, message, Toast.LENGTH_LONG).show()

    fun open(uri: Uri) {
        scope.launch {
            val read = withContext(Dispatchers.IO) { readCalendar(context, uri) }
            if (read == null) toast(context.getString(R.string.events_import_unreadable))
            else pending = read
        }
    }

    fun finishImport(file: ParsedCalendar, replace: Boolean) {
        CalendarEvents.import(context, file, replace)
        onChanged()
        toast(
            context.resources.getQuantityString(
                R.plurals.events_imported, file.events.size, file.events.size
            )
        )
    }

    // Any type: a downloaded calendar is as often labelled "binary" as text/calendar.
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) {
        if (it != null) open(it)
    }
    val exporter = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("text/calendar")
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            val isWritten = withContext(Dispatchers.IO) {
                runCatching {
                    val text = EventFile.toIcs(CalendarEvents.export(context))
                    context.contentResolver.openOutputStream(uri, "wt")!!
                        .use { it.write(text.toByteArray()) }
                }.isSuccess
            }
            toast(
                context.getString(
                    if (isWritten) R.string.events_exported else R.string.events_export_failed
                )
            )
        }
    }

    LaunchedEffect(incomingFile) {
        if (incomingFile != null) {
            open(incomingFile)
            onFileTaken()
        }
    }

    OutlinedSurface {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    stringResource(R.string.events_groups),
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.Bold,
                )
                TextButton(
                    onClick = {
                        editing = EventGroup(
                            id = "g${System.currentTimeMillis()}",
                            name = "",
                            color = EventGroup.COLORS[groups.size % EventGroup.COLORS.size],
                        )
                    },
                ) { Text(stringResource(R.string.events_group_add)) }
            }
            groups.forEach { group ->
                val count = events.count { it.groupId == group.id }
                Row(
                    Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(10.dp))
                        .clickable { editing = group },
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(Modifier.size(14.dp).background(Color(group.color), CircleShape))
                    Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
                        Text(group.label(context))
                        Text(
                            if (group.isIslamic) stringResource(R.string.events_group_islamic_hint)
                            else pluralStringResource(R.plurals.events_count, count, count),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.6f),
                        )
                    }
                    Switch(
                        checked = group.visible,
                        onCheckedChange = {
                            CalendarEvents.saveGroup(context, group.copy(visible = it))
                            onChanged()
                        },
                    )
                }
            }
            HorizontalDivider(color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.08f))
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) {
                    Text(stringResource(R.string.calendar_notify_holidays))
                    Text(
                        stringResource(R.string.calendar_notify_holidays_hint),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.65f),
                    )
                }
                Switch(
                    checked = notifyHolidays,
                    onCheckedChange = {
                        notifyHolidays = it
                        settings.notifyHijriHolidays = it
                        // Arms or cancels the eve-of-holiday alarm right away.
                        AdzanScheduler.rescheduleAll(context)
                    },
                )
            }

            Text(
                stringResource(R.string.events_holidays_heading),
                modifier = Modifier.padding(top = 8.dp),
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.Bold,
            )
            Text(
                stringResource(R.string.events_holidays_hint),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.65f),
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(
                    onClick = {
                        val text = context.resources.openRawResource(R.raw.indonesia_holidays)
                            .use { it.readBytes().decodeToString() }
                        EventFile.parse(text)?.let { finishImport(it, replace = true) }
                    },
                    modifier = Modifier.weight(1f),
                    contentPadding = PaddingValues(horizontal = 8.dp),
                ) { Text(stringResource(R.string.events_holidays_add)) }
                OutlinedButton(
                    onClick = onDownloadHolidays,
                    modifier = Modifier.weight(1f),
                    contentPadding = PaddingValues(horizontal = 8.dp),
                ) {
                    Text(stringResource(R.string.events_holidays_download))
                }
            }

            Text(
                stringResource(R.string.events_file_heading),
                modifier = Modifier.padding(top = 8.dp),
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.Bold,
            )
            Text(
                stringResource(R.string.events_file_hint),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.65f),
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(
                    onClick = { picker.launch(arrayOf("*/*")) },
                    modifier = Modifier.weight(1f),
                    contentPadding = PaddingValues(horizontal = 8.dp),
                ) { Text(stringResource(R.string.events_import)) }
                OutlinedButton(
                    onClick = { exporter.launch("adzan-events.ics") },
                    enabled = events.isNotEmpty(),
                    modifier = Modifier.weight(1f),
                    contentPadding = PaddingValues(horizontal = 8.dp),
                ) { Text(stringResource(R.string.events_export)) }
            }
        }
    }

    editing?.let { group ->
        GroupEditorDialog(
            group = group,
            isNew = groups.none { it.id == group.id },
            eventCount = events.count { it.groupId == group.id },
            onSave = {
                CalendarEvents.saveGroup(context, it)
                editing = null
                onChanged()
            },
            onDelete = {
                CalendarEvents.deleteGroup(context, group.id)
                editing = null
                onChanged()
            },
            onDismiss = { editing = null },
        )
    }

    pending?.let { import ->
        ImportDialog(
            pending = import,
            groups = groups,
            onImport = { file, replace, color ->
                finishImport(file, replace)
                // An existing group keeps its colour on import, but here one was just picked.
                if (color != null) {
                    val name = file.events.first().group
                    CalendarEvents.groups(context).firstOrNull { it.name.equals(name, true) }
                        ?.let { CalendarEvents.saveGroup(context, it.copy(color = color)) }
                    onChanged()
                }
                pending = null
            },
            onDismiss = { pending = null },
        )
    }
}

private data class PendingImport(val file: ParsedCalendar, val suggestedName: String)

private fun readCalendar(context: Context, uri: Uri): PendingImport? = runCatching {
    val bytes = context.contentResolver.openInputStream(uri)!!.use { input ->
        // One byte over the limit is enough to tell the file is too big without reading it all.
        val buffer = ByteArray(EventFile.MAX_BYTES + 1)
        var size = 0
        while (size < buffer.size) {
            val read = input.read(buffer, size, buffer.size - size)
            if (read < 0) break
            size += read
        }
        buffer.copyOf(size)
    }
    if (bytes.size > EventFile.MAX_BYTES) return null
    val file = EventFile.parse(bytes.decodeToString()) ?: return null
    PendingImport(file, file.name ?: fileName(context, uri))
}.getOrNull()

private fun fileName(context: Context, uri: Uri): String = runCatching {
    context.contentResolver
        .query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
        ?.use { if (it.moveToFirst()) it.getString(0) else null }
}.getOrNull()?.substringBeforeLast('.').orEmpty()

/**
 * Says what is about to come in. A file that already carries groups — this app's own export,
 * or the holiday calendar — only needs a yes; anything else is given a group and a colour.
 */
@Composable
private fun ImportDialog(
    pending: PendingImport,
    groups: List<EventGroup>,
    onImport: (ParsedCalendar, replace: Boolean, color: Int?) -> Unit,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val file = pending.file
    var name by remember(pending) { mutableStateOf(pending.suggestedName) }
    val existing = groups.firstOrNull { it.name.isNotBlank() && it.name.equals(name.trim(), true) }
    var picked by remember(pending) { mutableStateOf<Int?>(null) }
    val color = picked ?: existing?.color
        ?: EventGroup.COLORS[groups.size % EventGroup.COLORS.size]

    AlertDialog(
        onDismissRequest = onDismiss,
        confirmButton = {
            TextButton(
                enabled = file.hasGroups || name.isNotBlank(),
                onClick = {
                    if (file.hasGroups) {
                        // A backup is merged; only a holiday calendar replaces its older self.
                        onImport(file, file.events.all { it.imported }, null)
                    } else {
                        val events = file.events.map { it.copy(group = name.trim(), color = color) }
                        onImport(file.copy(events = events), true, color)
                    }
                },
            ) { Text(stringResource(R.string.events_import_confirm)) }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.calendar_pick_cancel)) }
        },
        title = { Text(stringResource(R.string.events_import), fontWeight = FontWeight.Bold) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(
                    pluralStringResource(
                        R.plurals.events_import_found, file.events.size, file.events.size
                    )
                )
                if (file.hasGroups) {
                    file.events.groupBy { it.group.orEmpty() }.forEach { (group, events) ->
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            val dot = events.first().color ?: EventGroup.DEFAULT.color
                            Box(Modifier.size(10.dp).background(Color(dot), CircleShape))
                            Text(
                                EventGroup("", group, dot).label(context) + " · ${events.size}",
                                modifier = Modifier.padding(start = 10.dp),
                            )
                        }
                    }
                } else {
                    OutlinedTextField(
                        value = name,
                        onValueChange = { name = it },
                        label = { Text(stringResource(R.string.events_group_name)) },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    ColorRow(color) { picked = it }
                    if (existing != null) {
                        Text(
                            stringResource(R.string.events_import_replaces),
                            style = MaterialTheme.typography.bodySmall,
                        )
                    }
                }
                if (file.simplified > 0) {
                    Text(
                        pluralStringResource(
                            R.plurals.events_import_simplified, file.simplified, file.simplified
                        ),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                    )
                }
            }
        },
    )
}

@Composable
private fun GroupEditorDialog(
    group: EventGroup,
    isNew: Boolean,
    eventCount: Int,
    onSave: (EventGroup) -> Unit,
    onDelete: () -> Unit,
    onDismiss: () -> Unit,
) {
    var name by remember(group.id) { mutableStateOf(group.name) }
    var color by remember(group.id) { mutableIntStateOf(group.color) }
    // Deleting takes every event in the group, so it asks a second time.
    var confirmDelete by remember(group.id) { mutableStateOf(false) }

    AlertDialog(
        onDismissRequest = onDismiss,
        confirmButton = {
            TextButton(
                onClick = { onSave(group.copy(name = name.trim(), color = color)) },
                enabled = name.isNotBlank() || group.isBuiltIn,
            ) { Text(stringResource(R.string.calendar_event_save)) }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.calendar_pick_cancel)) }
        },
        title = {
            Text(
                stringResource(if (isNew) R.string.events_group_add else R.string.events_group_edit),
                fontWeight = FontWeight.Bold,
            )
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text(stringResource(R.string.events_group_name)) },
                    placeholder = {
                        if (group.isBuiltIn) Text(group.copy(name = "").label(LocalContext.current))
                    },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                ColorRow(color) { color = it }
                if (!isNew && !group.isBuiltIn) {
                    TextButton(onClick = { if (confirmDelete) onDelete() else confirmDelete = true }) {
                        Text(
                            if (confirmDelete) pluralStringResource(
                                R.plurals.events_group_delete_confirm, eventCount, eventCount
                            ) else stringResource(R.string.events_group_delete),
                            color = MaterialTheme.colorScheme.error,
                        )
                    }
                }
            }
        },
    )
}

@Composable
private fun ColorRow(selected: Int, onSelect: (Int) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        // A file may bring a colour of its own; offered too, or picking could not be undone.
        (EventGroup.COLORS + selected).distinct().chunked(5).forEach { row ->
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                row.forEach { color ->
                    Box(
                        Modifier
                            .size(36.dp)
                            .clip(CircleShape)
                            .background(Color(color))
                            .clickable { onSelect(color) },
                        contentAlignment = Alignment.Center,
                    ) {
                        if (color == selected) {
                            Icon(
                                Icons.Filled.Check,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp),
                                tint = Color.White,
                            )
                        }
                    }
                }
            }
        }
    }
}

/** Tappable group names, for choosing where an event goes. */
@Composable
fun GroupPicker(groups: List<EventGroup>, selectedId: String, onSelect: (String) -> Unit) {
    val context = LocalContext.current
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        groups.forEach { group ->
            val isSelected = group.id == selectedId
            Row(
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(10.dp))
                    .then(
                        if (isSelected) Modifier.border(
                            1.dp, Color(group.color), RoundedCornerShape(10.dp)
                        ) else Modifier
                    )
                    .clickable { onSelect(group.id) }
                    .padding(horizontal = 10.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(Modifier.size(10.dp).background(Color(group.color), CircleShape))
                Text(
                    group.label(context),
                    modifier = Modifier.padding(start = 10.dp),
                    fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Normal,
                )
            }
        }
    }
}
