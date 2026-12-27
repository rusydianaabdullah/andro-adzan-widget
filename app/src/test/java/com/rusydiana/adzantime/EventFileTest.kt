package com.rusydiana.adzantime

import com.rusydiana.adzantime.data.EventFile
import com.rusydiana.adzantime.data.FileEvent
import com.rusydiana.adzantime.data.HijriDay
import java.io.File
import java.time.LocalDate
import java.time.ZoneId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class EventFileTest {

    private val jakarta = ZoneId.of("Asia/Jakarta")

    private fun parse(text: String) = EventFile.parse(text, jakarta)

    private fun ics(vararg lines: String) = parse(
        (listOf("BEGIN:VCALENDAR", "BEGIN:VEVENT") + lines + listOf("END:VEVENT", "END:VCALENDAR"))
            .joinToString("\r\n")
    )

    private fun dates(text: String) = parse(text)!!.events.map { it.date.toString() }

    @Test
    fun `export survives a round trip`() {
        val events = listOf(
            FileEvent(
                "Haul, kakek; \\ \"tua\" " + "é".repeat(60), LocalDate.of(2027, 2, 8),
                repeatsYearly = true, hijri = HijriDay(1448, 8, 1), group = "", color = -0x267dd5,
            ),
            FileEvent(
                "Rapat", LocalDate.of(2027, 12, 31), repeatsYearly = true, group = "Kerja, kantor",
                color = 0xFF3E63DD.toInt(), imported = true,
            ),
        )
        val text = EventFile.toIcs(events)
        assertEquals(events, parse(text)!!.events)
        assertTrue(text.split("\r\n").all { it.toByteArray().size <= 75 })
        // Only the Gregorian repeat may be offered to other apps.
        assertEquals(1, Regex("RRULE").findAll(text).count())
    }

    @Test
    fun `bundled holidays match the decree`() {
        val file = parse(File("src/main/res/raw/indonesia_holidays.ics").readText())!!
        val byGroup = file.events.groupBy { it.group }
        fun inYear(group: String, year: Int) = byGroup.getValue(group)
            .count { it.date.year == year || it.repeatsYearly }
        assertEquals(17, inYear(EventFile.NATIONAL_HOLIDAYS, 2026))
        assertEquals(18, inYear(EventFile.NATIONAL_HOLIDAYS, 2027))
        assertEquals(8, inYear(EventFile.JOINT_LEAVE, 2026))
        assertEquals(8, inYear(EventFile.JOINT_LEAVE, 2027))
    }

    @Test
    fun `google holiday feed lands in the bundled groups`() {
        val file = parse(
            """
            BEGIN:VCALENDAR
            X-WR-CALNAME:Hari libur di Indonesia
            BEGIN:VEVENT
            DTSTART;VALUE=DATE:20270308
            DTEND;VALUE=DATE:20270309
            DESCRIPTION:Hari libur nasional\nTanggal bersifat
              tentatif
            SUMMARY:Hari Suci Nyepi
            END:VEVENT
            BEGIN:VEVENT
            DTSTART;VALUE=DATE:20270309
            SUMMARY:Cuti Bersama Idul Fitri
            END:VEVENT
            END:VCALENDAR
            """.trimIndent()
        )!!
        assertEquals(
            listOf(EventFile.NATIONAL_HOLIDAYS, EventFile.JOINT_LEAVE), file.events.map { it.group }
        )
    }

    @Test
    fun `ics times are read in the local zone`() {
        val utc = ics("DTSTART:20270101T200000Z", "SUMMARY:A")!!
        assertEquals("2027-01-02", utc.events.single().date.toString())
        val zoned = ics("DTSTART;TZID=\"America/New_York\":20270101T200000", "SUMMARY:A")!!
        assertEquals("2027-01-02", zoned.events.single().date.toString())
    }

    @Test
    fun `ics end is exclusive`() {
        val days = ics("DTSTART;VALUE=DATE:20270310", "DTEND;VALUE=DATE:20270312", "SUMMARY:Eid")!!
        assertEquals(listOf("2027-03-10", "2027-03-11"), days.events.map { it.date.toString() })
        val party = ics("DTSTART:20270310T190000", "DTEND:20270311T000000", "SUMMARY:P")!!
        assertEquals(1, party.events.size)
    }

    @Test
    fun `ics alarms and unsupported repeats`() {
        val alarm = ics(
            "BEGIN:VALARM", "SUMMARY:Wrong", "END:VALARM",
            "DTSTART;VALUE=DATE:20270310", "SUMMARY:Right", "RRULE:FREQ=WEEKLY",
        )!!
        assertEquals("Right", alarm.events.single().title)
        assertFalse(alarm.events.single().repeatsYearly)
        assertEquals(1, alarm.simplified)
        assertTrue(
            ics("DTSTART;VALUE=DATE:20270310", "SUMMARY:B", "RRULE:FREQ=YEARLY")!!
                .events.single().repeatsYearly
        )
        assertNull(ics("DTSTART;VALUE=DATE:20270310", "SUMMARY:X", "STATUS:CANCELLED"))
    }

    @Test
    fun `json from common holiday apis`() {
        assertEquals(
            listOf(FileEvent("Tahun Baru", LocalDate.of(2027, 1, 1))),
            parse("""[{"date":"2027-01-01","localName":"Tahun Baru","name":"New Year"}]""")!!.events,
        )
        assertEquals(
            listOf("2027-01-05"),
            dates("""{"data":[{"holiday_date":"2027-1-5","holiday_name":"Isra Mikraj"}]}"""),
        )
        assertEquals(
            listOf("2027-08-17"),
            dates("""[{"tanggal":"Selasa, 17 Agustus 2027","keterangan":"Kemerdekaan"}]"""),
        )
        assertEquals(
            listOf("2027-03-08", "2027-05-01"),
            dates("""{"2027-03-08":{"summary":["Nyepi"]},"2027-05-01":"Buruh","info":{"a":1}}""")
                .sorted(),
        )
        val google = parse(
            """{"summary":"Kantor","items":[{"summary":"Rapat","start":{"date":"2027-02-03"}}]}"""
        )!!
        assertEquals("Kantor", google.name)
        assertEquals("2027-02-03", google.events.single().date.toString())
    }

    @Test
    fun `csv formats`() {
        assertEquals(
            listOf("2027-03-04"), dates("Subject,Start Date\r\n\"Rapat, besar\",03/04/2027\r\n")
        )
        assertEquals(listOf("2027-04-03"), dates("tanggal;keterangan\n03/04/2027;Libur"))
        assertEquals(
            listOf("2027-04-03", "2027-01-25"), dates("date,name\n03/04/2027,A\n25/01/2027,B")
        )
        assertEquals(
            listOf("2027-03-10", "2027-03-11"),
            dates("Subject,Start Date,End Date\nEid,2027-03-10,2027-03-11"),
        )
    }

    @Test
    fun `other files are refused`() {
        listOf("", "hello", "<html><body>404</body></html>", "[]", "{bad", "PK\u0003\u0004xx",
            "[".repeat(200_000)).forEach { assertNull(it.take(20), parse(it)) }
    }
}
