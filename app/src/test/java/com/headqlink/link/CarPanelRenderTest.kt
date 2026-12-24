package com.headqlink.link

import android.app.Activity
import android.app.Application
import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.Looper
import android.view.View
import android.widget.FrameLayout
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.ConscryptMode
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.io.FileOutputStream
import java.time.Duration
import java.util.Locale

/**
 * Dibuja en el PC los paneles del modo extendido con los datos de demostración, como PNG de 1920x882 (el tamaño de la
 * pantalla del C10), para ver los cambios sin coche ni móvil:
 *   gradlew :app:testGithubDebugUnitTest --tests "*CarPanelRender*" -Ppreview [-PpreviewSuffix=_despues]
 * Con -PpreviewSize=1280x720, la pantalla de otro coche (el T03, por ejemplo).
 * Deja los PNG en app/build/preview. Sin -Ppreview se salta. Usa Robolectric con gráficos nativos (Skia de Android),
 * así que el resultado es muy parecido al del móvil; las capturas exactas, con PreviewActivity.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@ConscryptMode(ConscryptMode.Mode.OFF)
@Config(sdk = [35], application = Application::class, qualifiers = "es-rES-w1536dp-h705dp-land")
class CarPanelRenderTest {
    @Test
    fun renderCarPanels() {
        assumeTrue(System.getProperty("hql.preview") == "1")
        val dir = File(System.getProperty("hql.preview.dir")!!)
        val suffix = System.getProperty("hql.preview.suffix") ?: ""
        dir.mkdirs()
        // En español, como en el coche del usuario (números con coma decimal incluidos), u otro con -PpreviewLang=de.
        val lang = System.getProperty("hql.preview.lang") ?: ""
        if (lang.isNotBlank()) {
            org.robolectric.RuntimeEnvironment.setQualifiers("+$lang")
            Locale.setDefault(Locale.forLanguageTag(lang))
        } else {
            Locale.setDefault(Locale.forLanguageTag("es-ES"))
        }
        val act = Robolectric.buildActivity(Activity::class.java).setup().get()
        Str.init(act)
        assertTrue(DemoMode.enable(false, 0.0))
        val size = (System.getProperty("hql.preview.size") ?: "").split("x").mapNotNull { it.toIntOrNull() }
        if (size.size == 2) {
            W = size[0]
            H = size[1]
        }
        // Como en el coche (AaPassthroughSource): en una pantalla pequeña, la interfaz en un lienzo mayor, reducida.
        val scale = UiScale.forCar(W, H, 0)
        CW = UiScale.canvas(W, scale)
        CH = UiScale.canvas(H, scale)
        // Con su escala, como en el coche: los mínimos de tamaño (CarStyle.touch, textPx) cuentan en la pantalla pequeña.
        // Con -PpreviewRailIcons=1 o 2, la barra con los iconos «Grande» o «Muy grande» (#171).
        val railAsked = (System.getProperty("hql.preview.railIcons") ?: "").toIntOrNull()
        val railIcons = railAsked ?: 0
        com.headqlink.link.Config(act).setRailIcons(railIcons)
        // Con -PpreviewKeyboard=1 o 2, el teclado «Grande» o «Muy grande» (#177), en coche_ruta_buscar, por ejemplo.
        com.headqlink.link.Config(act).setKeyboardSize((System.getProperty("hql.preview.keyboard") ?: "").toIntOrNull() ?: 0)
        // Con la variable HQL_PREVIEW_RAIL_AWAY=1, la barra que desaparece con su pestaña en el borde (#195).
        com.headqlink.link.Config(act).putBool(com.headqlink.link.Config.RAIL_ALWAYS, System.getenv("HQL_PREVIEW_RAIL_AWAY") != "1")
        // Mit HQL_PREVIEW_LOOK=1 bis 4 eine der neuen Gestaltungen (Look), HQL_PREVIEW_DAY=1 bei Tag; auch andere Bildschirme
        // mit HQL_PREVIEW_SCREENS=apps,phone (Namen von CarUi.open).
        com.headqlink.link.Config(act).setCarLook((System.getenv("HQL_PREVIEW_LOOK") ?: "").toIntOrNull() ?: 0)
        System.getenv("HQL_PREVIEW_DAY")?.let { CarTheme.apply(it != "1") }
        val ui = CarUi(act, CW, CH, 320, 200, scale) { }
        try {
            val container = FrameLayout(act)
            act.setContentView(container)
            val root = ui.attachOffscreen(act)
            container.addView(root, FrameLayout.LayoutParams(CW, CH))
            idle(500)
            val only = System.getProperty("hql.preview.only") ?: ""
            val wanted = only.split(",").filter { it.isNotBlank() }
            for (name in (System.getenv("HQL_PREVIEW_SCREENS") ?: "").split(",").filter { it.isNotBlank() }) {
                DemoMode.applyState("")
                DemoMode.seek(300.0)
                // «stand»: ab hier steht das Auto (die Sperren der neuen Oberfläche gehen auf); «hinweis»: Ladehinweis.
                if (name == "stand" || name == "hinweis") {
                    val m = if (name == "stand") null else CarUi::class.java.declaredMethods.first { it.name == "showAlert" }
                    if (m == null) {
                        val f = CarUi::class.java.getDeclaredField("drive").apply { isAccessible = true }
                        f.set(ui, object : DriveState() { override fun update(live: Boolean, kmh: Double, nowMs: Long) = super.update(true, 0.0, nowMs) })
                        idle(1100)
                        continue
                    }
                    m.apply { isAccessible = true }.invoke(ui, "Ladestopp einplanen", "In 42 km · Zunder Écija", 0)
                    idle(1200)
                    save(root, File(dir, "bild_$name$suffix.png"))
                    continue
                }
                // «settings-panel»: die Einstellungen im Abschnitt Seitenleiste (dort steht der Stil).
                if (name == "settings-panel") SettingsScreen::class.java.getDeclaredField("section").apply { isAccessible = true }.set(null, "panel")
                // Erfundene Ziele, damit die Auswahl im Panel Route etwas zeigt.
                if (name.startsWith("route")) {
                    fun pl(n: String, d: String, la: Double, lo: Double) = RoutePlanner.Place().apply { this.name = n; detail = d; lat = la; lon = lo }
                    val cfg = com.headqlink.link.Config(act)
                    cfg.setSavedPlaces(SavedPlaces.setTagged(SavedPlaces.setTagged("", pl("Musterweg 1", "", 37.6, -5.0), SavedPlaces.HOME),
                        pl("Beispielgasse 2", "", 37.7, -5.1), SavedPlaces.WORK))
                    cfg.setRecentPlaces(PlaceSearch.remember(PlaceSearch.remember("", pl("Hallenbad", "Uferstrasse 12, Beispielstadt", 37.3, -5.2)),
                        pl("Bahnhof Beispielstadt", "Bahnhofplatz 1, Beispielstadt", 37.4, -5.9)))
                }
                // «phone», «phone@anruf», «aa@klingelt», «aa@anruf»: erfundene Kontakte und Anrufe.
                CallFeed.setForTest(null)
                PhoneSheet.preview = null
                AssistantSheet.preview = if (name.startsWith("companion@")) name.substringAfter('@') else null
                // «efficiency@vergleich», «efficiency@tipps»: die Seiten der Fahranalyse, mit einer erfundenen schnellen Strecke.
                if (name.startsWith("efficiency")) {
                    DriveSheet.page = when (name.substringAfter('@', "")) { "vergleich" -> DriveSheet.COMPARE; "tipps" -> DriveSheet.TIPS; else -> DriveSheet.TRIP }
                    DriveSheet.previewTrack = (0..42).map { doubleArrayOf(47.0 + it * 0.0015, 8.0, it * 5.0) }
                }
                if (name.startsWith("phone") && name != "phone@aus") {
                    fun en(n: String, nr: String, id: Long, min: Int = 0) = PhoneBook.Entry().apply {
                        this.name = n; number = nr; contact = id; star = true; atMs = System.currentTimeMillis() - min * 60_000L
                    }
                    PhoneSheet.preview = listOf(listOf(en("Anna Muster", "1", 1), en("Zuhause", "2", 2), en("Beat Beispiel", "3", 3), en("Garage Musterhausen AG", "4", 4)),
                        listOf(en("Anna Muster", "1", 1, 12).apply { missed = true }, en("Beat Beispiel", "3", 3, 95), en("044 000 00 00", "5", 5, 1500).apply { outgoing = true }))
                }
                val rings = name.endsWith("@klingelt")
                if (rings || name.endsWith("@anruf")) CallFeed.setForTest(CallFeed.Call().apply {
                    this.name = "Anna Muster"; ringing = rings
                    if (!ringing) sinceMs = System.currentTimeMillis() - 187_000
                    if (!ringing) { extras.add(CallFeed.Extra("Stumm", null)); extras.add(CallFeed.Extra("Lautsprecher", null)) }
                })
                // «route@sin_ruta»: mit einem Zustand der Demo (DemoMode.applyState).
                if ('@' in name && !name.startsWith("companion") && !name.startsWith("efficiency") && name.substringAfter('@') !in listOf("klingelt", "anruf", "aus", "gefunden")) DemoMode.applyState(name.substringAfter('@'))
                ui.showForPreview(name.substringBefore('@').substringBefore("-panel"))
                idle(1800)
                if (name == "phone@gefunden") {
                    val sheet = CarUi::class.java.getDeclaredField("sheetScreen").apply { isAccessible = true }.get(ui)
                    PhoneSheet::class.java.getDeclaredMethod("find", String::class.java).apply { isAccessible = true }.invoke(sheet, "Rufe Anna an")
                    idle(500)
                }
                // «route@verkehr»: zwei erfundene Meldungen vor dem Auto.
                if (name.endsWith("@verkehr")) {
                    val p = RoutePlanner.start(act).plan()!!
                    fun inc(ahead: Double, k: DgtTraffic.Kind, w: String) = DgtTraffic.Incident().apply {
                        val i = (p.progress until p.n).first { p.km[it] >= p.km[p.progress] + ahead }
                        id = w; kind = k; road = w; lat1 = p.lat[i]; lon1 = p.lon[i]; lat2 = lat1; lon2 = lon1
                    }
                    val on = listOf(inc(4.0, DgtTraffic.Kind.ROADWORKS, "A1 · Beispielwil"),
                        inc(12.0, DgtTraffic.Kind.CONGESTION, "A1 · Musterdorf – Beispielstadt-Nord"))
                    DgtTraffic::class.java.getDeclaredField("ahead").apply { isAccessible = true }
                        .set(null, listOf(DgtTraffic.Ahead(on[0], 4.0), DgtTraffic.Ahead(on[1], 12.0)))
                    idle(1200)
                }
                save(root, File(dir, "bild_${name.replace('@', '_')}$suffix.png"))
            }
            for (shot in PreviewShots.ALL) {
                // Por defecto, la sección Coche y Auto; las demás pantallas (red, galería…), solo si se piden.
                if (wanted.isEmpty() && !shot.name.startsWith("coche_") && shot.name != "auto") continue
                if (wanted.isNotEmpty() && !wanted.contains(shot.name)) continue
                DemoMode.applyState(shot.state)
                DemoMode.seek(shot.seekSec)
                ui.showForPreview(shot.screen)
                idle(shot.waitMs)
                save(root, File(dir, shot.name + suffix + ".png"))
                if (railAsked != null) {
                    // Y con el panel minimizado: la barra de iconos, que es lo que cambia ese ajuste.
                    val hide = CarUi::class.java.getDeclaredMethod("setHidden", Boolean::class.javaPrimitiveType)
                        .apply { isAccessible = true }
                    hide.invoke(ui, true)
                    idle(800)
                    save(root, File(dir, shot.name + "_barra" + suffix + ".png"))
                    hide.invoke(ui, false)
                    idle(800)
                    if (System.getenv("HQL_PREVIEW_RAIL_AWAY") == "1") save(root, File(dir, shot.name + "_abierto" + suffix + ".png"))
                }
            }
        } finally {
            ui.stop()
            idle(200)
            DemoMode.disable()
            CarStyle.setUiScale(1f, false)
            CarTheme.setLook(act, Look.CLASSIC)
        }
    }

    private fun idle(ms: Long) {
        // A pasos: así corren los ticks de los paneles (cada 100-1000 ms) como en el móvil.
        var left = ms
        while (left > 0) {
            val step = minOf(50L, left)
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(step))
            left -= step
        }
    }

    private fun save(v: View, f: File) {
        v.measure(View.MeasureSpec.makeMeasureSpec(CW, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(CH, View.MeasureSpec.EXACTLY))
        v.layout(0, 0, CW, CH)
        val full = Bitmap.createBitmap(CW, CH, Bitmap.Config.ARGB_8888)
        v.draw(Canvas(full))
        val b = if (CW == W && CH == H) full else Bitmap.createScaledBitmap(full, W, H, true)
        FileOutputStream(f).use { b.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    private companion object {
        var W = 1920
        var H = 882
        /** Lienzo de la interfaz (mayor que W x H en pantallas pequeñas). */
        var CW = 1920
        var CH = 882
    }
}
