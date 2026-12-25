package com.headqlink.link

import android.app.Activity
import android.app.Application
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import com.andrerinas.openheadunit.R
import com.google.android.material.bottomnavigation.BottomNavigationView
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.ConscryptMode

/** Handy-App: vier Reiter, Unterseiten mit Zurück, „Mehr" mit allen früheren Menüpunkten und lesbare Farben. */
@RunWith(RobolectricTestRunner::class)
@ConscryptMode(ConscryptMode.Mode.OFF)
@Config(sdk = [35], application = Application::class, qualifiers = "de-rCH-w411dp-h891dp-port-xxhdpi")
class PhoneTabsTest {
    private val app: Application = RuntimeEnvironment.getApplication()

    @Before
    fun setUp() {
        Str.init(app)
        L.init(app)
        com.headqlink.link.Config(app).setSetupDone(true)
    }

    private fun home(): HomeActivity {
        val i = HomeActivity.openIntent(app)
        return Robolectric.buildActivity(HomeActivity::class.java, i).setup().get()
    }

    private fun all(v: View): List<View> =
        listOf(v) + if (v is ViewGroup) (0 until v.childCount).flatMap { all(v.getChildAt(it)) } else emptyList()

    private fun shown(a: Activity) = all(a.window.decorView).filterIsInstance<TextView>()
        .filter { it.isShownDeep() }.map { it.text.toString() }

    private fun View.isShownDeep(): Boolean {
        var v: View? = this
        while (v != null) {
            if (v.visibility != View.VISIBLE) return false
            v = v.parent as? View
        }
        return true
    }

    private fun nav(a: Activity) = all(a.window.decorView).filterIsInstance<BottomNavigationView>().single()

    private fun tap(a: Activity, text: String) {
        var v: View? = all(a.window.decorView).filterIsInstance<TextView>().first { it.isShownDeep() && it.text.toString() == text }
        while (v != null && !v.hasOnClickListeners()) v = v.parent as? View
        v!!.performClick()
    }

    @Test
    fun startsOnTheCarWithFourTabs() {
        val a = home()
        val menu = nav(a).menu
        assertEquals(listOf("Auto", "Route", "Fahrten", "Mehr"), (0 until menu.size()).map { menu.getItem(it).title.toString() })
        assertEquals(HomeActivity.PAGE_CAR, nav(a).selectedItemId)
        assertTrue(shown(a).contains("C10"))
    }

    @Test
    fun startPageNeverOpensOnASubpageButSurvivesARebuild() {
        assertEquals(HomeActivity.PAGE_MORE, HomeActivity.startPage(HomeActivity.PAGE_HOME, HomeActivity.PAGE_MORE, true))
        assertEquals(HomeActivity.PAGE_CAR, HomeActivity.startPage(HomeActivity.PAGE_CONNECTION, HomeActivity.PAGE_CAR, true))
        assertEquals(HomeActivity.PAGE_CONNECTION, HomeActivity.startPage(HomeActivity.PAGE_CONNECTION, HomeActivity.PAGE_CAR, false))
        assertEquals(HomeActivity.PAGE_CAR, HomeActivity.startPage(42, HomeActivity.PAGE_CAR, true))
        assertEquals(HomeActivity.PAGE_TRIPS, HomeActivity.startPage(HomeActivity.PAGE_TRIPS, HomeActivity.PAGE_CAR, true))
    }

    @Test
    fun connectionOpensFromTheCarAndBackReturns() {
        val a = home()
        tap(a, "Verbindung")
        assertTrue(a.findViewById<View>(R.id.hql_home_toggle).isShownDeep())
        assertEquals(HomeActivity.PAGE_CAR, nav(a).selectedItemId)
        a.onBackPressed()
        assertFalse(a.findViewById<View>(R.id.hql_home_toggle).isShownDeep())
        assertFalse(a.isFinishing)
        a.onBackPressed()
        assertTrue(a.isFinishing)
    }

    @Test
    fun homeAssistantAndContentsLiveUnderMore() {
        com.headqlink.link.Config(app).setMode(com.headqlink.link.Config.MODE_AA_EXT)
        val a = home()
        nav(a).selectedItemId = HomeActivity.PAGE_MORE
        assertTrue(shown(a).contains("Radio, TV und Videos"))
        tap(a, "Radio, TV und Videos")
        assertTrue(shown(a).contains("TV-Liste"))
        a.onBackPressed()
        assertTrue(shown(a).contains("Einstellungen"))
        tap(a, "Home Assistant")
        assertEquals(HomeActivity.PAGE_MORE, nav(a).selectedItemId)
        assertFalse(shown(a).contains("Einstellungen"))
        a.onBackPressed()
        assertTrue(shown(a).contains("Einstellungen"))
        tap(a, "Einstellungen")
        assertEquals(SettingsActivity::class.java.name, shadowOf(a).nextStartedActivity.component!!.className)
    }

    /** Laden, Verbrauch und Zustand sind Unterseiten von „Auto"; Zurück führt zur Übersicht, nicht aus der App. */
    @Test
    fun theSubpagesOfTheCarGoBackToTheOverview() {
        val acc = java.io.File(app.noBackupFilesDir, "carcloud").apply { mkdirs() }
        for (n in listOf("identity.bin", "session.bin")) java.io.File(acc, n).writeBytes(byteArrayOf(1, 2, 3, 4))
        CarCloud.publish(app, LeapStatus.parse(org.json.JSONObject("""{"signal":{"1204":70}}""")), 0)
        val a = home()
        assertTrue(shown(a).contains("Akku 70 %"))
        tap(a, "Laden")
        assertTrue(shown(a).contains("Günstig laden"))
        a.onBackPressed()
        tap(a, "Verbrauch")
        assertTrue(shown(a).contains("Woche"))
        a.onBackPressed()
        tap(a, "Zustand")
        // Kofferraum und die Ansichten des Autos (Foto, eigenes Foto, 3D) sind von der Startseite hierher gezogen.
        for (t in listOf("Kofferraum", "Bild", "Foto", "Meins", "3D")) assertTrue(t, shown(a).contains(t))
        a.onBackPressed()
        assertFalse(a.isFinishing)
        assertTrue(shown(a).contains("Mit dem Auto sprechen"))
    }

    /** Alles aus dem früheren Zahnrad-Menü ist noch da (16, Home Assistant einrichten, öffnet die Seite „Home Assistant"). */
    @Test
    fun everyFormerMenuEntryIsStillReachable() {
        val cfg = com.headqlink.link.Config(app)
        cfg.setMode(com.headqlink.link.Config.MODE_AA_EXT)
        val a = Robolectric.buildActivity(Activity::class.java).setup().get()
        val items = PhoneMore.home(a) + PhoneMore.car(cfg, false) + PhoneMore.link(a, cfg) + PhoneMore.app(35) + PhoneMore.content()
        val ids = items.map { it.id }
        assertEquals(ids.size, ids.toSet().size)
        for (id in listOf(2, 3, 4, 6, 7, 8, 9, 10, 11, 12, 13, 14, 15, 17, 18, 19, 20, 21, 22, 23, 24)) {
            assertTrue("fehlt: $id", id in ids)
        }
    }

    @Test
    fun textIsReadableByDay() = contrast()

    @Test
    @Config(qualifiers = "de-rCH-w411dp-h891dp-port-night-xxhdpi")
    fun textIsReadableByNight() = contrast()

    private fun contrast() {
        fun c(id: Int) = app.getColor(id)
        val grounds = listOf(R.color.hql_bg, R.color.hql_surface, R.color.hql_surface_hi, R.color.hql_surface_top,
            R.color.hql_group, R.color.hql_group_page)
        val texts = listOf(R.color.hql_text, R.color.hql_text_dim, R.color.hql_text_faint, R.color.hql_accent, R.color.hql_ok,
            R.color.hql_warn, R.color.hql_error)
        for (t in texts) for (g in grounds) check(t, g, ::c)
        check(R.color.hql_on_primary, R.color.hql_primary, ::c)
        check(R.color.hql_on_accent, R.color.hql_accent, ::c)
        check(R.color.hql_accent, R.color.hql_accent_container, ::c)
        check(R.color.hql_error, R.color.hql_error_container, ::c)
    }

    private fun check(text: Int, ground: Int, c: (Int) -> Int) {
        val r = androidx.core.graphics.ColorUtils.calculateContrast(c(text), c(ground))
        assertTrue(app.resources.getResourceEntryName(text) + " auf " + app.resources.getResourceEntryName(ground) + ": " + r, r >= 4.5)
    }

    @Test
    fun fontsAreThere() {
        assertNotNull(app.resources.getFont(R.font.hql_hanken_400))
        assertNotNull(app.resources.getFont(R.font.hql_sans))
    }
}
