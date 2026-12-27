package com.rusydiana.adzantime

import com.rusydiana.adzantime.data.CalendarWidgetStyle
import com.rusydiana.adzantime.data.WidgetFontSize
import com.rusydiana.adzantime.widget.CalendarWidgetFit
import com.rusydiana.adzantime.widget.DetailsPlace
import com.rusydiana.adzantime.widget.MonthDetail
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CalendarWidgetFitTest {

    private fun fit(
        width: Int, height: Int,
        style: CalendarWidgetStyle = CalendarWidgetStyle.AUTO, font: Float = 1f, weeks: Int = 6,
    ) = CalendarWidgetFit.of(width.toFloat(), height.toFloat(), weeks, 5, style, font)

    @Test
    fun `everything fits at every size`() {
        for (width in 100..500 step 20) for (height in 100..600 step 20)
            for (style in CalendarWidgetStyle.entries) for (font in WidgetFontSize.entries)
                for (weeks in 4..6) {
                    val fit = fit(width, height, style, font.multiplier, weeks)
                    val at = "$width x $height $style $font $weeks: $fit"
                    val details = if (fit.details == DetailsPlace.BELOW) {
                        fit.detailLines * (fit.detailSize * 1.2f + 3f) + 4f
                    } else 0f
                    val row = (fit.daySize + fit.otherSize) * 1.2f + if (fit.hasDots) 5f else 0f
                    val used = fit.headerHeight + fit.weekdaySize * 1.2f + row * weeks + details
                    assertTrue(at, used <= height - 16f + 0.1f)
                    assertTrue(at, fit.daySize >= 7f)
                }
    }

    @Test
    fun `automatic layout follows the shape`() {
        assertEquals(DetailsPlace.BESIDE, fit(380, 190).details)
        assertEquals(DetailsPlace.BELOW, fit(380, 490).details)
        assertEquals(DetailsPlace.NONE, fit(380, 380).details)
        assertEquals(DetailsPlace.NONE, fit(110, 110).details)
    }

    @Test
    fun `days read as runs`() {
        assertEquals("10–11", MonthDetail("", 0, listOf(10, 11)).dayText)
        assertEquals("9, 12, 15–17", MonthDetail("", 0, listOf(9, 12, 15, 16, 17)).dayText)
    }
}
