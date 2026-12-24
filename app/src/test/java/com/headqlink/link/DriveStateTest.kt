package com.headqlink.link

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Fährt das Auto? Im Zweifel ja: davon hängen die Sperren der neuen Oberfläche ab. */
class DriveStateTest {
    @Test fun unknownCountsAsMoving() {
        val d = DriveState()
        assertTrue(d.moving())
        assertTrue(d.update(false, 0.0, 1_000))
        assertTrue(d.update(true, Double.NaN, 2_000))
        // Nur knapp unter Schritttempo ist noch kein sicherer Stillstand.
        assertTrue(d.update(true, 3.0, 3_000))
    }

    @Test fun stopsAndStarts() {
        val d = DriveState()
        assertFalse(d.update(true, 0.4, 1_000))
        assertFalse("GPS-Rauschen", d.update(true, 3.5, 2_000))
        assertTrue(d.update(true, 5.0, 3_000))
        assertTrue("noch nicht gestanden", d.update(true, 2.0, 4_000))
        assertFalse(d.update(true, 0.0, 5_000))
    }

    @Test fun lostPositionKeepsTheStopOnlyForAWhile() {
        val d = DriveState()
        d.update(true, 0.0, 10_000)
        assertFalse(d.update(false, 0.0, 10_000 + DriveState.LOST_MS))
        assertTrue(d.update(false, 0.0, 10_001 + DriveState.LOST_MS))
    }

    @Test fun everythingInAppsIsReachableAndOnTheRightSide() {
        for (s in AppsSheet.PARKED) assertTrue(s, DriveState.parkedOnly(s))
        for (s in AppsSheet.ALWAYS + CarColumn.NAV) assertFalse(s, DriveState.parkedOnly(s))
        val all = (AppsSheet.PARKED + AppsSheet.ALWAYS + CarColumn.NAV).toSet()
        for (s in Config.PANEL_BUTTONS_ALL) assertTrue(s, s in all)
        for (s in CarColumn.NAV.drop(1)) assertTrue(s, CarUi.sheetScreenFor(s))
        assertEquals("", DriveInfo.shortPlace(null))
        assertEquals("Lugano", DriveInfo.shortPlace("Lugano, Tessin, Schweiz"))
    }
}
