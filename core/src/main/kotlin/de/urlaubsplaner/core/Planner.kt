package de.urlaubsplaner.core

import java.time.DayOfWeek
import java.time.LocalDate
import java.time.temporal.ChronoUnit
import kotlin.math.sqrt

/** Ein geschlossener Zeitraum [start, end], beide Tage inklusive. */
data class Zeitraum(val start: LocalDate, val end: LocalDate, val label: String = "") {
    init { require(!end.isBefore(start)) { "Ende liegt vor Beginn" } }
    operator fun contains(d: LocalDate) = !d.isBefore(start) && !d.isAfter(end)
    fun days(): Sequence<LocalDate> = generateSequence(start) { it.plusDays(1) }.takeWhile { !it.isAfter(end) }
}

data class PlannerInput(
    val year: Int,
    val land: Bundesland,
    /** Verfügbare Urlaubstage (Tarifurlaub plus Resturlaub), gezählt in Arbeitstagen. */
    val urlaubstage: Int,
    /** Wochentage, an denen normalerweise gearbeitet wird. */
    val arbeitstage: Set<DayOfWeek> = setOf(
        DayOfWeek.MONDAY, DayOfWeek.TUESDAY, DayOfWeek.WEDNESDAY, DayOfWeek.THURSDAY, DayOfWeek.FRIDAY,
    ),
    /** Bereits fest gebuchter Urlaub. Wird zuerst vom Budget abgezogen. */
    val festUrlaub: List<Zeitraum> = emptyList(),
    /** Wunschzeiträume: dort genommene Urlaubstage bekommen einen Bonus. */
    val wuensche: List<Zeitraum> = emptyList(),
    /** Sperrzeiten: dort wird kein Urlaub geplant. */
    val sperrzeiten: List<Zeitraum> = emptyList(),
    /** Tage, die laut Tarif oder Betrieb zusätzlich frei sind (z. B. 24.12. und 31.12.). */
    val zusaetzlichFrei: Set<LocalDate> = emptySet(),
    /** Bonus je Urlaubstag in einem Wunschzeitraum, in "freien Tagen" gemessen. */
    val wunschGewicht: Double = 3.0,
    /** Ein Urlaubsblock muss mindestens so viele freie Tage am Stück ergeben. */
    val minFreiAmStueck: Int = 4,
    /**
     * Mindestens ein Block soll so viele freie Tage am Stück ergeben (Haupturlaub).
     * 0 schaltet die Bedingung ab.
     */
    val haupturlaubTage: Int = 14,
    /** Höchstens so viele Urlaubstage in einem Block. */
    val maxBlockTage: Int = 15,
    /**
     * Gewicht für gleichmäßige Verteilung übers Jahr. Bonus je Lücke zwischen zwei Blöcken
     * = verteilGewicht * Wurzel(Abstand in Tagen, höchstens 90). 0 schaltet es ab.
     */
    val verteilGewicht: Double = 0.05,
)

data class UrlaubsBlock(
    /** Erster und letzter Urlaubstag (Tage, die vom Konto abgehen, liegen dazwischen). */
    val urlaub: Zeitraum,
    val urlaubstage: Int,
    /** Gesamter freier Zeitraum inklusive Wochenenden und Feiertagen. */
    val frei: Zeitraum,
    val feiertage: List<String>,
    val fest: Boolean,
    val imWunsch: Boolean,
) {
    val freieTage: Int get() = (ChronoUnit.DAYS.between(frei.start, frei.end) + 1).toInt()
    val effizienz: Double get() = if (urlaubstage == 0) 0.0 else freieTage.toDouble() / urlaubstage
}

data class Plan(
    val input: PlannerInput,
    val bloecke: List<UrlaubsBlock>,
    val feiertage: Map<LocalDate, String>,
    val hinweise: List<String>,
) {
    val verplant: Int get() = bloecke.sumOf { it.urlaubstage }
    val rest: Int get() = input.urlaubstage - verplant
    val freieTage: Int get() = bloecke.sumOf { it.freieTage }
}

/**
 * Plant den Urlaub so, dass möglichst viele freie Tage am Stück entstehen.
 *
 * Idee: Jeder zusammenhängende Lauf von Arbeitstagen, der als Urlaub genommen wird,
 * erzeugt einen freien Zeitraum vom letzten Arbeitstag davor bis zum nächsten Arbeitstag
 * danach (Wochenenden und Feiertage hängen sich also automatisch an). Eine dynamische
 * Programmierung über die Arbeitstage des Jahres und das Urlaubsbudget wählt die beste
 * Kombination solcher Läufe (ähnlich einem Rucksackproblem auf Intervallen).
 *
 * Wert eines Laufs = Länge des freien Zeitraums (ohne bereits fest gebuchte Tage)
 *                  + wunschGewicht je Urlaubstag in einem Wunschzeitraum.
 */
object Planner {
    private const val ABSTAND_MAX = 90

    fun plan(input: PlannerInput): Plan {
        val year = input.year
        val hinweise = mutableListOf<String>()

        // Feiertage über die Jahresgrenze hinweg, damit z. B. Silvester/Neujahr richtig zählen.
        val feiertage = (year - 1..year + 1)
            .flatMap { Holidays.forYear(it, input.land).entries }
            .associate { it.key to it.value }

        val rangeStart = LocalDate.of(year - 1, 12, 1)
        val rangeEnd = LocalDate.of(year + 1, 1, 31)
        val yearStart = LocalDate.of(year, 1, 1)
        val yearEnd = LocalDate.of(year, 12, 31)

        val festTage = input.festUrlaub.flatMap { it.days().toList() }.toSet()

        fun istRegulaererArbeitstag(d: LocalDate) =
            d.dayOfWeek in input.arbeitstage && d !in feiertage && d !in input.zusaetzlichFrei

        // Fester Urlaub verbraucht Budget (nur Arbeitstage im Planungsjahr).
        val festVerbrauch = festTage.count { it.year == year && istRegulaererArbeitstag(it) }
        var budget = input.urlaubstage - festVerbrauch
        if (budget < 0) {
            hinweise += "Der fest gebuchte Urlaub braucht $festVerbrauch Tage, mehr als verfügbar."
            budget = 0
        }

        // Fester Urlaub als eigene Blöcke anzeigen (mit angrenzenden freien Tagen).
        val festBloecke = mutableListOf<UrlaubsBlock>()
        for (f in input.festUrlaub) {
            var von = f.start
            while (!istRegulaererArbeitstag(von.minusDays(1)) || von.minusDays(1) in festTage) {
                von = von.minusDays(1)
                if (von.isBefore(rangeStart)) break
            }
            var bis = f.end
            while (!istRegulaererArbeitstag(bis.plusDays(1)) || bis.plusDays(1) in festTage) {
                bis = bis.plusDays(1)
                if (bis.isAfter(rangeEnd)) break
            }
            festBloecke += UrlaubsBlock(
                urlaub = f,
                urlaubstage = f.days().count { it.year == year && istRegulaererArbeitstag(it) },
                frei = Zeitraum(von, bis),
                feiertage = feiertage.filterKeys { !it.isBefore(von) && !it.isAfter(bis) }.values.toList(),
                fest = true,
                imWunsch = false,
            )
        }

        // Alle Arbeitstage im erweiterten Bereich, auf denen tatsächlich gearbeitet würde.
        val arbeitstage = generateSequence(rangeStart) { it.plusDays(1) }
            .takeWhile { !it.isAfter(rangeEnd) }
            .filter { istRegulaererArbeitstag(it) && it !in festTage }
            .toList()
        val n = arbeitstage.size

        val waehlbar = BooleanArray(n) { i ->
            val d = arbeitstage[i]
            !d.isBefore(yearStart) && !d.isAfter(yearEnd) && input.sperrzeiten.none { d in it }
        }
        val imWunsch = BooleanArray(n) { i -> input.wuensche.any { arbeitstage[i] in it } }

        // Freier Zeitraum, wenn die Arbeitstage i..j genommen werden.
        fun freiVon(i: Int): LocalDate = if (i == 0) rangeStart else arbeitstage[i - 1].plusDays(1)
        fun freiBis(j: Int): LocalDate = if (j == n - 1) rangeEnd else arbeitstage[j + 1].minusDays(1)
        fun spanLaenge(i: Int, j: Int) = ChronoUnit.DAYS.between(freiVon(i), freiBis(j)).toInt() + 1

        // Wert aller möglichen Läufe vorab berechnen: wert[k][len - 1], NaN = nicht erlaubt.
        val maxLen = maxOf(1, input.maxBlockTage)
        val wert = Array(n) { DoubleArray(maxLen) { Double.NaN } }
        for (k in 0 until n) {
            if (!waehlbar[k]) continue
            var wunschTage = 0
            var j = k
            while (j < n && waehlbar[j] && j - k < maxLen) {
                if (imWunsch[j]) wunschTage++
                val von = freiVon(k)
                val bis = freiBis(j)
                val laenge = spanLaenge(k, j)
                if (laenge >= input.minFreiAmStueck) {
                    val festImZeitraum = festTage.count { !it.isBefore(von) && !it.isAfter(bis) }
                    wert[k][j - k] = (laenge - festImZeitraum) + input.wunschGewicht * wunschTage
                }
                j++
            }
        }

        // Kleiner Bonus für Abstand zwischen zwei Blöcken, damit der Urlaub übers Jahr verteilt wird.
        fun abstandsBonus(endeJ: Int, startK: Int): Double {
            val tage = ChronoUnit.DAYS.between(arbeitstage[endeJ], arbeitstage[startK]).toInt()
            return input.verteilGewicht * sqrt(minOf(tage, ABSTAND_MAX).toDouble())
        }

        // Haupturlaub: ist er schon durch festen Urlaub abgedeckt?
        val brauchtHaupt = input.haupturlaubTage > 0 && festBloecke.none { it.freieTage >= input.haupturlaubTage }
        fun hNach(h: Int, k: Int, j: Int) = if (h == 1 && spanLaenge(k, j) >= input.haupturlaubTage) 0 else h

        // Dynamische Programmierung (h = 1: Haupturlaub fehlt noch):
        //   start[h][k][b] = bester Wert, wenn der nächste Block genau bei Arbeitstag k beginnt
        //   weiter[h][j][b] = bester Wert nach einem Block, der bei Arbeitstag j endet
        //   suf[h][k][b]    = max start[h][k'][b] für k' >= k (für weit entfernte Folgeblöcke)
        val B = budget
        val NEG = Double.NEGATIVE_INFINITY
        fun grid(v: Double) = Array(2) { Array(n + 2) { DoubleArray(B + 1) { v } } }
        fun igrid() = Array(2) { Array(n + 2) { IntArray(B + 1) { -1 } } }
        val start = grid(NEG)
        val startJ = igrid()
        val weiter = grid(NEG)
        val weiterK = igrid()
        val suf = grid(NEG)
        val sufK = igrid()

        for (k in n - 1 downTo 0) {
            for (h in 0..1) for (b in 0..B) {
                // weiter: nach Block mit Ende k
                var best = if (h == 0) 0.0 else NEG
                var bestK = -1
                var k2 = k + 2
                while (k2 < n && ChronoUnit.DAYS.between(arbeitstage[k], arbeitstage[k2]) < ABSTAND_MAX) {
                    val s = start[h][k2][b]
                    if (s != NEG) {
                        val c = s + abstandsBonus(k, k2)
                        if (c > best + 1e-9) { best = c; bestK = k2 }
                    }
                    k2++
                }
                if (k2 < n && suf[h][k2][b] != NEG) {
                    val c = suf[h][k2][b] + input.verteilGewicht * sqrt(ABSTAND_MAX.toDouble())
                    if (c > best + 1e-9) { best = c; bestK = sufK[h][k2][b] }
                }
                weiter[h][k][b] = best
                weiterK[h][k][b] = bestK
            }
            for (h in 0..1) for (b in 0..B) {
                var best = NEG
                var bestJ = -1
                var j = k
                while (j < n && j - k < maxLen && j - k + 1 <= b) {
                    val w = wert[k][j - k]
                    if (w.isNaN()) { if (!waehlbar[j]) break; j++; continue }
                    val rest = weiter[hNach(h, k, j)][j][b - (j - k + 1)]
                    if (rest != NEG && w + rest > best + 1e-9) { best = w + rest; bestJ = j }
                    j++
                }
                start[h][k][b] = best
                startJ[h][k][b] = bestJ
                val nachfolger = suf[h][k + 1][b]
                if (best != NEG && best >= nachfolger - 1e-9) {
                    suf[h][k][b] = best; sufK[h][k][b] = k
                } else {
                    suf[h][k][b] = nachfolger; sufK[h][k][b] = sufK[h][k + 1][b]
                }
            }
        }

        var h = if (brauchtHaupt) 1 else 0
        if (h == 1 && suf[1][0][B] == NEG) {
            hinweise += "Ein Haupturlaub mit ${input.haupturlaubTage} freien Tagen am Stück passt nicht ins Budget " +
                "oder die Sperrzeiten. Der Plan verzichtet darauf."
            h = 0
        }

        val bloecke = mutableListOf<UrlaubsBlock>()
        bloecke += festBloecke
        var b = B
        var k = if (h == 0 && suf[0][0][B] <= 0.0) -1 else sufK[h][0][B]
        while (k >= 0) {
            val j = startJ[h][k][b]
            if (j < 0) break
            val von = freiVon(k)
            val bis = freiBis(j)
            bloecke += UrlaubsBlock(
                urlaub = Zeitraum(arbeitstage[k], arbeitstage[j]),
                urlaubstage = j - k + 1,
                frei = Zeitraum(von, bis),
                feiertage = feiertage.filterKeys { !it.isBefore(von) && !it.isAfter(bis) }.values.toList(),
                fest = false,
                imWunsch = (k..j).any { imWunsch[it] },
            )
            h = hNach(h, k, j)
            b -= j - k + 1
            k = weiterK[h][j][b]
        }

        for (w in input.wuensche) {
            // Wünsche ohne Arbeitstag (z. B. ein Dienst am Wochenende) brauchen keinen Urlaub.
            if (w.days().none { it.year == year && istRegulaererArbeitstag(it) && it !in festTage }) continue
            val getroffen = bloecke.any { !it.urlaub.end.isBefore(w.start) && !it.urlaub.start.isAfter(w.end) }
            if (!getroffen) {
                hinweise += "Wunsch ${w.label.ifBlank { "${w.start}–${w.end}" }} wurde nicht berücksichtigt. " +
                    "Erhöhe das Wunsch-Gewicht oder trage ihn als festen Urlaub ein."
            }
        }

        return Plan(input, bloecke.sortedBy { it.urlaub.start }, feiertage.filterKeys { it.year == year }, hinweise)
    }
}
