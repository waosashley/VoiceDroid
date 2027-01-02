package io.github.waosashley.voicedroid

import android.Manifest
import android.content.pm.ApplicationInfo
import android.content.pm.PackageInfo
import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.Looper
import android.content.Intent
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import io.github.waosashley.voicedroid.core.BridgeConfig
import io.github.waosashley.voicedroid.core.Param
import io.github.waosashley.voicedroid.core.Presets
import io.github.waosashley.voicedroid.data.SettingsFile
import io.github.waosashley.voicedroid.system.FloatingButton
import io.github.waosashley.voicedroid.system.ModuleStatus
import io.github.waosashley.voicedroid.system.Root
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.shadows.ShadowSettings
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

    private fun shoot(name: String, v: View = rule.activity.window.decorView) {
        if (v !== rule.activity.window.decorView) {   // the floating window, which nobody lays out here
            v.measure(View.MeasureSpec.UNSPECIFIED, View.MeasureSpec.UNSPECIFIED)
            v.layout(0, 0, v.measuredWidth, v.measuredHeight)
        }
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

        rule.onNodeWithText("Sonidos").performClick()
        rule.waitUntil(30000) { !rule.activity.sounds.busy }
        rule.runOnIdle { assertEquals(9, rule.activity.sounds.list.size) }
        picture("5-sonidos")
        rule.runOnUiThread { rule.activity.downloads = listOf(Root.AudioFile("/d/bruh.mp3", 40_000), Root.AudioFile("/d/airhorn.mp3", 90_000), Root.AudioFile("/d/cancion.mp3", 7_500_000)) }
        rule.onNodeWithText("Añadir 2").assertExists()
        rule.onNodeWithText("cancion.mp3").performClick()
        rule.onNodeWithText("Añadir 3").assertExists()
        rule.onNodeWithText("Cancelar").performClick()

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
        rule.runOnUiThread { rule.activity.go(MainActivity.TAB_APPS) }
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

    /** The framework moves the SharedPreferences folder when the module becomes active. */
    @Test fun settingsSurviveActivation() {
        rule.runOnUiThread { rule.activity.store.run { setSpeaker(123f); saveVoice(find("robot")!!.copy(id = "my_x")) } }
        File(rule.activity.dataDir, "shared_prefs").deleteRecursively()
        val again = SettingsFile.open(rule.activity)
        assertEquals(123f, again.getFloat("pitch", 0f))
        assertTrue(again.getString("custom", "")!!.contains("my_x"))
    }

    @Test fun oldSettingsAreMigrated() {
        val c = rule.activity
        File(c.filesDir, "settings.json").delete()
        c.getSharedPreferences("app", 0).edit().putFloat("pitch", 99f).putBoolean("enabled", true).putStringSet("favorites", setOf("a", "b")).commit()
        SettingsFile.open(c)
        val s = SettingsFile.open(c)
        assertEquals(99f, s.getFloat("pitch", 0f)); assertTrue(s.getBoolean("enabled", false)); assertEquals(setOf("a", "b"), s.getStringSet("favorites", null))
    }

    @Test fun soundsReachTheSharedFolder() {
        val dir = File(rule.activity.cacheDir, "shared_by_framework").apply { mkdirs() }
        ModuleStatus.sharedDir = dir
        try {
            val b = rule.activity.sounds
            // The simulated main thread only advances when told to.
            rule.waitUntil(30000) { shadowOf(Looper.getMainLooper()).idle(); !b.busy }
            val first = b.list.first()
            rule.runOnUiThread { b.delete(first) }   // also refreshes the folder
            rule.waitUntil(15000) { dir.list()!!.size == 8 }
            assertFalse(File(dir, BridgeConfig.soundFile(first.id)).exists())
            assertTrue(dir.listFiles()!!.all { it.length() in 1000..6_000_000 })
        } finally { ModuleStatus.sharedDir = null }
    }

    @Test fun floatingButton() {
        val a = rule.activity
        val b = a.sounds
        rule.waitUntil(30000) { shadowOf(Looper.getMainLooper()).idle(); !b.busy }
        ShadowSettings.setCanDrawOverlays(true)
        val service = Robolectric.buildService(FloatingButton::class.java, Intent(a, FloatingButton::class.java)).create().startCommand(0, 1)
        rule.runOnUiThread {
            val f = service.get()
            assertTrue(FloatingButton.running)
            f.root!!.getChildAt(0).performClick()   // opens
            fun find(v: View, t: String): View? = if (v is TextView && v.text.contains(t)) v else (v as? ViewGroup)?.let { g -> (0 until g.childCount).firstNotNullOfOrNull { find(g.getChildAt(it), t) } }
            find(f.root!!, "Robot")!!.performClick()
            assertEquals("robot", a.store.currentId); assertTrue(a.store.enabled)
            find(f.root!!, "Mi voz real")!!.performClick()
            assertFalse(a.store.enabled)
            find(f.root!!, "Hacker")!!.performClick()
            shadowOf(a.application).clearBroadcastIntents()
            b.listen = false
            find(f.root!!, "Bocina")!!.performClick()
            val sent = shadowOf(a.application).broadcastIntents.single { it.action == BridgeConfig.ACTION_SOUND }
            assertEquals(b.list.first { it.name == "Bocina" }.id, sent.getStringExtra(BridgeConfig.EXTRA_SOUND))
            shoot("6-flotante", f.root!!)
            find(f.root!!, "—")!!.performClick()
            assertNull(find(f.root!!, "Bocina"))
        }
        service.destroy()
        assertFalse(FloatingButton.running)
    }

    @Test fun presetIdsAreUnique() = assertEquals(Presets.all.size, Presets.all.map { it.id }.toSet().size)
}
