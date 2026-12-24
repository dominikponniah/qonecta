package com.headqlink.link

import org.junit.Assert.*
import org.junit.Test

/** Fahranalyse: Tipps mit Ersparnis, Vergleich mit den eigenen Fahrten und was dafür gespeichert wird. */
class DriveReviewTest {
    /** Eine Strecke nach Norden mit gleichem Tempo, ein Punkt alle 5 s. */
    private fun track(kmh: Double, minutes: Int): List<DoubleArray> {
        val step = kmh / 3.6 * 5 / 111_195.0
        return (0..minutes * 12).map { doubleArrayOf(47.0 + it * step, 8.0, it * 5.0) }
    }

    private fun split(kmh: Double, tempC: Double, accelG: Double, hours: Double) = EnergyBreakdown().apply {
        val m = EnergyModel()
        m.compute(kmh, 0.0, 0.0, tempC, accelG)
        add(m, hours)
    }

    private fun trip(start: Long, km: Double, per100: Double) = TripLog.Trip().apply {
        startMs = start; this.km = km; kwh = per100 * km / 100; minutes = 30
    }

    @Test
    fun `schnelle Fahrt - langsamer spart, mit der laengeren Zeit`() {
        val t = DriveReview.slower(track(120.0, 30), 15.0)!!
        // Von Hand: 60 km bei 120 statt 110.
        val m = EnergyModel()
        val hand = (m.compute(120.0, 0.0, 0.0, 15.0, 0.0) / 120 - m.compute(110.0, 0.0, 0.0, 15.0, 0.0) / 110) * 60
        assertEquals(hand, t.kwh, 0.03)
        assertEquals(60.0 / 110 * 60 - 30, t.minutes, 0.1)
    }

    @Test
    fun `ohne schnelle Stuecke, Zeiten oder Strecke kein Tempo-Tipp`() {
        assertNull(DriveReview.slower(track(80.0, 30), 15.0))
        assertNull(DriveReview.slower(null, 15.0))
        assertNull(DriveReview.slower(track(120.0, 30).map { doubleArrayOf(it[0], it[1], Double.NaN) }, 15.0))
        // Eine Lücke von zwei Minuten: kein Tempo daraus ableiten.
        assertNull(DriveReview.slower(listOf(doubleArrayOf(47.0, 8.0, 0.0), doubleArrayOf(47.036, 8.0, 120.0)), 15.0))
    }

    @Test
    fun `beschleunigen zaehlt nur, was nicht zurueckkommt`() {
        val e = split(50.0, 15.0, 0.1, 0.2)
        val s = DriveReview.gentlerKwh(e)
        assertTrue(s > 0 && s < e.part(EnergyBreakdown.ACCEL) / 3)
    }

    @Test
    fun `Klima nur bei bekannter Temperatur, die Heizen oder Kuehlen braucht`() {
        val cold = split(50.0, 0.0, 0.0, 1.0)
        assertEquals(cold.part(EnergyBreakdown.CLIMATE) * 2 / 18, DriveReview.climateKwh(cold, 0.0), 1e-6)
        assertEquals(0.0, DriveReview.climateKwh(cold, Double.NaN), 0.0)
        assertEquals(0.0, DriveReview.climateKwh(split(50.0, 20.0, 0.0, 1.0), 20.0), 0.0)
        assertTrue(DriveReview.climateKwh(split(50.0, 34.0, 0.0, 1.0), 34.0) > 0)
    }

    @Test
    fun `hoechstens drei Tipps, der groesste zuerst, Kleinkram faellt weg`() {
        val t = DriveReview.tips(split(50.0, -5.0, 0.03, 1.0), track(120.0, 30), -5.0)
        assertEquals(3, t.size)
        assertTrue(t[0].kwh >= t[1].kwh && t[1].kwh >= t[2].kwh)
        assertTrue(DriveReview.tips(split(50.0, 20.0, 0.0, 0.1), track(50.0, 6), 20.0).isEmpty())
        assertTrue(DriveReview.tips(null, null, Double.NaN).isEmpty())
    }

    @Test
    fun `waehrend der Fahrt langsamer nur ab 100 und mit aktuellem Tempo`() {
        assertEquals(EcoTip.SLOWER, DriveReview.liveTip(true, 120.0, 0.0, 15.0, null))
        assertEquals(EcoTip.STEADY, DriveReview.liveTip(true, 80.0, 0.0, 15.0, null))
        assertEquals(EcoTip.STEADY, DriveReview.liveTip(false, 120.0, 0.0, 15.0, null))
    }

    @Test
    fun `Vergleich ohne die laufende und ohne sehr kurze Fahrten, Schnitt nach Kilometern`() {
        val r = DriveReview.rows(listOf(trip(9, 30.0, 25.0), trip(3, 10.0, 20.0), trip(2, 1.0, 40.0), trip(1, 30.0, 16.0)), emptyList(), 9, 5)
        assertEquals(listOf(3L, 1L), r.map { it.startMs })
        assertTrue(r.all { it.estimated })
        assertEquals(17.0, DriveReview.average(r), 1e-9)
        assertTrue(DriveReview.average(emptyList()).isNaN())
        assertEquals(1, DriveReview.rows(listOf(trip(3, 10.0, 20.0), trip(1, 30.0, 16.0)), emptyList(), 0, 1).size)
    }

    @Test
    fun `Abweichung vom Schnitt`() {
        assertEquals(-10, DriveReview.diffPct(18.0, 20.0))
        assertEquals(15, DriveReview.diffPct(23.0, 20.0))
        assertEquals(0, DriveReview.diffPct(20.4, 20.0))
        assertEquals(0, DriveReview.diffPct(Double.NaN, 20.0))
        assertEquals(0, DriveReview.diffPct(20.0, Double.NaN))
    }

    @Test
    fun `gespeichert wird nur, was zur ganzen Fahrt gehoert`() {
        assertTrue(TripLog.sameEnergy(5.2, 5.0))
        assertFalse(TripLog.sameEnergy(2.0, 5.0)) // «Fahrt zurücksetzen» unterwegs
        assertEquals(80, TripLog.joinScores(90, 5.0, 70, 10.0))
        assertEquals(-1, TripLog.joinScores(-1, 5.0, 70, 10.0))
        assertEquals(-1, TripLog.joinScores(90, 5.0, -1, 10.0))
    }

    @Test
    fun `zurueckgewonnen in Prozent des Verbrauchten`() {
        val e = split(50.0, 15.0, 0.1, 0.2)
        assertEquals(0.0, DriveReview.recoveredPct(e), 1e-9)
        val m = EnergyModel()
        m.compute(50.0, -8.0, 0.0, 15.0, 0.0)
        e.add(m, 0.05)
        assertEquals(e.recovered() / e.consumed() * 100, DriveReview.recoveredPct(e), 1e-9)
        assertTrue(DriveReview.recoveredPct(EnergyBreakdown()).isNaN())
    }
}
