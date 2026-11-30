package de.urlaubsplaner.core

import java.time.DayOfWeek
import java.time.LocalDate

/** Die 16 Bundesländer mit ihrem amtlichen Kürzel. */
enum class Bundesland(val anzeigename: String) {
    BW("Baden-Württemberg"),
    BY("Bayern"),
    BE("Berlin"),
    BB("Brandenburg"),
    HB("Bremen"),
    HH("Hamburg"),
    HE("Hessen"),
    MV("Mecklenburg-Vorpommern"),
    NI("Niedersachsen"),
    NW("Nordrhein-Westfalen"),
    RP("Rheinland-Pfalz"),
    SL("Saarland"),
    SN("Sachsen"),
    ST("Sachsen-Anhalt"),
    SH("Schleswig-Holstein"),
    TH("Thüringen"),
}

/**
 * Gesetzliche Feiertage je Bundesland.
 *
 * Nicht enthalten sind Feiertage, die nur in einzelnen Gemeinden gelten
 * (Augsburger Friedensfest, Mariä Himmelfahrt in Teilen Bayerns,
 * Fronleichnam in Teilen von Sachsen und Thüringen) sowie einmalige Feiertage.
 * Solche Tage lassen sich in der App als "zusätzlich frei" eintragen.
 */
object Holidays {

    /** Ostersonntag nach der anonymen gregorianischen Osterformel. */
    fun easterSunday(year: Int): LocalDate {
        val a = year % 19
        val b = year / 100
        val c = year % 100
        val d = b / 4
        val e = b % 4
        val f = (b + 8) / 25
        val g = (b - f + 1) / 3
        val h = (19 * a + b - d - g + 15) % 30
        val i = c / 4
        val k = c % 4
        val l = (32 + 2 * e + 2 * i - h - k) % 7
        val m = (a + 11 * h + 22 * l) / 451
        val month = (h + l - 7 * m + 114) / 31
        val day = (h + l - 7 * m + 114) % 31 + 1
        return LocalDate.of(year, month, day)
    }

    /** Buß- und Bettag: der Mittwoch vor dem 23. November. */
    fun bussUndBettag(year: Int): LocalDate {
        var d = LocalDate.of(year, 11, 22)
        while (d.dayOfWeek != DayOfWeek.WEDNESDAY) d = d.minusDays(1)
        return d
    }

    fun forYear(year: Int, land: Bundesland): Map<LocalDate, String> {
        val e = easterSunday(year)
        val h = sortedMapOf<LocalDate, String>()
        fun add(date: LocalDate, name: String) { h[date] = name }
        fun on(vararg laender: Bundesland) = land in laender

        add(LocalDate.of(year, 1, 1), "Neujahr")
        if (on(Bundesland.BW, Bundesland.BY, Bundesland.ST)) add(LocalDate.of(year, 1, 6), "Heilige Drei Könige")
        if ((on(Bundesland.BE) && year >= 2019) || (on(Bundesland.MV) && year >= 2023)) {
            add(LocalDate.of(year, 3, 8), "Internationaler Frauentag")
        }
        add(e.minusDays(2), "Karfreitag")
        if (on(Bundesland.BB)) add(e, "Ostersonntag")
        add(e.plusDays(1), "Ostermontag")
        add(LocalDate.of(year, 5, 1), "Tag der Arbeit")
        add(e.plusDays(39), "Christi Himmelfahrt")
        if (on(Bundesland.BB)) add(e.plusDays(49), "Pfingstsonntag")
        add(e.plusDays(50), "Pfingstmontag")
        if (on(Bundesland.BW, Bundesland.BY, Bundesland.HE, Bundesland.NW, Bundesland.RP, Bundesland.SL)) {
            add(e.plusDays(60), "Fronleichnam")
        }
        if (on(Bundesland.SL)) add(LocalDate.of(year, 8, 15), "Mariä Himmelfahrt")
        if (on(Bundesland.TH) && year >= 2019) add(LocalDate.of(year, 9, 20), "Weltkindertag")
        add(LocalDate.of(year, 10, 3), "Tag der Deutschen Einheit")
        if (on(
                Bundesland.BB, Bundesland.HB, Bundesland.HH, Bundesland.MV, Bundesland.NI,
                Bundesland.SN, Bundesland.ST, Bundesland.SH, Bundesland.TH,
            )
        ) add(LocalDate.of(year, 10, 31), "Reformationstag")
        if (on(Bundesland.BW, Bundesland.BY, Bundesland.NW, Bundesland.RP, Bundesland.SL)) {
            add(LocalDate.of(year, 11, 1), "Allerheiligen")
        }
        if (on(Bundesland.SN)) add(bussUndBettag(year), "Buß- und Bettag")
        add(LocalDate.of(year, 12, 25), "1. Weihnachtstag")
        add(LocalDate.of(year, 12, 26), "2. Weihnachtstag")
        return h
    }
}
