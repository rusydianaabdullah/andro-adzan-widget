package com.rusydiana.adzantime.data

import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import java.util.Locale
import org.json.JSONArray
import org.json.JSONObject
import org.json.JSONTokener

/** A Hijri date as stored: the month is zero-based. */
data class HijriDay(val year: Int, val month: Int, val day: Int)

data class FileEvent(
    val title: String,
    val date: LocalDate,
    val repeatsYearly: Boolean = false,
    /** Set when the event is pinned to the Hijri calendar; [date] is then its first occurrence. */
    val hijri: HijriDay? = null,
    /** Null when the file says nothing about groups; blank is the app's default group. */
    val group: String? = null,
    val color: Int? = null,
    val imported: Boolean = false,
)

data class ParsedCalendar(
    /** What the file calls itself, when it does. */
    val name: String?,
    val events: List<FileEvent>,
    /** Repeating events whose rule this app cannot follow; only their first date is kept. */
    val simplified: Int = 0,
) {
    val hasGroups: Boolean get() = events.any { it.group != null }
}

/**
 * Calendar files, in and out. Export is iCalendar, which every calendar app reads; import also
 * takes the CSV and JSON shapes holiday lists are commonly published in. The format is told
 * from the content, because downloads arrive with all sorts of names and MIME types.
 *
 * Free of Android classes so it can be unit-tested against real files.
 */
object EventFile {

    const val MAX_BYTES = 2 * 1024 * 1024
    private const val MAX_EVENTS = 5000
    private const val MAX_TITLE = 120

    /** Longer than any holiday; past this a "multi-day event" is a project plan, not a date. */
    private const val MAX_SPAN_DAYS = 60L

    const val NATIONAL_HOLIDAYS = "Libur Nasional"
    const val JOINT_LEAVE = "Cuti Bersama"
    private const val RED = 0xFFE5484D.toInt()
    private const val BLUE = 0xFF3E63DD.toInt()

    /** Null when the text is no calendar this app can read. */
    fun parse(text: String, zone: ZoneId = ZoneId.systemDefault()): ParsedCalendar? {
        val body = text.removePrefix("\uFEFF").trim()
        // Throwable on purpose: org.json overflows the stack on a maliciously nested file.
        val parsed = runCatching {
            when {
                body.contains("BEGIN:VCALENDAR", ignoreCase = true) -> parseIcs(body, zone)
                body.startsWith("[") || body.startsWith("{") -> parseJson(body)
                else -> parseCsv(body)
            }
        }.getOrNull() ?: return null
        val events = parsed.events
            .map { it.copy(title = it.title.replace(WHITESPACE, " ").trim().take(MAX_TITLE)) }
            .filter { it.title.isNotEmpty() }
            .distinct()
            .take(MAX_EVENTS)
        if (events.isEmpty()) return null
        return groupIndonesianHolidays(parsed.copy(events = events))
    }

    /**
     * Google's Indonesian holiday calendar carries public holidays and joint leave in one list.
     * Split into the same two groups as the bundled set, a download updates that set.
     */
    private fun groupIndonesianHolidays(file: ParsedCalendar): ParsedCalendar {
        val name = file.name?.lowercase(Locale.ROOT) ?: return file
        val isHolidayFeed = "indonesia" in name && ("libur" in name || "holiday" in name)
        if (file.hasGroups || !isHolidayFeed) return file
        return file.copy(
            events = file.events.map {
                val isLeave = it.title.startsWith("Cuti Bersama", ignoreCase = true) ||
                    it.title.contains("Joint Holiday", ignoreCase = true)
                it.copy(
                    group = if (isLeave) JOINT_LEAVE else NATIONAL_HOLIDAYS,
                    color = if (isLeave) BLUE else RED,
                    imported = true,
                )
            }
        )
    }

    // ---- iCalendar ---------------------------------------------------------------------

    fun toIcs(events: List<FileEvent>, stamp: Instant = Instant.now()): String = buildString {
        val dtStamp = DateTimeFormatter.ofPattern("yyyyMMdd'T'HHmmss'Z'")
            .withZone(ZoneOffset.UTC).format(stamp)
        line("BEGIN:VCALENDAR")
        line("VERSION:2.0")
        line("PRODID:-//larus.id//Adzan Time//EN")
        line("CALSCALE:GREGORIAN")
        events.forEachIndexed { index, event ->
            line("BEGIN:VEVENT")
            line("UID:$dtStamp-$index@adzan.larus.id")
            line("DTSTAMP:$dtStamp")
            line("DTSTART;VALUE=DATE:${event.date.format(BASIC_DATE)}")
            line("DTEND;VALUE=DATE:${event.date.plusDays(1).format(BASIC_DATE)}")
            line("SUMMARY:${escape(event.title)}")
            // Other apps cannot repeat on a Hijri date, and a Gregorian yearly rule would put
            // the event on the wrong day from the second year on, so they get one date only.
            if (event.repeatsYearly && event.hijri == null) line("RRULE:FREQ=YEARLY")
            if (event.repeatsYearly) line("X-ADZAN-YEARLY:1")
            event.hijri?.let { line("X-ADZAN-HIJRI:${it.year}-${it.month + 1}-${it.day}") }
            line("X-ADZAN-GROUP:${escape(event.group.orEmpty())}")
            event.color?.let {
                line("X-ADZAN-COLOR:" + String.format(Locale.ROOT, "#%06X", it and 0xFFFFFF))
            }
            if (event.imported) line("X-ADZAN-IMPORTED:1")
            line("END:VEVENT")
        }
        line("END:VCALENDAR")
    }

    /** RFC 5545 wants CRLF and lines of at most 75 bytes, continued with a leading space. */
    private fun StringBuilder.line(text: String) {
        var bytes = 0
        var i = 0
        while (i < text.length) {
            val code = text.codePointAt(i)
            val chars = Character.charCount(code)
            val size = String(Character.toChars(code)).toByteArray().size
            if (bytes + size > 74) {
                append("\r\n ")
                bytes = 1
            }
            appendCodePoint(code)
            bytes += size
            i += chars
        }
        append("\r\n")
    }

    private fun parseIcs(text: String, zone: ZoneId): ParsedCalendar {
        val events = mutableListOf<FileEvent>()
        var simplified = 0
        var name: String? = null
        // An alarm inside an event has its own SUMMARY and DTSTART-like fields to ignore.
        val open = ArrayDeque<String>()
        var fields = mutableMapOf<String, IcsField>()
        for (line in text.replace(FOLD, "").lineSequence()) {
            val field = icsField(line) ?: continue
            when (field.name) {
                "BEGIN" -> {
                    open.addLast(field.value.uppercase(Locale.ROOT))
                    if (open.last() == "VEVENT") fields = mutableMapOf()
                }
                "END" -> {
                    val closed = open.removeLastOrNull()
                    if (closed == "VEVENT") {
                        val rule = fields["RRULE"]?.value
                        val added = icsEvents(fields, zone)
                        events += added
                        if (added.isNotEmpty() && rule != null && !isPlainYearly(rule)) simplified++
                    }
                }
                "X-WR-CALNAME" -> name = unescape(field.value).trim().ifEmpty { null }
                else -> if (open.lastOrNull() == "VEVENT") fields.putIfAbsent(field.name, field)
            }
        }
        return ParsedCalendar(name, events, simplified)
    }

    private class IcsField(val name: String, val params: String, val value: String)

    /** "NAME;PARAM="a:b":value" — the separator is the first colon outside quotes. */
    private fun icsField(line: String): IcsField? {
        var quoted = false
        val colon = line.indices.firstOrNull { i ->
            if (line[i] == '"') quoted = !quoted
            line[i] == ':' && !quoted
        } ?: return null
        val head = line.substring(0, colon)
        return IcsField(
            name = head.substringBefore(';').trim().uppercase(Locale.ROOT),
            params = head.substringAfter(';', ""),
            value = line.substring(colon + 1).trim(),
        )
    }

    private fun icsEvents(fields: Map<String, IcsField>, zone: ZoneId): List<FileEvent> {
        if (fields["STATUS"]?.value.equals("CANCELLED", ignoreCase = true)) return emptyList()
        val title = fields["SUMMARY"]?.let { unescape(it.value) } ?: return emptyList()
        val start = fields["DTSTART"]?.let { icsDate(it, zone) } ?: return emptyList()
        val end = fields["DTEND"]?.let { icsDate(it, zone) }
        val event = FileEvent(
            title = title,
            date = start.toLocalDate(),
            repeatsYearly = fields["X-ADZAN-YEARLY"] != null ||
                fields["RRULE"]?.value?.let(::isPlainYearly) == true,
            hijri = fields["X-ADZAN-HIJRI"]?.let { hijriDay(it.value) },
            group = fields["X-ADZAN-GROUP"]?.let { unescape(it.value) },
            color = fields["X-ADZAN-COLOR"]?.value?.removePrefix("#")?.toIntOrNull(16)
                ?.let { it or 0xFF000000.toInt() },
            imported = fields["X-ADZAN-IMPORTED"] != null,
        )
        if (event.hijri != null) return listOf(event)
        // The end is exclusive: an all-day event names the day after, a party ending at
        // midnight does not reach into the next day.
        val last = end?.takeIf { it > start }?.minusNanos(1)?.toLocalDate() ?: event.date
        return spread(event, last)
    }

    private fun icsDate(field: IcsField, zone: ZoneId): LocalDateTime? = runCatching {
        val value = field.value
        val date = LocalDate.parse(value.take(8), BASIC_DATE)
        if (value.length < 15) return@runCatching date.atStartOfDay()
        val time = date.atTime(LocalTime.parse(value.substring(9, 15), BASIC_TIME))
        val from = if (value.endsWith("Z")) {
            ZoneOffset.UTC
        } else {
            TZID.find(field.params)?.let { runCatching { ZoneId.of(it.groupValues[1]) }.getOrNull() }
        }
        if (from == null) time else time.atZone(from).withZoneSameInstant(zone).toLocalDateTime()
    }.getOrNull()

    /** A rule this app follows exactly: every year, forever, on the event's own date. */
    private fun isPlainYearly(rule: String): Boolean {
        val parts = rule.uppercase(Locale.ROOT).split(';').filter { it.isNotBlank() }
        return "FREQ=YEARLY" in parts && parts.all {
            it == "FREQ=YEARLY" || it == "INTERVAL=1" || it.startsWith("WKST=") ||
                it.startsWith("BYMONTH=") || it.startsWith("BYMONTHDAY=")
        }
    }

    private fun hijriDay(value: String): HijriDay? {
        val (year, month, day) = value.split('-').mapNotNull { it.toIntOrNull() }
            .takeIf { it.size == 3 } ?: return null
        return HijriDay(year, month - 1, day)
            .takeIf { year in 1300..1600 && month in 1..12 && day in 1..30 }
    }

    private fun escape(text: String) = text.replace("\\", "\\\\")
        .replace(";", "\\;").replace(",", "\\,").replace(LINE_BREAK, "\\\\n")

    private fun unescape(text: String) = ESCAPED.replace(text) {
        when (val c = it.groupValues[1]) {
            "n", "N" -> "\n"
            else -> c
        }
    }

    // ---- JSON --------------------------------------------------------------------------

    /**
     * No standard here, so this looks for the pattern rather than a schema: any object with a
     * date and a name, at any depth, plus maps keyed by date. That covers the public holiday
     * APIs and Google Calendar's own event lists.
     */
    private fun parseJson(text: String): ParsedCalendar {
        val events = mutableListOf<FileEvent>()
        fun visit(node: Any?) {
            when (node) {
                is JSONArray -> (0 until node.length()).forEach { visit(node.opt(it)) }
                is JSONObject -> {
                    val date = DATE_KEYS.firstNotNullOfOrNull { jsonDate(node.opt(node.keyFor(it))) }
                    val title = jsonTitle(node)
                    if (date != null && title != null) {
                        events += FileEvent(title, date)
                        return
                    }
                    node.keys().forEach { key ->
                        val child = node.opt(key)
                        val keyDate = isoDate(key)
                        val keyTitle = if (child is JSONObject) jsonTitle(child) else jsonText(child)
                        if (keyDate != null && keyTitle != null) {
                            events += FileEvent(keyTitle, keyDate)
                        } else {
                            visit(child)
                        }
                    }
                }
            }
        }
        val root = JSONTokener(text).nextValue()
        visit(root)
        val name = (root as? JSONObject)?.optString("summary")?.ifBlank { null }
        return ParsedCalendar(name, events)
    }

    private fun JSONObject.keyFor(alias: String): String =
        keys().asSequence().firstOrNull { normalise(it) == alias } ?: alias

    private fun jsonTitle(node: JSONObject): String? =
        TITLE_KEYS.firstNotNullOfOrNull { jsonText(node.opt(node.keyFor(it))) }

    private fun jsonText(value: Any?): String? = when (value) {
        is String -> value.ifBlank { null }
        is JSONArray -> (0 until value.length()).mapNotNull { value.opt(it) as? String }
            .joinToString(", ").ifBlank { null }
        else -> null
    }

    private fun jsonDate(value: Any?): LocalDate? = when (value) {
        is String -> isoDate(value) ?: wordDate(value)
        is JSONObject -> isoDate(value.optString("date")) ?: isoDate(value.optString("dateTime"))
        else -> null
    }

    // ---- CSV ---------------------------------------------------------------------------

    private fun parseCsv(text: String): ParsedCalendar? {
        val firstLine = text.lineSequence().first()
        val delimiter = listOf(',', ';', '\t').maxBy { c -> firstLine.count { it == c } }
        val rows = csvRows(text, delimiter)
        val header = rows.first().map(::normalise)
        val dateColumn = DATE_KEYS.firstNotNullOfOrNull { key ->
            header.indexOf(key).takeIf { it >= 0 }
        } ?: return null
        val titleColumn = TITLE_KEYS.firstNotNullOfOrNull { key ->
            header.indexOf(key).takeIf { it >= 0 }
        } ?: return null
        val endColumn = header.indexOf("enddate")
        val data = rows.drop(1)

        val slashed = data.mapNotNull { SHORT_DATE.find(it.getOrElse(dateColumn) { "" }) }
        // 03/04/2027 is two different days. A value above twelve anywhere settles the order;
        // failing that, the Google and Outlook export headers mean US dates, others do not.
        val monthFirst = when {
            slashed.any { it.groupValues[1].toInt() > 12 } -> false
            slashed.any { it.groupValues[2].toInt() > 12 } -> true
            else -> header[dateColumn] == "startdate" && header[titleColumn] == "subject"
        }
        fun date(cell: String): LocalDate? =
            isoDate(cell) ?: shortDate(cell, monthFirst) ?: wordDate(cell)

        val events = data.flatMap { row ->
            val on = date(row.getOrElse(dateColumn) { "" }) ?: return@flatMap emptyList()
            val event = FileEvent(row.getOrElse(titleColumn) { "" }, on)
            // Unlike iCalendar, the spreadsheet exports write the last day itself.
            spread(event, row.getOrNull(endColumn)?.let(::date) ?: on)
        }
        return ParsedCalendar(null, events)
    }

    /** RFC 4180: quoted cells may hold the delimiter, line breaks and doubled quotes. */
    private fun csvRows(text: String, delimiter: Char): List<List<String>> {
        val rows = mutableListOf<List<String>>()
        var row = mutableListOf<String>()
        val cell = StringBuilder()
        var quoted = false
        var i = 0
        fun endCell() {
            row += cell.toString().trim()
            cell.clear()
        }
        while (i < text.length) {
            val c = text[i]
            when {
                quoted && c == '"' && text.getOrNull(i + 1) == '"' -> {
                    cell.append('"')
                    i++
                }
                c == '"' -> quoted = !quoted
                !quoted && c == delimiter -> endCell()
                !quoted && c == '\n' -> {
                    endCell()
                    rows += row
                    row = mutableListOf()
                }
                else -> cell.append(c)
            }
            i++
        }
        endCell()
        rows += row
        return rows
    }

    // ---- shared ------------------------------------------------------------------------

    private fun spread(event: FileEvent, last: LocalDate): List<FileEvent> {
        val extra = ChronoUnit.DAYS.between(event.date, last)
        if (extra !in 1..MAX_SPAN_DAYS) return listOf(event)
        return (0..extra).map { event.copy(date = event.date.plusDays(it)) }
    }

    private fun normalise(key: String) = key.lowercase(Locale.ROOT).filter { it.isLetter() }

    private fun isoDate(text: String): LocalDate? = ISO_DATE.find(text.trim())?.let {
        val (year, month, day) = it.destructured
        dateOrNull(year.toInt(), month.toInt(), day.toInt())
    }

    private fun shortDate(text: String, monthFirst: Boolean): LocalDate? =
        SHORT_DATE.find(text.trim())?.let {
            val (a, b, year) = it.destructured
            if (monthFirst) dateOrNull(year.toInt(), a.toInt(), b.toInt())
            else dateOrNull(year.toInt(), b.toInt(), a.toInt())
        }

    /** "17 Agustus 2027", with or without a weekday in front, in Indonesian or English. */
    private fun wordDate(text: String): LocalDate? = WORD_DATE.find(text)?.let {
        val (day, monthName, year) = it.destructured
        val month = MONTH_PREFIXES[monthName.take(3).lowercase(Locale.ROOT)] ?: return null
        dateOrNull(year.toInt(), month, day.toInt())
    }

    private fun dateOrNull(year: Int, month: Int, day: Int): LocalDate? =
        runCatching { LocalDate.of(year, month, day) }.getOrNull()

    // Most specific first: a row often has both a name and a longer description.
    private val DATE_KEYS =
        listOf("startdate", "holidaydate", "date", "tanggal", "tgl", "start", "datestart")
    private val TITLE_KEYS = listOf(
        "subject", "holidayname", "localname", "summary", "title", "name", "nama", "event",
        "keterangan", "description", "deskripsi", "holiday",
    )
    private val MONTH_PREFIXES = mapOf(
        "jan" to 1, "feb" to 2, "peb" to 2, "mar" to 3, "apr" to 4, "mei" to 5, "may" to 5,
        "jun" to 6, "jul" to 7, "agu" to 8, "aug" to 8, "sep" to 9, "okt" to 10, "oct" to 10,
        "nov" to 11, "nop" to 11, "des" to 12, "dec" to 12,
    )

    private val BASIC_DATE = DateTimeFormatter.BASIC_ISO_DATE
    private val BASIC_TIME = DateTimeFormatter.ofPattern("HHmmss")
    private val ISO_DATE = Regex("""^(\d{4})[-/](\d{1,2})[-/](\d{1,2})(?!\d)""")
    private val SHORT_DATE = Regex("""^(\d{1,2})[-/.](\d{1,2})[-/.](\d{4})""")
    private val WORD_DATE = Regex("""(\d{1,2})\s+(\p{L}{3,})\.?\s+(\d{4})""")
    private val FOLD = Regex("\r?\n[ \t]")
    private val TZID = Regex("""TZID="?([^;"]+)""", RegexOption.IGNORE_CASE)
    private val WHITESPACE = Regex("""\s+""")
    private val LINE_BREAK = Regex("\r?\n")
    private val ESCAPED = Regex("""\\(.)""")
}
