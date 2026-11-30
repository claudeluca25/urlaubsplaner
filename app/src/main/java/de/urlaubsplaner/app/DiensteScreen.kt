package de.urlaubsplaner.app

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import de.urlaubsplaner.core.DienstRegel
import de.urlaubsplaner.core.Dienste
import de.urlaubsplaner.core.IcsImport
import de.urlaubsplaner.core.Termin
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import java.util.Locale

private val KAL_RECHTE = arrayOf(Manifest.permission.READ_CALENDAR, Manifest.permission.WRITE_CALENDAR)

/** Führt eine Aktion aus, nachdem (falls nötig) der Kalenderzugriff erlaubt wurde. */
@Composable
fun rememberMitKalenderrecht(): (() -> Unit) -> Unit {
    val context = LocalContext.current
    var wartend by remember { mutableStateOf<(() -> Unit)?>(null) }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { r ->
        if (r.values.all { it }) wartend?.invoke()
        else Toast.makeText(context, "Ohne Kalenderzugriff geht das nicht.", Toast.LENGTH_LONG).show()
        wartend = null
    }
    return { aktion ->
        if (KAL_RECHTE.all { ContextCompat.checkSelfPermission(context, it) == PackageManager.PERMISSION_GRANTED }) {
            aktion()
        } else {
            wartend = aktion
            launcher.launch(KAL_RECHTE)
        }
    }
}

/** Liest eine ICS-Datei und übernimmt die Termine als Dienste. Gibt eine Meldung zurück. */
fun importiereIcs(context: Context, uri: Uri, s: AppSettings, onChange: (AppSettings) -> Unit): String {
    return try {
        val text = when (uri.scheme?.lowercase()) {
            // webcal-Links sind normale https-Adressen. Laden im Hintergrund-Thread, weil Netzwerk.
            "webcal", "http", "https" -> ladeText(uri.toString().replaceFirst(Regex("^webcal", RegexOption.IGNORE_CASE), "https"))
            else -> context.contentResolver.openInputStream(uri)?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }
        } ?: return "Datei konnte nicht gelesen werden."
        importiereIcsText(text, s, onChange)
    } catch (e: Exception) {
        "Fehler beim Lesen: ${e.message}"
    }
}

private fun ladeText(url: String): String? {
    var text: String? = null
    val t = Thread {
        text = runCatching {
            (java.net.URL(url).openConnection() as java.net.HttpURLConnection).run {
                connectTimeout = 15_000
                readTimeout = 30_000
                try { inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() } } finally { disconnect() }
            }
        }.getOrNull()
    }
    t.start()
    t.join(45_000)
    return text
}

fun importiereIcsText(text: String, s: AppSettings, onChange: (AppSettings) -> Unit): String {
    val neu = IcsImport.parse(text)
    if (neu.isEmpty()) return "Keine Termine in der Datei gefunden."
    onChange(s.copy(dienste = Dienste.zusammenfuehren(s.dienste, neu)))
    return "${neu.size} Dienste übernommen."
}

private val TAG = DateTimeFormatter.ofPattern("EE dd.MM.yyyy", Locale.GERMANY)
private val ZEIT = DateTimeFormatter.ofPattern("HH:mm")

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun DiensteScreen(s: AppSettings, onChange: (AppSettings) -> Unit) {
    val context = LocalContext.current
    val mitRecht = rememberMitKalenderrecht()
    var kalenderAuswahl by remember { mutableStateOf<List<CalendarExport.GeraeteKalender>?>(null) }
    var suchtext by remember { mutableStateOf("") }

    val dateiLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) Toast.makeText(context, importiereIcs(context, uri, s, onChange), Toast.LENGTH_LONG).show()
    }
    val arbeitsende = LocalTime.of(s.arbeitsendeStunde.coerceIn(0, 23), 0)

    LazyColumn(Modifier.fillMaxSize().padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        item {
            Spacer(Modifier.height(8.dp))
            Text("Dienste übernehmen", style = MaterialTheme.typography.titleMedium)
            Text(
                "Im drkserver (Web) die Ereignisliste als ICS exportieren und die Datei hier öffnen " +
                    "oder direkt mit \"Teilen → Urlaubsplaner\" schicken. Dienste, die die drkserver-App " +
                    "in deinen Handy-Kalender lädt, holst du mit \"Aus Handy-Kalender\".",
                style = MaterialTheme.typography.bodySmall,
            )
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = {
                    dateiLauncher.launch(arrayOf("text/calendar", "text/x-vcalendar", "application/octet-stream", "text/plain"))
                }) { Text("ICS-Datei öffnen") }
                OutlinedButton(onClick = {
                    mitRecht { kalenderAuswahl = CalendarExport.listCalendars(context) }
                }) { Text("Aus Handy-Kalender") }
            }
        }
        item {
            Text("Bei der Urlaubsplanung", style = MaterialTheme.typography.titleMedium)
            Text(
                "Gilt für Dienste an Arbeitstagen, die vor ${s.arbeitsendeStunde} Uhr beginnen.",
                style = MaterialTheme.typography.bodySmall,
            )
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                DienstRegel.entries.forEach { r ->
                    FilterChip(
                        selected = s.dienstRegel == r,
                        onClick = { onChange(s.copy(dienstRegel = r)) },
                        label = { Text(r.anzeigename) },
                    )
                }
            }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("Arbeitsende: ${s.arbeitsendeStunde} Uhr", Modifier.padding(top = 12.dp))
                TextButton(onClick = { onChange(s.copy(arbeitsendeStunde = (s.arbeitsendeStunde - 1).coerceAtLeast(0))) }) { Text("−") }
                TextButton(onClick = { onChange(s.copy(arbeitsendeStunde = (s.arbeitsendeStunde + 1).coerceAtMost(23))) }) { Text("+") }
            }
        }
        item {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(enabled = s.dienste.isNotEmpty(), onClick = {
                    mitRecht {
                        val n = runCatching { CalendarExport.writeDienste(context, s.dienste) }
                        val msg = n.fold(
                            { "$it Dienste im Kalender \"${CalendarExport.CAL_DIENSTE}\" gespeichert. In TimeTree unter Andere Kalender einblenden." },
                            { "Fehler: ${it.message}" },
                        )
                        Toast.makeText(context, msg, Toast.LENGTH_LONG).show()
                    }
                }) { Text("Dienste in Kalender (TimeTree)") }
                OutlinedButton(enabled = s.dienste.isNotEmpty(), onClick = { onChange(s.copy(dienste = emptyList())) }) {
                    Text("Alle entfernen")
                }
            }
            Text("${s.dienste.size} Dienste gespeichert", style = MaterialTheme.typography.bodySmall)
        }
        items(s.dienste, key = { it.uid }) { d -> DienstKarte(d, s, arbeitsende) { onChange(s.copy(dienste = s.dienste - d)) } }
        item { Spacer(Modifier.height(16.dp)) }
    }

    val kalender = kalenderAuswahl
    if (kalender != null) {
        AlertDialog(
            onDismissRequest = { kalenderAuswahl = null },
            title = { Text("Kalender wählen") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    OutlinedTextField(
                        value = suchtext,
                        onValueChange = { suchtext = it },
                        label = { Text("Nur Titel mit (leer = alle)") },
                        singleLine = true,
                    )
                    if (kalender.isEmpty()) Text("Keine Kalender gefunden.")
                    kalender.forEach { k ->
                        Text(
                            "${k.name}  (${k.konto})",
                            Modifier.fillMaxWidth().clickable {
                                val neu = CalendarExport.readEvents(context, k.id, s.year, suchtext)
                                onChange(s.copy(dienste = Dienste.zusammenfuehren(s.dienste, neu)))
                                Toast.makeText(context, "${neu.size} Termine aus ${k.name} übernommen.", Toast.LENGTH_LONG).show()
                                kalenderAuswahl = null
                            }.padding(vertical = 10.dp),
                        )
                    }
                }
            },
            confirmButton = { TextButton(onClick = { kalenderAuswahl = null }) { Text("Abbrechen") } },
        )
    }
}

@Composable
private fun DienstKarte(d: Termin, s: AppSettings, arbeitsende: LocalTime, onEntfernen: () -> Unit) {
    val brauchtUrlaub = d.tage().days().any {
        it.dayOfWeek in s.arbeitstage && d.brauchtUrlaubAm(it, arbeitsende)
    }
    val farbe = if (brauchtUrlaub) MaterialTheme.colorScheme.tertiaryContainer else MaterialTheme.colorScheme.surfaceVariant
    Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = farbe)) {
        Column(Modifier.padding(12.dp)) {
            Text(d.titel, fontWeight = FontWeight.Bold)
            val zeit = if (d.ganztags) "ganztägig" else "${d.beginn.format(ZEIT)}–${d.ende.format(ZEIT)}"
            Text("${d.beginn.format(TAG)}, $zeit" + if (d.ort.isNotBlank()) ", ${d.ort}" else "")
            if (brauchtUrlaub) Text("Liegt in deiner Arbeitszeit", style = MaterialTheme.typography.bodySmall)
            TextButton(onClick = onEntfernen) { Text("Entfernen") }
        }
    }
}
