package de.urlaubsplaner.core

import java.time.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class PlannerTest {

    @Test
    fun ostersonntagStimmt() {
        assertEquals(LocalDate.of(2026, 4, 5), Holidays.easterSunday(2026))
        assertEquals(LocalDate.of(2027, 3, 28), Holidays.easterSunday(2027))
        assertEquals(LocalDate.of(2024, 3, 31), Holidays.easterSunday(2024))
    }

    @Test
    fun feiertageNachLand() {
        val by = Holidays.forYear(2027, Bundesland.BY)
        val nw = Holidays.forYear(2027, Bundesland.NW)
        val ni = Holidays.forYear(2027, Bundesland.NI)
        assertTrue(LocalDate.of(2027, 1, 6) in by)
        assertTrue(LocalDate.of(2027, 1, 6) !in nw)
        assertTrue(LocalDate.of(2027, 10, 31) in ni)
        assertEquals(LocalDate.of(2027, 11, 17), Holidays.bussUndBettag(2027))
        assertEquals(LocalDate.of(2027, 5, 27), by.entries.first { it.value == "Fronleichnam" }.key)
    }

    @Test
    fun brueckentagWirdGenommen() {
        // 2027 in NRW: Mit einem Tag ist Gründonnerstag (25.03.) am besten: Do bis Ostermontag = 5 Tage frei.
        val plan = Planner.plan(PlannerInput(year = 2027, land = Bundesland.NW, urlaubstage = 1))
        val b = plan.bloecke.single()
        assertEquals(LocalDate.of(2027, 3, 25), b.urlaub.start)
        assertEquals(1, b.urlaubstage)
        assertEquals(5, b.freieTage)
    }

    @Test
    fun budgetWirdVollVerplantUndSperrzeitenEingehalten() {
        val sperre = Zeitraum(LocalDate.of(2027, 5, 1), LocalDate.of(2027, 6, 30), "Projektphase")
        val plan = Planner.plan(
            PlannerInput(year = 2027, land = Bundesland.NW, urlaubstage = 30, sperrzeiten = listOf(sperre)),
        )
        assertEquals(30, plan.verplant)
        assertTrue(plan.bloecke.none { b -> b.urlaub.days().any { it in sperre } })
        assertTrue(plan.freieTage >= 60, "Erwartet mindestens 60 freie Tage, war ${plan.freieTage}")
    }

    @Test
    fun wunschWirdBeruecksichtigt() {
        val wunsch = Zeitraum(LocalDate.of(2027, 8, 2), LocalDate.of(2027, 8, 20), "Sommer")
        val plan = Planner.plan(
            PlannerInput(year = 2027, land = Bundesland.BY, urlaubstage = 30, wuensche = listOf(wunsch)),
        )
        val sommerTage = plan.bloecke.filter { !it.fest }.flatMap { it.urlaub.days().toList() }
            .count { it in wunsch && it.dayOfWeek.value <= 5 }
        assertEquals(15, sommerTage)
        assertTrue(plan.hinweise.isEmpty())
    }

    @Test
    fun festerUrlaubZiehtBudgetAb() {
        val fest = Zeitraum(LocalDate.of(2027, 3, 1), LocalDate.of(2027, 3, 5))
        val plan = Planner.plan(
            PlannerInput(year = 2027, land = Bundesland.HE, urlaubstage = 10, festUrlaub = listOf(fest)),
        )
        assertEquals(10, plan.verplant)
        assertTrue(plan.bloecke.any { it.fest && it.freieTage == 9 })
    }

    @Test
    fun icsIstGueltig() {
        val plan = Planner.plan(PlannerInput(year = 2027, land = Bundesland.NW, urlaubstage = 5))
        val ics = IcsExport.export(plan, mitFeiertagen = true)
        assertTrue(ics.startsWith("BEGIN:VCALENDAR\r\n"))
        assertTrue(ics.contains("DTSTART;VALUE=DATE:"))
        assertTrue(ics.lines().all { it.toByteArray().size <= 76 })
    }
}
