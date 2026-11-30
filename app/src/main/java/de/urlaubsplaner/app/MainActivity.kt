package de.urlaubsplaner.app

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.CalendarContract
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.DateRangePicker
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.rememberDateRangePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.core.content.IntentCompat
import de.urlaubsplaner.core.Bundesland
import de.urlaubsplaner.core.Dienste
import de.urlaubsplaner.core.Termin
import de.urlaubsplaner.core.IcsExport
import de.urlaubsplaner.core.Plan
import de.urlaubsplaner.core.Planner
import de.urlaubsplaner.core.UrlaubsBlock
import de.urlaubsplaner.core.Zeitraum
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.DayOfWeek
import java.time.Instant
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.format.TextStyle
import java.util.Locale

/** Was von außen an die App geschickt wurde. */
sealed interface Eingang {
    /** ICS-Datei über "Öffnen mit" oder "Teilen", oder ein webcal-Link. */
    data class Datei(val uri: Uri) : Eingang

    /** Einzelner Termin, z. B. wenn die drkserver-App "In Kalender eintragen" auslöst. */
    data class EinzelTermin(val termin: Termin) : Eingang
}

class MainActivity : ComponentActivity() {
    private val eingang = mutableStateOf<Eingang?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        if (savedInstanceState == null) eingang.value = eingangAus(intent)
        setContent {
            MaterialTheme {
                App(eingang.value) { eingang.value = null }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        eingang.value = eingangAus(intent)
    }

    private fun eingangAus(intent: Intent?): Eingang? = when (intent?.action) {
        Intent.ACTION_VIEW -> intent.data?.let { Eingang.Datei(it) }
        Intent.ACTION_SEND -> IntentCompat.getParcelableExtra(intent, Intent.EXTRA_STREAM, Uri::class.java)
            ?.let { Eingang.Datei(it) }
        Intent.ACTION_INSERT, Intent.ACTION_EDIT -> terminAusKalenderIntent(intent)?.let { Eingang.EinzelTermin(it) }
        else -> null
    }

    /**
     * Apps wie drkserver tragen Termine mit einem Kalender-Intent ein
     * (Titel, Beginn, Ende als Extras). Die App bietet sich dafür als Ziel an.
     */
    private fun terminAusKalenderIntent(intent: Intent): Termin? {
        val beginnMs = intent.getLongExtra(CalendarContract.EXTRA_EVENT_BEGIN_TIME, -1L)
        if (beginnMs < 0) return null
        val endeMs = intent.getLongExtra(CalendarContract.EXTRA_EVENT_END_TIME, beginnMs + 3_600_000L)
        val ganztags = intent.getBooleanExtra(CalendarContract.EXTRA_EVENT_ALL_DAY, false)
        val zone = if (ganztags) ZoneOffset.UTC else ZoneId.systemDefault()
        val beginn = Instant.ofEpochMilli(beginnMs).atZone(zone).toLocalDateTime()
        var ende = Instant.ofEpochMilli(endeMs).atZone(zone).toLocalDateTime()
        if (ganztags && ende.toLocalDate() == beginn.toLocalDate()) ende = beginn.toLocalDate().plusDays(1).atStartOfDay()
        val titel = intent.getStringExtra(CalendarContract.Events.TITLE).orEmpty().ifBlank { "Dienst" }
        return Termin(
            uid = "intent-$beginnMs-${titel.hashCode()}",
            titel = titel,
            beginn = beginn,
            ende = if (ende.isBefore(beginn)) beginn else ende,
            ganztags = ganztags,
            ort = intent.getStringExtra(CalendarContract.Events.EVENT_LOCATION).orEmpty(),
            beschreibung = intent.getStringExtra(CalendarContract.Events.DESCRIPTION).orEmpty(),
        )
    }
}

private val DE = Locale.GERMANY
private fun fmt(z: Zeitraum) =
    if (z.start == z.end) z.start.format(IcsExport.DATE_DE)
    else "${z.start.format(IcsExport.DATE_DE)} – ${z.end.format(IcsExport.DATE_DE)}"

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun App(eingang: Eingang?, eingangErledigt: () -> Unit) {
    val context = LocalContext.current
    var settings by remember { mutableStateOf(SettingsStore.load(context)) }
    var tab by remember { mutableIntStateOf(0) }
    var plan by remember { mutableStateOf<Plan?>(null) }

    fun update(s: AppSettings) {
        settings = s
        SettingsStore.save(context, s)
    }

    LaunchedEffect(eingang) {
        if (eingang != null) {
            val msg = when (eingang) {
                is Eingang.Datei -> importiereIcs(context, eingang.uri, settings, ::update)
                is Eingang.EinzelTermin -> {
                    update(settings.copy(dienste = Dienste.zusammenfuehren(settings.dienste, listOf(eingang.termin))))
                    "Dienst \"${eingang.termin.titel}\" übernommen."
                }
            }
            Toast.makeText(context, msg, Toast.LENGTH_LONG).show()
            tab = 1
            eingangErledigt()
        }
    }

    // Update-Suche: beim Start still, auf Knopfdruck mit Rückmeldung.
    var neuesUpdate by remember { mutableStateOf<Updater.Update?>(null) }
    val scope = rememberCoroutineScope()
    fun sucheUpdate(still: Boolean) {
        scope.launch {
            val ergebnis = runCatching { Updater.suche(context) }
            ergebnis.getOrNull()?.let { neuesUpdate = it }
            if (!still && ergebnis.getOrNull() == null) {
                val msg = ergebnis.exceptionOrNull()?.let { "Update-Suche fehlgeschlagen: ${it.message}" }
                    ?: "Du hast die neueste Version."
                Toast.makeText(context, msg, Toast.LENGTH_LONG).show()
            }
        }
    }
    LaunchedEffect(Unit) { sucheUpdate(still = true) }

    val u = neuesUpdate
    if (u != null) {
        AlertDialog(
            onDismissRequest = { neuesUpdate = null },
            title = { Text("Update verfügbar") },
            text = { Text("Version 0.1.${u.versionCode} ist da. Jetzt herunterladen und installieren?") },
            confirmButton = {
                TextButton(onClick = {
                    neuesUpdate = null
                    if (!Updater.darfInstallieren(context)) {
                        Toast.makeText(
                            context,
                            "Bitte \"Apps aus dieser Quelle zulassen\" einschalten und dann erneut nach Updates suchen.",
                            Toast.LENGTH_LONG,
                        ).show()
                        Updater.oeffneInstallErlaubnis(context)
                    } else {
                        Toast.makeText(context, "Update wird geladen …", Toast.LENGTH_SHORT).show()
                        scope.launch {
                            runCatching { Updater.ladeUndInstalliere(context, u) }.onFailure {
                                Toast.makeText(context, "Update fehlgeschlagen: ${it.message}", Toast.LENGTH_LONG).show()
                            }
                        }
                    }
                }) { Text("Installieren") }
            },
            dismissButton = { TextButton(onClick = { neuesUpdate = null }) { Text("Später") } },
        )
    }

    LaunchedEffect(settings) {
        plan = null
        plan = withContext(Dispatchers.Default) { Planner.plan(settings.toPlannerInput()) }
    }

    Scaffold(
        topBar = { TopAppBar(title = { Text("Urlaubsplaner ${settings.year}") }) },
    ) { padding ->
        Column(Modifier.padding(padding).fillMaxSize()) {
            TabRow(selectedTabIndex = tab) {
                listOf("Plan", "Dienste", "Wünsche", "Mehr").forEachIndexed { i, t ->
                    Tab(selected = tab == i, onClick = { tab = i }, text = { Text(t) })
                }
            }
            when (tab) {
                0 -> PlanScreen(plan)
                1 -> DiensteScreen(settings, ::update)
                2 -> WuenscheScreen(settings, ::update)
                else -> SettingsScreen(settings, ::update) { sucheUpdate(still = false) }
            }
        }
    }
}

// ---------------------------------------------------------------- Plan

@Composable
fun PlanScreen(plan: Plan?) {
    val context = LocalContext.current
    val mitRecht = rememberMitKalenderrecht()
    if (plan == null) {
        Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
            CircularProgressIndicator()
        }
        return
    }

    fun schreibeKalender() {
        val n = runCatching { CalendarExport.writeToDeviceCalendar(context, plan) }
        val msg = n.fold(
            { "$it Termine im Kalender \"Urlaubsplaner\" gespeichert. In TimeTree unter Andere Kalender einblenden." },
            { "Fehler: ${it.message}" },
        )
        Toast.makeText(context, msg, Toast.LENGTH_LONG).show()
    }

    LazyColumn(Modifier.fillMaxSize().padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        item {
            Spacer(Modifier.height(8.dp))
            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(16.dp)) {
                    Text("${plan.verplant} von ${plan.input.urlaubstage} Urlaubstagen verplant", fontWeight = FontWeight.Bold)
                    Text("${plan.freieTage} freie Tage am Stück in ${plan.bloecke.size} Blöcken")
                    if (plan.verplant > 0) {
                        Text("Im Schnitt %.1f freie Tage je Urlaubstag".format(DE, plan.freieTage.toDouble() / plan.verplant))
                    }
                }
            }
        }
        items(plan.hinweise) { h ->
            Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer)) {
                Text(h, Modifier.padding(12.dp))
            }
        }
        item {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = { mitRecht { schreibeKalender() } }) { Text("In Kalender (TimeTree)") }
                OutlinedButton(onClick = { CalendarExport.shareIcs(context, plan) }) { Text("ICS teilen") }
            }
        }
        items(plan.bloecke) { BlockCard(it) }
        item {
            Text(
                "So kommt der Plan in TimeTree: \"In Kalender\" legt auf dem Handy den Kalender \"Urlaubsplaner\" an. " +
                    "In TimeTree unter Einstellungen > Andere Kalender den Kalender \"Urlaubsplaner\" einschalten. " +
                    "Er erscheint dann im Startkalender und aktualisiert sich bei jedem neuen Eintragen.",
                style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.padding(vertical = 16.dp),
            )
        }
    }
}

@Composable
fun BlockCard(b: UrlaubsBlock) {
    val farbe = when {
        b.fest -> MaterialTheme.colorScheme.secondaryContainer
        b.imWunsch -> MaterialTheme.colorScheme.tertiaryContainer
        else -> MaterialTheme.colorScheme.surfaceVariant
    }
    Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = farbe)) {
        Column(Modifier.padding(12.dp)) {
            val art = when {
                b.fest -> "Fest gebucht"
                b.imWunsch -> "Wunsch"
                else -> "Vorschlag"
            }
            Text("$art: ${fmt(b.urlaub)}", fontWeight = FontWeight.Bold)
            Text("${b.urlaubstage} Urlaubstage → ${b.freieTage} Tage frei (${fmt(b.frei)})")
            if (b.feiertage.isNotEmpty()) Text("Feiertage: ${b.feiertage.joinToString()}", style = MaterialTheme.typography.bodySmall)
        }
    }
}

// ---------------------------------------------------------------- Wünsche

private enum class Liste(val titel: String, val hilfe: String) {
    FEST("Fest gebuchter Urlaub", "Schon genehmigt. Wird vom Budget abgezogen."),
    WUNSCH("Wunschzeiträume", "Hier bevorzugt der Plan Urlaub, z. B. Sommerurlaub oder Schulferien."),
    SPERRE("Sperrzeiten", "Hier wird nie Urlaub geplant, z. B. Urlaubssperre oder Projekttermine."),
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun WuenscheScreen(s: AppSettings, onChange: (AppSettings) -> Unit) {
    var dialogFuer by remember { mutableStateOf<Liste?>(null) }

    fun liste(l: Liste) = when (l) {
        Liste.FEST -> s.festUrlaub
        Liste.WUNSCH -> s.wuensche
        Liste.SPERRE -> s.sperrzeiten
    }
    fun setze(l: Liste, neu: List<Zeitraum>) = onChange(
        when (l) {
            Liste.FEST -> s.copy(festUrlaub = neu)
            Liste.WUNSCH -> s.copy(wuensche = neu)
            Liste.SPERRE -> s.copy(sperrzeiten = neu)
        },
    )

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp)) {
        for (l in Liste.entries) {
            Text(l.titel, style = MaterialTheme.typography.titleMedium)
            Text(l.hilfe, style = MaterialTheme.typography.bodySmall)
            for (z in liste(l)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(fmt(z), Modifier.weight(1f))
                    TextButton(onClick = { setze(l, liste(l) - z) }) { Text("Entfernen") }
                }
            }
            OutlinedButton(onClick = { dialogFuer = l }) { Text("Zeitraum hinzufügen") }
            HorizontalDivider(Modifier.padding(vertical = 12.dp))
        }
        Text("Wunsch-Gewicht: %.1f".format(DE, s.wunschGewicht))
        Text(
            "Je höher, desto eher landen Urlaubstage in deinen Wunschzeiträumen statt an Brückentagen.",
            style = MaterialTheme.typography.bodySmall,
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = { onChange(s.copy(wunschGewicht = (s.wunschGewicht - 1).coerceAtLeast(0.0))) }) { Text("−") }
            OutlinedButton(onClick = { onChange(s.copy(wunschGewicht = s.wunschGewicht + 1)) }) { Text("+") }
        }
    }

    val l = dialogFuer
    if (l != null) {
        val state = rememberDateRangePickerState()
        DatePickerDialog(
            onDismissRequest = { dialogFuer = null },
            confirmButton = {
                TextButton(onClick = {
                    val start = state.selectedStartDateMillis
                    val end = state.selectedEndDateMillis ?: start
                    if (start != null && end != null) {
                        val von = Instant.ofEpochMilli(start).atZone(ZoneOffset.UTC).toLocalDate()
                        val bis = Instant.ofEpochMilli(end).atZone(ZoneOffset.UTC).toLocalDate()
                        setze(l, liste(l) + Zeitraum(von, bis, l.titel))
                    }
                    dialogFuer = null
                }) { Text("Übernehmen") }
            },
            dismissButton = { TextButton(onClick = { dialogFuer = null }) { Text("Abbrechen") } },
        ) {
            DateRangePicker(state = state, modifier = Modifier.weight(1f))
        }
    }
}

// ---------------------------------------------------------------- Einstellungen

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SettingsScreen(s: AppSettings, onChange: (AppSettings) -> Unit, onUpdateSuchen: () -> Unit) {
    val context = LocalContext.current
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Jahr", Modifier.weight(1f))
            OutlinedButton(onClick = { onChange(s.copy(year = s.year - 1)) }) { Text("−") }
            Text("${s.year}", Modifier.padding(horizontal = 12.dp), fontWeight = FontWeight.Bold)
            OutlinedButton(onClick = { onChange(s.copy(year = s.year + 1)) }) { Text("+") }
        }

        var landOffen by remember { mutableStateOf(false) }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Bundesland", Modifier.weight(1f))
            Column {
                OutlinedButton(onClick = { landOffen = true }) { Text(s.land.anzeigename) }
                DropdownMenu(expanded = landOffen, onDismissRequest = { landOffen = false }) {
                    Bundesland.entries.forEach { b ->
                        DropdownMenuItem(text = { Text(b.anzeigename) }, onClick = {
                            onChange(s.copy(land = b))
                            landOffen = false
                        })
                    }
                }
            }
        }

        ZahlFeld("Urlaubstage im Jahr (inkl. Resturlaub)", s.urlaubstage, 0..60) { onChange(s.copy(urlaubstage = it)) }

        Text("Arbeitstage")
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            DayOfWeek.values().forEach { d ->
                val an = d in s.arbeitstage
                FilterChip(
                    selected = an,
                    onClick = { onChange(s.copy(arbeitstage = if (an) s.arbeitstage - d else s.arbeitstage + d)) },
                    label = { Text(d.getDisplayName(TextStyle.SHORT, DE)) },
                )
            }
        }

        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("24.12. und 31.12. sind frei", Modifier.weight(1f))
            Switch(checked = s.heiligabendSilvesterFrei, onCheckedChange = { onChange(s.copy(heiligabendSilvesterFrei = it)) })
        }

        ZahlFeld("Haupturlaub: mindestens so viele Tage am Stück (0 = aus)", s.haupturlaubTage, 0..42) {
            onChange(s.copy(haupturlaubTage = it))
        }
        ZahlFeld("Jeder Block mindestens so viele freie Tage", s.minFreiAmStueck, 1..14) {
            onChange(s.copy(minFreiAmStueck = it))
        }

        Text(
            "Noch nicht berücksichtigt: Feiertage, die nur in einzelnen Gemeinden gelten " +
                "(z. B. Mariä Himmelfahrt in Teilen Bayerns, Augsburger Friedensfest).",
            style = MaterialTheme.typography.bodySmall,
        )
        HorizontalDivider()
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Version ${Updater.installierterName(context)}", Modifier.weight(1f))
            OutlinedButton(onClick = onUpdateSuchen) { Text("Nach Updates suchen") }
        }
        Spacer(Modifier.width(1.dp))
    }
}

@Composable
private fun ZahlFeld(label: String, wert: Int, bereich: IntRange, onChange: (Int) -> Unit) {
    var text by remember(wert) { mutableStateOf(wert.toString()) }
    OutlinedTextField(
        value = text,
        onValueChange = { neu ->
            text = neu.filter { it.isDigit() }.take(3)
            text.toIntOrNull()?.takeIf { it in bereich }?.let(onChange)
        },
        label = { Text(label) },
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
        singleLine = true,
        modifier = Modifier.fillMaxWidth(),
    )
}
