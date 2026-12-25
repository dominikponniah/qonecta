package com.headqlink.link

import android.app.Application
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.ConscryptMode
import org.robolectric.annotation.GraphicsMode
import com.andrerinas.openheadunit.R
import java.io.File
import java.util.Locale

/**
 * Dibuja en el PC el widget en cada estado a 4x2 y 2x2 (WidgetShots: widget_<estado>_<tamaño>.png, 3x), con las mismas
 * RemoteViews que pinta el launcher:
 *   gradlew :app:testGithubDebugUnitTest --tests "*WidgetRender*" -Ppreview [-PpreviewSuffix=_despues]
 * Deja los PNG en app/build/preview. Sin -Ppreview se salta. En el móvil, PreviewActivity (--es render widget).
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@ConscryptMode(ConscryptMode.Mode.OFF)
@Config(sdk = [35], application = Application::class, qualifiers = "es-rES-xxhdpi")
class WidgetRenderTest {
    @Test
    fun renderWidgets() {
        assumeTrue(System.getProperty("hql.preview") == "1")
        val dir = File(System.getProperty("hql.preview.dir")!!)
        val suffix = System.getProperty("hql.preview.suffix") ?: ""
        dir.mkdirs()
        Locale.setDefault(Locale.forLanguageTag("es-ES"))
        val ctx: Application = RuntimeEnvironment.getApplication()
        val only = (System.getProperty("hql.preview.only") ?: "").split(",").filter { it.isNotBlank() }
        for (shot in WidgetShots.all()) {
            if (only.isNotEmpty() && only.none { it == shot.name || it == "widget" }) continue
            WidgetShots.save(WidgetShots.render(ctx, shot), File(dir, shot.name + suffix + ".png"))
        }
    }

    /**
     * La imagen de la vista previa del selector de widgets y del diálogo «¿Añadir a la pantalla de inicio?»: el widget
     * apagado a 4x2 (3x), sin fondo, en cada idioma: hql_widget_preview_<idioma>.png, que se copian a
     * res/drawable-nodpi (inglés) y res/drawable-<idioma>-nodpi/hql_widget_preview.png.
     */
    @Test
    fun renderPickerPreview() {
        assumeTrue(System.getProperty("hql.preview") == "1")
        val dir = File(System.getProperty("hql.preview.dir")!!)
        dir.mkdirs()
        val app: Application = RuntimeEnvironment.getApplication()
        for (tag in listOf("en", "es", "pt-PT", "pt-BR")) {
            val loc = Locale.forLanguageTag(tag)
            Locale.setDefault(loc)
            val conf = android.content.res.Configuration(app.resources.configuration).apply { setLocale(loc) }
            val ctx = app.createConfigurationContext(conf)
            WidgetShots.save(WidgetShots.renderPreview(ctx), File(dir, "hql_widget_preview_$tag.png"))
        }
    }

    /** Das App-Symbol, rund zugeschnitten: gross, in echter Grösse und einfarbig (hql_app_symbol.png). */
    @Test
    fun renderAppIcon() {
        assumeTrue(System.getProperty("hql.preview") == "1")
        val dir = File(System.getProperty("hql.preview.dir")!!).apply { mkdirs() }
        val app: Application = RuntimeEnvironment.getApplication()
        val out = android.graphics.Bitmap.createBitmap(1160, 480, android.graphics.Bitmap.Config.ARGB_8888)
        val cv = android.graphics.Canvas(out).apply { drawColor(0xFFC9CDD2.toInt()) }
        fun draw(x: Int, size: Int, mono: Boolean) {
            val icon = app.getDrawable(R.mipmap.hql_launcher) as android.graphics.drawable.AdaptiveIconDrawable
            cv.save()
            cv.clipPath(android.graphics.Path().apply { addCircle(x + size / 2f, 240f, size / 2f, android.graphics.Path.Direction.CW) })
            // Die Ebenen sind 108 dp gross, sichtbar sind die mittleren 72.
            val pad = size / 4
            for (d in if (mono) listOf(icon.monochrome!!) else listOf(icon.background, icon.foreground)) {
                if (mono) cv.drawColor(0xFF33456B.toInt())
                d.setBounds(x - pad, 240 - size / 2 - pad, x + size + pad, 240 + size / 2 + pad)
                d.draw(cv)
            }
            cv.restore()
        }
        draw(40, 400, false)
        draw(480, 144, false)
        draw(680, 400, true)
        WidgetShots.save(out, File(dir, "hql_app_symbol.png"))
    }
}
