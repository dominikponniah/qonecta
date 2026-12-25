package com.headqlink.link

import android.app.Activity
import android.app.Application
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.ImageView
import android.widget.TextView
import com.google.android.material.bottomnavigation.BottomNavigationView
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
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
import java.time.Duration

/** Der Assistent auf dem Handy: was er auslösen darf, was er sagt und wohin er führt. */
@RunWith(RobolectricTestRunner::class)
@ConscryptMode(ConscryptMode.Mode.OFF)
@Config(sdk = [35], application = Application::class, qualifiers = "de-rCH-w411dp-h891dp-port-xxhdpi")
class PhoneAssistantTest {
    private val app get() = RuntimeEnvironment.getApplication()
    private val sent = java.util.Collections.synchronizedList(mutableListOf<CarCommand>())
    private val routed = mutableListOf<String>()

    @Before
    fun setUp() {
        Str.init(app)
        L.init(app)
        com.headqlink.link.Config(app).setSetupDone(true)
        ClaudeCompanion.reset()
        PhoneAssistant.forget()
        LinkState.running = false
        CarCloud.publish(app, LeapStatus.parse(JSONObject("""{"signal":{"1204":82}}""")), 0)
        CarOrders.carForTest = object : CarOrders.Car {
            override fun command(c: CarCommand): Boolean { sent.add(c); return true }
            override fun readLocked(): Boolean? = null
            override fun pause(ms: Long) {}
        }
    }

    @After
    fun tearDown() {
        CarOrders.carForTest = null
        LinkState.running = false
        ClaudeCompanion.keyFile(app).delete()
        ClaudeCompanion.reset()
        PhoneAssistant.forget()
    }

    /** Nur, damit die App einen Schlüssel sieht; es ist keiner. */
    private fun key() = ClaudeCompanion.keyFile(app).run {
        parentFile!!.mkdirs()
        writeBytes(byteArrayOf(1))
    }

    private fun page(): PhoneAssistant {
        val act = Robolectric.buildActivity(Activity::class.java).setup().get()
        act.setTheme(com.andrerinas.openheadunit.R.style.AppTheme)
        return PhoneAssistant(act, object : PhoneAssistant.Host {
            override fun route(to: RoutePlanner.Place, via: List<RoutePlanner.Place>?, round: Boolean) { routed.add(to.name) }
            override fun back() {}
        }).also { act.setContentView(it.view()); it.show() }
    }

    private fun all(v: View): List<View> =
        listOf(v) + if (v is ViewGroup) (0 until v.childCount).flatMap { all(v.getChildAt(it)) } else emptyList()

    private fun visible(v: View): Boolean {
        var x: View? = v
        while (x != null) {
            if (x.visibility != View.VISIBLE) return false
            x = x.parent as? View
        }
        return true
    }

    private fun texts(v: View) = all(v).filterIsInstance<TextView>().filter { visible(it) }.map { it.text.toString() }

    private fun tap(root: View, text: String) {
        var v: View? = all(root).filterIsInstance<TextView>().first { visible(it) && it.text.toString() == text }
        while (v != null && !v.hasOnClickListeners()) v = v.parent as? View
        v!!.performClick()
    }

    private fun tools(p: PhoneAssistant) =
        PhoneAssistant::class.java.getDeclaredField("tools").apply { isAccessible = true }.get(p) as AssistantTools

    private fun now() = android.os.SystemClock.elapsedRealtime()
    private fun ok(s: String = "") = ClaudeCompanion.Reply(ClaudeCompanion.Outcome.OK, s)

    private fun settle() {
        for (i in 0 until 100) {
            if (Thread.getAllStackTraces().keys.none { it.name == "assistant-command" || it.name == "hql-assistant" }) break
            Thread.sleep(20)
        }
        shadowOf(Looper.getMainLooper()).idle()
    }

    /** Eine vorbereitete Aktion auf der Seite. */
    private fun waiting(kind: CarCommand.Kind = CarCommand.Kind.LOCK): PhoneAssistant {
        key()
        return page().also {
            tools(it).gate.propose(CarCommand(kind), now())
            it.answered(ok())
        }
    }

    // ---------------------------------------------------------------- bestätigen

    @Test
    fun aCommandLeavesOnlyAfterATap() {
        val p = waiting()
        settle()
        assertEquals(0, sent.size)
        tap(p.view(), "Bestätigen")
        settle()
        assertEquals(listOf(CarCommand.Kind.LOCK), sent.map { it.kind })
        assertFalse(texts(p.view()).contains("Bestätigen"))
    }

    @Test
    fun yesSendsOnceAndNoSendsNothing() {
        var p = waiting()
        p.heard("Nein")
        settle()
        p.heard("Ja")
        settle()
        assertEquals(0, sent.size)
        p = waiting()
        p.heard("Ja")
        settle()
        p.heard("Ja")
        settle()
        assertEquals(1, sent.size)
    }

    @Test
    fun anotherQuestionDropsTheCommand() {
        val p = waiting()
        p.heard("Wie viel Akku habe ich?")
        settle()
        assertNull(tools(p).gate.current(now()))
        assertEquals(0, sent.size)
    }

    @Test
    fun aCommandExpiresOnThePage() {
        val p = waiting()
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(AssistantGate.VALID_MS + 1000))
        assertFalse(texts(p.view()).contains("Bestätigen"))
        p.heard("Ja")
        settle()
        assertEquals(0, sent.size)
    }

    @Test
    fun aFailedAnswerLeavesNothingToConfirm() {
        key()
        val p = page()
        tools(p).gate.propose(CarCommand(CarCommand.Kind.LOCK), now())
        p.answered(ClaudeCompanion.Reply(ClaudeCompanion.Outcome.OFFLINE, "Keine Verbindung"))
        assertNull(tools(p).gate.current(now()))
        assertTrue(texts(p.view()).contains("Keine Verbindung"))
    }

    // ---------------------------------------------------------------- fährt das Auto?

    @Test
    fun linkedToTheCarUnknownCountsAsMoving() {
        val nan = Double.NaN
        assertTrue(PhoneAssistant.moving(true, DriveState(), false, nan, false, -1, 1_000))
        assertFalse(PhoneAssistant.moving(true, DriveState(), true, 0.0, false, -1, 1_000))
        assertTrue(PhoneAssistant.moving(true, DriveState(), true, 50.0, false, -1, 1_000))
        // Ohne Verbindung: nur ein frischer Stand «fährt» aus der Cloud.
        assertFalse(PhoneAssistant.moving(false, DriveState(), false, nan, false, -1, 1_000))
        assertTrue(PhoneAssistant.moving(false, DriveState(), false, nan, true, 60_000, 1_000))
        assertFalse(PhoneAssistant.moving(false, DriveState(), false, nan, true, PhoneAssistant.CLOUD_FRESH_MS, 1_000))
    }

    @Test
    fun noTypingWhileDriving() {
        key()
        LinkState.running = true
        val p = page()
        val field = all(p.view()).filterIsInstance<EditText>().single()
        assertFalse(field.isEnabled)
        assertFalse(field.isFocusable)
        assertEquals("Während der Fahrt nur Sprache", field.hint.toString())
        p.answered(ok("Ja, das reicht.\n\nEin langer zweiter Absatz."))
        assertTrue(texts(p.view()).contains("Ja, das reicht."))
        assertFalse(texts(p.view()).contains("Ein langer zweiter Absatz."))
    }

    // ---------------------------------------------------------------- die Probe-Route

    private class Env : AssistantTools.Env {
        var allowed = false
        var trip: AssistantTools.Trip? = PhoneAssistant.trip(SampleRoute.plan(), SampleRoute.charge(0))
        val went = mutableListOf<String>()
        override fun car(): CarCloud.Snapshot = CarCloud.car()
        override fun route(): RouteInfo? = null
        override fun saved() = listOf<SavedPlaces.Saved>()
        override fun search(q: String) = listOf(RoutePlanner.Place().apply { name = "Musterflughafen"; detail = ""; lat = 47.4; lon = 8.5 })
        override fun go(to: RoutePlanner.Place, via: List<RoutePlanner.Place>?, round: Boolean) { went.add(to.name) }
        override fun contacts(): List<PhoneBook.Entry>? = null
        override fun commandsOn() = true
        override fun moving() = false
        override fun locationAllowed() = allowed
        override fun position() = doubleArrayOf(Double.NaN, Double.NaN)
        override fun now() = 1L
        override fun check(to: RoutePlanner.Place) = trip
    }

    @Test
    fun aCheckedTripIsOnlyOfferedAndItsPlaceStaysOnThePhone() {
        val env = Env()
        val t = AssistantTools(env, true)
        val r = t.run(AssistantTools.CHECK, mapOf("place" to "Flughafen"))
        assertFalse(r.text, r.error || r.text.contains("Muster"))
        val o = JSONObject(r.text)
        assertEquals(236, o.getInt("distance_km"))
        assertEquals(82, o.getInt("battery_now_percent"))
        assertEquals(28, o.getInt("battery_at_arrival_without_charging_percent"))
        assertEquals(54, o.getInt("battery_needed_percent"))
        assertEquals("nichts gestartet", 0, env.went.size)
        assertEquals("Musterflughafen", t.takeOffer()!!.place.name)
        assertNull(t.takeOffer())
        assertEquals(listOf("Musterflughafen, 236\u00A0km", "4\u00A0°C"), t.takeSources().map { it.value })
        env.allowed = true
        assertTrue(t.run(AssistantTools.CHECK, mapOf("place" to "Flughafen")).text.contains("Musterflughafen"))
    }

    @Test
    fun withoutBatteryLevelNoBatteryIsInvented() {
        val t = AssistantTools(Env().apply { trip = PhoneAssistant.trip(SampleRoute.plan(), null) }, true)
        val r = t.run(AssistantTools.CHECK, mapOf("place" to "Flughafen"))
        assertFalse(r.text, r.text.contains("percent"))
        val none = AssistantTools(Env().apply { trip = null }, true)
        assertTrue(none.run(AssistantTools.CHECK, mapOf("place" to "Flughafen")).error)
        assertNull(none.takeOffer())
    }

    @Test
    fun theCarHasNoTripCheck() {
        assertTrue(AssistantTools(Env()).run(AssistantTools.CHECK, mapOf("place" to "Flughafen")).error)
        assertFalse(ClaudeCompanion.tools(true, false).any { it.name() == AssistantTools.CHECK })
        assertTrue(ClaudeCompanion.tools(false, true).any { it.name() == AssistantTools.CHECK })
        assertFalse(ClaudeCompanion.assistantPrompt(false, false).contains("phone app for a Leapmotor"))
    }

    @Test
    fun answersKeepTheirParagraphsWithoutMarkdown() {
        assertEquals("Ja, das reicht.\n\nEs bleiben 28 %.", ClaudeCompanion.readable("**Ja, das reicht.**\n\nEs bleiben 28 %.\n"))
        assertEquals("", ClaudeCompanion.readable(null))
    }

    // ---------------------------------------------------------------- der Weg durch die App

    private fun home() = Robolectric.buildActivity(HomeActivity::class.java, HomeActivity.openIntent(app)).setup().get()

    @Test
    fun theFieldOnTheCarPageOpensTheAssistantAndBackReturns() {
        key()
        val a = home()
        val root = a.window.decorView
        tap(root, "Frage oder Ziel sagen")
        assertTrue(texts(root).contains("Was möchtest du wissen?"))
        assertTrue("Sprachbefehl ohne KI bleibt", texts(root).contains("Fahrzeugbefehl sprechen"))
        assertEquals(HomeActivity.PAGE_CAR, all(root).filterIsInstance<BottomNavigationView>().single().selectedItemId)
        a.onBackPressed()
        assertFalse(a.isFinishing)
        assertFalse(texts(root).contains("Was möchtest du wissen?"))
        assertTrue(texts(root).contains("Frage oder Ziel sagen"))
    }

    @Test
    fun withoutAKeyThePageExplainsAndTheOldVoiceCommandStays() {
        val p = page()
        val t = texts(p.view())
        assertTrue(t.contains("API-Schlüssel hinterlegen"))
        assertTrue(t.contains("Fahrzeugbefehl sprechen"))
        assertFalse(all(p.view()).filterIsInstance<EditText>().any { visible(it) })
        assertTrue(all(p.view()).filterIsInstance<ImageView>().filter { visible(it) && it.isClickable }.all { !it.contentDescription.isNullOrEmpty() })
        // In «Mehr» in jedem Modus erreichbar.
        assertNotNull(PhoneMore.car(com.headqlink.link.Config(app), false).firstOrNull { it.id == 22 })
    }

    @Test
    fun aCheckedTripOpensTheRoutePage() {
        key()
        val p = page()
        val t = tools(p)
        AssistantTools::class.java.getDeclaredField("offer").apply { isAccessible = true }
            .set(t, AssistantTools.Offer(RoutePlanner.Place().apply { name = "Musterflughafen" }, PhoneAssistant.trip(SampleRoute.plan(), SampleRoute.charge(0))))
        p.answered(ok("Ja, das reicht."))
        assertEquals(0, routed.size)
        tap(p.view(), "Route ohne Ladestopp öffnen")
        assertEquals(listOf("Musterflughafen"), routed)
    }
}
