package com.headqlink.link

import com.anthropic.core.jsonMapper
import com.anthropic.models.beta.messages.BetaMessage
import com.anthropic.models.beta.messages.MessageCreateParams
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.ConscryptMode

/** Der Assistent: was Claude auslösen darf, was gesperrt ist und was das Handy verlässt. */
@RunWith(RobolectricTestRunner::class)
@ConscryptMode(ConscryptMode.Mode.OFF)
@Config(sdk = [35], application = android.app.Application::class, qualifiers = "de-rDE")
class AssistantTest {
    private class Env : AssistantTools.Env {
        var clock = 1000L
        var drives = false
        var allowed = false
        var on = true
        var book: List<PhoneBook.Entry>? = listOf()
        var hits = listOf<RoutePlanner.Place>()
        var places = listOf<SavedPlaces.Saved>()
        var info: RouteInfo? = null
        val went = mutableListOf<String>()
        override fun car(): CarCloud.Snapshot? = null
        override fun route() = info
        override fun saved() = places
        override fun search(q: String) = hits
        override fun go(to: RoutePlanner.Place, via: List<RoutePlanner.Place>?, round: Boolean) { went.add(to.name) }
        override fun contacts() = book
        override fun commandsOn() = on
        override fun moving() = drives
        override fun locationAllowed() = allowed
        override fun position() = doubleArrayOf(47.123456, 8.654321)
        override fun now() = clock
    }

    private val env = Env()
    private lateinit var tools: AssistantTools

    private fun entry(n: String, nr: String, id: Long) = PhoneBook.Entry().apply { name = n; number = nr; contact = id }
    private fun place(n: String) = RoutePlanner.Place().apply { name = n; detail = ""; lat = 47.0; lon = 8.0 }

    @Before
    fun setUp() {
        Str.init(RuntimeEnvironment.getApplication())
        ClaudeCompanion.reset()
        tools = AssistantTools(env)
    }

    @After
    fun tearDown() = ClaudeCompanion.reset()

    // ---------------------------------------------------------------- die Sperre

    @Test
    fun onlyHarmlessCommandsAreAllowed() {
        val ok = CarCommand.Kind.values().filter { AssistantGate.allowed(it) }.toSet()
        assertEquals(setOf(CarCommand.Kind.LOCK, CarCommand.Kind.CLIMATE_ON, CarCommand.Kind.CLIMATE_OFF, CarCommand.Kind.DEFROST,
            CarCommand.Kind.FIND), ok)
        for (k in CarCommand.Kind.values().filter { it !in ok }) {
            assertFalse(tools.gate.propose(CarCommand(k), 0))
            assertTrue(tools.run(AssistantTools.COMMAND, mapOf("command" to k.name.lowercase(), "temperature_c" to 0)).error)
            assertNull(tools.gate.current(env.clock))
        }
    }

    @Test
    fun anActionIsTakenOnceAndExpires() {
        val g = AssistantGate()
        g.propose(CarCommand(CarCommand.Kind.LOCK), 0)
        val p = g.current(0)
        assertSame(p, g.take(p, 1))
        assertNull(g.take(p, 2))
        g.propose(CarCommand(CarCommand.Kind.LOCK), 0)
        val late = g.current(0)
        assertNull(g.take(late, AssistantGate.VALID_MS))
        // Durch eine andere Aktion ersetzt: das alte «Ja» gilt nicht für die neue.
        g.propose(CarCommand(CarCommand.Kind.LOCK), 0)
        val old = g.current(0)
        g.propose(entry("Anna", "1", 1), 0)
        assertNull(g.take(old, 1))
        assertNotNull(g.current(1))
        assertNull(g.take(null, 1))
    }

    @Test
    fun onlyAPlainYesConfirms() {
        val yes = Str.get(com.andrerinas.openheadunit.R.string.hql_as_yes)
        val no = Str.get(com.andrerinas.openheadunit.R.string.hql_as_no)
        for (t in listOf("Ja", "ja bitte", "Ja!", "Bestätigen")) assertEquals(t, AssistantGate.Answer.YES, AssistantGate.answer(t, yes, no))
        for (t in listOf("Nein", "nein danke", "Abbrechen")) assertEquals(t, AssistantGate.Answer.NO, AssistantGate.answer(t, yes, no))
        for (t in listOf("", "Anna anrufen", "ja aber zuerst Peter", "jaguar", "nein ruf Peter an")) {
            assertEquals(t, AssistantGate.Answer.OTHER, AssistantGate.answer(t, yes, no))
        }
        assertEquals(AssistantGate.Answer.YES, AssistantGate.answer("是的", "是|是的", "不"))
        assertEquals(AssistantGate.Answer.OTHER, AssistantGate.answer("不是", "是|是的", "不"))
    }

    @Test
    fun aSpokenPlaceInTheListIsUnderstood() {
        val w = Str.get(com.andrerinas.openheadunit.R.string.hql_as_ordinals)
        assertEquals(1, AssistantGate.pick("das zweite", w, 3))
        assertEquals(0, AssistantGate.pick("Nummer 1", w, 3))
        assertEquals(-1, AssistantGate.pick("das vierte", w, 3))
        assertEquals(-1, AssistantGate.pick("eins oder zwei", w, 3))
        assertEquals(-1, AssistantGate.pick("wie weit ist es bis zur zweiten Ausfahrt", w, 3))
    }

    @Test
    @Config(qualifiers = "en")
    fun everyLanguageHasFourPlacesAndItsOwnYes() {
        for (tag in listOf("en", "es", "pt-BR", "pt-PT", "it", "fr", "de", "nl", "zh-CN")) {
            val app = RuntimeEnvironment.getApplication()
            val conf = android.content.res.Configuration(app.resources.configuration).apply { setLocale(java.util.Locale.forLanguageTag(tag)) }
            val r = app.createConfigurationContext(conf).resources
            assertEquals(tag, 4, r.getString(com.andrerinas.openheadunit.R.string.hql_as_ordinals).split(";").size)
            val yes = r.getString(com.andrerinas.openheadunit.R.string.hql_as_yes)
            val no = r.getString(com.andrerinas.openheadunit.R.string.hql_as_no)
            for (w in yes.split("|")) assertEquals("$tag $w", AssistantGate.Answer.YES, AssistantGate.answer(w, yes, no))
            for (w in no.split("|")) assertEquals("$tag $w", AssistantGate.Answer.NO, AssistantGate.answer(w, yes, no))
        }
    }

    // ---------------------------------------------------------------- die Werkzeuge

    @Test
    fun aCallIsOnlyPreparedAndTheContactStaysOnThePhone() {
        env.book = listOf(entry("Anna Muster", "0790000000", 1), entry("Beat Beispiel", "0440000000", 2))
        val r = tools.run(AssistantTools.CALL, mapOf("who" to "Anna"))
        assertFalse(r.error)
        assertFalse(r.text, r.text.contains("Muster") || r.text.contains("079"))
        assertEquals("0790000000", tools.gate.current(env.clock)!!.contact.number)
    }

    @Test
    fun severalContactsAreForTheUserToPick() {
        env.book = (1..6L).map { entry("Anna Muster$it", "07$it", it) }
        env.drives = true
        val r = tools.run(AssistantTools.CALL, mapOf("who" to "Anna"))
        assertFalse(r.text.contains("Muster"))
        assertNull(tools.gate.current(env.clock))
        assertEquals(AssistantTools.MAX_CHOICES_MOVING, tools.contacts()!!.size)
        env.book = null
        assertTrue(tools.run(AssistantTools.CALL, mapOf("who" to "Anna")).error)
    }

    @Test
    fun commandsNeedTheSettingAndFindingNeedsAParkedCar() {
        env.on = false
        assertTrue(tools.run(AssistantTools.COMMAND, mapOf("command" to "lock", "temperature_c" to 0)).error)
        env.on = true
        env.drives = true
        assertTrue(tools.run(AssistantTools.COMMAND, mapOf("command" to "find", "temperature_c" to 0)).error)
        assertNull(tools.gate.current(env.clock))
        tools.run(AssistantTools.COMMAND, mapOf("command" to "climate_on", "temperature_c" to 99))
        assertEquals(CarCommand.TEMP_MAX, tools.gate.current(env.clock)!!.command.tempC)
        tools.run(AssistantTools.COMMAND, mapOf("command" to "climate_on", "temperature_c" to 0))
        assertEquals(CarCommand.TEMP_DEFAULT, tools.gate.current(env.clock)!!.command.tempC)
    }

    @Test
    fun placesAndLocationNeedConsent() {
        env.hits = listOf(place("Hallenbad Beispielstadt"))
        env.info = RouteInfo.of("Beispielstadt, Musterland", 42.0, 1800.0, false, null, null, 0)
        assertTrue(tools.run(AssistantTools.LOCATION, mapOf()).error)
        assertFalse(tools.run(AssistantTools.DESTINATION, mapOf("query" to "Hallenbad")).text.contains("Beispielstadt"))
        assertFalse(tools.run(AssistantTools.ROUTE, mapOf()).text.contains("Beispielstadt"))
        assertFalse(ClaudeCompanion.tools(false, false).any { it.name() == AssistantTools.LOCATION })
        env.allowed = true
        val l = tools.run(AssistantTools.LOCATION, mapOf()).text
        assertTrue(l, l.contains("47.12") && !l.contains("47.123"))
        assertTrue(tools.run(AssistantTools.DESTINATION, mapOf("query" to "Hallenbad")).text.contains("Beispielstadt"))
        assertTrue(tools.run(AssistantTools.ROUTE, mapOf()).text.contains("Beispielstadt"))
        assertTrue(ClaudeCompanion.tools(true, true).any { it.name() == AssistantTools.LOCATION })
        assertFalse("Einwilligung ist von Haus aus aus", ClaudeCompanion.location(RuntimeEnvironment.getApplication()))
    }

    @Test
    fun aSavedPlaceStartsAtOnceAndASearchWaitsForTheUser() {
        env.places = SavedPlaces.parse(SavedPlaces.setTagged("", place("Musterweg 1"), SavedPlaces.HOME))
        env.hits = listOf(place("Bahnhof"))
        tools.run(AssistantTools.DESTINATION, mapOf("query" to "nach Hause"))
        assertEquals(1, env.went.size)
        assertNotNull(tools.takeWent())
        tools.run(AssistantTools.DESTINATION, mapOf("query" to "Bahnhof"))
        assertEquals(1, env.went.size)
        tools.choose(tools.places()!![0])
        assertEquals("Bahnhof", env.went.last())
        assertNull(tools.places())
    }

    @Test
    fun aClosedPanelDoesNothingMore() {
        env.book = listOf(entry("Anna Muster", "1", 1))
        tools.close()
        assertTrue(tools.run(AssistantTools.CALL, mapOf("who" to "Anna")).error)
        assertNull(tools.gate.current(env.clock))
    }

    // ---------------------------------------------------------------- das Gespräch

    private fun message(stop: String, vararg content: String): BetaMessage = jsonMapper().readValue(
        """{"id":"msg_1","type":"message","role":"assistant","model":"claude-opus-5-5","content":[${content.joinToString(",")}],
           "stop_reason":"$stop","stop_sequence":null,"usage":{"input_tokens":1,"output_tokens":1}}""", BetaMessage::class.java)

    private fun text(s: String) = """{"type":"text","text":"$s"}"""
    private fun use(id: String, name: String, input: String) = """{"type":"tool_use","id":"$id","name":"$name","input":$input}"""

    private val sent = mutableListOf<MessageCreateParams>()
    private fun sender(vararg answers: BetaMessage): ClaudeCompanion.Sender {
        val left = answers.toMutableList()
        return ClaudeCompanion.Sender { p -> sent.add(p); left.removeAt(0) }
    }

    @Test
    fun aToolIsRunAndItsResultGoesBack() {
        val r = ClaudeCompanion.converse(sender(message("tool_use", use("t1", "get_route", "{}")), message("end_turn", text("Keine Route."))),
            false, "Wie lange noch?", "", tools)
        assertEquals(ClaudeCompanion.Outcome.OK, r.outcome)
        assertEquals("Keine Route.", r.text)
        assertEquals(2, sent.size)
        val back = sent[1].messages().last().content().get().contentBlockParams().get()
        assertEquals("t1", back.single().toolResult().get().toolUseId())
        assertEquals(3, sent[1].messages().size)
        assertTrue(sent[0].tools().get().isNotEmpty())
    }

    @Test
    fun aProposalStopsTheLoopAndEveryCallGetsItsResult() {
        env.book = listOf(entry("Anna Muster", "1", 1))
        val r = ClaudeCompanion.converse(sender(message("tool_use", use("t1", "propose_call", """{"who":"Anna"}"""),
            use("t2", "get_route", "{}")), message("end_turn", text("Gern."))), false, "Ruf Anna an", "", tools)
        assertEquals(ClaudeCompanion.Outcome.OK, r.outcome)
        assertEquals("", r.text)
        assertEquals("die App fragt nach, ohne weitere Anfrage", 1, sent.size)
        assertNotNull(tools.gate.current(env.clock))
        ClaudeCompanion.converse(sender(message("end_turn", text("Gern."))), false, "Danke", "", tools)
        val results = sent[1].messages()[2].content().get().contentBlockParams().get()
        assertEquals(listOf("t1", "t2"), results.map { it.toolResult().get().toolUseId() })
    }

    @Test
    fun aCutOffOrRefusedCallIsNeverRunAndLeavesNoTrace() {
        env.book = listOf(entry("Anna Muster", "1", 1))
        for (stop in listOf("max_tokens", "refusal")) {
            val r = ClaudeCompanion.converse(sender(message(stop, use("t1", "propose_call", """{"who":"Anna"}"""))), false, "Ruf Anna an", "", tools)
            assertTrue(r.outcome == ClaudeCompanion.Outcome.FAILED || r.outcome == ClaudeCompanion.Outcome.REFUSED)
            assertNull(tools.gate.current(env.clock))
        }
        sent.clear()
        ClaudeCompanion.converse(sender(message("end_turn", text("Hallo."))), false, "Hallo", "", tools)
        assertEquals(1, sent[0].messages().size)
    }

    @Test
    fun anEndlessToolLoopEnds() {
        val r = ClaudeCompanion.converse(ClaudeCompanion.Sender { p -> sent.add(p); message("tool_use", use("t${sent.size}", "get_route", "{}")) },
            false, "Hm", "", tools)
        assertEquals(ClaudeCompanion.Outcome.FAILED, r.outcome)
        assertEquals(ClaudeCompanion.MAX_ROUNDS + 1, sent.size)
    }

    @Test
    fun theClassicCompanionHasNoToolsAndConsentStartsANewConversation() {
        ClaudeCompanion.converse(sender(message("end_turn", text("Hallo."))), true, "Hallo", "", null)
        assertFalse(sent[0].tools().isPresent)
        ClaudeCompanion.converse(sender(message("end_turn", text("Hallo."))), false, "Hallo", "", tools)
        assertEquals(1, sent[1].messages().size)
        env.allowed = true
        ClaudeCompanion.converse(sender(message("end_turn", text("Hallo."))), false, "Hallo", "", tools)
        assertEquals(1, sent[2].messages().size)
    }

    @Test
    fun theSchemasAreClosedAndOfferNoBlockedCommand() {
        for (t in ClaudeCompanion.tools(true, true)) {
            val json = jsonMapper().writeValueAsString(t)
            assertTrue(json, json.contains("\"additionalProperties\":false") && json.contains("\"strict\":true"))
            for (w in listOf("\"unlock", "\"trunk", "\"windows", "\"cable")) assertFalse(json, json.contains(w))
        }
    }

    // ---------------------------------------------------------------- das Panel

    /** Ein vorbereiteter Klimabefehl im Panel; liefert, was nach dem Gesagten beim Auto ankommt. */
    private fun sentAfter(vararg words: String): List<CarCommand> {
        val got = java.util.Collections.synchronizedList(mutableListOf<CarCommand>())
        CarOrders.carForTest = object : CarOrders.Car {
            override fun command(c: CarCommand): Boolean { got.add(c); return true }
            override fun readLocked(): Boolean? = null
            override fun pause(ms: Long) {}
        }
        CarTheme.setLook(RuntimeEnvironment.getApplication(), Look.CALM)
        AssistantSheet.preview = "fahrzeug"
        val sheet = AssistantSheet()
        try {
            sheet.create(object : CarScreen.Host {
                override fun context() = RuntimeEnvironment.getApplication()
                override fun setContent(v: android.view.View) {}
                override fun width() = 1000
                override fun height() = 900
                override fun post(r: Runnable) = r.run()
                override fun setFullscreen(on: Boolean) {}
            })
            val heard = AssistantSheet::class.java.getDeclaredMethod("heard", String::class.java).apply { isAccessible = true }
            for (w in words) heard.invoke(sheet, w)
            for (i in 0 until 100) {
                if (Thread.getAllStackTraces().keys.none { it.name == "assistant-command" || it.name == "hql-assistant" }) break
                Thread.sleep(20)
            }
        } finally {
            sheet.destroy()
            AssistantSheet.preview = null
            CarOrders.carForTest = null
            CarTheme.setLook(RuntimeEnvironment.getApplication(), Look.CLASSIC)
        }
        return got.toList()
    }

    @Test
    fun aCommandLeavesOnlyAfterASpokenYesAndOnlyOnce() {
        assertEquals(1, sentAfter("Ja").size)
        assertEquals(1, sentAfter("Ja", "Ja").size)
        assertEquals(0, sentAfter().size)
        assertEquals(0, sentAfter("Nein").size)
        assertEquals(0, sentAfter("Nein", "Ja").size)
        assertEquals(0, sentAfter("Wie wird das Wetter", "Ja").size)
    }
}
