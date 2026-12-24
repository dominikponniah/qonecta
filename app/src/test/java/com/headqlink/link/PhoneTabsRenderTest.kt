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
        cfg.setMode(com.headqlink.link.Config.MODE_AA_EXT)
        cfg.setCarView("photo")
        val acc = File(app.noBackupFilesDir, "carcloud").apply { mkdirs() }
        for (n in listOf("identity.bin", "session.bin")) File(acc, n).writeBytes(byteArrayOf(1, 2, 3, 4))
        CarCloud.publish(app, LeapStatus.parse(org.json.JSONObject("""{"signal":{"1204":82}}""")), 0)
        val a = Robolectric.buildActivity(HomeActivity::class.java, HomeActivity.openIntent(app)).setup().get()
        idle(600)
        val nav = find(a.window.decorView)!!
        for ((name, page) in listOf("auto" to 3, "route" to 4, "fahrten" to 1, "mehr" to 5)) {
            nav.selectedItemId = page
            // Die Seite „Fahrten" liest in einem eigenen Thread.
            idle(200)
            Thread.sleep(1000)
            idle(600)
            save(a, File(dir, "handy_${name}_$tag.png"))
        }
        a.onMore(PhoneMore.PAGE_CONNECTION)
        idle(300)
        save(a, File(dir, "handy_verbindung_$tag.png"))
        a.onMore(PhoneMore.PAGE_HOME)
        idle(300)
        save(a, File(dir, "handy_zuhause_$tag.png"))
        for ((name, cls) in listOf("einstellungen" to SettingsActivity::class.java, "konto" to CarCloudActivity::class.java,
            "pruefung" to ChecklistActivity::class.java, "einrichtung" to SetupActivity::class.java, "bericht" to MonthlyReportActivity::class.java)) {
            val s = Robolectric.buildActivity(cls).setup().get()
            idle(600)
            save(s, File(dir, "handy_${name}_$tag.png"))
        }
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
