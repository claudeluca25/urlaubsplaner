# Urlaubsplaner (Android)

Plant deinen Tarifurlaub automatisch: Brückentage, Feiertage deines Bundeslands, ein Haupturlaub am Stück,
deine Wunschzeiträume und Sperrzeiten. Das Ergebnis landet in einem Kalender, den TimeTree anzeigen kann.

## So kommt der Plan in TimeTree

TimeTree hat seine öffentliche API Ende 2023 eingestellt und kann weder ICS-Dateien noch ICS-Abos direkt einbinden.
TimeTree kann aber **Kalender anzeigen, die auf dem Handy liegen** (Android-Gerätekalender und alles, was damit
synchronisiert ist, z. B. Google Kalender). Darauf baut die App auf:

1. In der App auf **„In Kalender (TimeTree)“** tippen und den Kalenderzugriff erlauben.
   Die App legt auf dem Handy den Kalender **„Urlaubsplaner“** an und trägt den Plan dort ein.
2. In TimeTree: **Einstellungen → Andere Kalender** (bzw. „Kalender des Geräts“) → **„Urlaubsplaner“ einschalten**.
3. Der Plan erscheint im TimeTree-**Startkalender** und aktualisiert sich, sobald du in der App neu einträgst.

Grenzen (von TimeTree vorgegeben): Andere Kalender erscheinen nur im eigenen Startkalender, nicht in geteilten
Kalendern, und nicht in der Web-Version. Wer den Urlaub in einem geteilten TimeTree-Kalender braucht, muss die
Termine dort einzeln übernehmen (in TimeTree: Termin öffnen → in Kalender kopieren).

Zweiter Weg: **„ICS teilen“** erzeugt eine `.ics`-Datei, die du z. B. in Google Kalender importieren kannst.
Ist Google Kalender auf dem Handy synchronisiert, zeigt TimeTree ihn ebenfalls unter „Andere Kalender“ an.

## DRK-/BRK-Dienste aus dem drkserver

Der drkserver hat keine offene Schnittstelle. Es gibt zwei Wege, die Dienste in die App zu holen:

1. **ICS-Export (drkserver Web):** In der Ereignisliste den ICS-Export herunterladen. Die Datei in der App unter
   **Dienste → ICS-Datei öffnen** laden, oder auf dem Handy direkt **Teilen → Urlaubsplaner** bzw. **Öffnen mit → Urlaubsplaner**.
2. **drkserver-App:** Sie lädt Ereignisse in den Handy-Kalender (z. B. Google Kalender). In der App unter
   **Dienste → Aus Handy-Kalender** diesen Kalender wählen, optional nur Titel mit z. B. „Dienst“.

Ein erneuter Import ersetzt Dienste mit gleicher Kennung, es entstehen keine Doppelten.

Bei der Urlaubsplanung (einstellbar): Dienste an Arbeitstagen, die vor Arbeitsende (Standard 16 Uhr) beginnen,
werden als Wunsch behandelt, der Plan legt also Urlaub darauf. Alternativ „dort keinen Urlaub“ oder „ignorieren“.

Für TimeTree: **Dienste in Kalender (TimeTree)** legt einen eigenen Gerätekalender **„DRK-Dienste“** (rot) an.
In TimeTree unter „Andere Kalender“ einschalten. Das ersetzt das Kopieren und Kategorisieren von Hand,
gilt aber wie beim Urlaub nur für den eigenen Startkalender.

## Wie der Algorithmus plant

Datei: `core/src/main/kotlin/de/urlaubsplaner/core/Planner.kt`

- Jeder zusammenhängende Lauf von Urlaubstagen erzeugt einen freien Zeitraum vom letzten Arbeitstag davor bis zum
  nächsten Arbeitstag danach. Wochenenden und Feiertage hängen sich so automatisch an.
- Bewertung eines Laufs: freie Tage am Stück, plus ein Bonus je Urlaubstag in einem Wunschzeitraum.
- Eine dynamische Programmierung über alle Arbeitstage des Jahres und das Urlaubsbudget sucht die beste Kombination.
  Sie ist exakt (kein Raten), braucht auf dem Handy unter einer Sekunde und beachtet:
  - **Fest gebuchten Urlaub** (wird vom Budget abgezogen),
  - **Sperrzeiten** (dort nie Urlaub),
  - **Haupturlaub**: mindestens ein Block mit z. B. 14 freien Tagen am Stück,
  - **Mindestlänge** je Block (Standard 4 freie Tage, also keine einzelnen Urlaubstage mitten in der Woche),
  - **Verteilung**: ein kleiner Bonus für Abstand zwischen den Blöcken, damit nicht alles in einem Monat landet.

Beispiel NRW 2027, 30 Tage: Osterbrücke, Brückentag nach Himmelfahrt,
zwei Wochen um Pfingsten/Fronleichnam (8 Tage → 16 frei), Allerheiligen-Brücke, verteilte lange Wochenenden.

## Annahmen (bitte prüfen, alles in der App änderbar)

| Einstellung | Startwert |
| --- | --- |
| Urlaubstage | 30 |
| Bundesland | Nordrhein-Westfalen |
| Arbeitstage | Montag bis Freitag (kein Schichtmodell) |
| 24.12. und 31.12. | Arbeitstage (Schalter, falls im Tarif frei) |
| Haupturlaub | mindestens 14 Tage am Stück |
| Planungsjahr | ab Oktober das Folgejahr |

Nicht berücksichtigt: Feiertage einzelner Gemeinden (Mariä Himmelfahrt in Teilen Bayerns, Augsburger Friedensfest),
Schulferien, halbe Urlaubstage, Schichtpläne mit wechselnden Arbeitstagen.

## Updates

Bei jedem Push auf `main` baut GitHub eine neue APK und legt sie im Release
[aktuell](https://github.com/claudeluca25/urlaubsplaner/releases/tag/aktuell) ab. Die App fragt beim Start dort nach
und bietet neuere Versionen zum Installieren an (manuell: **Mehr → Nach Updates suchen**). Beim ersten Update fragt
Android einmal, ob der Urlaubsplaner Apps installieren darf.

Alle APKs werden mit demselben Testschlüssel (`app/debug.keystore`) signiert, sonst würde Android Updates ablehnen.
Die Versionsnummer ist die Build-Nummer auf GitHub.

## Bauen

- **Android Studio** (empfohlen): Ordner öffnen, Android Studio legt `local.properties` an, dann „Run“.
- **GitHub**: Repository anlegen und pushen, der Workflow `.github/workflows/build.yml` baut eine Debug-APK
  zum Herunterladen.
- Nur Algorithmus testen (ohne Android SDK): `./gradlew :core:test`

Aufbau:

```
core/   reines Kotlin: Feiertage, Planer, ICS-Export, Tests
app/    Android-App (Jetpack Compose): Eingaben, Planansicht, Kalender-Export
```
