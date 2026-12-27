package com.rusydiana.adzantime.widget

import com.rusydiana.adzantime.data.CalendarWidgetStyle

/** Where the month's events are listed, if anywhere. */
enum class DetailsPlace { NONE, BESIDE, BELOW }

/** An event of the shown month with every day it takes, ascending. */
class MonthDetail(val title: String, val color: Int, val days: List<Int>) {

    /** "10–11" for a run, "9, 12, 15" for separate days. */
    val dayText: String
        get() {
            val runs = mutableListOf<IntRange>()
            days.forEach { day ->
                val last = runs.lastOrNull()
                if (last != null && day == last.last + 1) runs[runs.lastIndex] = last.first..day
                else runs += day..day
            }
            return runs.joinToString(", ") {
                if (it.first == it.last) "${it.first}" else "${it.first}–${it.last}"
            }
        }
}

/**
 * How the month widget fills the space it was given: which parts are shown and how large each
 * is drawn. Plain arithmetic in dp, so every size can be tested without a launcher. The fixed
 * numbers mirror the paddings and heights in the widget_calendar layouts.
 */
data class CalendarWidgetFit(
    val details: DetailsPlace,
    val detailLines: Int,
    val detailSize: Float,
    val headerHeight: Float,
    val headerDaySize: Float,
    val titleSize: Float,
    val subtitleSize: Float,
    val hasSubtitle: Boolean,
    /** Whether the header's text has room for years. */
    val hasYear: Boolean,
    val hasArrows: Boolean,
    /** The arrows' touch area; as tall as the header. */
    val arrowWidth: Float,
    /** The way back to today, shown once paged away. */
    val todayWidth: Float,
    private val gridWidth: Float,
    /** Zero leaves the weekday row out. */
    val weekdaySize: Float,
    val daySize: Float,
    /** The other calendar's day under each number; zero leaves it out. */
    val otherSize: Float,
    val hasDots: Boolean,
) {
    /** Shrinks the title where a long month name would otherwise be cut short. */
    fun titleSizeFor(title: String, isPaged: Boolean): Float {
        val beside = if (isPaged) todayWidth else headerDaySize * TWO_DIGITS + 10f
        val room = gridWidth - beside - if (hasArrows) 2 * arrowWidth else 0f
        return minOf(titleSize, room / (title.length * BOLD_LETTER)).coerceAtLeast(8f)
    }

    companion object {
        /** Average width of a bold letter, relative to its size. */
        private const val BOLD_LETTER = 0.56f
        private const val PADDING = 8f
        private const val DOTS_HEIGHT = 5f

        /** Line height of a text without font padding, relative to its size. */
        private const val LINE = 1.2f

        /** Width of two digits, relative to their size. */
        private const val TWO_DIGITS = 1.2f
        private const val OTHER_RATIO = 0.55f

        /** The grid's part of the width with the events beside it: 3 of 5, as in the layout. */
        private const val WIDE_GRID_SHARE = 0.6f

        fun of(
            width: Float,
            height: Float,
            weeks: Int,
            detailCount: Int,
            style: CalendarWidgetStyle,
            font: Float,
        ): CalendarWidgetFit {
            val place = placeOf(width, height, style)
            val innerHeight = height - 2 * PADDING
            val innerWidth = width - 2 * PADDING
            val gridWidth =
                if (place == DetailsPlace.BESIDE) innerWidth * WIDE_GRID_SHARE else innerWidth

            val isRoomy = height >= 160f && gridWidth >= 200f
            val hasArrows = gridWidth >= 150f && height >= 140f
            // Room for a thumb comes before room for the grid: a missed arrow is worse than a
            // slightly smaller number.
            val headerHeight = when {
                isRoomy && height >= 240f -> 48f
                isRoomy -> 40f
                hasArrows -> 36f
                else -> 20f
            }
            val weekdaySize = when {
                height >= 240f -> 12f
                height >= 130f -> 10f
                else -> 0f
            }

            val detailSize = ((if (height >= 300f || width >= 340f) 13f else 11.5f) * font)
                .coerceIn(10f, 18f)
            val lineHeight = detailSize * LINE + 3f
            val lines = when (place) {
                DetailsPlace.NONE -> 0
                DetailsPlace.BESIDE -> (innerHeight / lineHeight).toInt()
                DetailsPlace.BELOW -> minOf(
                    (innerHeight * 0.4f / lineHeight).toInt(), detailCount.coerceAtLeast(1)
                )
            }.coerceAtLeast(if (place == DetailsPlace.NONE) 0 else 1)

            val taken = headerHeight + weekdaySize * LINE +
                if (place == DetailsPlace.BELOW) lines * lineHeight + 4f else 0f
            val cellHeight = (innerHeight - taken) / weeks
            val cellWidth = gridWidth / 7

            val hasDots = cellHeight >= 20f
            val hasOther = cellHeight >= 27f && cellWidth >= 22f
            val textHeight = cellHeight - if (hasDots) DOTS_HEIGHT else 0f
            val tallest = textHeight / (LINE * if (hasOther) 1f + OTHER_RATIO else 1f)
            val widest = cellWidth / TWO_DIGITS
            val daySize = (minOf(tallest, cellWidth * 0.7f, 26f) * font)
                .coerceAtMost(minOf(tallest, widest, 36f))
            return CalendarWidgetFit(
                details = place,
                detailLines = lines,
                detailSize = detailSize,
                headerHeight = headerHeight,
                headerDaySize = if (isRoomy) 32f else 17f,
                titleSize = if (!isRoomy) 12f else if (gridWidth >= 230f) 16f else 15f,
                subtitleSize = if (gridWidth >= 230f) 11.5f else 10f,
                hasSubtitle = isRoomy,
                hasYear = gridWidth >= 260f,
                hasArrows = hasArrows,
                arrowWidth = if (isRoomy) 44f else 38f,
                todayWidth = if (isRoomy) 36f else 30f,
                gridWidth = gridWidth,
                weekdaySize = weekdaySize,
                daySize = daySize,
                otherSize = if (hasOther) daySize * OTHER_RATIO else 0f,
                hasDots = hasDots,
            )
        }

        /**
         * A chosen style holds as long as both halves stay legible; below that the grid alone
         * is worth more than two halves of nothing.
         */
        private fun placeOf(width: Float, height: Float, style: CalendarWidgetStyle) = when (style) {
            CalendarWidgetStyle.GRID -> DetailsPlace.NONE
            CalendarWidgetStyle.LANDSCAPE ->
                if (width >= 220f) DetailsPlace.BESIDE else DetailsPlace.NONE
            CalendarWidgetStyle.PORTRAIT ->
                if (height >= 190f) DetailsPlace.BELOW else DetailsPlace.NONE
            CalendarWidgetStyle.AUTO -> when {
                width >= 280f && width >= height * 1.25f -> DetailsPlace.BESIDE
                height >= 240f && height >= width * 1.1f -> DetailsPlace.BELOW
                else -> DetailsPlace.NONE
            }
        }
    }
}
