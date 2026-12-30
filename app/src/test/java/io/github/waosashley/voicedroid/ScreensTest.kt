package io.github.waosashley.voicedroid

import android.Manifest
import android.content.pm.ApplicationInfo
import android.content.pm.PackageInfo
import android.graphics.Bitmap
import android.graphics.Canvas
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import io.github.waosashley.voicedroid.core.BridgeConfig
import io.github.waosashley.voicedroid.core.Param
import io.github.waosashley.voicedroid.core.Presets
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/** Opens the real app on a simulated phone. Pictures end up in app/build/screens. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "es-w393dp-h852dp-xxhdpi")
class ScreensTest {
    @get:Rule val rule = createAndroidComposeRule<MainActivity>()

    private fun picture(name: String) {
        rule.waitForIdle()
        rule.runOnUiThread { shoot(name) }
    }

    private fun shoot(name: String) {
        val v = rule.activity.window.decorView
        val b = Bitmap.createBitmap(v.width, v.height, Bitmap.Config.ARGB_8888)
        v.draw(Canvas(b))
        File("build/screens").apply { mkdirs() }.resolve("$name.png").outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    @Test fun walkThroughTheApp() {
        val s = rule.activity.store
        rule.onNodeWithText("Mujer").performClick()
        rule.runOnIdle { assertEquals("woman", s.currentId) }
        rule.onNodeWithText("Apagada: tus apps oyen tu voz real").performClick()
        rule.runOnIdle { assertTrue(s.enabled) }
        picture("1-voces")

        rule.onNodeWithText("Estudio").performClick()
        rule.onNodeWithText("🎲 Sorpréndeme").performClick()
        rule.onNodeWithText("Guardar y usar").performClick()
        rule.runOnIdle { assertEquals(1, s.custom.size); assertEquals(s.custom[0].id, s.currentId) }
        picture("2-estudio")

        rule.onNodeWithText("Ayuda").performClick()
        rule.onNodeWithText("Puesta en marcha").assertExists()
        picture("4-ayuda")
    }

    @Test fun appsScreenOpens() {
        val pm = shadowOf(rule.activity.packageManager)
        for ((pkg, label) in listOf("com.whatsapp" to "WhatsApp", "org.example.calls" to "Llamadas", "org.example.notes" to "Notas"))
            pm.installPackage(PackageInfo().apply {
                packageName = pkg
                applicationInfo = ApplicationInfo().apply { packageName = pkg; name = label; nonLocalizedLabel = label }
                if (label != "Notas") requestedPermissions = arrayOf(Manifest.permission.RECORD_AUDIO)
            })
        rule.mainClock.autoAdvance = false   // this screen refreshes for ever
        rule.runOnUiThread { rule.activity.go(2) }
        fun seen(t: String) = rule.onAllNodesWithText(t).fetchSemanticsNodes().isNotEmpty()
        rule.waitUntil(15000) { rule.mainClock.advanceTimeByFrame(); seen("WhatsApp") }
        assertTrue(seen("Llamadas"))
        assertFalse("apps without microphone are not listed", seen("Notas"))
        rule.onNodeWithText("WhatsApp").performClick()
        rule.waitUntil(5000) { rule.mainClock.advanceTimeByFrame(); seen("Voz para esta app") }
        rule.runOnUiThread { shoot("3-apps") }
    }

    @Test fun choiceReachesTheHookSide() {
        rule.runOnUiThread { rule.activity.store.run { turn(true); select("robot"); setAppVoice("com.example", "original") } }
        val f = { BridgeConfig.parse(rule.activity.getSharedPreferences(BridgeConfig.PREFS, 0).getString(BridgeConfig.KEY, null)) }
        // Each change is written in the background, in order: wait for the last one.
        rule.waitUntil(15000) { "com.example" in f().perApp }
        assertNull(f().forPackage("com.example"))
        assertEquals(110f, f().forPackage("x")?.get(Param.ROBOT_HZ))
    }

    @Test fun presetIdsAreUnique() = assertEquals(Presets.all.size, Presets.all.map { it.id }.toSet().size)
}
