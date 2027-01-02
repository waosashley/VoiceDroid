package io.github.waosashley.voicedroid

import io.github.waosashley.voicedroid.audio.SoundBoard
import io.github.waosashley.voicedroid.core.*
import io.github.waosashley.voicedroid.system.Root
import org.junit.Assert.*
import org.junit.Test
import java.io.File

class CoreTest {
    private val voice = Voice("my_1", "Mi voz ñ", "🦊", VoiceParams.of(Param.PITCH to 3.5, Param.ECHO_MIX to 0.4))

    @Test fun shareCodeRoundTrip() {
        val back = ShareCode.decode("prueba esta voz!\n${ShareCode.encode(voice)}\nque risa", "my_2")
        assertEquals(voice.copy(id = "my_2"), back)
    }

    @Test fun shareCodeRejectsGarbage() {
        for (s in listOf("", "hola", "VD1:", "VD1:%%%", "VD1:aGVsbG8", "VD1:" + "A".repeat(9000))) assertNull(s, ShareCode.decode(s, "x"))
    }

    @Test fun valuesAreAlwaysInRange() {
        val p = VoiceParams.of(listOf(999f, Float.NaN, -5f))
        assertEquals(24f, p[Param.PITCH]); assertEquals(1f, p[Param.FORMANT]); assertEquals(0f, p[Param.ROBOT_HZ])
        assertEquals(Param.GATE.neutral, p[Param.GATE])
    }

    @Test fun bridgeRoundTrip() {
        val special = VoiceParams.of(Param.ROBOT_HZ to 100)
        val c = BridgeConfig.parse(BridgeConfig(true, voice.params, mapOf("a.b" to special, "c.d" to null)).toJson())
        assertEquals(voice.params, c.forPackage("other"))
        assertEquals(special, c.forPackage("a.b"))
        assertNull(c.forPackage("c.d"))
        assertNull(BridgeConfig.parse(BridgeConfig(false, voice.params).toJson()).forPackage("other"))
        for (s in listOf(null, "", "{", "[]", "{\"on\":true}")) assertNull(BridgeConfig.parse(s).forPackage("x"))
    }

    @Test fun peopleAdaptToTheSpeaker() {
        val woman = Voice("w", "w", "w", VoiceParams.NEUTRAL, Target(212f, 1.17f))
        assertEquals(12f, woman.paramsFor(Speaker(106f))[Param.PITCH], 0.01f)
        assertEquals(0f, woman.paramsFor(Speaker(212f))[Param.PITCH], 0.01f)
        assertEquals(1f, woman.paramsFor(Speaker(212f))[Param.FORMANT], 0.01f)
    }

    /** The Kotlin and C++ lists must match one to one, ranges included. */
    @Test fun paramsMatchNativeCode() {
        val dir = File("src/main/cpp/dsp")
        val names = Regex("""enum Param : int \{(.*?)kParamCount""", RegexOption.DOT_MATCHES_ALL).find(File(dir, "voice_engine.h").readText())!!.groupValues[1]
            .lines().mapNotNull { Regex("""^\s*k(\w+)""").find(it)?.groupValues?.get(1)?.lowercase() }
        assertEquals(Param.entries.map { it.name.replace("_", "").lowercase() }, names)
        val ranges = File(dir, "voice_engine.cpp").readText().substringAfter("kRanges[kParamCount] = {").substringBefore("};")
        val found = Regex("""\{([^}]+)\}""").findAll(ranges).map { m -> m.groupValues[1].split(',').map { it.trim().removeSuffix("f").toFloat() } }.toList()
        assertEquals(Param.entries.map { listOf(it.min, it.max, it.neutral) }, found)
    }

    @Test fun importedSoundsAreConverted() {
        val out = SoundBoard.convert(FloatArray(44100) { kotlin.math.sin(2 * Math.PI * 441 * it / 44100).toFloat() * 0.1f }, 44100, 44100)
        assertEquals(48000, out.size)
        assertEquals(0.8, out.maxOf { it.toInt() } / 32767.0, 0.01)
        assertEquals(441, (1 until out.size).count { out[it - 1] < 0 && out[it] >= 0 }.toInt(), 1)
        assertEquals(48000 * 60, SoundBoard.convert(FloatArray(8000 * 70), 8000 * 70, 8000).size)
    }

    private fun assertEquals(a: Int, b: Int, tolerance: Int) = assertTrue("$a vs $b", kotlin.math.abs(a - b) <= tolerance)

    /** Runs the real scripts on a folder with names made to break a shell. */
    @Test fun downloadsAreReadSafely() {
        val dir = java.nio.file.Files.createTempDirectory("it's a test").toFile()
        fun sh(s: String) = ProcessBuilder("sh").redirectErrorStream(true).start().run { outputStream.use { it.write((s + "\n").toByteArray()) }; inputStream.bufferedReader().readText().also { waitFor() } }
        try {
            val nasty = listOf("bruh.mp3", "¿Qué? ñ 😂.MP3", "a'; touch PWNED; '.ogg", "\$(touch PWNED).wav", "`touch PWNED`.m4a", "-rf.mp3", "dos  espacios \"x\".opus")
            // Created by the shell: Java cannot write these names on a system without UTF-8.
            fun q(t: String) = "'" + t.replace("'", "'\\''") + "'"
            sh(nasty.joinToString("\n") { "printf %s ${q("audio:$it")} > ${q("${dir.path}/$it")}" })
            File(dir, "memes").mkdirs(); File(dir, "memes/sub.mp3").writeText("sub")
            File(dir, "foto.jpg").writeText("x"); File(dir, "vacio.mp3").writeText(""); File(dir, ".oculto.mp3").writeText("x")
            val found = Root.parseFiles(sh(Root.listScript(dir.path)))
            assertEquals((nasty + "sub.mp3").toSet(), found.map { it.name }.toSet())
            val out = File(dir, "out").apply { mkdirs() }
            sh(Root.copyScript(found.mapIndexed { i, f -> f.path to File(out, "$i").path }))
            found.forEachIndexed { i, f -> assertEquals(if (f.name == "sub.mp3") "sub" else "audio:${f.name}", File(out, "$i").readText()); assertEquals(f.size, File(out, "$i").length()) }
            assertFalse(dir.walk().any { it.name == "PWNED" } || File("PWNED").exists())
        } finally { dir.deleteRecursively() }
    }

    @Test fun rootOutputIsUnderstood() {
        val i = Root.parse("uid=0\nsu=3.0.0:KernelSU\nksu=1\ncli=1\nmod=rezygisk|ReZygisk v1.0\nmod=zygisk_vector|Vector v2.2\n")
        assertTrue(i.granted && i.hasCli)
        assertEquals("KernelSU 3.0.0", i.manager); assertEquals("Vector v2.2", i.framework); assertEquals("ReZygisk v1.0", i.zygisk)
        assertFalse(Root.parse("sh: su: not found").granted)
        val table = "APP_PACKAGE   USER_ID\n--------------------\ncom.whatsapp  0      \ncom.discord   10     \n"
        assertEquals(setOf("com.whatsapp"), Root.parseScope(table, 0))
        assertEquals(emptySet<String>(), Root.parseScope("No records found.", 0))
    }
}
