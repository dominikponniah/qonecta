package com.headqlink.link

import android.content.Context
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.ConscryptMode
import java.io.File

/** Panel Fahranalyse mit einer gespeicherten Fahrt: im Stand alles, während der Fahrt nur ein Tipp und die Zahlen. */
@RunWith(RobolectricTestRunner::class)
@ConscryptMode(ConscryptMode.Mode.OFF)
@Config(sdk = [35], application = android.app.Application::class, qualifiers = "de")
class DriveSheetTest {
    private val app = RuntimeEnvironment.getApplication()
    private val dir get() = File(app.getExternalFilesDir(null), "trips").apply { mkdirs() }
    private var sheet: DriveSheet? = null
    private var driving = false
    private var opened = ""

    private val host = object : CarScreen.Host {
        override fun context(): Context = app
        override fun setContent(v: View) {}
        override fun width() = 880
        override fun height() = 740
        override fun post(r: Runnable) { android.os.Handler(android.os.Looper.getMainLooper()).post(r) }
        override fun setFullscreen(on: Boolean) {}
        override fun open(name: String) { opened = name }
        override fun moving() = driving
    }

    @Before
    fun setUp() {
        Str.init(app)
        CarTheme.setLook(app, Look.CALM)
        DriveSheet.page = DriveSheet.TRIP
        DriveSheet.previewTrack = null
        dir.listFiles()?.forEach { it.delete() }
    }

    @After
    fun tearDown() {
        sheet?.destroy()
        CarTheme.setLook(app, Look.CLASSIC)
        DriveSheet.page = DriveSheet.TRIP
    }

    private fun save(name: String, start: Long, km: Double, kwh: Double, energy: String?) = File(dir, "trip-$name.json").writeText(
        """{"start":$start,"minutes":30,"km":$km,"kwh":$kwh,"smooth":77,"tempC":0${if (energy == null) "" else ""","energy":$energy"""}}""")

    private fun open(): View {
        val s = DriveSheet().also { sheet = it }
        val v = s.create(host)
        val end = System.currentTimeMillis() + 5000
        do { Thread.sleep(20); shadowOf(android.os.Looper.getMainLooper()).idle() }
        while (DriveSheet::class.java.getDeclaredField("trips").apply { isAccessible = true }.get(s) == null && System.currentTimeMillis() < end)
        return v
    }

    private fun texts(v: View): List<String> = when (v) {
        is TextView -> listOf(v.text.toString())
        is ViewGroup -> (0 until v.childCount).flatMap { texts(v.getChildAt(it)) }
        else -> emptyList()
    }

    private fun find(v: View, id: Int): View? = when (v) {
        is TextView -> v.takeIf { it.text.toString() == Str.get(id) }
        is ViewGroup -> (0 until v.childCount).firstNotNullOfOrNull { find(v.getChildAt(it), id) }
        else -> null
    }

    @Test
    fun `gespeicherte Fahrt - Aufteilung, Vergleich und Tipps im Stand`() {
        save("20260102-080000", 2000, 20.0, 4.0, "[1.5,1,0.3,0.9,0.5,0.1,0.3]")
        save("20260101-080000", 1000, 20.0, 5.0, null)
        assertEquals(77, TripLog.recent(app, 5)[0].smooth)
        val v = open()
        assertTrue(texts(v).toString(), texts(v).contains("77"))
        assertTrue(texts(v).any { it.startsWith("≈ 20") })
        assertTrue(texts(v).contains(Str.get(com.andrerinas.openheadunit.R.string.hql_air)))
        DriveSheet.page = DriveSheet.COMPARE
        val w = open()
        assertTrue(texts(w).toString(), texts(w).contains(Str.get(com.andrerinas.openheadunit.R.string.hql_dr_less, 20)))
        DriveSheet.page = DriveSheet.TIPS
        val t = open()
        assertTrue(texts(t).contains(Str.get(com.andrerinas.openheadunit.R.string.hql_dr_gentler)))
        assertTrue(texts(t).contains(Str.get(com.andrerinas.openheadunit.R.string.hql_dr_climate)))
        find(t, com.andrerinas.openheadunit.R.string.hql_dr_all_values)!!.performClick()
        assertEquals("car", opened)
    }

    @Test
    fun `waehrend der Fahrt keine Seiten, keine Tasten, keine Ersparnis`() {
        driving = true
        save("20260102-080000", 2000, 20.0, 4.0, "[1.5,1,0.3,0.9,0.5,0.1,0.3]")
        DriveSheet.page = DriveSheet.TIPS
        val v = open()
        assertNull(find(v, com.andrerinas.openheadunit.R.string.hql_dr_all_trips))
        assertNull(find(v, com.andrerinas.openheadunit.R.string.hql_dr_tab_compare))
        assertNull(find(v, com.andrerinas.openheadunit.R.string.hql_dr_gentler))
        assertNotNull(find(v, com.andrerinas.openheadunit.R.string.hql_dr_parked))
    }

    @Test
    fun `alte Fahrt ohne Aufteilung und ganz ohne Fahrten`() {
        val none = open()
        assertNotNull(find(none, com.andrerinas.openheadunit.R.string.hql_dr_none))
        save("20260101-080000", 1000, 20.0, 5.0, null)
        assertNotNull(find(open(), com.andrerinas.openheadunit.R.string.hql_dr_no_split))
    }
}
