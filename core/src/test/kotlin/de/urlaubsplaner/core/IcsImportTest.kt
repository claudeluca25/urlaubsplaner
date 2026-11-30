package de.urlaubsplaner.core

import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class IcsImportTest {

    private val beispiel = listOf(
        "BEGIN:VCALENDAR",
        "VERSION:2.0",
        "BEGIN:VTIMEZONE",
        "TZID:Europe/Berlin",
        "END:VTIMEZONE",
        "BEGIN:VEVENT",
        "UID:dienst-1@drk",
        "DTSTART;TZID=Europe/Berlin:20270310T080000",
        "DTEND;TZID=Europe/Berlin:20270310T160000",
        "SUMMARY:Sanitätsdienst Fußballspiel\\, Stadion",
        "LOCATION:Arena",
        "BEGIN:VALARM",
        "TRIGGER:-PT1H",
        "SUMMARY:Erinnerung",
        "END:VALARM",
        "END:VEVENT",
        "BEGIN:VEVENT",
        "UID:dienst-2@drk",
        "DTSTART:20270312T170000Z",
        "DTEND:20270312T210000Z",
        "SUMMARY:Abenddienst Rettungswache mit einem sehr langen Titel der umgebroc",
        " hen wurde",
        "END:VEVENT",
        "BEGIN:VEVENT",
        "UID:dienst-3@drk",
        "DTSTART;VALUE=DATE:20270313",
        "DTEND;VALUE=DATE:20270315",
        "SUMMARY:Zeltlager",
        "END:VEVENT",
        "BEGIN:VEVENT",
        "UID:dienst-4@drk",
        "STATUS:CANCELLED",
        "DTSTART;VALUE=DATE:20270401",
        "SUMMARY:Abgesagt",
        "END:VEVENT",
        "END:VCALENDAR",
    ).joinToString("\r\n")

    @Test
    fun liestDienste() {
        val t = IcsImport.parse(beispiel)
        assertEquals(3, t.size)
        assertEquals("Sanitätsdienst Fußballspiel, Stadion", t[0].titel)
        assertEquals(LocalDateTime.of(2027, 3, 10, 8, 0), t[0].beginn)
        assertEquals("Arena", t[0].ort)
        // 17:00 UTC = 18:00 in Berlin (Winterzeit)
        assertEquals(LocalDateTime.of(2027, 3, 12, 18, 0), t[1].beginn)
        assertEquals("Abenddienst Rettungswache mit einem sehr langen Titel der umgebrochen wurde", t[1].titel)
        assertTrue(t[2].ganztags)
        assertEquals(Zeitraum(LocalDate.of(2027, 3, 13), LocalDate.of(2027, 3, 14), "Zeltlager"), t[2].tage())
    }

    @Test
    fun nurDiensteWaehrendDerArbeitszeitZaehlen() {
        val t = IcsImport.parse(beispiel)
        val mofr = setOf(DayOfWeek.MONDAY, DayOfWeek.TUESDAY, DayOfWeek.WEDNESDAY, DayOfWeek.THURSDAY, DayOfWeek.FRIDAY)
        val z = Dienste.alsZeitraeume(t, 2027, mofr, LocalTime.of(16, 0))
        // Mittwoch 08:00 zählt, Freitag 18:00 nicht, Zeltlager liegt am Wochenende.
        assertEquals(listOf(LocalDate.of(2027, 3, 10)), z.map { it.start })
    }

    @Test
    fun dienstWirdImPlanAlsUrlaubVorgeschlagen() {
        val t = IcsImport.parse(beispiel)
        val mofr = setOf(DayOfWeek.MONDAY, DayOfWeek.TUESDAY, DayOfWeek.WEDNESDAY, DayOfWeek.THURSDAY, DayOfWeek.FRIDAY)
        val wuensche = Dienste.alsZeitraeume(t, 2027, mofr, LocalTime.of(16, 0))
        val plan = Planner.plan(PlannerInput(year = 2027, land = Bundesland.BY, urlaubstage = 30, wuensche = wuensche))
        assertTrue(plan.bloecke.any { LocalDate.of(2027, 3, 10) in it.urlaub })
    }

    @Test
    fun zusammenfuehrenErsetztNachUid() {
        val t = IcsImport.parse(beispiel)
        val geaendert = t[0].copy(titel = "Neu")
        val m = Dienste.zusammenfuehren(t, listOf(geaendert))
        assertEquals(3, m.size)
        assertEquals("Neu", m.first { it.uid == "dienst-1@drk" }.titel)
    }
}
