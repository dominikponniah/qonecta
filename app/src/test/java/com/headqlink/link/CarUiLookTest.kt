package com.headqlink.link

import android.app.Application
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import com.andrerinas.openheadunit.R
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.ConscryptMode
import java.time.Duration

/** Neue Oberfläche: Spalte fest neben Android Auto, Panels darüber, Sperren während der Fahrt, Wechsel im Betrieb. */
@RunWith(RobolectricTestRunner::class)
@ConscryptMode(ConscryptMode.Mode.OFF)
@Config(sdk = [35], application = Application::class)
class CarUiLookTest {
    private val regions = ArrayList<Pair<Int, Int>>()
    private val context: Application = RuntimeEnvironment.getApplication()
    private var ui: CarUi? = null

    private fun start(look: Int, w: Int = 1920, h: Int = 882): CarUi {
        Str.init(context)
        com.headqlink.link.Config(context).setCarLook(look)
        val u = CarUi(context, w, h, 320, 200, 1f, object : CarUi.Listener {
            override fun onAaVisible(visible: Boolean) {}
            override fun onAaRegion(x: Int, w: Int) { regions.add(x to w) }
        })
        ui = u
        CarUi::class.java.getDeclaredField("current").apply { isAccessible = true }.set(null, u)
        CarUi::class.java.getDeclaredMethod("buildRoot", android.content.Context::class.java).apply { isAccessible = true }.invoke(u, context)
        open("aa")
        return u
    }

    private fun open(name: String) {
        CarUi::class.java.getDeclaredMethod("open", String::class.java).apply { isAccessible = true }.invoke(ui, name)
        settle()
    }

    private fun settle() = shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(600))

    @Suppress("UNCHECKED_CAST")
    private fun <T> field(name: String): T = CarUi::class.java.getDeclaredField(name).apply { isAccessible = true }.get(ui) as T

    private fun parked(on: Boolean) = field<DriveState>("drive").update(true, if (on) 0.0 else 50.0, android.os.SystemClock.elapsedRealtime())

    private fun find(v: View, tag: String): View? {
        if (v.tag == tag) return v
        if (v is ViewGroup) for (i in 0 until v.childCount) find(v.getChildAt(i), tag)?.let { return it }
        return null
    }

    @After fun close() {
        ui?.stop()
        settle()
        CarTheme.setLook(context, Look.CLASSIC)
    }

    @Test fun androidAutoKeepsItsPlaceWhateverOpens() {
        for (look in Look.ALL.drop(1)) {
            regions.clear()
            start(look)
            for (s in CarColumn.NAV) {
                open(s)
                assertEquals("Stil $look", s, field<CarColumn>("column").selected())
                assertEquals(if (s == "aa") null else s, field<String?>("sheetName"))
            }
            open("aa")
            assertTrue("$regions", regions.isNotEmpty() && regions.all { it == (520 to 1400) })
            ui!!.stop()
            settle()
        }
    }

    @Test fun touchesOnThePanelAreOurs() {
        val u = start(Look.CALM)
        // Links von Android Auto (die Spalte) gehört ohnehin uns: das regelt die Region, nicht floatHit.
        assertFalse(u.floatHit(1400f, 400f))
        open("apps")
        assertTrue(u.floatHit(1400f, 400f))
        assertFalse(u.floatHit(700f, 400f))
        assertTrue(field<Boolean>("aaShown"))
        open("aa")
        assertFalse(u.floatHit(1400f, 400f))
    }

    @Test fun whatNeedsTheEyesOpensOnlyWhileParked() {
        start(Look.BOLD)
        for (s in AppsSheet.PARKED) {
            open(s)
            assertEquals(s, "apps", field<String?>("sheetName"))
            assertTrue(s, field<Boolean>("aaShown"))
        }
        assertFalse(find(field("root"), "games")!!.isEnabled)
        parked(true)
        open("apps")
        assertTrue(find(field("root"), "games")!!.isEnabled)
        find(field("root"), "games")!!.performClick()
        settle()
        assertEquals("games", field<String?>("screenName"))
        assertNull(field<String?>("sheetName"))
        assertFalse(field<Boolean>("aaShown"))
    }

    @Test fun theStyleChangesLiveAndBack() {
        start(Look.CLASSIC)
        assertNull(field<CarColumn?>("column"))
        assertEquals(320, field<Int>("panelW"))
        CarUi.applyLook(Look.TILES)
        settle()
        assertNotNull(field<CarColumn?>("column"))
        assertEquals(520, (field<View>("panel").layoutParams as FrameLayout.LayoutParams).width)
        assertEquals(520 to 1400, regions.last())
        open("radio")
        CarUi.applyLook(Look.TEXT)
        settle()
        assertEquals("radio", field<String?>("sheetName"))
        CarUi.applyLook(Look.CLASSIC)
        settle()
        assertNull(field<CarColumn?>("column"))
        assertEquals("radio", field<String?>("screenName"))
        assertEquals(320, field<Int>("panelW"))
        assertEquals(CarKit.SYSTEM_MEDIUM, CarKit.MEDIUM)
    }

    @Test fun anOpenPanelFollowsTheColumnToTheOtherSide() {
        val u = start(Look.TILES)
        open("apps")
        // Wie applyPanelRight: Seite setzen und neu aufbauen.
        CarUi::class.java.getDeclaredField("panelRight").apply { isAccessible = true }.setBoolean(u, true)
        CarUi::class.java.getDeclaredMethod("rebuild").apply { isAccessible = true }.invoke(u)
        settle()
        assertEquals(0 to 1400, regions.last())
        assertTrue(u.floatHit(1300f, 400f))
        assertFalse(u.floatHit(480f, 400f))
        assertEquals(496, (field<View>("sheet").layoutParams as FrameLayout.LayoutParams).leftMargin)
    }

    private fun <T : View> all(v: View, type: Class<T>): List<T> =
        (if (type.isInstance(v)) listOf(type.cast(v)!!) else emptyList()) +
            (if (v is ViewGroup) (0 until v.childCount).flatMap { all(v.getChildAt(it), type) } else emptyList())

    private fun button(label: Int) = all(field<View>("root"), View::class.java).single { it.contentDescription == Str.get(label) }

    @Test fun theRoutePanelAsksForVoiceWhileMovingAndKeepsTheDetailsReachable() {
        start(Look.CALM)
        // An einem Fenster: sonst laufen die Zeitgeber der Ansichten nicht.
        org.robolectric.Robolectric.setupActivity(android.app.Activity::class.java).setContentView(field<View>("root"))
        // Der Sekundentakt fragt die Sensoren: hier entscheidet der Test, ob das Auto fährt.
        var kmh = 50.0
        CarUi::class.java.getDeclaredField("drive").apply { isAccessible = true }.set(ui, object : DriveState() {
            override fun update(live: Boolean, v: Double, nowMs: Long) = super.update(true, kmh, nowMs)
        })
        CarUi::class.java.getDeclaredField("column").apply { isAccessible = true }.get(ui)
            .let { c -> CarColumn::class.java.getDeclaredField("actions").apply { isAccessible = true }.get(c) as CarColumn.Actions }
            .tab(CarColumn.TAB_ROUTE)
        settle()
        assertEquals("route", field<String?>("sheetName"))
        assertTrue(button(R.string.hql_rt_say).isEnabled)
        assertFalse(button(R.string.hql_rt_type).isEnabled)
        assertFalse(button(R.string.hql_rt_details).isEnabled)
        kmh = 0.0
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(2200))
        button(R.string.hql_rt_type).performClick()
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(800))
        assertEquals("car", field<String?>("sheetName"))
        assertEquals(View.VISIBLE, all(field<View>("root"), CarKeyboard::class.java).single().visibility)
        // Beim Losfahren verschwindet die Tastatur.
        kmh = 50.0
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(2500))
        assertEquals(View.GONE, all(field<View>("root"), CarKeyboard::class.java).single().visibility)
    }

    private fun call(rings: Boolean) = CallFeed.Call().apply { key = "k"; name = "Anna"; ringing = rings }

    @Test fun aCallShowsItsCardOverTheMapAndLeavesWithIt() {
        val u = start(Look.CALM)
        assertFalse(u.floatHit(1800f, 100f))
        CallFeed.setForTest(call(true))
        settle()
        assertTrue(u.floatHit(1800f, 100f))
        assertFalse(u.floatHit(1100f, 100f))
        button(R.string.hql_ph_answer).performClick()
        // Ohne Taste der Telefon-App sagt die Karte, dass es nur am Handy geht.
        assertTrue(all(field<View>("root"), android.widget.TextView::class.java).any { it.text == Str.get(R.string.hql_ph_on_phone) })
        // Klingeln auch über einem Panel, das Gespräch nur über der Karte.
        open("radio")
        assertNotNull(field<View?>("callCard"))
        CallFeed.setForTest(call(false))
        settle()
        assertNull(field<View?>("callCard"))
        open("aa")
        assertNotNull(field<View?>("callCard"))
        button(R.string.hql_ph_hangup)
        CallFeed.setForTest(null)
        settle()
        assertNull(field<View?>("callCard"))
        assertFalse(u.floatHit(1800f, 100f))
    }

    @Test fun thePhonePanelReplacesTheCard() {
        start(Look.TILES)
        CallFeed.setForTest(call(true))
        settle()
        open("phone")
        assertNull(field<View?>("callCard"))
        button(R.string.hql_ph_decline)
        CallFeed.setForTest(null)
        open("aa")
    }

    @Test fun theClassicStyleKeepsCallsToAndroidAuto() {
        start(Look.CLASSIC)
        CallFeed.setForTest(call(true))
        settle()
        assertNull(field<View?>("callCard"))
        CallFeed.setForTest(null)
    }

    @Test fun theRoutePanelBecomesTheRouteTabInTheClassicStyle() {
        start(Look.CALM)
        open("route")
        CarUi.applyLook(Look.CLASSIC)
        settle()
        assertEquals("car", field<String?>("screenName"))
        assertEquals(CarColumn.TAB_ROUTE, CarHubScreen.lastTab())
    }

    @Test fun smallScreensStayClassic() {
        start(Look.TILES, 1280, 720)
        assertNull(field<CarColumn?>("column"))
        assertEquals(Look.CLASSIC, CarTheme.look())
    }
}
