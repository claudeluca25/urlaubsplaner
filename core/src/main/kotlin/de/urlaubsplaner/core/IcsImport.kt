package de.urlaubsplaner.core

import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter

/**
 * Ein importierter Termin, z. B. ein Dienst aus dem drkserver.
 * Bei ganztägigen Terminen ist [beginn] 00:00 und [ende] 00:00 des Folgetags.
 */
data class Termin(
    val uid: String,
    val titel: String,
    val beginn: LocalDateTime,
    val ende: LocalDateTime,
    val ganztags: Boolean,
    val ort: String = "",
    val beschreibung: String = "",
) {
    /** Kalendertage, die der Termin berührt. */
    fun tage(): Zeitraum {
        val letzterTag = if (ende.toLocalTime() == LocalTime.MIDNIGHT && ende.isAfter(beginn)) {
            ende.toLocalDate().minusDays(1)
        } else {
            ende.toLocalDate()
        }
        return Zeitraum(beginn.toLocalDate(), maxOf(letzterTag, beginn.toLocalDate()), titel)
    }

    /**
     * Braucht der Termin an einem Arbeitstag Urlaub? Ja, wenn er ganztägig ist
     * oder vor [arbeitsende] beginnt.
     */
    fun brauchtUrlaubAm(tag: LocalDate, arbeitsende: LocalTime): Boolean {
        if (ganztags) return true
        val start = if (tag == beginn.toLocalDate()) beginn.toLocalTime() else LocalTime.MIDNIGHT
        return start.isBefore(arbeitsende)
    }
}

/** Liest iCalendar-Dateien (RFC 5545), wie sie drkserver, Google Kalender oder Outlook exportieren. */
object IcsImport {
    private val BERLIN: ZoneId = ZoneId.of("Europe/Berlin")
    private val DATE = DateTimeFormatter.BASIC_ISO_DATE
    private val DATETIME = DateTimeFormatter.ofPattern("yyyyMMdd'T'HHmmss")

    fun parse(text: String, zielZone: ZoneId = BERLIN): List<Termin> {
        // Zeilen entfalten: Fortsetzungszeilen beginnen mit Leerzeichen oder Tab.
        val zeilen = mutableListOf<String>()
        for (raw in text.replace("\r\n", "\n").replace("\r", "\n").split("\n")) {
            if ((raw.startsWith(" ") || raw.startsWith("\t")) && zeilen.isNotEmpty()) {
                zeilen[zeilen.size - 1] = zeilen.last() + raw.substring(1)
            } else if (raw.isNotEmpty()) {
                zeilen += raw
            }
        }

        val termine = mutableListOf<Termin>()
        var props: MutableMap<String, Pair<Map<String, String>, String>>? = null
        var tiefe = 0 // verschachtelte Komponenten in einem VEVENT (z. B. VALARM) überspringen
        for (z in zeilen) {
            val upper = z.uppercase()
            when {
                upper == "BEGIN:VEVENT" -> { props = mutableMapOf(); tiefe = 0 }
                upper == "END:VEVENT" -> {
                    props?.let { p -> toTermin(p, zielZone)?.let { termine += it } }
                    props = null
                }
                props != null && upper.startsWith("BEGIN:") -> tiefe++
                props != null && upper.startsWith("END:") -> tiefe--
                props != null && tiefe == 0 -> {
                    val doppelpunkt = findeWertTrenner(z)
                    if (doppelpunkt < 0) continue
                    val kopf = z.substring(0, doppelpunkt).split(";")
                    val name = kopf[0].uppercase()
                    val params = kopf.drop(1).mapNotNull {
                        val i = it.indexOf('=')
                        if (i < 0) null else it.substring(0, i).uppercase() to it.substring(i + 1).trim('"')
                    }.toMap()
                    if (name !in props!!) props!![name] = params to z.substring(doppelpunkt + 1)
                }
            }
        }
        return termine
    }

    /** Erster Doppelpunkt außerhalb von Anführungszeichen (Parameter wie TZID="..." dürfen ":" enthalten). */
    private fun findeWertTrenner(z: String): Int {
        var inQuote = false
        for ((i, c) in z.withIndex()) {
            if (c == '"') inQuote = !inQuote
            if (c == ':' && !inQuote) return i
        }
        return -1
    }

    private fun unescape(s: String) = s
        .replace("\\n", "\n").replace("\\N", "\n")
        .replace("\\,", ",").replace("\\;", ";").replace("\\\\", "\\")

    private data class Zeit(val wert: LocalDateTime, val ganztags: Boolean)

    private fun parseZeit(prop: Pair<Map<String, String>, String>, zielZone: ZoneId): Zeit? {
        val (params, wert) = prop
        val v = wert.trim()
        return try {
            if (params["VALUE"]?.uppercase() == "DATE" || v.length == 8) {
                Zeit(LocalDate.parse(v, DATE).atStartOfDay(), true)
            } else if (v.endsWith("Z")) {
                val utc = LocalDateTime.parse(v.dropLast(1), DATETIME).atOffset(ZoneOffset.UTC)
                Zeit(utc.atZoneSameInstant(zielZone).toLocalDateTime(), false)
            } else {
                val lokal = LocalDateTime.parse(v, DATETIME)
                val tz = params["TZID"]?.let { runCatching { ZoneId.of(it) }.getOrNull() }
                val inZiel = if (tz != null) lokal.atZone(tz).withZoneSameInstant(zielZone).toLocalDateTime() else lokal
                Zeit(inZiel, false)
            }
        } catch (e: Exception) {
            null
        }
    }

    private fun toTermin(p: Map<String, Pair<Map<String, String>, String>>, zielZone: ZoneId): Termin? {
        if (p["STATUS"]?.second?.uppercase() == "CANCELLED") return null
        val start = p["DTSTART"]?.let { parseZeit(it, zielZone) } ?: return null
        val ende = p["DTEND"]?.let { parseZeit(it, zielZone) }?.wert
            ?: if (start.ganztags) start.wert.plusDays(1) else start.wert.plusHours(1)
        val titel = p["SUMMARY"]?.second?.let(::unescape)?.trim().orEmpty().ifBlank { "Termin" }
        val uid = p["UID"]?.second?.trim()?.ifBlank { null } ?: "${start.wert}-$titel"
        return Termin(
            uid = uid,
            titel = titel,
            beginn = start.wert,
            ende = if (ende.isBefore(start.wert)) start.wert else ende,
            ganztags = start.ganztags,
            ort = p["LOCATION"]?.second?.let(::unescape).orEmpty(),
            beschreibung = p["DESCRIPTION"]?.second?.let(::unescape).orEmpty(),
        )
    }
}

/** Wie Dienste bei der Urlaubsplanung behandelt werden. */
enum class DienstRegel(val anzeigename: String) {
    URLAUB_BEVORZUGEN("Urlaub dafür einplanen"),
    SPERREN("Dort keinen Urlaub planen"),
    IGNORIEREN("Nicht berücksichtigen"),
}

object Dienste {
    /**
     * Wandelt Dienste in Wunsch- bzw. Sperrzeiträume um. Berücksichtigt werden nur Tage, an denen
     * normalerweise gearbeitet wird und an denen der Dienst vor Arbeitsende beginnt.
     */
    fun alsZeitraeume(
        dienste: List<Termin>,
        year: Int,
        arbeitstage: Set<DayOfWeek>,
        arbeitsende: LocalTime,
    ): List<Zeitraum> = dienste.flatMap { d ->
        d.tage().days()
            .filter { it.year == year && it.dayOfWeek in arbeitstage && d.brauchtUrlaubAm(it, arbeitsende) }
            .map { Zeitraum(it, it, d.titel) }
            .toList()
    }

    /** Neue Termine übernehmen, gleiche UID ersetzt den alten Stand. */
    fun zusammenfuehren(alt: List<Termin>, neu: List<Termin>): List<Termin> {
        val map = LinkedHashMap<String, Termin>()
        alt.forEach { map[it.uid] = it }
        neu.forEach { map[it.uid] = it }
        return map.values.sortedBy { it.beginn }
    }
}
