package com.headqlink.link

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow

/** Farben der vier neuen Gestaltungen: lesbar bei Tag und Nacht (WCAG AA). */
class LookTest {
    private fun lum(c: Int): Double {
        fun ch(v: Int): Double { val x = v / 255.0; return if (x <= 0.03928) x / 12.92 else ((x + 0.055) / 1.055).pow(2.4) }
        return 0.2126 * ch(c shr 16 and 255) + 0.7152 * ch(c shr 8 and 255) + 0.0722 * ch(c and 255)
    }

    private fun contrast(a: Int, b: Int) = (max(lum(a), lum(b)) + 0.05) / (min(lum(a), lum(b)) + 0.05)

    @Test fun textIsReadable() {
        for (l in Look.ALL.drop(1)) for (night in listOf(false, true)) {
            val k = Look.colors(l, night)
            for (bg in listOf(k.column, k.sheet, k.card)) {
                for ((n, c) in listOf("text" to k.text, "dim" to k.dim, "warn" to k.warn, "bad" to k.bad)) {
                    assertTrue("Stil $l Nacht=$night $n: ${contrast(c, bg)}", contrast(c, bg) >= 4.5)
                }
                // Symbole und Balken: 3:1.
                assertTrue("Stil $l Nacht=$night Akzent", contrast(k.accent, bg) >= 3)
                assertTrue("Stil $l Nacht=$night gut", contrast(k.good, bg) >= 3)
            }
            assertTrue("Stil $l Nacht=$night Taste", contrast(k.onPrimary, k.primary) >= 4.5)
        }
        assertNull(Look.colors(Look.CLASSIC, true))
    }

    @Test fun smallScreensKeepTheClassicInterface() {
        assertEquals(Look.TILES, Look.forScreen(Look.TILES, 1920, 882, false))
        assertEquals(Look.CLASSIC, Look.forScreen(Look.TILES, 1707, 830, true))
        assertEquals(Look.CLASSIC, Look.forScreen(Look.TILES, 1280, 720, false))
        assertEquals(Look.CLASSIC, Look.forScreen(9, 1920, 882, false))
    }
}
