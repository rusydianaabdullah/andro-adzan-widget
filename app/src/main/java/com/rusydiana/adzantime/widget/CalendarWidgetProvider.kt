package com.rusydiana.adzantime.widget

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Typeface
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.text.SpannableString
import android.text.Spanned
import android.text.style.StyleSpan
import android.util.SizeF
import android.util.TypedValue
import android.view.View
import android.widget.RemoteViews
import androidx.core.os.BundleCompat
import com.rusydiana.adzantime.R
import com.rusydiana.adzantime.data.CalendarEvents
import com.rusydiana.adzantime.data.CalendarWidgetStyle
import com.rusydiana.adzantime.data.EventGroup
import com.rusydiana.adzantime.data.WidgetSettings
import com.rusydiana.adzantime.data.WidgetTheme
import com.rusydiana.adzantime.prayer.CalendarDay
import com.rusydiana.adzantime.prayer.CalendarMonth
import com.rusydiana.adzantime.prayer.CalendarSystem
import com.rusydiana.adzantime.prayer.HijriDate
import com.rusydiana.adzantime.prayer.HijriHolidays
import com.rusydiana.adzantime.prayer.MonthGrid
import com.rusydiana.adzantime.ui.MainActivity
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * The month widget: today's date, the calendar tab's grid and, where there is room, what is on
 * this month. Each instance keeps its own calendar and its own distance from the current
 * month, so an untouched widget rolls over to the new month by itself.
 */
class CalendarWidgetProvider : AppWidgetProvider() {

    override fun onReceive(context: Context, intent: Intent) {
        val id = intent.getIntExtra(
            AppWidgetManager.EXTRA_APPWIDGET_ID, AppWidgetManager.INVALID_APPWIDGET_ID
        )
        val delta = when (intent.action) {
            ACTION_PREVIOUS -> -1
            ACTION_NEXT -> 1
            ACTION_TODAY -> 0
            else -> return super.onReceive(context, intent)
        }
        val current = MonthGrid.today().monthRef(WidgetSettings.calendarSystemOf(context, id))
        val shown = current.step(WidgetSettings.monthOffsetOf(context, id))
        val target = if (delta == 0) current else shown.step(delta)
        WidgetSettings.setMonthOffset(context, id, target.index - current.index)
        val manager = AppWidgetManager.getInstance(context) ?: return
        manager.updateAppWidget(id, buildViews(context, manager, id))
    }

    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) {
        ids.forEach { manager.updateAppWidget(it, buildViews(context, manager, it)) }
    }

    override fun onAppWidgetOptionsChanged(
        context: Context,
        manager: AppWidgetManager,
        appWidgetId: Int,
        newOptions: Bundle,
    ) {
        manager.updateAppWidget(appWidgetId, buildViews(context, manager, appWidgetId))
    }

    override fun onDeleted(context: Context, appWidgetIds: IntArray) {
        appWidgetIds.forEach { WidgetSettings.forget(context, it) }
    }

    companion object {
        private const val ACTION_PREVIOUS = "com.rusydiana.adzantime.CALENDAR_PREVIOUS"
        private const val ACTION_NEXT = "com.rusydiana.adzantime.CALENDAR_NEXT"
        private const val ACTION_TODAY = "com.rusydiana.adzantime.CALENDAR_TODAY"

        private val DOTS = intArrayOf(R.id.dot_0, R.id.dot_1, R.id.dot_2)

        /** Drawn until the launcher says how big the widget really is. */
        private val DEFAULT_SIZES = listOf(
            SizeF(100f, 100f), SizeF(180f, 180f), SizeF(300f, 180f), SizeF(300f, 300f),
        )

        fun refreshAll(context: Context) {
            val manager = AppWidgetManager.getInstance(context) ?: return
            manager.getAppWidgetIds(ComponentName(context, CalendarWidgetProvider::class.java))
                .forEach { manager.updateAppWidget(it, buildViews(context, manager, it)) }
        }

        private fun buildViews(
            context: Context,
            manager: AppWidgetManager,
            appWidgetId: Int,
        ): RemoteViews {
            val options = manager.getAppWidgetOptions(appWidgetId)
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) {
                // In portrait a cell is as narrow and as tall as the range the launcher reports.
                val width = options.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH, 0)
                val height = options.getInt(AppWidgetManager.OPTION_APPWIDGET_MAX_HEIGHT, 0)
                val isMeasured = width > 0 && height > 0
                return render(
                    context, appWidgetId,
                    if (isMeasured) width.toFloat() else 250f,
                    if (isMeasured) height.toFloat() else 180f,
                )
            }
            // The exact sizes, one per screen orientation, so the type can be fitted to the
            // cells instead of to a bucket that is always a little smaller than the widget.
            val sizes = BundleCompat.getParcelableArrayList(
                options, AppWidgetManager.OPTION_APPWIDGET_SIZES, SizeF::class.java
            )?.filter { it.width > 0 && it.height > 0 }?.distinct()?.take(4)
                .orEmpty().ifEmpty { DEFAULT_SIZES }
            return RemoteViews(
                sizes.associateWith { render(context, appWidgetId, it.width, it.height) }
            )
        }

        /** [width] and [height] are the widget's own, in dp. */
        private fun render(
            context: Context,
            appWidgetId: Int,
            width: Float,
            height: Float,
        ): RemoteViews {
            val palette = Palette.of(WidgetSettings.themeOf(context, appWidgetId))
            val system = WidgetSettings.calendarSystemOf(context, appWidgetId)
            val today = MonthGrid.today()
            val offset = WidgetSettings.monthOffsetOf(context, appWidgetId)
            val month = MonthGrid.build(today.monthRef(system).step(offset))
            val groups = CalendarEvents.groups(context).filter { it.visible }
            val marks = marksOf(context, month, groups)
            val details = detailsOf(marks, system)
            val fit = CalendarWidgetFit.of(
                width, height,
                weeks = month.weeks.size,
                detailCount = details.size,
                style = WidgetSettings.calendarStyleOf(context, appWidgetId),
                font = WidgetSettings.fontSizeOf(context, appWidgetId).multiplier,
            )

            val views = RemoteViews(
                context.packageName,
                if (fit.details == DetailsPlace.BESIDE) R.layout.widget_calendar_wide
                else R.layout.widget_calendar,
            )
            views.setInt(R.id.widget_root, "setBackgroundResource", palette.background)
            views.fillHeader(context, month, today, isPaged = offset != 0, palette, fit)

            // The launcher re-applies an update onto the views it already has, so children
            // added by the previous render have to go first.
            views.removeAllViews(R.id.calendar_weekdays)
            views.setViewVisibility(
                R.id.calendar_weekdays, if (fit.weekdaySize > 0f) View.VISIBLE else View.GONE
            )
            if (fit.weekdaySize > 0f) {
                MonthGrid.weekdayInitials().forEach { initial ->
                    val cell = RemoteViews(context.packageName, R.layout.widget_calendar_weekday)
                    cell.setTextViewText(R.id.weekday, initial)
                    cell.setTextColor(R.id.weekday, palette.muted)
                    cell.setDp(R.id.weekday, fit.weekdaySize)
                    views.addView(R.id.calendar_weekdays, cell)
                }
            }

            views.removeAllViews(R.id.calendar_weeks)
            month.weeks.forEach { week ->
                val row = RemoteViews(context.packageName, R.layout.widget_calendar_week)
                week.forEach { day ->
                    val cell = RemoteViews(context.packageName, R.layout.widget_calendar_day)
                    if (day != null) {
                        val colors = marks[day].orEmpty().map { it.color }.distinct()
                        cell.fillDay(day, system, day.isSameDay(today), colors, palette, fit)
                    }
                    row.addView(R.id.calendar_week, cell)
                }
                views.addView(R.id.calendar_weeks, row)
            }

            // Paged away, no day of the month is more current than another.
            val todayDay = today.day(system).takeIf { offset == 0 }
            views.fillDetails(context, details, todayDay, palette, fit)

            // Only the days and the events open the app. The header stays inert around its
            // buttons, so a near miss does nothing instead of throwing the user into the app.
            listOf(R.id.calendar_weeks, R.id.calendar_details)
                .forEach { views.setOnClickPendingIntent(it, openCalendar(context)) }
            mapOf(
                R.id.calendar_previous to ACTION_PREVIOUS,
                R.id.calendar_today to ACTION_TODAY,
                R.id.calendar_next to ACTION_NEXT,
            ).forEach { (view, action) ->
                views.setOnClickPendingIntent(view, action(context, appWidgetId, action))
            }
            return views
        }

        /**
         * On the current month the header is today's date, the day number largest of all; paged
         * away it names the month shown, and today lives on in the button that leads back.
         */
        private fun RemoteViews.fillHeader(
            context: Context,
            month: CalendarMonth,
            today: CalendarDay,
            isPaged: Boolean,
            palette: Palette,
            fit: CalendarWidgetFit,
        ) {
            val system = month.ref.system
            val todayNumber = today.day(system).toString()
            setViewVisibility(R.id.header_day, if (isPaged) View.GONE else View.VISIBLE)
            setTextViewText(R.id.header_day, todayNumber)
            setTextColor(R.id.header_day, palette.accent)
            setDp(R.id.header_day, fit.headerDaySize)

            val title = if (fit.hasYear || (isPaged && fit.hasSubtitle)) {
                MonthGrid.title(context, month.ref)
            } else {
                MonthGrid.monthName(context, month.ref)
            }
            setTextViewText(R.id.calendar_title, title)
            setTextColor(R.id.calendar_title, palette.strong)
            setDp(R.id.calendar_title, fit.titleSizeFor(title, isPaged))
            setViewVisibility(
                R.id.calendar_subtitle, if (fit.hasSubtitle) View.VISIBLE else View.GONE
            )
            setTextViewText(
                R.id.calendar_subtitle,
                if (isPaged) MonthGrid.otherRange(context, month, fit.hasYear)
                else "${dateText(today, "EEEE")}, ${otherDate(context, today, system, fit.hasYear)}",
            )
            setTextColor(R.id.calendar_subtitle, palette.muted)
            setDp(R.id.calendar_subtitle, fit.subtitleSize)

            listOf(R.id.calendar_previous, R.id.calendar_next).forEach {
                setTextColor(it, palette.strong)
                setViewVisibility(it, if (fit.hasArrows) View.VISIBLE else View.GONE)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    setViewLayoutHeight(it, fit.headerHeight, TypedValue.COMPLEX_UNIT_DIP)
                    setViewLayoutWidth(it, fit.arrowWidth, TypedValue.COMPLEX_UNIT_DIP)
                }
            }
            // On the current month the date is already there, large; the button would repeat it.
            setViewVisibility(R.id.calendar_today, if (isPaged) View.VISIBLE else View.GONE)
            setTextViewText(R.id.calendar_today, bold(todayNumber))
            setTextColor(R.id.calendar_today, palette.active)
            // The button's inset needs a header with arrows; the plain pill fills a low one.
            setInt(
                R.id.calendar_today, "setBackgroundResource",
                if (fit.hasArrows) palette.todayButton else palette.activePill,
            )
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                setViewLayoutHeight(
                    R.id.calendar_today, fit.headerHeight, TypedValue.COMPLEX_UNIT_DIP
                )
                setViewLayoutWidth(
                    R.id.calendar_today, fit.todayWidth, TypedValue.COMPLEX_UNIT_DIP
                )
            }
        }

        private fun otherDate(
            context: Context,
            day: CalendarDay,
            system: CalendarSystem,
            hasYear: Boolean,
        ) = when {
            system == CalendarSystem.HIJRI -> dateText(day, if (hasYear) "d MMM yyyy" else "d MMM")
            hasYear -> HijriDate.today(context, day.millis)
            else -> HijriDate.todayShort(context, day.millis)
        }

        private fun dateText(day: CalendarDay, pattern: String) =
            SimpleDateFormat(pattern, Locale.getDefault()).format(Date(day.millis))

        private fun RemoteViews.fillDay(
            day: CalendarDay,
            system: CalendarSystem,
            isToday: Boolean,
            colors: List<Int>,
            palette: Palette,
            fit: CalendarWidgetFit,
        ) {
            val number = day.day(system).toString()
            val hasDots = fit.hasDots
            // Too small for dots, the number itself takes the event's colour.
            val isTinted = !hasDots && colors.isNotEmpty()
            setTextViewText(R.id.day, if (isToday || isTinted) bold(number) else number)
            setTextColor(
                R.id.day,
                when {
                    isToday -> palette.active
                    isTinted -> colors.first()
                    else -> palette.strong
                },
            )
            setDp(R.id.day, fit.daySize)
            if (fit.otherSize > 0f) {
                setViewVisibility(R.id.day_other, View.VISIBLE)
                setTextViewText(R.id.day_other, day.day(system.other).toString())
                setTextColor(R.id.day_other, if (isToday) palette.active else palette.muted)
                setDp(R.id.day_other, fit.otherSize)
            }
            if (isToday) setInt(R.id.day_root, "setBackgroundResource", palette.activePill)
            setViewVisibility(R.id.dots, if (hasDots) View.VISIBLE else View.GONE)
            if (!hasDots) return
            colors.take(DOTS.size).forEachIndexed { index, color ->
                setViewVisibility(DOTS[index], View.VISIBLE)
                // The emerald would vanish into today's own emerald.
                val isLost = isToday && color == EventGroup.ISLAMIC.color
                setInt(DOTS[index], "setColorFilter", if (isLost) palette.active else color)
            }
        }

        private fun RemoteViews.fillDetails(
            context: Context,
            details: List<MonthDetail>,
            todayDay: Int?,
            palette: Palette,
            fit: CalendarWidgetFit,
        ) {
            removeAllViews(R.id.calendar_details)
            val isShown = fit.details != DetailsPlace.NONE
            setViewVisibility(R.id.calendar_details, if (isShown) View.VISIBLE else View.GONE)
            if (!isShown) return

            // With lines to spare, long names wrap instead of being cut short.
            val maxLines = if (details.size * 2 <= fit.detailLines) 2 else 1
            fun line(text: CharSequence, color: Int, dot: Int?) {
                val row = RemoteViews(context.packageName, R.layout.widget_calendar_detail)
                row.setTextViewText(R.id.detail_text, text)
                row.setTextColor(R.id.detail_text, color)
                row.setDp(R.id.detail_text, fit.detailSize)
                row.setInt(R.id.detail_text, "setMaxLines", maxLines)
                if (dot != null) row.setInt(R.id.detail_dot, "setColorFilter", dot)
                else row.setViewVisibility(R.id.detail_dot, View.GONE)
                addView(R.id.calendar_details, row)
            }

            if (details.isEmpty()) {
                line(context.getString(R.string.events_none_this_month), palette.muted, null)
                return
            }
            // Short of room, what is already over makes way for what is still to come.
            val isOver = { it: MonthDetail -> todayDay != null && it.days.last() < todayDay }
            val lines = fit.detailLines
            val shown = if (details.size <= lines) {
                details
            } else {
                (details.filterNot(isOver) + details.filter(isOver).reversed())
                    .take((lines - 1).coerceAtLeast(1))
                    .sortedBy { it.days.first() }
            }
            shown.forEach { detail ->
                val text = SpannableString("${detail.dayText}  ${detail.title}").apply {
                    setSpan(
                        StyleSpan(Typeface.BOLD), 0, detail.dayText.length,
                        Spanned.SPAN_EXCLUSIVE_EXCLUSIVE,
                    )
                }
                line(text, if (isOver(detail)) palette.muted else palette.strong, detail.color)
            }
            val left = details.size - shown.size
            if (left > 0 && lines > 1) {
                line(context.getString(R.string.widget_details_more, left), palette.muted, null)
            }
        }

        private class Mark(val title: String, val color: Int)

        /** What falls on each day of the month, in the order the groups are listed. */
        private fun marksOf(
            context: Context,
            month: CalendarMonth,
            groups: List<EventGroup>,
        ): Map<CalendarDay, List<Mark>> {
            val events = CalendarEvents.all(context)
            return month.days.associateWith { day ->
                val landing = events.filter { it.falls(day) }
                groups.flatMap { group ->
                    if (group.isIslamic) {
                        listOfNotNull(HijriHolidays.of(day.hijriMonth, day.hijriDay))
                            .map { Mark(context.getString(it.labelRes), group.color) }
                    } else {
                        landing.filter { it.groupId == group.id }
                            .map { Mark(it.title, group.color) }
                    }
                }
            }
        }

        /** One line per event however many days it takes: "9, 12, 15  Cuti Bersama Idulfitri". */
        private fun detailsOf(
            marks: Map<CalendarDay, List<Mark>>,
            system: CalendarSystem,
        ): List<MonthDetail> = marks
            .flatMap { (day, list) -> list.map { it to day.day(system) } }
            .groupBy({ (mark, _) -> mark.title to mark.color }, { (_, day) -> day })
            .map { (key, days) -> MonthDetail(key.first, key.second, days.distinct()) }

        private fun bold(text: String) = SpannableString(text).apply {
            setSpan(StyleSpan(Typeface.BOLD), 0, length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        }

        /**
         * In dp, not sp: every size here was computed to fill its cell exactly, and the system
         * font scale on top would clip it. The widget's own text size setting does that job.
         */
        private fun RemoteViews.setDp(viewId: Int, size: Float) =
            setTextViewTextSize(viewId, TypedValue.COMPLEX_UNIT_DIP, size)

        private fun openCalendar(context: Context) = PendingIntent.getActivity(
            context, 1,
            Intent(context, MainActivity::class.java)
                .setAction(MainActivity.ACTION_OPEN_CALENDAR),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

        private fun action(context: Context, appWidgetId: Int, action: String) =
            PendingIntent.getBroadcast(
                context, 0,
                Intent(context, CalendarWidgetProvider::class.java)
                    .setAction(action)
                    // Extras do not tell two pending intents apart, so without the id in the
                    // data every widget's buttons would drive the last one drawn.
                    .setData(Uri.parse("adzan://widget/$appWidgetId"))
                    .putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, appWidgetId),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
    }

    /** Matches the prayer widgets, so the two can sit side by side. */
    private class Palette(
        val background: Int,
        val strong: Int,
        val muted: Int,
        /** Today's date in the header. */
        val accent: Int,
        val active: Int,
        val activePill: Int,
        val todayButton: Int,
    ) {
        companion object {
            fun of(theme: WidgetTheme): Palette {
                val background = when (theme) {
                    WidgetTheme.DARK -> R.drawable.widget_background
                    WidgetTheme.LIGHT -> R.drawable.widget_background_light
                    WidgetTheme.TRANSPARENT -> R.drawable.widget_background_transparent
                }
                return if (theme.isLight) {
                    Palette(
                        background,
                        strong = 0xFF101828.toInt(),
                        muted = 0xFF667085.toInt(),
                        accent = 0xFF059669.toInt(),
                        active = 0xFF065F46.toInt(),
                        activePill = R.drawable.pill_active_light,
                        todayButton = R.drawable.widget_button_today_light,
                    )
                } else {
                    Palette(
                        background,
                        strong = 0xFFFFFFFF.toInt(),
                        muted = 0xFFB9C4D0.toInt(),
                        accent = 0xFF34D399.toInt(),
                        active = 0xFF04231A.toInt(),
                        activePill = R.drawable.pill_active,
                        todayButton = R.drawable.widget_button_today,
                    )
                }
            }
        }
    }
}
