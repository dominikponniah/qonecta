package com.headqlink.link

import android.app.Application
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.ConscryptMode
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/** Schweizer Verkehrsmeldungen: Ortstabelle, DATEX II mit Alert-C, Widerruf, Gültigkeit und Zuordnung zur Route. */
@RunWith(RobolectricTestRunner::class)
@ConscryptMode(ConscryptMode.Mode.OFF)
@Config(sdk = [35], application = Application::class)
class AstraTrafficTest {
    /** Erfundene Strasse A1 nach Osten (Codes 1 bis 6, je 5 km), gekreuzt in Punkt 3 von der A2 (11 bis 13). */
    private fun table(): Map<Int, AstraTraffic.Point> {
        val out = HashMap<Int, AstraTraffic.Point>()
        fun put(code: Int, lat: Double, lon: Double, neg: Int, pos: Int, road: String) {
            out[code] = AstraTraffic.Point().apply {
                this.code = code; this.lat = lat; this.lon = lon; this.neg = neg; this.pos = pos; this.road = road; name = "Ort$code"
            }
        }
        for (i in 1..6) put(i, 47.0, 7.0 + i * 0.0658, if (i > 1) i - 1 else 0, if (i < 6) i + 1 else 0, "A1")
        put(11, 46.95, 7.0 + 3 * 0.0658, 0, 12, "A2")
        put(12, 47.0, 7.0 + 3 * 0.0658, 11, 13, "A2")
        put(13, 47.05, 7.0 + 3 * 0.0658, 12, 0, "A2")
        return out
    }

    private val n = 101
    private val lat = DoubleArray(n) { 47.0 }
    private val lonEast = DoubleArray(n) { 7.0 + it * 0.0046 }
    private val km = DoubleArray(n) { it * 0.3493 }

    private fun situation(id: String, primary: Int, secondary: Int, dir: Int, vararg details: String) = AstraTraffic.Situation().apply {
        this.id = id; this.primary = primary; this.secondary = secondary; direction = dir; this.details.addAll(details)
    }

    private fun on(vararg s: AstraTraffic.Situation, lon: DoubleArray = lonEast) =
        AstraTraffic.onRoute(s.toList(), table(), lat, lon, km, n, 0L)

    private fun record(type: String, loc: String, body: String, extra: String = "") = """
        <dx223:situationRecord xsi:type="dx223:$type" id="r" version="1">
          <dx223:validity><dx223:validityStatus>definedByValidityTimeSpec</dx223:validityStatus><dx223:validityTimeSpecification>
            <dx223:overallStartTime>2025-06-03T23:00:00.000000Z</dx223:overallStartTime>$extra</dx223:validityTimeSpecification></dx223:validity>
          <dx223:generalPublicComment><dx223:comment><dx223:values><dx223:value lang="de-CH">accident</dx223:value>
          </dx223:values></dx223:comment><dx223:commentType>description</dx223:commentType></dx223:generalPublicComment>
          $loc$body</dx223:situationRecord>"""

    private fun location(primary: Int, secondary: Int, dir: String) = """
        <dx223:groupOfLocations xsi:type="dx223:Linear"><dx223:alertCLinear xsi:type="dx223:AlertCMethod4Linear">
          <dx223:alertCDirection><dx223:alertCDirectionCoded>$dir</dx223:alertCDirectionCoded></dx223:alertCDirection>
          <dx223:alertCMethod4PrimaryPointLocation><dx223:alertCLocation><dx223:specificLocation>$primary</dx223:specificLocation></dx223:alertCLocation>
            <dx223:offsetDistance><dx223:offsetDistance>0</dx223:offsetDistance></dx223:offsetDistance></dx223:alertCMethod4PrimaryPointLocation>
          <dx223:alertCMethod4SecondaryPointLocation><dx223:alertCLocation><dx223:specificLocation>$secondary</dx223:specificLocation></dx223:alertCLocation>
          </dx223:alertCMethod4SecondaryPointLocation></dx223:alertCLinear></dx223:groupOfLocations>"""

    private val cancel = "<dx223:management><dx223:lifeCycleManagement><dx223:cancel>true</dx223:cancel></dx223:lifeCycleManagement></dx223:management>"

    private fun envelope(vararg s: Pair<String, String>) = ("""<?xml version="1.0" encoding="UTF-8"?>
        <soap:Envelope xmlns:soap="s" xmlns:dx223="d" xmlns:xsi="x"><soap:Body><dx223:d2LogicalModel>""" +
        s.joinToString("") { """<dx223:situation id="${it.first}">${it.second}</dx223:situation>""" } +
        "</dx223:d2LogicalModel></soap:Body></soap:Envelope>").byteInputStream()

    @Test
    fun readsLocationsKindAndCancellation() {
        val queue = "<dx223:abnormalTrafficType>queuingTraffic</dx223:abnormalTrafficType>"
        val danger = "<dx223:abnormalTrafficType>other</dx223:abnormalTrafficType><x><element>abnormalTrafficType</element><value>danger</value></x>"
        val all = AstraTraffic.parse(envelope(
            "a" to record("AbnormalTraffic", location(5, 2, "positive"), queue) +
                record("RoadOrCarriagewayOrLaneManagement", location(5, 2, "positive"),
                    "<dx223:roadOrCarriagewayOrLaneManagementType>narrowLanes</dx223:roadOrCarriagewayOrLaneManagementType>"),
            "b" to record("AbnormalTraffic", location(4, 3, "both"), danger),
            "c" to record("AbnormalTraffic", location(4, 3, "both"), queue + cancel)))
        assertEquals(listOf("a", "b", "c"), all.map { it.id })
        val a = all[0]
        assertEquals(5, a.primary)
        assertEquals(2, a.secondary)
        assertEquals(1, a.direction)
        assertEquals(DgtTraffic.Kind.CONGESTION, AstraTraffic.kind(a.details))
        assertTrue(DgtTraffic.laneClosed(a.details))
        assertEquals("Gefahr ist kein Stau", DgtTraffic.Kind.HAZARD, AstraTraffic.kind(all[1].details))
        assertEquals(0, all[1].direction)
        assertTrue(all[2].cancelled)
        assertEquals("Gefahr geht vor Spur", DgtTraffic.Kind.HAZARD, AstraTraffic.kind(setOf("danger", "narrowLanes")))
        assertEquals("eine Baustelle bleibt eine Baustelle", DgtTraffic.Kind.ROADWORKS,
            AstraTraffic.kind(setOf("maintenanceWorks", "narrowLanes")))
    }

    @Test
    fun aRevocationRemovesTheEarlierReport() {
        val old = AstraTraffic.merge(null, listOf(situation("a", 5, 2, 1, "accident"), situation("b", 4, 3, 1, "accident")))
        val gone = situation("a", 0, 0, 0).apply { cancelled = true }
        assertEquals(setOf("b"), AstraTraffic.merge(old, listOf(gone)).keys)
        assertEquals("die alte Liste bleibt unverändert", 2, old.size)
    }

    @Test
    fun validityFollowsThePeriods() {
        fun at(s: String) = AstraTraffic.time(s, -1)
        assertEquals(at("2025-06-01T10:00:00Z"), at("2025-06-01T12:00:00.123+02:00"))
        assertEquals("ohne Zone gilt Schweizer Zeit", at("2025-06-01T10:00:00Z"), at("2025-06-01T12:00:00"))
        val s = situation("a", 5, 2, 1, "roadworks")
        s.overall.from = at("2025-06-01T00:00:00Z")
        s.overall.to = at("2025-06-30T00:00:00Z")
        for (d in listOf("03", "04")) s.periods.add(AstraTraffic.Period().apply {
            from = at("2025-06-${d}T20:00:00Z"); to = at("2025-06-${d}T23:00:00Z")
        })
        assertFalse("noch nicht begonnen", s.active(at("2025-05-31T21:00:00Z")))
        assertTrue("in der Nachtsperre", s.active(at("2025-06-03T21:00:00Z")))
        assertFalse("zwischen zwei Nächten", s.active(at("2025-06-04T10:00:00Z")))
        assertTrue("geschätztes Ende vorbei, aber nicht widerrufen", s.active(at("2025-06-05T10:00:00Z")))
        assertFalse("abgelaufen", s.active(at("2025-07-01T00:00:00Z")))
    }

    @Test
    fun onlyReportsOnOurRoadAndInOurDirection() {
        val east = situation("ost", 5, 3, 1, "queuingTraffic")
        val west = situation("west", 3, 5, -1, "queuingTraffic")
        val both = situation("beide", 6, 5, 0, "accident")
        val crossing = situation("quer", 13, 11, 0, "accident")
        val r = on(east, west, both, crossing)
        assertEquals(listOf("ch:ost", "ch:beide"), r.map { it.inc.id })
        assertEquals(3 * 5.0, r[0].kmAlong, 0.2)
        assertEquals("A1 · Ort3 – Ort5", r[0].inc.road)
        assertEquals("A1 · Ort3 – Ort5", DgtTraffic.where(r[0].inc))
        val back = on(east, west, both, crossing, lon = lonEast.reversedArray())
        assertEquals(setOf("ch:west", "ch:beide"), back.map { it.inc.id }.toSet())
    }

    @Test
    fun aSinglePointNeedsANeighbourOnTheRoute() {
        assertEquals(listOf("ch:p"), on(situation("p", 3, 3, 1, "accident")).map { it.inc.id })
        assertEquals(0, on(situation("p", 3, 0, -1, "accident")).size)
        assertEquals("derselbe Ort auf der kreuzenden A2", 0, on(situation("q", 12, 12, 0, "accident")).size)
        assertEquals("unbekannter Ort", 0, on(situation("u", 99, 98, 0, "accident")).size)
    }

    @Test
    fun tableSurvivesZipAndCache() {
        val bytes = ByteArrayOutputStream()
        ZipOutputStream(bytes).use { z ->
            fun file(name: String, text: String) {
                z.putNextEntry(ZipEntry("x/$name")); z.write(text.toByteArray()); z.closeEntry()
            }
            file("NAMES.DAT", "\uFEFFCID;LID;NID;NAME;NCOMMENT;OFFICIALNAME\r\n51;4;7;Yverdon-Süd;;\r\n")
            file("POFFSETS.DAT", "\uFEFFCID;TABCD;LCD;NEG_OFF_LCD;POS_OFF_LCD\r\n51;9;10235;10027;11111\r\n")
            file("POINTS.DAT", "\uFEFFCID;TABCD;LCD;RNID;N1ID;SEG_LCD;ROA_LCD;XCOORD;YCOORD\r\n51;9;10235;;7;1429;;+00664445;+4676200\r\n")
            file("SEGMENTS.DAT", "\uFEFFCID;TABCD;LCD;ROADNUMBER\r\n51;9;1429;A1\r\n")
        }
        val t = AstraTraffic.unpack(AstraTraffic.pack(AstraTraffic.readZip(ByteArrayInputStream(bytes.toByteArray())).values))
        val p = t.getValue(10235)
        assertEquals(46.762, p.lat, 1e-9)
        assertEquals(6.64445, p.lon, 1e-9)
        assertEquals("A1|Yverdon-Süd|10027|11111", "${p.road}|${p.name}|${p.neg}|${p.pos}")
    }

    @Test
    fun picksTheNewestTableAndChecksTheKeyShape() {
        val base = "https://data.opentransportdata.swiss/dataset/a/resource/b/download/tmc_location_codes_v"
        assertEquals("${base}7-10.zip", AstraTraffic.newestTable("<a href=\"${base}7-6.zip\"><a href=\"${base}7-10.zip\">"))
        assertNull(AstraTraffic.newestTable("<a href=\"https://example.com/tmc_location_codes_v9-9.zip\">"))
        assertFalse(AstraTraffic.looksLikeKey("zu kurz"))
        assertFalse("ein Umbruch würde den HTTP-Kopf zerlegen", AstraTraffic.looksLikeKey("abcdefghijklmnop\nqrstuvwxyz"))
        assertTrue(AstraTraffic.looksLikeKey(" " + "x".repeat(40) + " "))
    }
}
