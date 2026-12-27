package com.rusydiana.adzantime.prayer

import android.content.Context
import android.icu.util.IslamicCalendar
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

/** Which calendar a month is laid out in. The other one is always shown as the small print. */
enum class CalendarSystem {
    HIJRI, MASEHI;

    val other: CalendarSystem get() = if (this == HIJRI) MASEHI else HIJRI
}

/** One day, read in both calendars. Months are zero-based, matching Calendar.MONTH. */
data class CalendarDay(
    val hijriYear: Int,
    val hijriMonth: Int,
    val hijriDay: Int,
    val masehiYear: Int,
    val masehiMonth: Int,
    val masehiDay: Int,
    /** Noon, so a daylight-saving shift never pushes it into a neighbouring day. */
    val millis: Long,
) {
    fun year(system: CalendarSystem) =
        if (system == CalendarSystem.HIJRI) hijriYear else masehiYear

    fun month(system: CalendarSystem) =
        if (system == CalendarSystem.HIJRI) hijriMonth else masehiMonth

    fun day(system: CalendarSystem) =
        if (system == CalendarSystem.HIJRI) hijriDay else masehiDay

    fun monthRef(system: CalendarSystem) = MonthRef(system, year(system), month(system))

    fun isSameDay(other: CalendarDay) = masehiYear == other.masehiYear &&
        masehiMonth == other.masehiMonth && masehiDay == other.masehiDay
}

/** A month in one of the two calendars. Both have twelve, so paging is plain arithmetic. */
data class MonthRef(val system: CalendarSystem, val year: Int, val month: Int) {

    val index: Int get() = year * 12 + month

    fun step(delta: Int): MonthRef {
        val years = MonthGrid.years(system)
        val total = (index + delta).coerceIn(years.first * 12, years.last * 12 + 11)
        return MonthRef(system, total / 12, total % 12)
    }

    /**
     * The month of the other calendar covering the same stretch of days. The two never line up,
     * so the middle of the month decides — except for the month holding today, which has to
     * land on today's month rather than on the neighbour the 15th happens to fall in.
     */
    fun inSystem(target: CalendarSystem, today: CalendarDay = MonthGrid.today()): MonthRef = when {
        target == system -> this
        today.monthRef(system) == this -> today.monthRef(target)
        else -> MonthGrid.build(this).days[14].monthRef(target).step(0)
    }
}

data class CalendarMonth(
    val ref: MonthRef,
    /** Empty squares before day 1; Sunday is column 0. */
    val leading: Int,
    val days: List<CalendarDay>,
) {
    val weeks: List<List<CalendarDay?>>
        get() = (List<CalendarDay?>(leading) { null } + days).chunked(7)
            .map { week -> week + List(7 - week.size) { null } }
}

/** Lays out a month in either calendar, for the calendar tab and the month widget alike. */
object MonthGrid {

    // ICU's Umm al-Qura tables only cover this span; outside it the dates are a fallback guess.
    private val HIJRI_YEARS = 1300..1600

    // The Gregorian window those Hijri years fall inside, trimmed to years anyone would pick.
    private val MASEHI_YEARS = 1900..2100

    fun years(system: CalendarSystem): IntRange =
        if (system == CalendarSystem.HIJRI) HIJRI_YEARS else MASEHI_YEARS

    fun today(): CalendarDay = dayAt(System.currentTimeMillis())

    fun dayAt(millis: Long): CalendarDay {
        val masehi = Calendar.getInstance().apply {
            timeInMillis = millis
            atNoon()
        }
        val hijri = umalqura().apply { timeInMillis = masehi.timeInMillis }
        return CalendarDay(
            hijriYear = hijri.get(Calendar.YEAR),
            hijriMonth = hijri.get(Calendar.MONTH),
            hijriDay = hijri.get(Calendar.DAY_OF_MONTH),
            masehiYear = masehi.get(Calendar.YEAR),
            masehiMonth = masehi.get(Calendar.MONTH),
            masehiDay = masehi.get(Calendar.DAY_OF_MONTH),
            millis = masehi.timeInMillis,
        )
    }

    fun dayOf(system: CalendarSystem, year: Int, month: Int, day: Int): CalendarDay {
        if (system == CalendarSystem.MASEHI) {
            return dayAt(
                Calendar.getInstance().apply {
                    set(year, month, day)
                    atNoon()
                }.timeInMillis
            )
        }
        // Anchored on the real instant: clear()+set() would drop the era. All fields are set
        // before anything is read back, so the calendar resolves them in one go.
        val hijri = umalqura().apply {
            set(Calendar.YEAR, year)
            set(Calendar.MONTH, month)
            set(Calendar.DAY_OF_MONTH, day)
            set(Calendar.HOUR_OF_DAY, 12)
        }
        return dayAt(hijri.timeInMillis)
    }

    fun build(ref: MonthRef): CalendarMonth {
        val first = dayOf(ref.system, ref.year, ref.month, 1)
        val cursor = Calendar.getInstance().apply { timeInMillis = first.millis }
        val leading = cursor.get(Calendar.DAY_OF_WEEK) - Calendar.SUNDAY
        val days = buildList {
            var day = first
            while (day.month(ref.system) == ref.month) {
                add(day)
                cursor.add(Calendar.DAY_OF_YEAR, 1)
                day = dayAt(cursor.timeInMillis)
            }
        }
        return CalendarMonth(ref, leading, days)
    }

    /** "Ramadan 1448 H" or "March 2027". */
    fun title(context: Context, ref: MonthRef): String =
        if (ref.system == CalendarSystem.HIJRI) {
            "${monthName(context, ref)} ${ref.year} H"
        } else {
            "${monthName(context, ref)} ${ref.year}"
        }

    fun monthName(context: Context, ref: MonthRef): String =
        if (ref.system == CalendarSystem.HIJRI) {
            context.getString(HijriDate.monthNameRes(ref.month))
        } else {
            masehiMonthName(ref.month)
        }

    /** The stretch of the other calendar the month covers, for the line under its title. */
    fun otherRange(context: Context, month: CalendarMonth, hasYear: Boolean = true): String {
        val first = month.days.first()
        val last = month.days.last()
        if (month.ref.system == CalendarSystem.HIJRI) {
            val format = SimpleDateFormat(if (hasYear) "d MMM yyyy" else "d MMM", Locale.getDefault())
            return "${format.format(Date(first.millis))} – ${format.format(Date(last.millis))}"
        }
        val from = context.getString(HijriDate.monthNameRes(first.hijriMonth))
        val to = context.getString(HijriDate.monthNameRes(last.hijriMonth))
        return when {
            !hasYear -> if (from == to) to else "$from – $to"
            first.hijriYear != last.hijriYear ->
                "$from ${first.hijriYear} – $to ${last.hijriYear} H"
            first.hijriMonth != last.hijriMonth -> "$from – $to ${last.hijriYear} H"
            else -> "$to ${last.hijriYear} H"
        }
    }

    fun masehiMonthName(month: Int): String {
        val cursor = Calendar.getInstance().apply {
            set(Calendar.DAY_OF_MONTH, 1)
            set(Calendar.MONTH, month)
        }
        return SimpleDateFormat("LLLL", Locale.getDefault()).format(cursor.time)
    }

    /** Sunday-first initials in the user's locale. */
    fun weekdayInitials(): List<String> {
        val format = SimpleDateFormat("EEEEE", Locale.getDefault())
        val cursor = Calendar.getInstance().apply { set(Calendar.DAY_OF_WEEK, Calendar.SUNDAY) }
        return (0 until 7).map {
            format.format(cursor.time).also { _ -> cursor.add(Calendar.DAY_OF_YEAR, 1) }
        }
    }

    private fun Calendar.atNoon() {
        set(Calendar.HOUR_OF_DAY, 12)
        set(Calendar.MINUTE, 0)
        set(Calendar.SECOND, 0)
        set(Calendar.MILLISECOND, 0)
    }

    /** Umm al-Qura is the civil calendar used across most printed Hijri calendars. */
    private fun umalqura() = IslamicCalendar().apply {
        calculationType = IslamicCalendar.CalculationType.ISLAMIC_UMALQURA
    }
}
