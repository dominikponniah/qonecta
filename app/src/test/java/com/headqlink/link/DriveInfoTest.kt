package com.headqlink.link

import android.app.Application
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.ConscryptMode

/** Die Fahrspalte behauptet nichts, was die App nicht weiss: ohne Position kein Tempo, mit Stopps keine erfundene Zeit. */
@RunWith(RobolectricTestRunner::class)
@ConscryptMode(ConscryptMode.Mode.OFF)
@Config(sdk = [35], application = Application::class, qualifiers = "de")
class DriveInfoTest {
    @Before fun init() = Str.init(RuntimeEnvironment.getApplication())

    private fun speed(kmh: Double, limit: Int, live: Boolean = true): DriveInfo {
        val s = CarSensors.Snapshot().apply {
            speedKmh = kmh
            gpsState = if (live) GpsWatch.State.OK else GpsWatch.State.values().first { it != GpsWatch.State.OK }
        }
        return DriveInfo().apply { fill(s, RoadInfo.State().apply { limitKmh = limit }, null, 0) }
    }

    private fun plan(outcome: ChargePlanner.Outcome, stops: List<ChargePlanner.Stop>, pct: Double) =
        ChargePlanner.Result(outcome, stops, pct, doubleArrayOf(0.0, 200.0), doubleArrayOf(0.0, 40.0), 0.0, 60.0, 69.9)

    @Test fun oldPositionsShowNoSpeed() {
        assertEquals("—", speed(80.0, 80, live = false).speed)
        assertEquals("80", speed(80.4, 80).speed)
        assertEquals("—", DriveInfo().apply { fill(null, null, null, 0) }.socText)
    }

    @Test fun speedingHasTwoSteps() {
        assertEquals(0, speed(81.0, 80).over)
        assertEquals(1, speed(85.0, 80).over)
        assertEquals(2, speed(95.0, 80).over)
        assertEquals("ohne Limit", 0, speed(180.0, RoadInfo.UNLIMITED).over)
        assertEquals("alte Position", 0, speed(180.0, 80, live = false).over)
    }

    @Test fun theSentenceOnlyNamesAKnownTime() {
        val r = plan(ChargePlanner.Outcome.NO_STOPS, emptyList(), 21.0)
        val d = DriveInfo().apply { route("Lugano, Tessin", r, null) }
        assertEquals("Du kommst mit etwa 21 % im Akku in Lugano an.", d.sentence)
        assertEquals("Lugano", d.stopTitle)
        assertFalse(d.stopIsCharger)
        assertEquals("Um 15:04 bist du in Lugano, mit etwa 21 % im Akku.", DriveInfo().apply { route("Lugano", r, "15:04") }.sentence)
        assertEquals("Keine aktuellen Akkudaten.", DriveInfo().apply { route(null, null, null) }.sentence)
    }

    @Test fun withoutAReachableChargerItWarns() {
        val d = DriveInfo().apply { route("Lugano", plan(ChargePlanner.Outcome.NO_CHARGER, emptyList(), -5.0), null) }
        assertTrue(d.stopWarn)
        assertTrue(d.sentence, d.sentence.startsWith("Keine Ladesäule"))
    }
}
