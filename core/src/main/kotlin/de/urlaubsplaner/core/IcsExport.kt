package de.urlaubsplaner.core

import java.time.LocalDate
import java.time.ZoneOffset
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter

/**
 * Erzeugt eine iCalendar-Datei (RFC 5545) mit ganztägigen Terminen.
 * Die Datei lässt sich in Google Kalender, Outlook oder den Android-Kalender importieren.
 */
object IcsExport {
    private val DATE = DateTimeFormatter.BASIC_ISO_DATE
    private val STAMP = DateTimeFormatter.ofPattern("yyyyMMdd'T'HHmmss'Z'")

    fun export(plan: Plan, mitFeiertagen: Boolean = false, jetzt: ZonedDateTime = ZonedDateTime.now(ZoneOffset.UTC)): String {
        val sb = StringBuilder()
        fun line(s: String) { sb.append(fold(s)).append("\r\n") }
        val stamp = jetzt.withZoneSameInstant(ZoneOffset.UTC).format(STAMP)

        line("BEGIN:VCALENDAR")
        line("VERSION:2.0")
        line("PRODID:-//Urlaubsplaner//DE")
        line("CALSCALE:GREGORIAN")
        line("METHOD:PUBLISH")
        line("X-WR-CALNAME:Urlaubsplan ${plan.input.year}")

        fun event(uid: String, start: LocalDate, endInklusive: LocalDate, titel: String, beschreibung: String) {
            line("BEGIN:VEVENT")
            line("UID:$uid@urlaubsplaner")
            line("DTSTAMP:$stamp")
            line("DTSTART;VALUE=DATE:${start.format(DATE)}")
            line("DTEND;VALUE=DATE:${endInklusive.plusDays(1).format(DATE)}")
            line("SUMMARY:${escape(titel)}")
            if (beschreibung.isNotBlank()) line("DESCRIPTION:${escape(beschreibung)}")
            line("TRANSP:OPAQUE")
            line("END:VEVENT")
        }

        for (b in plan.bloecke) {
            val titel = if (b.fest) "Urlaub (fest)" else "Urlaub"
            val text = buildString {
                append("${b.urlaubstage} Urlaubstage, ${b.freieTage} Tage frei am Stück ")
                append("(${b.frei.start.format(DATE_DE)}–${b.frei.end.format(DATE_DE)}).")
                if (b.feiertage.isNotEmpty()) append(" Feiertage: ${b.feiertage.joinToString()}.")
            }
            event("urlaub-${b.urlaub.start}", b.urlaub.start, b.urlaub.end, titel, text)
        }
        if (mitFeiertagen) {
            for ((d, name) in plan.feiertage) event("feiertag-$d", d, d, name, "Gesetzlicher Feiertag")
        }
        line("END:VCALENDAR")
        return sb.toString()
    }

    val DATE_DE: DateTimeFormatter = DateTimeFormatter.ofPattern("dd.MM.yyyy")

    private fun escape(s: String) = s
        .replace("\\", "\\\\")
        .replace(";", "\\;")
        .replace(",", "\\,")
        .replace("\n", "\\n")

    /** Zeilen über 75 Bytes werden laut RFC 5545 umgebrochen. */
    private fun fold(s: String): String {
        val bytes = s.toByteArray(Charsets.UTF_8)
        if (bytes.size <= 75) return s
        val out = StringBuilder()
        var count = 0
        var limit = 75
        for (ch in s) {
            val len = ch.toString().toByteArray(Charsets.UTF_8).size
            if (count + len > limit) {
                out.append("\r\n ")
                count = 0
                limit = 74
            }
            out.append(ch)
            count += len
        }
        return out.toString()
    }
}
