package com.headqlink.link

import android.app.Activity
import android.app.Application
import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import com.google.android.material.bottomnavigation.BottomNavigationView
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.ConscryptMode
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.io.FileOutputStream
import java.time.Duration
import java.util.Locale

/**
 * Bilder der Handy-App, hell und dunkel, mit erfundenen Daten: gradlew :app:testGithubDebugUnitTest
 * --tests "*PhoneTabsRender*" -Ppreview. PNG in app/build/preview/handy_*.png; ohne -Ppreview übersprungen.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@ConscryptMode(ConscryptMode.Mode.OFF)
@Config(sdk = [35], application = Application::class, qualifiers = "de-rCH-w411dp-h891dp-port-xxhdpi")
class PhoneTabsRenderTest {
    @Test
    fun day() = render("tag")

    @Test
    @Config(qualifiers = "de-rCH-w411dp-h891dp-port-night-xxhdpi")
    fun night() = render("nacht")

    private fun render(tag: String) {
        assumeTrue(System.getProperty("hql.preview") == "1")
        val dir = File(System.getProperty("hql.preview.dir")!!).apply { mkdirs() }
        Locale.setDefault(Locale.forLanguageTag("de-CH"))
        val app = RuntimeEnvironment.getApplication()
        Str.init(app)
        val cfg = com.headqlink.link.Config(app)
        cfg.setSetupDone(true)
        cfg.setCurrencyChoice("CHF")
        Money.init(app)
        cfg.setMode(com.headqlink.link.Config.MODE_AA_EXT)
        val acc = File(app.noBackupFilesDir, "carcloud").apply { mkdirs() }
        for (n in listOf("identity.bin", "session.bin")) File(acc, n).writeBytes(byteArrayOf(1, 2, 3, 4))
        // Befehle eingeschaltet, Schloss bekannt; das Auto ist erfunden.
        CarCloudStore.boxForTest = LockButtonTest.MemBox()
        cfg.putBool(CarOrders.K_ENABLED, true)
        CarCloudStore(app).savePin("1234")
        CarCloud.publish(app, LeapStatus.parse(org.json.JSONObject("""{"signal":{"1204":82,"2188":377,"1298":1,"1318":12480,
            "1349":19,"1182":14,"2646":250,"2653":250,"2660":260,"2667":260,"1277":0,"1278":0,"1279":0,"1280":0,"1281":0}}""")), 0)
        CarOrders.noteLock(app, true, System.currentTimeMillis())
        // Fahrten aus der Demonstration.
        DemoMode.enable(false, 0.0)
        val trips = TripLog.recent(app, 50)
        DemoMode.disable()
        try {
            shots(app, dir, tag, trips)
        } finally {
            CarCloudStore.boxForTest = null
        }
    }

    private fun shots(app: Application, dir: File, tag: String, trips: List<TripLog.Trip>) {
        val a = Robolectric.buildActivity(HomeActivity::class.java, HomeActivity.openIntent(app)).setup().get()
        idle(600)
        val nav = find(a.window.decorView)!!
        val car = HomeActivity::class.java.getDeclaredField("phoneCar").apply { isAccessible = true }.get(a) as PhoneCar
        for (p in listOf(PhoneCar.Page.CHARGE, PhoneCar.Page.USAGE, PhoneCar.Page.STATE)) {
            car.open(p)
            Thread.sleep(500)
            idle(300)
            save(a, File(dir, "handy_auto_${p.name.lowercase()}_$tag.png"))
        }
        car.back()
        for ((name, page) in listOf("auto" to 3, "route" to 4, "fahrten" to 1, "mehr" to 5)) {
            nav.selectedItemId = page
            // Die Seite „Fahrten" liest in einem eigenen Thread.
            idle(200)
            Thread.sleep(1000)
            idle(600)
            if (page == 3) {
                val f = PhoneCar::class.java
                f.getDeclaredField("appTrips").apply { isAccessible = true }.set(car, trips)
                f.getDeclaredMethod("paintRows").apply { isAccessible = true }.invoke(car)
                idle(100)
            }
            save(a, File(dir, "handy_${name}_$tag.png"))
        }
        // Fahrten mit erfundenen Werten: Reiter und Unterseiten.
        nav.selectedItemId = 1
        val ins = HomeActivity::class.java.getDeclaredField("insights").apply { isAccessible = true }.get(a) as PhoneInsights
        Thread.sleep(500)
        idle(300)
        val d = PhoneInsights.Data()
        d.trips = SampleRoute.trips()
        d.price = 0.27
        d.account = true
        d.cloud = CarCloud.car()
        PhoneInsights::class.java.getDeclaredField("data").apply { isAccessible = true }.set(ins, d)
        for (t in PhoneInsights.Tab.values()) {
            ins.select(t)
            save(a, File(dir, "handy_fahrten_${t.name.lowercase()}_$tag.png"))
        }
        for (p in listOf(PhoneInsights.Page.ALL, PhoneInsights.Page.CHARGES, PhoneInsights.Page.PARKED, PhoneInsights.Page.PHONE)) {
            ins.open(p)
            save(a, File(dir, "handy_fahrten_${p.name.lowercase()}_$tag.png"))
        }
        ins.back()
        // Route: Planen mit gespeicherten Orten, dann die fertige Route (die Karte ist im Test leer; ihr HTML liegt daneben).
        cfgPlaces(app)
        nav.selectedItemId = 4
        val route = HomeActivity::class.java.getDeclaredField("phoneRoute").apply { isAccessible = true }.get(a) as PhoneRoute
        for (m in listOf("paintWhere", "paintDepart")) PhoneRoute::class.java.getDeclaredMethod(m).apply { isAccessible = true }.invoke(route)
        idle(200)
        save(a, File(dir, "handy_route_plan_$tag.png"))
        for (n in 0..1) {
            SampleRoute.show(route, a, n)
            idle(200)
            save(a, File(dir, "handy_route_karte${n}_$tag.png"))
            File(dir, "karte${n}_$tag.html").writeText(RouteMap.html(SampleRoute.plan(), SampleRoute.charge(n), RoutePlanner.draft(a), RouteMap.Look.phone(a)))
        }
        route.back()
        idle(100)
        save(a, File(dir, "handy_route_ziel_$tag.png"))
        assistant(app, a, nav, car, dir, tag)
        a.onMore(PhoneMore.PAGE_CONNECTION)
        idle(300)
        save(a, File(dir, "handy_verbindung_$tag.png"))
        a.onMore(PhoneMore.PAGE_HOME)
        idle(300)
        save(a, File(dir, "handy_zuhause_$tag.png"))
        for ((name, cls) in listOf("einstellungen" to SettingsActivity::class.java, "konto" to CarCloudActivity::class.java,
            "pruefung" to ChecklistActivity::class.java, "einrichtung" to SetupActivity::class.java, "bericht" to MonthlyReportActivity::class.java)) {
            // Lang genug, dass das Entschlüsseln sauber scheitert (die Kontoseite liest die Dateien).
            for (n in listOf("identity.bin", "session.bin")) File(File(app.noBackupFilesDir, "carcloud"), n).writeBytes(byteArrayOf(12) + ByteArray(63))
            val s = Robolectric.buildActivity(cls).setup().get()
            idle(600)
            save(s, File(dir, "handy_${name}_$tag.png"))
        }
    }

    /** Der Assistent: ohne Schlüssel, leer, mit Antwort, mit Rückfrage. Kein echter Schlüssel, keine Anfrage. */
    private fun assistant(app: Application, a: HomeActivity, nav: BottomNavigationView, car: PhoneCar, dir: File, tag: String) {
        val key = ClaudeCompanion.keyFile(app)
        nav.selectedItemId = 3
        idle(300)
        car.onAsk.accept(false)
        idle(200)
        save(a, File(dir, "handy_assistent_ohne_$tag.png"))
        key.parentFile!!.mkdirs()
        key.writeBytes(byteArrayOf(1))
        a.onBackPressed()
        idle(200)
        save(a, File(dir, "handy_auto_frage_$tag.png"))
        car.onAsk.accept(false)
        idle(200)
        save(a, File(dir, "handy_assistent_leer_$tag.png"))
        val p = HomeActivity::class.java.getDeclaredField("assistant").apply { isAccessible = true }.get(a) as PhoneAssistant
        fun field(n: String) = PhoneAssistant::class.java.getDeclaredField(n).apply { isAccessible = true }
        fun tool(n: String) = AssistantTools::class.java.getDeclaredField(n).apply { isAccessible = true }
        val t = field("tools").get(p) as AssistantTools
        field("said").set(p, "Reicht der Akku bis nach Beispielstadt?")
        @Suppress("UNCHECKED_CAST")
        (tool("sources").get(t) as MutableMap<String, AssistantTools.Source>).apply {
            put("car", AssistantTools.Source(com.andrerinas.openheadunit.R.drawable.hql_ph_car, com.andrerinas.openheadunit.R.string.hql_menu_car, "82\u00A0%, 377\u00A0km"))
            put("route", AssistantTools.Source(com.andrerinas.openheadunit.R.drawable.hql_ph_path, com.andrerinas.openheadunit.R.string.hql_tab_route, "Beispielstadt, 236\u00A0km"))
            put("weather", AssistantTools.Source(com.andrerinas.openheadunit.R.drawable.hql_ph_thermometer_simple, com.andrerinas.openheadunit.R.string.hql_pa_weather, "4\u00A0°C"))
        }
        val place = RoutePlanner.Place().apply { name = "Beispielstadt" }
        tool("offer").set(t, AssistantTools.Offer(place, PhoneAssistant.trip(SampleRoute.plan(), SampleRoute.charge(0))))
        p.answered(ClaudeCompanion.Reply(ClaudeCompanion.Outcome.OK, "Ja, es reicht ohne Ladestopp. Du kommst mit etwa 28 % an.\n\n" +
            "Die Strecke braucht rund 54 % des Akkus. Das ist eine Schätzung.\n\nMit Reserve für die Rückfahrt lohnt es sich, am Ziel zu laden."))
        idle(200)
        save(a, File(dir, "handy_assistent_antwort_$tag.png"))
        field("said").set(p, "Heize das Auto auf 22 Grad vor")
        t.gate.propose(CarCommand(CarCommand.Kind.CLIMATE_ON), android.os.SystemClock.elapsedRealtime())
        p.answered(ClaudeCompanion.Reply(ClaudeCompanion.Outcome.OK, ""))
        idle(200)
        save(a, File(dir, "handy_assistent_frage_$tag.png"))
        key.delete()
        nav.selectedItemId = 5
    }

    private fun cfgPlaces(app: Application) {
        val c = com.headqlink.link.Config(app)
        fun place(n: String, d: String, la: Double) = RoutePlanner.Place().apply { name = n; detail = d; lat = la; lon = 8.5 }
        var r = c.recentPlaces()
        for (p in listOf(place("Musterdorf", "Beispielkanton", 46.2), place("Beispielstadt", "Musterkanton", 47.4))) r = PlaceSearch.remember(r, p)
        c.setRecentPlaces(r)
    }

    private fun find(v: View): BottomNavigationView? {
        if (v is BottomNavigationView) return v
        if (v is ViewGroup) for (i in 0 until v.childCount) find(v.getChildAt(i))?.let { return it }
        return null
    }

    private fun idle(ms: Long) {
        for (i in 0 until ms / 50) shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(50))
    }

    private fun save(a: Activity, f: File) {
        val v = a.window.decorView
        v.measure(View.MeasureSpec.makeMeasureSpec(1233, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(2673, View.MeasureSpec.EXACTLY))
        v.layout(0, 0, 1233, 2673)
        val b = Bitmap.createBitmap(1233, 2673, Bitmap.Config.ARGB_8888)
        v.draw(Canvas(b))
        FileOutputStream(f).use { b.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }
}
