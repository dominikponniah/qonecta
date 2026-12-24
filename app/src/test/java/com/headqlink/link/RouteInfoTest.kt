package com.headqlink.link

import android.app.Application
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.ConscryptMode
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Panel Route: Ankunftszeiten sagen, woher sie kommen; knappe Reichweite warnt; gesprochene Namen treffen nur genau. */
@RunWith(RobolectricTestRunner::class)
@ConscryptMode(ConscryptMode.Mode.OFF)
@Config(sdk = [35], application = Application::class, qualifiers = "de")
class RouteInfoTest {
    @Before fun init() = Str.init(RuntimeEnvironment.getApplication())

    private val now = 1_800_000_000_000L
    private fun at(sec: Long) = "≈" + SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(now + sec * 1000))

    private fun stop(name: String, km: Double) =
        ChargePlanner.Stop(RoutePlanner.Charger().apply { this.name = name }, km, 18.0, 70.0, 20.0, 36.0)

    private fun plan(pct: Double, stops: List<ChargePlanner.Stop> = emptyList(),
                     outcome: ChargePlanner.Outcome = ChargePlanner.Outcome.PLANNED, from: Double = 0.0) =
        ChargePlanner.Result(outcome, stops, pct, doubleArrayOf(0.0, 400.0), doubleArrayOf(0.0, 80.0), from, 60.0, 69.9)

    @Test fun theTimeSaysWhetherItKnowsTheTraffic() {
        val maps = RouteInfo.of("Lugano, Tessin", 200.4, 7200.0, false, plan(21.0), "15:04", now)
        assertEquals("Lugano", maps.destination)
        assertEquals("15:04", maps.eta)
        assertEquals("Zeit mit Verkehr, von Google Maps", maps.etaNote)
        assertEquals("200 km", maps.left)
        assertEquals("≈21 %", maps.soc)
        assertEquals("", maps.notice)
        val own = RouteInfo.of("Lugano", 200.0, 7200.0, false, plan(21.0), null, now)
        assertEquals(at(7200), own.eta)
        assertEquals("Ohne aktuellen Verkehr, bis Google Maps führt", own.etaNote)
        assertTrue(RouteInfo.of("Lugano", 200.0, 7200.0, true, plan(21.0), null, now).etaNote.contains("beim Planen"))
    }

    @Test fun withStopsTheMapsTimeIsOnlyTheNextHaltAndChargingCounts() {
        val r = RouteInfo.of("Lugano", 300.0, 7200.0, false, plan(21.0, listOf(stop("Gotthard", 120.0))), "15:04", now)
        assertEquals(at(7200 + 1200), r.eta)
        assertEquals("Gotthard", r.stops[0].name)
        assertEquals("mit 18 %, laden bis 70 % (20 min)", r.stops[0].detail)
        assertEquals("120 km", r.stops[0].km)
    }

    @Test fun neverMoreThanThreeStopsAndOnlyThoseAhead() {
        val r = RouteInfo.of("Rom", 300.0, 1.0, false,
            plan(21.0, listOf(50.0, 120.0, 180.0, 240.0, 300.0).map { stop("S$it", it) }, from = 60.0), null, now)
        assertEquals(listOf("S120.0", "S180.0", "S240.0"), r.stops.map { it.name })
        assertEquals("Ladestopps (+1)", r.stopsTitle)
    }

    @Test fun tightRangeAndMissingDataAreSaid() {
        val low = RouteInfo.of("Lugano", 200.0, 7200.0, false, plan(6.0), null, now)
        assertTrue(low.noticeWarn && low.socLow)
        assertEquals("Knappe Reichweite: Du kommst mit nur etwa 6 % an.", low.notice)
        val stuck = RouteInfo.of("Lugano", 200.0, 7200.0, false, plan(-8.0, outcome = ChargePlanner.Outcome.NO_CHARGER), null, now)
        assertTrue(stuck.noticeWarn)
        assertEquals("—", stuck.eta)
        assertEquals("≈0 %", stuck.soc)
        assertEquals("", stuck.stopsTitle)
        val blind = RouteInfo.of("Lugano", 200.0, -1.0, false, null, null, now)
        assertFalse(blind.noticeWarn)
        assertEquals("—", blind.soc)
        assertEquals("—", blind.eta)
        assertTrue(blind.notice.startsWith("Ohne aktuellen Akkustand"))
    }

    @Test fun timeLeftStartsAtTheCar() {
        assertEquals(50.0, RouteInfo.secondsLeft(doubleArrayOf(0.0, 10.0, 20.0, 30.0), 1), 0.0)
        assertEquals(0.0, RouteInfo.secondsLeft(doubleArrayOf(0.0, 10.0), 1), 0.0)
        assertEquals(-1.0, RouteInfo.secondsLeft(null, 0), 0.0)
    }

    @Test fun spokenNamesMatchOnlyExactly() {
        fun saved(n: String, t: String) = SavedPlaces.Saved().apply { name = n; tag = t }
        val l = listOf(saved("Seeweg 3", SavedPlaces.HOME), saved("Büro Zürich", SavedPlaces.WORK), saved("Tante Anna", ""))
        fun say(s: String) = RouteInfo.spoken(l, s, "Zuhause", "Arbeit", "nach hause|heim")?.name
        assertEquals("Seeweg 3", say("Zuhause"))
        assertEquals("Seeweg 3", say("Nach Hause"))
        assertEquals("Büro Zürich", say("zur Arbeit"))
        assertEquals("Tante Anna", say("tante anna"))
        assertNull(say("Restaurant Zuhause Bern"))
        assertNull(say("Agentur für Arbeit"))
        assertNull(say("Heimberg"))
        assertNull(say(""))
        assertNull("ohne Zuhause wird gesucht", RouteInfo.spoken(emptyList(), "nach Hause", "Zuhause", "Arbeit", "nach hause"))
    }
}
