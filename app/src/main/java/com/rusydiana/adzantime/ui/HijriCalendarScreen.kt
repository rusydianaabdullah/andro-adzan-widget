package com.rusydiana.adzantime.ui

import android.net.Uri
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.gestures.snapping.rememberSnapFlingBehavior
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.KeyboardArrowLeft
import androidx.compose.material.icons.filled.KeyboardArrowRight
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.rusydiana.adzantime.R
import com.rusydiana.adzantime.data.CalendarEvent
import com.rusydiana.adzantime.data.CalendarEvents
import com.rusydiana.adzantime.data.EventGroup
import com.rusydiana.adzantime.data.Settings
import com.rusydiana.adzantime.prayer.CalendarDay
import com.rusydiana.adzantime.prayer.CalendarSystem
import com.rusydiana.adzantime.prayer.HijriDate
import com.rusydiana.adzantime.prayer.HijriHolidays
import com.rusydiana.adzantime.prayer.MonthGrid
import com.rusydiana.adzantime.prayer.MonthRef
import com.rusydiana.adzantime.widget.AdzanWidgetProvider
import java.text.SimpleDateFormat
import java.util.Date
import kotlinx.coroutines.launch
import java.util.Locale

@Composable
fun HijriCalendarScreen(
    settings: Settings,
    onGoToTodayReady: (() -> Unit) -> Unit = {},
    incomingFile: Uri? = null,
    onFileTaken: () -> Unit = {},
    onDownloadHolidays: () -> Unit = {},
    modifier: Modifier = Modifier,
) {
    val today = remember { MonthGrid.today() }
    // The shown month is absolute, not an offset from today; it also says which calendar the
    // grid is laid out in.
    var shownRef by remember { mutableStateOf(today.monthRef(settings.calendarSystem)) }
    var pickerOpen by remember { mutableStateOf(false) }
    val context = LocalContext.current
    val shown = remember(shownRef) { MonthGrid.build(shownRef) }
    val system = shownRef.system

    fun step(delta: Int) {
        shownRef = shownRef.step(delta)
    }
    // The tapped square, shown as a detail dialog until dismissed.
    var selected by remember { mutableStateOf<CalendarDay?>(null) }
    // The store is not reactive, so the list is held here and re-read after every edit.
    var events by remember { mutableStateOf(CalendarEvents.all(context)) }
    var groups by remember { mutableStateOf(CalendarEvents.groups(context)) }
    val visibleGroups = groups.filter { it.visible }
    fun reloadEvents() {
        events = CalendarEvents.all(context)
        groups = CalendarEvents.groups(context)
        AdzanWidgetProvider.refreshAll(context)
    }
    fun eventsOn(day: CalendarDay): List<DayEntry> = visibleGroups.flatMap { group ->
        if (group.isIslamic) {
            listOfNotNull(day.holidayRes()?.let { DayEntry(group, context.getString(it), null) })
        } else {
            events.filter { it.groupId == group.id && it.falls(day) }
                .map { DayEntry(group, it.title, it) }
        }
    }
    // Null means the editor is closed; an event with a blank title means a new one.
    var editing by remember { mutableStateOf<CalendarEvent?>(null) }
    // The app bar's date owns the jump back to this month.
    LaunchedEffect(Unit) {
        onGoToTodayReady {
            shownRef = today.monthRef(shownRef.system)
            pickerOpen = false
        }
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(PaddingValues(16.dp)),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        OutlinedSurface {
            Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                CalendarSystemTabs(system) {
                    shownRef = shownRef.inSystem(it, today)
                    settings.calendarSystem = it
                    // A month widget nobody has switched yet follows this choice.
                    AdzanWidgetProvider.refreshAll(context)
                }
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    ArrowButton(
                        icon = Icons.Filled.KeyboardArrowLeft,
                        description = stringResource(R.string.calendar_previous),
                    ) { step(-1) }
                    Column(
                        modifier = Modifier
                            .clip(RoundedCornerShape(12.dp))
                            .clickable { pickerOpen = !pickerOpen }
                            .padding(horizontal = 12.dp, vertical = 4.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        Text(
                            MonthGrid.title(context, shownRef),
                            style = MaterialTheme.typography.titleLarge,
                            fontWeight = FontWeight.Bold,
                        )
                        Text(
                            MonthGrid.otherRange(context, shown),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.6f),
                        )
                    }
                    ArrowButton(
                        icon = Icons.Filled.KeyboardArrowRight,
                        description = stringResource(R.string.calendar_next),
                    ) { step(1) }
                }

                // A horizontal fling pages the month, the way a paper calendar is flipped.
                Column(
                    Modifier
                        .fillMaxWidth()
                        .pointerInput(Unit) {
                            var dragged = 0f
                            detectHorizontalDragGestures(
                                onDragStart = { dragged = 0f },
                                onDragEnd = {
                                    if (dragged <= -SWIPE_THRESHOLD_PX) step(1)
                                    else if (dragged >= SWIPE_THRESHOLD_PX) step(-1)
                                },
                                onHorizontalDrag = { change, amount ->
                                    dragged += amount
                                    change.consume()
                                },
                            )
                        },
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(10.dp))
                            .background(MaterialTheme.colorScheme.onSurface.copy(alpha = 0.05f))
                            .padding(vertical = 6.dp)
                    ) {
                        MonthGrid.weekdayInitials().forEachIndexed { index, initial ->
                            Text(
                                initial,
                                modifier = Modifier.weight(1f),
                                textAlign = TextAlign.Center,
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.Bold,
                                // Friday, the day of the congregation, reads first.
                                color = if (index == 5) MaterialTheme.colorScheme.primary
                                else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.6f),
                            )
                        }
                    }

                    shown.weeks.forEach { week ->
                        Row(Modifier.fillMaxWidth()) {
                            week.forEach { day ->
                                DayCell(
                                    day = day,
                                    system = system,
                                    isToday = day?.isSameDay(today) == true,
                                    eventColors = day?.let(::eventsOn).orEmpty()
                                        .map { it.group.color }.distinct(),
                                    onClick = { selected = day },
                                    modifier = Modifier.weight(1f),
                                )
                            }
                        }
                    }
                }

                Text(
                    stringResource(R.string.calendar_swipe_hint),
                    modifier = Modifier.fillMaxWidth(),
                    textAlign = TextAlign.Center,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.5f),
                )
            }
        }

        OutlinedSurface {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    stringResource(R.string.events_this_month),
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.Bold,
                )
                // Holidays are deduplicated so the three days of Tashriq read as one entry;
                // the user's own events are listed on every day they fall.
                val entries = shown.days.flatMap { day -> eventsOn(day).map { day to it } }
                    .distinctBy { (day, entry) -> entry.title to day.takeIf { entry.event != null } }
                if (entries.isEmpty()) {
                    Text(
                        stringResource(R.string.events_none_this_month),
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
                entries.forEach { (day, entry) ->
                    MonthEntryRow(entry.title, day, system, Color(entry.group.color))
                }
            }
        }

        EventGroupsCard(
            settings = settings,
            groups = groups,
            events = events,
            incomingFile = incomingFile,
            onFileTaken = onFileTaken,
            onDownloadHolidays = onDownloadHolidays,
            onChanged = ::reloadEvents,
        )

        Text(stringResource(R.string.calendar_hint), style = MaterialTheme.typography.bodySmall)
    }

    if (pickerOpen) {
        MonthYearPickerDialog(
            shown = shownRef,
            onPick = {
                // Picking by the other calendar jumps there; the grid stays as it is laid out.
                shownRef = it.inSystem(system, today).step(0)
                pickerOpen = false
            },
            onDismiss = { pickerOpen = false },
        )
    }

    selected?.let { day ->
        DayDetailDialog(
            day = day,
            system = system,
            events = eventsOn(day).mapNotNull { entry -> entry.event?.let { entry.group to it } },
            onAddEvent = {
                editing = CalendarEvent(
                    id = CalendarEvents.nextId(context),
                    title = "",
                    year = day.year(system),
                    month = day.month(system),
                    day = day.day(system),
                    repeatsYearly = false,
                    system = system,
                )
            },
            onEditEvent = { editing = it },
            onDeleteEvent = {
                CalendarEvents.delete(context, it.id)
                reloadEvents()
            },
            onDismiss = { selected = null },
        )
    }

    // The editor is only ever opened from the day dialog, so the day is still at hand.
    val editedOn = selected
    val edited = editing
    if (edited != null && editedOn != null) {
        EventEditorDialog(
            event = edited,
            day = editedOn,
            groups = groups.filterNot { it.isIslamic },
            onSave = {
                CalendarEvents.save(context, it)
                // Saving into a hidden group would look like the event was lost.
                groups.firstOrNull { group -> group.id == it.groupId && !group.visible }
                    ?.let { group ->
                        CalendarEvents.saveGroup(context, group.copy(visible = true))
                    }
                reloadEvents()
                editing = null
            },
            onDismiss = { editing = null },
        )
    }
}

/** Something marked on a day; [event] is null for the holidays the app works out itself. */
private data class DayEntry(val group: EventGroup, val title: String, val event: CalendarEvent?)

/** The Islamic holiday on this day, if there is one. */
private fun CalendarDay.holidayRes(): Int? = HijriHolidays.of(hijriMonth, hijriDay)?.labelRes

@Composable
private fun hijriText(day: CalendarDay): String =
    "${day.hijriDay} ${stringResource(hijriMonthNameRes(day.hijriMonth))} ${day.hijriYear} H"

private fun masehiText(day: CalendarDay, pattern: String = "d MMM yyyy"): String =
    SimpleDateFormat(pattern, Locale.getDefault()).format(Date(day.millis))

/** One line of the month's list: the date of the shown calendar small, the other one bold. */
@Composable
private fun MonthEntryRow(title: String, day: CalendarDay, system: CalendarSystem, color: Color) {
    val isHijri = system == CalendarSystem.HIJRI
    Row(
        Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(8.dp).background(color, CircleShape))
        Column(Modifier.weight(1f).padding(horizontal = 10.dp)) {
            Text(title)
            Text(
                if (isHijri) hijriText(day) else masehiText(day, "EEEE, d MMMM"),
                style = MaterialTheme.typography.bodySmall,
            )
        }
        Text(
            if (isHijri) masehiText(day) else hijriText(day),
            style = MaterialTheme.typography.bodySmall,
            fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.primary,
        )
    }
}

/** The tapped date spelled out: Hijri, Gregorian, and the holiday if there is one. */
@Composable
private fun DayDetailDialog(
    day: CalendarDay,
    system: CalendarSystem,
    events: List<Pair<EventGroup, CalendarEvent>>,
    onAddEvent: () -> Unit,
    onEditEvent: (CalendarEvent) -> Unit,
    onDeleteEvent: (CalendarEvent) -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.calendar_detail_close))
            }
        },
        dismissButton = {
            TextButton(onClick = onAddEvent) {
                Icon(
                    Icons.Filled.Add,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp),
                    tint = EventColor,
                )
                Text(
                    stringResource(R.string.calendar_event_add),
                    modifier = Modifier.padding(start = 4.dp),
                    color = EventColor,
                )
            }
        },
        title = {
            Text(
                if (system == CalendarSystem.HIJRI) hijriText(day)
                else masehiText(day, "d MMMM yyyy"),
                fontWeight = FontWeight.Bold,
            )
        },
        text = {
            Column(
                Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                DetailRow(
                    label = stringResource(R.string.calendar_detail_hijri),
                    value = hijriText(day),
                )
                DetailRow(
                    label = stringResource(R.string.calendar_detail_gregorian),
                    value = masehiText(day, "EEEE, d MMMM yyyy"),
                )
                DetailRow(
                    label = stringResource(R.string.calendar_detail_event),
                    value = day.holidayRes()?.let { stringResource(it) }
                        ?: stringResource(R.string.calendar_detail_no_event),
                    highlight = day.holidayRes() != null,
                )
                if (events.isNotEmpty()) {
                    HorizontalDivider(
                        color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.08f)
                    )
                    Text(
                        stringResource(R.string.events_on_day),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.6f),
                    )
                    events.forEach { (group, event) ->
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(10.dp))
                                .clickable { onEditEvent(event) }
                                .padding(start = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Box(
                                Modifier
                                    .size(8.dp)
                                    .background(Color(group.color), CircleShape)
                            )
                            Column(
                                Modifier
                                    .weight(1f)
                                    .padding(start = 10.dp, top = 8.dp, bottom = 8.dp)
                            ) {
                                Text(event.title, style = MaterialTheme.typography.bodyMedium)
                                val repeat = stringResource(R.string.calendar_event_repeats)
                                Text(
                                    group.label(LocalContext.current) +
                                        if (event.repeatsYearly) " · $repeat" else "",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurface
                                        .copy(alpha = 0.6f),
                                )
                            }
                            IconButton(onClick = { onDeleteEvent(event) }) {
                                Icon(
                                    Icons.Filled.Delete,
                                    contentDescription = stringResource(
                                        R.string.calendar_event_delete
                                    ),
                                    tint = MaterialTheme.colorScheme.error,
                                )
                            }
                        }
                    }
                }
            }
        },
    )
}

/** New and existing events share this: a blank title is simply an event not worth keeping. */
@Composable
private fun EventEditorDialog(
    event: CalendarEvent,
    day: CalendarDay,
    groups: List<EventGroup>,
    onSave: (CalendarEvent) -> Unit,
    onDismiss: () -> Unit,
) {
    var title by remember(event.id) { mutableStateOf(event.title) }
    var repeats by remember(event.id) { mutableStateOf(event.repeatsYearly) }
    var system by remember(event.id) { mutableStateOf(event.system) }
    var groupId by remember(event.id) { mutableStateOf(event.groupId) }

    AlertDialog(
        onDismissRequest = onDismiss,
        confirmButton = {
            TextButton(
                onClick = {
                    // Only a change of calendar moves the date: re-reading it from the tapped
                    // day would drag a repeating event's first year along with it.
                    val dated = if (system == event.system) event else event.movedTo(day, system)
                    onSave(
                        dated.copy(
                            title = title.trim(),
                            repeatsYearly = repeats,
                            groupId = groupId,
                            // Touched by hand, so the next import must leave it alone.
                            imported = false,
                        )
                    )
                },
                enabled = title.isNotBlank(),
            ) { Text(stringResource(R.string.calendar_event_save)) }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.calendar_pick_cancel))
            }
        },
        title = {
            Text(
                stringResource(
                    if (event.title.isBlank()) R.string.calendar_event_add
                    else R.string.calendar_event_edit
                ),
                fontWeight = FontWeight.Bold,
            )
        },
        text = {
            Column(
                Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text(
                    "${hijriText(day)} · ${masehiText(day)}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.65f),
                )
                OutlinedTextField(
                    value = title,
                    onValueChange = { title = it },
                    label = { Text(stringResource(R.string.calendar_event_title)) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(stringResource(R.string.calendar_event_repeat))
                        Text(
                            stringResource(
                                if (system == CalendarSystem.HIJRI) {
                                    R.string.calendar_event_repeat_hint
                                } else {
                                    R.string.calendar_event_repeat_hint_masehi
                                }
                            ),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.65f),
                        )
                    }
                    Switch(checked = repeats, onCheckedChange = { repeats = it })
                }
                // Which calendar the date belongs to only shows once the event comes back.
                if (repeats) CalendarSystemTabs(system) { system = it }
                if (groups.size > 1) {
                    Text(
                        stringResource(R.string.events_group),
                        style = MaterialTheme.typography.labelLarge,
                    )
                    GroupPicker(groups, groupId) { groupId = it }
                }
            }
        },
    )
}

@Composable
private fun DetailRow(label: String, value: String, highlight: Boolean = false) {
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(
            label,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.6f),
        )
        Text(
            value,
            style = MaterialTheme.typography.bodyMedium,
            fontWeight = if (highlight) FontWeight.Bold else FontWeight.Normal,
            color = if (highlight) MaterialTheme.colorScheme.primary
            else MaterialTheme.colorScheme.onSurface,
        )
    }
}

/** A card with a hairline edge: in the light scheme `surface` alone is invisible. */
@Composable
internal fun OutlinedSurface(content: @Composable () -> Unit) {
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .border(
                1.dp,
                MaterialTheme.colorScheme.onSurface.copy(alpha = 0.10f),
                RoundedCornerShape(24.dp),
            ),
        shape = RoundedCornerShape(24.dp),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceContainerLow
        ),
    ) { content() }
}

@Composable
private fun ArrowButton(icon: ImageVector, description: String, onClick: () -> Unit) {
    IconButton(onClick = onClick) {
        Icon(
            icon,
            contentDescription = description,
            tint = MaterialTheme.colorScheme.primary,
        )
    }
}

/** How far a drag has to travel before it counts as paging the month. */
private const val SWIPE_THRESHOLD_PX = 120f

@Composable
private fun DayCell(
    day: CalendarDay?,
    system: CalendarSystem,
    isToday: Boolean,
    eventColors: List<Int>,
    onClick: () -> Unit,
    modifier: Modifier,
) {
    Box(
        modifier = modifier
            .aspectRatio(0.92f)
            .padding(2.dp)
            .then(if (day == null) Modifier else Modifier.clip(CircleShape).clickable(onClick = onClick)),
        contentAlignment = Alignment.Center,
    ) {
        if (day == null) return@Box
        val hasEvent = eventColors.isNotEmpty()
        Column(
            modifier = Modifier
                .fillMaxSize()
                .background(
                    color = if (isToday) MaterialTheme.colorScheme.primary else Color.Transparent,
                    shape = CircleShape,
                )
                .then(
                    when {
                        isToday -> Modifier
                        hasEvent -> Modifier
                            .border(1.dp, Color(eventColors.first()), CircleShape)
                        else -> Modifier
                    }
                ),
            verticalArrangement = Arrangement.Center,
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text(
                day.day(system).toString(),
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = if (isToday || hasEvent) FontWeight.Bold else FontWeight.Normal,
                color = if (isToday) MaterialTheme.colorScheme.onPrimary
                else MaterialTheme.colorScheme.onSurface,
            )
            // The other calendar's day, kept deliberately quiet. Its month is named only where
            // it changes, so the grid stays readable.
            val otherDay = day.day(system.other)
            Text(
                if (otherDay == 1 || day.day(system) == 1) "$otherDay ${otherMonthLabel(day, system)}"
                else otherDay.toString(),
                maxLines = 1,
                fontSize = 9.sp,
                lineHeight = 10.sp,
                color = if (isToday) MaterialTheme.colorScheme.onPrimary.copy(alpha = 0.8f)
                else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.55f),
            )
            // Several groups can land on the same square, so each one gets its dot.
            if (hasEvent) {
                Row(
                    Modifier.padding(top = 1.dp),
                    horizontalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    eventColors.take(3).forEach {
                        // The emerald would vanish into today's own emerald.
                        val isLost = isToday && it == EventGroup.ISLAMIC.color
                        val dot = if (isLost) MaterialTheme.colorScheme.onPrimary else Color(it)
                        Box(Modifier.size(4.dp).background(dot, CircleShape))
                    }
                }
            }
        }
    }
}

/** Three letters are all a grid square has room for. */
@Composable
private fun otherMonthLabel(day: CalendarDay, system: CalendarSystem): String =
    if (system == CalendarSystem.HIJRI) masehiText(day, "MMM")
    else stringResource(hijriMonthNameRes(day.hijriMonth)).take(3)

/**
 * The jump-to popup behind the title. Two spinning wheels rather than a grid, because the span
 * is three centuries of years, and a Masehi mode beside the Hijri one: people know when their
 * appointment is in September long before they know which Hijri month that lands in.
 */
@Composable
private fun MonthYearPickerDialog(
    shown: MonthRef,
    onPick: (MonthRef) -> Unit,
    onDismiss: () -> Unit,
) {
    var masehi by remember { mutableStateOf(shown.system == CalendarSystem.MASEHI) }

    // Both wheels start on the shown month, so flipping mode lands where the user is.
    val hijri = remember(shown) { shown.inSystem(CalendarSystem.HIJRI) }
    val gregorian = remember(shown) { shown.inSystem(CalendarSystem.MASEHI) }
    var hijriYear by remember { mutableIntStateOf(hijri.year) }
    var hijriMonth by remember { mutableIntStateOf(hijri.month) }
    var gregorianYear by remember { mutableIntStateOf(gregorian.year) }
    var gregorianMonth by remember { mutableIntStateOf(gregorian.month) }
    val picked = if (masehi) MonthRef(CalendarSystem.MASEHI, gregorianYear, gregorianMonth)
    else MonthRef(CalendarSystem.HIJRI, hijriYear, hijriMonth)

    val hijriYears = MonthGrid.years(CalendarSystem.HIJRI)
    val gregorianYears = MonthGrid.years(CalendarSystem.MASEHI)
    val hijriMonths = (0 until 12).map { stringResource(hijriMonthNameRes(it)) }
    val gregorianMonths = remember { (0 until 12).map(MonthGrid::masehiMonthName) }
    val hijriYearLabels = remember { hijriYears.map { "$it H" } }
    val gregorianYearLabels = remember { gregorianYears.map { it.toString() } }

    AlertDialog(
        onDismissRequest = onDismiss,
        confirmButton = {
            TextButton(onClick = { onPick(picked) }) {
                Text(stringResource(R.string.calendar_pick_show))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.calendar_pick_cancel))
            }
        },
        title = {
            Text(stringResource(R.string.calendar_pick_title), fontWeight = FontWeight.Bold)
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                CalendarSystemTabs(picked.system) { masehi = it == CalendarSystem.MASEHI }

                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (masehi) {
                        Wheel(
                            items = gregorianMonths,
                            selectedIndex = gregorianMonth,
                            onSelect = { gregorianMonth = it },
                            modifier = Modifier.weight(1.4f),
                        )
                        Wheel(
                            items = gregorianYearLabels,
                            selectedIndex = gregorianYear - gregorianYears.first,
                            onSelect = { gregorianYear = gregorianYears.first + it },
                            modifier = Modifier.weight(1f),
                        )
                    } else {
                        Wheel(
                            items = hijriMonths,
                            selectedIndex = hijriMonth,
                            onSelect = { hijriMonth = it },
                            modifier = Modifier.weight(1.4f),
                        )
                        Wheel(
                            items = hijriYearLabels,
                            selectedIndex = hijriYear - hijriYears.first,
                            onSelect = { hijriYear = hijriYears.first + it },
                            modifier = Modifier.weight(1f),
                        )
                    }
                }

                // The other calendar's reading of the same choice, so the jump holds no surprise.
                val preview = MonthGrid.title(
                    LocalContext.current, picked.inSystem(picked.system.other)
                )
                Text(
                    preview,
                    modifier = Modifier.fillMaxWidth(),
                    textAlign = TextAlign.Center,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.65f),
                )
            }
        },
    )
}

/** Hijri on one side, Gregorian on the other. */
@Composable
internal fun CalendarSystemTabs(selected: CalendarSystem, onSelect: (CalendarSystem) -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(MaterialTheme.colorScheme.onSurface.copy(alpha = 0.05f))
            .padding(4.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        CalendarSystem.entries.forEach { system ->
            ModeTab(
                label = stringResource(
                    if (system == CalendarSystem.HIJRI) R.string.calendar_detail_hijri
                    else R.string.calendar_detail_gregorian
                ),
                selected = system == selected,
                modifier = Modifier.weight(1f),
            ) { if (system != selected) onSelect(system) }
        }
    }
}

@Composable
private fun ModeTab(
    label: String,
    selected: Boolean,
    modifier: Modifier,
    onClick: () -> Unit,
) {
    Text(
        label,
        modifier = modifier
            .clip(RoundedCornerShape(10.dp))
            .background(if (selected) MaterialTheme.colorScheme.primary else Color.Transparent)
            .clickable(onClick = onClick)
            .padding(vertical = 8.dp),
        textAlign = TextAlign.Center,
        style = MaterialTheme.typography.labelLarge,
        fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
        color = if (selected) MaterialTheme.colorScheme.onPrimary
        else MaterialTheme.colorScheme.onSurface,
    )
}

/**
 * A snapping column that reports whatever sits on the centre line. The two rows of padding top
 * and bottom are what put item 0 in the middle, which is why the centred item is simply the
 * first visible one.
 */
@Composable
private fun Wheel(
    items: List<String>,
    selectedIndex: Int,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    val state = rememberLazyListState(initialFirstVisibleItemIndex = selectedIndex.coerceAtLeast(0))
    val scope = rememberCoroutineScope()
    val select by rememberUpdatedState(onSelect)
    val centre by remember { derivedStateOf { state.firstVisibleItemIndex } }

    LaunchedEffect(state) {
        snapshotFlow { state.isScrollInProgress }
            .collect { scrolling -> if (!scrolling) select(state.firstVisibleItemIndex) }
    }

    Box(
        modifier.height(WHEEL_ITEM_HEIGHT * WHEEL_VISIBLE),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            Modifier
                .fillMaxWidth()
                .height(WHEEL_ITEM_HEIGHT)
                .clip(RoundedCornerShape(10.dp))
                .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.12f))
        )
        LazyColumn(
            state = state,
            flingBehavior = rememberSnapFlingBehavior(state),
            contentPadding = PaddingValues(vertical = WHEEL_ITEM_HEIGHT * (WHEEL_VISIBLE / 2)),
            horizontalAlignment = Alignment.CenterHorizontally,
            modifier = Modifier.fillMaxWidth(),
        ) {
            itemsIndexed(items) { index, label ->
                val isCentre = index == centre
                Box(
                    Modifier
                        .fillMaxWidth()
                        .height(WHEEL_ITEM_HEIGHT)
                        .clickable { scope.launch { state.animateScrollToItem(index) } },
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        label,
                        textAlign = TextAlign.Center,
                        style = if (isCentre) MaterialTheme.typography.titleMedium
                        else MaterialTheme.typography.bodyMedium,
                        fontWeight = if (isCentre) FontWeight.Bold else FontWeight.Normal,
                        color = MaterialTheme.colorScheme.onSurface.copy(
                            alpha = if (isCentre) 1f else 0.45f
                        ),
                    )
                }
            }
        }
    }
}

/** The add button's accent: the default event group's own colour. */
private val EventColor = Color(EventGroup.DEFAULT.color)

private val WHEEL_ITEM_HEIGHT = 44.dp
private const val WHEEL_VISIBLE = 5

fun hijriMonthNameRes(month: Int): Int = HijriDate.monthNameRes(month)
