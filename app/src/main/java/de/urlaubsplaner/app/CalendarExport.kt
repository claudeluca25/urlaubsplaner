package de.urlaubsplaner.app

import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.net.Uri
import android.provider.CalendarContract
import androidx.core.content.FileProvider
import de.urlaubsplaner.core.IcsExport
import de.urlaubsplaner.core.Plan
import de.urlaubsplaner.core.Termin
import java.io.File
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZoneOffset

/**
 * Brücke zu TimeTree.
 *
 * TimeTree hat keine öffentliche API mehr. Die TimeTree-App kann aber Kalender anzeigen,
 * die auf dem Gerät liegen ("Andere Kalender" bzw. "Kalender des Geräts").
 * Deshalb legt diese Klasse einen eigenen lokalen Gerätekalender "Urlaubsplaner" an und schreibt
 * den Plan dort hinein. Bei jeder Neuberechnung wird der Kalender ersetzt.
 */
object CalendarExport {
    private const val ACCOUNT = "Urlaubsplaner"
    private const val CAL_URLAUB = "Urlaubsplaner"
    const val CAL_DIENSTE = "DRK-Dienste"

    private fun asSyncAdapter(uri: Uri): Uri = uri.buildUpon()
        .appendQueryParameter(CalendarContract.CALLER_IS_SYNCADAPTER, "true")
        .appendQueryParameter(CalendarContract.Calendars.ACCOUNT_NAME, ACCOUNT)
        .appendQueryParameter(CalendarContract.Calendars.ACCOUNT_TYPE, CalendarContract.ACCOUNT_TYPE_LOCAL)
        .build()

    private fun findOrCreateCalendar(context: Context, name: String, farbe: Int): Long {
        val cr = context.contentResolver
        cr.query(
            CalendarContract.Calendars.CONTENT_URI,
            arrayOf(CalendarContract.Calendars._ID),
            "${CalendarContract.Calendars.ACCOUNT_NAME} = ? AND ${CalendarContract.Calendars.ACCOUNT_TYPE} = ? " +
                "AND ${CalendarContract.Calendars.NAME} = ?",
            arrayOf(ACCOUNT, CalendarContract.ACCOUNT_TYPE_LOCAL, name),
            null,
        )?.use { c -> if (c.moveToFirst()) return c.getLong(0) }

        val values = ContentValues().apply {
            put(CalendarContract.Calendars.ACCOUNT_NAME, ACCOUNT)
            put(CalendarContract.Calendars.ACCOUNT_TYPE, CalendarContract.ACCOUNT_TYPE_LOCAL)
            put(CalendarContract.Calendars.NAME, name)
            put(CalendarContract.Calendars.CALENDAR_DISPLAY_NAME, name)
            put(CalendarContract.Calendars.CALENDAR_COLOR, farbe)
            put(CalendarContract.Calendars.CALENDAR_ACCESS_LEVEL, CalendarContract.Calendars.CAL_ACCESS_OWNER)
            put(CalendarContract.Calendars.OWNER_ACCOUNT, ACCOUNT)
            put(CalendarContract.Calendars.VISIBLE, 1)
            put(CalendarContract.Calendars.SYNC_EVENTS, 1)
            put(CalendarContract.Calendars.CALENDAR_TIME_ZONE, "UTC")
        }
        val uri = cr.insert(asSyncAdapter(CalendarContract.Calendars.CONTENT_URI), values)
            ?: error("Kalender konnte nicht angelegt werden")
        return ContentUris.parseId(uri)
    }

    private fun utcMillis(d: LocalDate) = d.atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()

    /** Ergebnis eines Exports in einen Gerätekalender. */
    data class SyncErgebnis(val neu: Int, val geaendert: Int, val unveraendert: Int, val entfernt: Int) {
        fun text(kalender: String) = buildString {
            append("Kalender \"$kalender\": ")
            append(
                listOfNotNull(
                    "$neu neu".takeIf { neu > 0 },
                    "$geaendert geändert".takeIf { geaendert > 0 },
                    "$entfernt entfernt".takeIf { entfernt > 0 },
                    "$unveraendert schon vorhanden".takeIf { unveraendert > 0 },
                ).ifEmpty { listOf("nichts zu tun") }.joinToString(),
            )
            append(".")
        }
    }

    /**
     * Gleicht einen eigenen Gerätekalender mit [soll] ab, statt ihn neu zu schreiben.
     * Jeder Termin trägt eine feste Kennung (UID). Schon exportierte, unveränderte Termine bleiben
     * unangetastet und werden nicht erneut geschickt. Geänderte werden an Ort und Stelle aktualisiert,
     * nicht mehr vorhandene gelöscht.
     */
    private fun abgleichen(context: Context, calId: Long, soll: Map<String, ContentValues>): SyncErgebnis {
        val cr = context.contentResolver
        val vergleich = listOf(
            CalendarContract.Events.TITLE,
            CalendarContract.Events.DTSTART,
            CalendarContract.Events.DTEND,
            CalendarContract.Events.ALL_DAY,
            CalendarContract.Events.EVENT_LOCATION,
            CalendarContract.Events.DESCRIPTION,
        )
        data class Vorhanden(val id: Long, val uid: String?, val werte: Map<String, String?>)

        val vorhanden = mutableListOf<Vorhanden>()
        cr.query(
            CalendarContract.Events.CONTENT_URI,
            arrayOf(CalendarContract.Events._ID, CalendarContract.Events.UID_2445) + vergleich,
            "${CalendarContract.Events.CALENDAR_ID} = ? AND ${CalendarContract.Events.DELETED} = 0",
            arrayOf(calId.toString()),
            null,
        )?.use { c ->
            while (c.moveToNext()) {
                vorhanden += Vorhanden(
                    id = c.getLong(0),
                    uid = c.getString(1),
                    werte = vergleich.withIndex().associate { (i, name) -> name to c.getString(i + 2) },
                )
            }
        }

        val nachUid = vorhanden.filter { it.uid != null }.associateBy { it.uid!! }.toMutableMap()
        // Termine aus älteren App-Versionen haben noch keine UID: über Titel und Beginn zuordnen.
        val ohneUid = vorhanden.filter { it.uid == null }.toMutableList()
        val behalten = mutableSetOf<Long>()
        var neu = 0
        var geaendert = 0
        var gleich = 0

        for ((uid, werte) in soll) {
            val treffer = nachUid.remove(uid) ?: ohneUid.firstOrNull {
                it.werte[CalendarContract.Events.TITLE] == werte.getAsString(CalendarContract.Events.TITLE) &&
                    it.werte[CalendarContract.Events.DTSTART] == werte.getAsString(CalendarContract.Events.DTSTART)
            }?.also { ohneUid.remove(it) }

            if (treffer == null) {
                val v = ContentValues(werte).apply {
                    put(CalendarContract.Events.CALENDAR_ID, calId)
                    put(CalendarContract.Events.UID_2445, uid)
                }
                if (cr.insert(CalendarContract.Events.CONTENT_URI, v) != null) neu++
                continue
            }
            behalten += treffer.id
            val anders = treffer.uid == null || vergleich.any { name ->
                werte.containsKey(name) && (werte.getAsString(name) ?: "") != (treffer.werte[name] ?: "")
            }
            if (anders) {
                val v = ContentValues(werte).apply { put(CalendarContract.Events.UID_2445, uid) }
                cr.update(ContentUris.withAppendedId(CalendarContract.Events.CONTENT_URI, treffer.id), v, null, null)
                geaendert++
            } else {
                gleich++
            }
        }

        var entfernt = 0
        for (alt in vorhanden) {
            if (alt.id in behalten) continue
            entfernt += cr.delete(
                ContentUris.withAppendedId(asSyncAdapter(CalendarContract.Events.CONTENT_URI), alt.id),
                null,
                null,
            )
        }
        return SyncErgebnis(neu, geaendert, gleich, entfernt)
    }

    /** Schreibt den Plan in den Gerätekalender "Urlaubsplaner", ohne schon exportierte Termine neu anzulegen. */
    fun writeToDeviceCalendar(context: Context, plan: Plan): SyncErgebnis {
        val calId = findOrCreateCalendar(context, CAL_URLAUB, Color.rgb(0x2E, 0x7D, 0x32))
        val soll = LinkedHashMap<String, ContentValues>()
        for (b in plan.bloecke) {
            soll["urlaub-${b.urlaub.start}-${b.urlaub.end}@urlaubsplaner"] = ContentValues().apply {
                put(CalendarContract.Events.TITLE, if (b.fest) "Urlaub (fest)" else "Urlaub")
                put(
                    CalendarContract.Events.DESCRIPTION,
                    "${b.urlaubstage} Urlaubstage, ${b.freieTage} Tage frei am Stück" +
                        if (b.feiertage.isNotEmpty()) " (${b.feiertage.joinToString()})" else "",
                )
                put(CalendarContract.Events.DTSTART, utcMillis(b.urlaub.start))
                put(CalendarContract.Events.DTEND, utcMillis(b.urlaub.end.plusDays(1)))
                put(CalendarContract.Events.ALL_DAY, 1)
                put(CalendarContract.Events.EVENT_TIMEZONE, "UTC")
                put(CalendarContract.Events.AVAILABILITY, CalendarContract.Events.AVAILABILITY_BUSY)
            }
        }
        return abgleichen(context, calId, soll)
    }

    private fun millis(t: LocalDateTime, ganztags: Boolean): Long =
        if (ganztags) t.atZone(ZoneOffset.UTC).toInstant().toEpochMilli()
        else t.atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()

    /**
     * Schreibt die importierten Dienste in einen eigenen Gerätekalender "DRK-Dienste".
     * In TimeTree erscheint er als eigener Kalender mit eigener Farbe, das ersetzt das Kategorisieren von Hand.
     * Schon exportierte Dienste werden nicht erneut angelegt.
     */
    fun writeDienste(context: Context, dienste: List<Termin>): SyncErgebnis {
        val calId = findOrCreateCalendar(context, CAL_DIENSTE, Color.rgb(0xC6, 0x28, 0x28))
        val soll = LinkedHashMap<String, ContentValues>()
        for (d in dienste) {
            soll[d.uid] = ContentValues().apply {
                put(CalendarContract.Events.TITLE, d.titel)
                put(CalendarContract.Events.EVENT_LOCATION, d.ort)
                put(CalendarContract.Events.DESCRIPTION, d.beschreibung)
                put(CalendarContract.Events.DTSTART, millis(d.beginn, d.ganztags))
                put(CalendarContract.Events.DTEND, millis(d.ende, d.ganztags))
                put(CalendarContract.Events.ALL_DAY, if (d.ganztags) 1 else 0)
                put(CalendarContract.Events.EVENT_TIMEZONE, if (d.ganztags) "UTC" else ZoneId.systemDefault().id)
            }
        }
        return abgleichen(context, calId, soll)
    }

    data class GeraeteKalender(val id: Long, val name: String, val konto: String)

    /** Alle Kalender auf dem Gerät außer den beiden eigenen (z. B. Google-Kalender, in den drkserver schreibt). */
    fun listCalendars(context: Context): List<GeraeteKalender> {
        val result = mutableListOf<GeraeteKalender>()
        context.contentResolver.query(
            CalendarContract.Calendars.CONTENT_URI,
            arrayOf(
                CalendarContract.Calendars._ID,
                CalendarContract.Calendars.CALENDAR_DISPLAY_NAME,
                CalendarContract.Calendars.ACCOUNT_NAME,
            ),
            null, null, null,
        )?.use { c ->
            while (c.moveToNext()) {
                val konto = c.getString(2) ?: ""
                if (konto == ACCOUNT) continue
                result += GeraeteKalender(c.getLong(0), c.getString(1) ?: "Kalender", konto)
            }
        }
        return result
    }

    /**
     * Liest Termine eines Gerätekalenders im Jahr [year]. Mit [suchtext] werden nur Termine übernommen,
     * deren Titel ihn enthält (z. B. "Dienst" oder "DRK"), leer = alle.
     */
    fun readEvents(context: Context, calId: Long, year: Int, suchtext: String): List<Termin> {
        val von = LocalDate.of(year, 1, 1).atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli()
        val bis = LocalDate.of(year + 1, 1, 1).atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli()
        val uri = CalendarContract.Instances.CONTENT_URI.buildUpon()
            .let { ContentUris.appendId(it, von); ContentUris.appendId(it, bis); it }
            .build()
        val result = mutableListOf<Termin>()
        context.contentResolver.query(
            uri,
            arrayOf(
                CalendarContract.Instances.EVENT_ID,
                CalendarContract.Instances.TITLE,
                CalendarContract.Instances.BEGIN,
                CalendarContract.Instances.END,
                CalendarContract.Instances.ALL_DAY,
                CalendarContract.Instances.EVENT_LOCATION,
                CalendarContract.Instances.DESCRIPTION,
            ),
            "${CalendarContract.Instances.CALENDAR_ID} = ?",
            arrayOf(calId.toString()),
            "${CalendarContract.Instances.BEGIN} ASC",
        )?.use { c ->
            while (c.moveToNext()) {
                val titel = c.getString(1) ?: ""
                if (suchtext.isNotBlank() && !titel.contains(suchtext, ignoreCase = true)) continue
                val ganztags = c.getInt(4) == 1
                val zone = if (ganztags) ZoneOffset.UTC else ZoneId.systemDefault()
                val beginn = Instant.ofEpochMilli(c.getLong(2)).atZone(zone).toLocalDateTime()
                val ende = Instant.ofEpochMilli(c.getLong(3)).atZone(zone).toLocalDateTime()
                result += Termin(
                    uid = "geraet-${c.getLong(0)}-${c.getLong(2)}",
                    titel = titel.ifBlank { "Termin" },
                    beginn = beginn,
                    ende = ende,
                    ganztags = ganztags,
                    ort = c.getString(5) ?: "",
                    beschreibung = c.getString(6) ?: "",
                )
            }
        }
        return result
    }

    /** Erzeugt eine .ics-Datei und öffnet den Teilen-Dialog (z. B. für Google Kalender oder E-Mail). */
    fun shareIcs(context: Context, plan: Plan) {
        val dir = File(context.cacheDir, "ics").apply { mkdirs() }
        val file = File(dir, "urlaubsplan-${plan.input.year}.ics")
        file.writeText(IcsExport.export(plan), Charsets.UTF_8)
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.files", file)
        val send = Intent(Intent.ACTION_SEND).apply {
            type = "text/calendar"
            putExtra(Intent.EXTRA_STREAM, uri)
            putExtra(Intent.EXTRA_SUBJECT, "Urlaubsplan ${plan.input.year}")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        context.startActivity(Intent.createChooser(send, "Urlaubsplan teilen"))
    }
}
