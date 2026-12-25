package com.headqlink.link

import android.app.Activity
import android.app.Application
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import com.andrerinas.openheadunit.R
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.ConscryptMode
import java.util.Calendar
import java.util.Locale

/** Handy-App: „Fahrten" mit den drei Reitern und Unterseiten, „Route" mit Planen und Karte. Alle Daten erfunden. */
@RunWith(RobolectricTestRunner::class)
@ConscryptMode(ConscryptMode.Mode.OFF)
@Config(sdk = [35], application = Application::class, qualifiers = "de-rCH-w411dp-h891dp-port-xxhdpi")
class PhoneTripsRouteTest {
    private val app: Application = RuntimeEnvironment.getApplication()

    @Before
    fun setUp() {
        Locale.setDefault(Locale.forLanguageTag("de-CH"))
        Str.init(app)
        L.init(app)
    }

    private fun activity(): Activity = Robolectric.buildActivity(Activity::class.java).setup().get().apply {
        setTheme(R.style.Theme_HeadQLink)
    }

    private fun texts(v: View): List<String> = when {
        v.visibility != View.VISIBLE -> emptyList()
        v is TextView -> listOf(v.text.toString())
        v is ViewGroup -> (0 until v.childCount).flatMap { texts(v.getChildAt(it)) }
        else -> emptyList()
    }

    private fun tap(v: View, text: String): Boolean {
        if (v.visibility != View.VISIBLE) return false
        if (v is ViewGroup) for (i in 0 until v.childCount) if (tap(v.getChildAt(i), text)) return true
        if (texts(v).none { it == text } || !v.hasOnClickListeners()) return false
        return v.performClick()
    }

    // ------------------------------------------------------------------ Fahrten

    private fun insights(d: PhoneInsights.Data): PhoneInsights = PhoneInsights(activity()).also {
        PhoneInsights::class.java.getDeclaredMethod("build", PhoneInsights.Data::class.java).apply { isAccessible = true }.invoke(it, d)
    }

    @Test
    fun theLastTripIsTheFirstOneLongEnough() {
        val short = TripLog.Trip().apply { km = 1.2 }
        val long = TripLog.Trip().apply { km = 14.0 }
        assertEquals(long, PhoneInsights.last(listOf(short, long, TripLog.Trip().apply { km = 40.0 })))
        assertNull(PhoneInsights.last(listOf(short)))
    }

    @Test
    fun theHeadlineSaysTheDayAndTheDifference() {
        val c = Calendar.getInstance()
        c.set(2026, Calendar.OCTOBER, 5, 18, 0, 0)
        val start = c.timeInMillis
        val next = start + 86_400_000L
        assertEquals("Am Montag 9 % mehr verbraucht als sonst", PhoneInsights.headline(start, next, 21.0, 19.27))
        assertEquals("Am Montag 10 % weniger verbraucht als sonst", PhoneInsights.headline(start, next, 18.0, 20.0))
        assertEquals("Am Montag etwa gleich viel verbraucht wie sonst", PhoneInsights.headline(start, next, 20.1, 20.0))
        // Ohne Vergleich nur der Tag; nach einer Woche das Datum.
        assertEquals("Montag", PhoneInsights.headline(start, next, 20.0, Double.NaN))
        assertEquals("Am 5. Oktober 10 % weniger verbraucht als sonst", PhoneInsights.headline(start, start + 7 * 86_400_000L, 18.0, 20.0))
    }

    @Test
    fun everyPartOfTheOldPageIsReachable() {
        val pi = insights(PhoneInsights.Data().apply {
            trips = SampleRoute.trips()
            price = 0.2
        })
        assertTrue(texts(pi.view()).contains(Str.get(R.string.hql_pt_style)))
        for (p in listOf(R.string.hql_air, R.string.hql_rolling, R.string.hql_climbs, R.string.hql_acceleration, R.string.hql_hvac,
            R.string.hql_electronics)) assertTrue(texts(pi.view()).contains(Str.get(p)))
        assertTrue(tap(pi.view(), "Alle Fahrten"))
        assertTrue(pi.deep())
        assertTrue(texts(pi.view()).contains(Str.get(R.string.hql_trips_export)))
        pi.back()
        assertTrue(tap(pi.view(), "Vergleich"))
        assertFalse(pi.deep())
        assertTrue(texts(pi.view()).contains(Str.get(R.string.hql_ins_how)))
        assertTrue(tap(pi.view(), "Monat"))
        assertTrue(texts(pi.view()).contains(Str.get(R.string.hql_report_title)))
        for (id in listOf(R.string.hql_ins_charges, R.string.hql_parked_title, R.string.hql_energy_title)) {
            assertTrue(tap(pi.view(), Str.get(id)))
            assertTrue(pi.deep())
            pi.back()
            assertFalse(pi.deep())
        }
    }

    // ------------------------------------------------------------------ Route

    @Test
    fun theArrivalAddsDrivingAndCharging() {
        val now = 1_000_000_000L
        assertEquals(now + 3_600_000L, PhoneRoute.arriveAt(0, now, 3600, 0.0))
        assertEquals(now + 60_000 + 3_600_000L + 90_000, PhoneRoute.arriveAt(now + 60_000, now, 3600, 1.5))
        // Eine Abfahrt, die schon vorbei ist, zählt ab jetzt.
        assertEquals(now + 3_600_000L, PhoneRoute.arriveAt(now - 5000, now, 3600, 0.0))
    }

    @Test
    fun theCalculatedRouteOpensItsPageAndBackKeepsIt() {
        val act = activity()
        val r = PhoneRoute(act)
        var moved = 0
        r.onMoved = Runnable { moved++ }
        assertFalse(r.deep())
        assertTrue(texts(r.view()).contains("Route berechnen"))
        SampleRoute.show(r, act, 1)
        assertTrue(r.deep())
        assertEquals(1, moved)
        val t = texts(r.view())
        for (s in listOf("Beispielstadt", "Ankunft", "Akku am Ziel", "Ladestopp hinzufügen", "In Google Maps öffnen",
            "Für die nächste Fahrt verwenden")) assertTrue("fehlt: $s", t.contains(s))
        assertTrue(t.contains("1. Ladepark Musterdorf"))
        r.back()
        assertFalse(r.deep())
        assertTrue(texts(r.view()).contains("Route berechnen"))
        assertTrue(tap(r.view(), "Berechnete Route anzeigen"))
        assertTrue(r.deep())
    }

    @Test
    fun thePhoneMapHasNoCarColoursAndTheCarMapKeepsItsOwn() {
        val act = activity()
        val p = SampleRoute.plan()
        val d = RoutePlanner.draft(act)
        val cp = SampleRoute.charge(1)
        val phone = RouteMap.html(p, cp, d, RouteMap.Look.phone(act))
        for (c in listOf("#00E5C7", "#17202B", "⚡", "invert(1)")) assertFalse("$c in der hellen Handy-Karte", phone.contains(c))
        assertTrue("OpenStreetMap-Hinweis unter dem Blatt", phone.contains(".leaflet-bottom{bottom:18px}"))
        val car = RouteMap.html(p, cp, d)
        for (c in listOf("#00E5C7", "#17202B", "⚡", "invert(1)", "[70,70]")) assertTrue(car.contains(c))
    }
}

/** Eine erfundene Route für Tests und Bilder. */
internal object SampleRoute {
    /** Die Fahrten der Demonstration, bis gestern verschoben; die letzte mit Energieverteilung, Fahrstil und Tempo. */
    fun trips(): List<TripLog.Trip> {
        // Direkt aus der Demofahrt: DemoMode.enable verweigert, wenn ein anderer Test die Sitzung als laufend hinterlässt.
        val list = DemoDrive.trips(DemoDrive.SEED)
        DemoMode.addCloudToTrips(list)
        val day = 86_400_000L
        val shift = (System.currentTimeMillis() - list[0].startMs) / day * day
        for (t in list) t.startMs += shift
        list[0].apply {
            // Luft, Rollen, Steigung, Beschleunigung, Klima, Elektronik, zurückgewonnen.
            energy = DoubleArray(EnergyBreakdown.PARTS + 1).also {
                it[EnergyBreakdown.AIR] = 4.0
                it[EnergyBreakdown.ROLLING] = 3.1
                it[EnergyBreakdown.SLOPE] = 2.4
                it[EnergyBreakdown.ACCEL] = 2.3
                it[EnergyBreakdown.CLIMATE] = 1.4
                it[EnergyBreakdown.AUX] = 0.4
                it[EnergyBreakdown.PARTS] = 0.8
            }
            smooth = 85
            tempC = 4.0
            // Ein Stück mit 120 km/h, damit der Tipp zum Tempo etwas zu rechnen hat.
            track = Array(300) { doubleArrayOf(47.0 + it * 0.0009, 8.3, it * 3.0) }
        }
        return list
    }

    fun plan() = RoutePlanner.Plan().apply {
        destination = "Beispielstadt"
        val pts = listOf(47.050 to 8.300, 47.075 to 8.345, 47.110 to 8.385, 47.150 to 8.420, 47.178 to 8.462, 47.215 to 8.450,
            47.262 to 8.432, 47.300 to 8.440, 47.340 to 8.470, 47.372 to 8.530)
        n = pts.size
        lat = pts.map { it.first }.toDoubleArray()
        lon = pts.map { it.second }.toDoubleArray()
        km = DoubleArray(n) { it * 236.0 / (n - 1) }
        totalKm = 236.0
        totalSeconds = 9480
        destLat = lat[n - 1]
        destLon = lon[n - 1]
        destCode = 3
        destTemp = 4.0
    }

    fun charge(stops: Int): ChargePlanner.Result {
        val c = RoutePlanner.Charger().apply {
            name = "Ladepark Musterdorf"
            detail = ""
            lat = 47.178
            lon = 8.462
            kmAlong = 142.0
            maxKw = 150.0
        }
        val list = if (stops == 0) emptyList() else listOf(ChargePlanner.Stop(c, 142.0, 31.0, 62.0, 14.0, 21.7))
        return ChargePlanner.Result(if (stops == 0) ChargePlanner.Outcome.NO_STOPS else ChargePlanner.Outcome.PLANNED, list,
            if (stops == 0) 27.0 else 44.0, doubleArrayOf(0.0, 236.0), doubleArrayOf(0.0, 38.0), 0.0, 82.0, 69.9)
    }

    fun show(r: PhoneRoute, act: Activity, stops: Int) {
        fun set(name: String, v: Any?) = PhoneRoute::class.java.getDeclaredField(name).apply { isAccessible = true }.set(r, v)
        set("draft", RoutePlanner.draft(act))
        set("dest", RoutePlanner.Place().apply { name = "Beispielstadt"; detail = "Musterkanton"; lat = 47.372; lon = 8.53 })
        set("plan", plan())
        set("charge", charge(stops))
        PhoneRoute::class.java.getDeclaredMethod("paintResult").apply { isAccessible = true }.invoke(r)
    }
}
