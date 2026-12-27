package com.rusydiana.adzantime.data

import android.content.Context
import androidx.core.content.edit
import com.rusydiana.adzantime.R
import com.rusydiana.adzantime.prayer.CalendarDay
import com.rusydiana.adzantime.prayer.CalendarSystem
import com.rusydiana.adzantime.prayer.HijriHolidays
import com.rusydiana.adzantime.prayer.MonthGrid
import java.time.LocalDate
import org.json.JSONArray
import org.json.JSONObject

/**
 * A note pinned to a date. [system] says which calendar the date is written in, and so which
 * one a yearly repeat follows: a birthday kept in Hijri comes back on the same Hijri day, a
 * public holiday on the same Gregorian one.
 */
data class CalendarEvent(
    val id: Long,
    val title: String,
    val year: Int,
    /** Zero-based, matching Calendar.MONTH. */
    val month: Int,
    val day: Int,
    val repeatsYearly: Boolean,
    val system: CalendarSystem = CalendarSystem.HIJRI,
    val groupId: String = EventGroup.DEFAULT_ID,
    /** Came from a file, so a newer copy of that file may replace it. */
    val imported: Boolean = false,
) {
    fun falls(on: CalendarDay): Boolean =
        month == on.month(system) && day == on.day(system) &&
            (repeatsYearly || year == on.year(system))

    /** The same event moved to [on], written in [to]. */
    fun movedTo(on: CalendarDay, to: CalendarSystem) =
        copy(system = to, year = on.year(to), month = on.month(to), day = on.day(to))
}

/** Events that share a colour and can be hidden together. */
data class EventGroup(
    val id: String,
    /** Blank for the built-in groups, whose names follow the app language. */
    val name: String,
    val color: Int,
    val visible: Boolean = true,
) {
    val isDefault: Boolean get() = id == DEFAULT_ID

    /** Holds no stored events: its days come from [HijriHolidays], every year. */
    val isIslamic: Boolean get() = id == ISLAMIC_ID

    val isBuiltIn: Boolean get() = isDefault || isIslamic

    fun label(context: Context): String = name.ifBlank {
        context.getString(
            if (isIslamic) R.string.events_group_islamic else R.string.calendar_event_yours
        )
    }

    companion object {
        const val DEFAULT_ID = "mine"
        const val ISLAMIC_ID = "islamic"

        /** Mid-tones, so each one reads on the light, the dark and the wallpaper background. */
        val COLORS = listOf(
            0xFFD9822B, 0xFFE5484D, 0xFFE93D82, 0xFF8E4EC6,
            0xFF3E63DD, 0xFF0091B3, 0xFF059669, 0xFF8D8D8D,
        ).map { it.toInt() }

        val DEFAULT = EventGroup(DEFAULT_ID, "", COLORS.first())

        /** The app's emerald, which has always marked these days. */
        val ISLAMIC = EventGroup(ISLAMIC_ID, "", 0xFF059669.toInt())
    }
}

/**
 * The user's own calendar entries and their groups, in their own preferences file so a settings
 * reset never takes them with it. Synchronous like the rest of the stores here.
 */
object CalendarEvents {

    fun all(context: Context): List<CalendarEvent> =
        read(context, KEY) { it.toEvent() }
            .sortedWith(compareBy({ it.month }, { it.day }, { it.id }))

    /** Always starts with the built-in groups, which cannot be deleted. */
    fun groups(context: Context): List<EventGroup> {
        val stored = read(context, KEY_GROUPS) { it.toGroup() }
        val mine = stored.firstOrNull { it.isDefault } ?: EventGroup.DEFAULT
        val islamic = stored.firstOrNull { it.isIslamic }
            ?: EventGroup.ISLAMIC.copy(visible = Settings.get(context).showHijriHolidays)
        return listOf(mine, islamic) + stored.filterNot { it.isBuiltIn }
    }

    /**
     * Unique against everything stored. The clock alone is not enough: an import hands out a
     * run of ids at once, and [save] would let a later event silently replace one of them.
     */
    fun nextId(context: Context): Long =
        maxOf(System.currentTimeMillis(), (all(context).maxOfOrNull { it.id } ?: 0L) + 1)

    /** Replaces the entry with the same id, or appends when it is new. */
    fun save(context: Context, event: CalendarEvent) {
        val kept = all(context).filterNot { it.id == event.id }
        write(context, kept + event)
    }

    fun delete(context: Context, id: Long) {
        write(context, all(context).filterNot { it.id == id })
    }

    fun saveGroup(context: Context, group: EventGroup) {
        val groups = groups(context)
        writeGroups(
            context,
            if (groups.any { it.id == group.id }) groups.map { if (it.id == group.id) group else it }
            else groups + group,
        )
    }

    /** Takes the group's events with it. */
    fun deleteGroup(context: Context, id: String) {
        if (groups(context).any { it.id == id && it.isBuiltIn }) return
        write(context, all(context).filterNot { it.groupId == id })
        writeGroups(context, groups(context).filterNot { it.id == id })
    }

    /**
     * Files the parsed events into groups, matched by name and created when missing.
     *
     * With [replace], events an earlier import put in those groups are dropped first, so a
     * newer copy of a holiday calendar corrects moved dates instead of adding a second set.
     * What the user typed into the group stays either way.
     */
    fun import(context: Context, file: ParsedCalendar, replace: Boolean) {
        val groups = groups(context).toMutableList()
        val idOf = file.events.map { it.group.orEmpty() }.distinct().associateWith { name ->
            val known = groups.firstOrNull {
                if (name.isBlank()) it.isDefault else it.name.equals(name, ignoreCase = true)
            }
            val color = file.events.firstOrNull { it.group.orEmpty() == name && it.color != null }
                ?.color
            if (known != null) return@associateWith known.id
            val fresh = EventGroup(
                id = "g${System.currentTimeMillis()}_${groups.size}",
                name = name,
                color = color ?: EventGroup.COLORS[groups.size % EventGroup.COLORS.size],
            )
            groups += fresh
            fresh.id
        }

        val kept = all(context).filterNot {
            replace && it.imported && it.groupId in idOf.values
        }
        val seen = kept.mapTo(HashSet()) { it.identity() }
        var id = nextId(context)
        val added = file.events.mapNotNull { entry ->
            val hijri = entry.hijri
            CalendarEvent(
                id = id++,
                title = entry.title,
                year = hijri?.year ?: entry.date.year,
                month = hijri?.month ?: (entry.date.monthValue - 1),
                day = hijri?.day ?: entry.date.dayOfMonth,
                repeatsYearly = entry.repeatsYearly,
                system = if (hijri != null) CalendarSystem.HIJRI else CalendarSystem.MASEHI,
                groupId = idOf.getValue(entry.group.orEmpty()),
                imported = replace || entry.imported,
            ).takeIf { seen.add(it.identity()) }
        }
        writeGroups(context, groups)
        write(context, kept + added)
    }

    /** Everything stored, in the shape [EventFile] writes. */
    fun export(context: Context): List<FileEvent> {
        val groups = groups(context).associateBy { it.id }
        return all(context).map { event ->
            val group = groups[event.groupId] ?: EventGroup.DEFAULT
            val isHijri = event.system == CalendarSystem.HIJRI
            val on = MonthGrid.dayOf(event.system, event.year, event.month, event.day)
            FileEvent(
                title = event.title,
                date = LocalDate.of(on.masehiYear, on.masehiMonth + 1, on.masehiDay),
                repeatsYearly = event.repeatsYearly,
                hijri = if (isHijri) HijriDay(event.year, event.month, event.day) else null,
                group = group.name,
                color = group.color,
                imported = event.imported,
            )
        }
    }

    private fun CalendarEvent.identity() =
        listOf(title, system, year, month, day, repeatsYearly, groupId)

    private fun <T> read(context: Context, key: String, map: (JSONObject) -> T): List<T> {
        val raw = prefs(context).getString(key, null) ?: return emptyList()
        return runCatching {
            val array = JSONArray(raw)
            (0 until array.length()).map { map(array.getJSONObject(it)) }
        }.getOrDefault(emptyList())
    }

    private fun write(context: Context, events: List<CalendarEvent>) {
        val array = JSONArray()
        events.forEach { array.put(it.toJson()) }
        prefs(context).edit { putString(KEY, array.toString()) }
    }

    private fun writeGroups(context: Context, groups: List<EventGroup>) {
        val array = JSONArray()
        groups.forEach { array.put(it.toJson()) }
        prefs(context).edit { putString(KEY_GROUPS, array.toString()) }
    }

    // The optional fields are the ones events saved before groups existed do not have.
    private fun JSONObject.toEvent() = CalendarEvent(
        id = getLong("id"),
        title = getString("title"),
        year = getInt("year"),
        month = getInt("month"),
        day = getInt("day"),
        repeatsYearly = optBoolean("repeats", false),
        system = if (optString("system") == CalendarSystem.MASEHI.name) CalendarSystem.MASEHI
        else CalendarSystem.HIJRI,
        groupId = optString("group", EventGroup.DEFAULT_ID),
        imported = optBoolean("imported", false),
    )

    private fun CalendarEvent.toJson() = JSONObject().apply {
        put("id", id)
        put("title", title)
        put("year", year)
        put("month", month)
        put("day", day)
        put("repeats", repeatsYearly)
        put("system", system.name)
        put("group", groupId)
        put("imported", imported)
    }

    private fun JSONObject.toGroup() = EventGroup(
        id = getString("id"),
        name = getString("name"),
        color = getInt("color"),
        visible = optBoolean("visible", true),
    )

    private fun EventGroup.toJson() = JSONObject().apply {
        put("id", id)
        put("name", name)
        put("color", color)
        put("visible", visible)
    }

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(FILE, Context.MODE_PRIVATE)

    private const val FILE = "adzan_events"
    private const val KEY = "events"
    private const val KEY_GROUPS = "groups"
}
