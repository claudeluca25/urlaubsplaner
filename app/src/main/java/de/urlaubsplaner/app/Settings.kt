package de.urlaubsplaner.app

import android.content.Context
import de.urlaubsplaner.core.Bundesland
import de.urlaubsplaner.core.DienstRegel
import de.urlaubsplaner.core.Dienste
import de.urlaubsplaner.core.Termin
import de.urlaubsplaner.core.PlannerInput
import de.urlaubsplaner.core.Zeitraum
import org.json.JSONArray
import org.json.JSONObject
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime

/** Alle Eingaben des Nutzers. Annahmen für die Startwerte sind markiert. */
data class AppSettings(
    val year: Int = defaultYear(),
    /** ANNAHME: Bundesland unbekannt, NRW als Startwert. */
    val land: Bundesland = Bundesland.NW,
    /** ANNAHME: 30 Tage Tarifurlaub (TVöD, IG Metall u. a.). */
    val urlaubstage: Int = 30,
    /** ANNAHME: Montag bis Freitag, keine Schichtarbeit. */
    val arbeitstage: Set<DayOfWeek> = setOf(
        DayOfWeek.MONDAY, DayOfWeek.TUESDAY, DayOfWeek.WEDNESDAY, DayOfWeek.THURSDAY, DayOfWeek.FRIDAY,
    ),
    /** ANNAHME: 24.12. und 31.12. sind Arbeitstage (in manchen Tarifen frei, dann einschalten). */
    val heiligabendSilvesterFrei: Boolean = false,
    val haupturlaubTage: Int = 14,
    val minFreiAmStueck: Int = 4,
    val wunschGewicht: Double = 3.0,
    val festUrlaub: List<Zeitraum> = emptyList(),
    val wuensche: List<Zeitraum> = emptyList(),
    val sperrzeiten: List<Zeitraum> = emptyList(),
    /** Importierte Dienste (z. B. aus dem drkserver). */
    val dienste: List<Termin> = emptyList(),
    val dienstRegel: DienstRegel = DienstRegel.URLAUB_BEVORZUGEN,
    /** ANNAHME: Arbeitsende 16 Uhr. Dienste, die später beginnen, brauchen keinen Urlaub. */
    val arbeitsendeStunde: Int = 16,
) {
    private fun dienstZeitraeume() =
        Dienste.alsZeitraeume(dienste, year, arbeitstage, LocalTime.of(arbeitsendeStunde.coerceIn(0, 23), 0))

    fun toPlannerInput() = PlannerInput(
        year = year,
        land = land,
        urlaubstage = urlaubstage,
        arbeitstage = arbeitstage,
        festUrlaub = festUrlaub,
        wuensche = wuensche + if (dienstRegel == DienstRegel.URLAUB_BEVORZUGEN) dienstZeitraeume() else emptyList(),
        sperrzeiten = sperrzeiten + if (dienstRegel == DienstRegel.SPERREN) dienstZeitraeume() else emptyList(),
        zusaetzlichFrei = if (heiligabendSilvesterFrei) {
            (year - 1..year + 1).flatMap { listOf(LocalDate.of(it, 12, 24), LocalDate.of(it, 12, 31)) }.toSet()
        } else {
            emptySet()
        },
        wunschGewicht = wunschGewicht,
        minFreiAmStueck = minFreiAmStueck,
        haupturlaubTage = haupturlaubTage,
    )

    companion object {
        /** Ab Oktober wird schon das nächste Jahr geplant. */
        fun defaultYear(): Int {
            val heute = LocalDate.now()
            return if (heute.monthValue >= 10) heute.year + 1 else heute.year
        }
    }
}

object SettingsStore {
    private const val PREFS = "urlaubsplaner"
    private const val KEY = "settings"

    fun load(context: Context): AppSettings {
        val raw = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY, null)
            ?: return AppSettings()
        return try {
            fromJson(JSONObject(raw))
        } catch (e: Exception) {
            AppSettings()
        }
    }

    fun save(context: Context, s: AppSettings) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit().putString(KEY, toJson(s).toString()).apply()
    }

    private fun zeitraeume(list: List<Zeitraum>) = JSONArray().apply {
        list.forEach {
            put(JSONObject().put("start", it.start.toString()).put("end", it.end.toString()).put("label", it.label))
        }
    }

    private fun zeitraeume(arr: JSONArray?): List<Zeitraum> {
        if (arr == null) return emptyList()
        return (0 until arr.length()).map {
            val o = arr.getJSONObject(it)
            Zeitraum(LocalDate.parse(o.getString("start")), LocalDate.parse(o.getString("end")), o.optString("label"))
        }
    }

    private fun termine(list: List<Termin>) = JSONArray().apply {
        list.forEach {
            put(
                JSONObject().put("uid", it.uid).put("titel", it.titel)
                    .put("beginn", it.beginn.toString()).put("ende", it.ende.toString())
                    .put("ganztags", it.ganztags).put("ort", it.ort).put("beschreibung", it.beschreibung),
            )
        }
    }

    private fun termine(arr: JSONArray?): List<Termin> {
        if (arr == null) return emptyList()
        return (0 until arr.length()).map {
            val o = arr.getJSONObject(it)
            Termin(
                uid = o.getString("uid"),
                titel = o.optString("titel"),
                beginn = LocalDateTime.parse(o.getString("beginn")),
                ende = LocalDateTime.parse(o.getString("ende")),
                ganztags = o.optBoolean("ganztags"),
                ort = o.optString("ort"),
                beschreibung = o.optString("beschreibung"),
            )
        }
    }

    private fun toJson(s: AppSettings) = JSONObject()
        .put("year", s.year)
        .put("land", s.land.name)
        .put("urlaubstage", s.urlaubstage)
        .put("arbeitstage", JSONArray(s.arbeitstage.map { it.name }))
        .put("heiligabendSilvesterFrei", s.heiligabendSilvesterFrei)
        .put("haupturlaubTage", s.haupturlaubTage)
        .put("minFreiAmStueck", s.minFreiAmStueck)
        .put("wunschGewicht", s.wunschGewicht)
        .put("festUrlaub", zeitraeume(s.festUrlaub))
        .put("wuensche", zeitraeume(s.wuensche))
        .put("sperrzeiten", zeitraeume(s.sperrzeiten))
        .put("dienste", termine(s.dienste))
        .put("dienstRegel", s.dienstRegel.name)
        .put("arbeitsendeStunde", s.arbeitsendeStunde)

    private fun fromJson(o: JSONObject): AppSettings {
        val d = AppSettings()
        val tage = o.optJSONArray("arbeitstage")
        return AppSettings(
            year = o.optInt("year", d.year),
            land = runCatching { Bundesland.valueOf(o.getString("land")) }.getOrDefault(d.land),
            urlaubstage = o.optInt("urlaubstage", d.urlaubstage),
            arbeitstage = if (tage == null) d.arbeitstage else (0 until tage.length()).map { DayOfWeek.valueOf(tage.getString(it)) }.toSet(),
            heiligabendSilvesterFrei = o.optBoolean("heiligabendSilvesterFrei", d.heiligabendSilvesterFrei),
            haupturlaubTage = o.optInt("haupturlaubTage", d.haupturlaubTage),
            minFreiAmStueck = o.optInt("minFreiAmStueck", d.minFreiAmStueck),
            wunschGewicht = o.optDouble("wunschGewicht", d.wunschGewicht),
            festUrlaub = zeitraeume(o.optJSONArray("festUrlaub")),
            wuensche = zeitraeume(o.optJSONArray("wuensche")),
            sperrzeiten = zeitraeume(o.optJSONArray("sperrzeiten")),
            dienste = termine(o.optJSONArray("dienste")),
            dienstRegel = runCatching { DienstRegel.valueOf(o.getString("dienstRegel")) }.getOrDefault(d.dienstRegel),
            arbeitsendeStunde = o.optInt("arbeitsendeStunde", d.arbeitsendeStunde),
        )
    }
}
