package io.github.waosashley.voicedroid.system

import io.github.waosashley.voicedroid.BuildConfig
import java.io.File
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

/**
 * Everything VoiceDroid does with root, all of it in this file:
 *  - look at which root manager and Xposed framework are installed;
 *  - add or remove an app in Vector's list for this module, with Vector's own command line tool;
 *  - restart an app, so that it picks the module up;
 *  - when the user turns the floating button on, allow VoiceDroid to draw over other apps;
 *  - when the user taps "Add from Downloads", list the audio files of that folder and read the
 *    chosen ones. It never changes or deletes anything there.
 */
object Root {
    data class Info(val granted: Boolean, val manager: String = "", val framework: String = "", val hasCli: Boolean = false, val zygisk: String = "")
    class Result(val ok: Boolean, val output: String)

    private const val CLI = "/data/adb/modules/zygisk_vector/cli"
    private val packagePattern = Regex("[A-Za-z][A-Za-z0-9_]*(\\.[A-Za-z0-9_]+)*")
    private val user get() = android.os.Process.myUid() / 100000

    fun inspect(): Info {
        val r = run(
            """
            echo "uid=$(id -u)"
            echo "su=$(su -v 2>/dev/null | head -n 1)"
            [ -d /data/adb/ksu ] && echo "ksu=1"
            [ -f $CLI ] && [ ! -f /data/adb/modules/zygisk_vector/disable ] && echo "cli=1"
            for d in /data/adb/modules/*; do
              [ -f "${'$'}d/module.prop" ] && [ ! -f "${'$'}d/disable" ] || continue
              echo "mod=$(basename "${'$'}d")|$(sed -n 's/^name=//p' "${'$'}d/module.prop" | head -n 1) $(sed -n 's/^version=//p' "${'$'}d/module.prop" | head -n 1)"
            done
            """.trimIndent()
        )
        return parse(r.output)
    }

    internal fun parse(output: String): Info {
        val lines = output.lines().mapNotNull { l -> l.indexOf('=').takeIf { it > 0 }?.let { l.take(it) to l.substring(it + 1).trim() } }
        fun value(k: String) = lines.firstOrNull { it.first == k }?.second.orEmpty()
        val modules = lines.filter { it.first == "mod" }.map { it.second.substringBefore('|') to it.second.substringAfter('|') }
        val su = value("su")
        return Info(
            granted = value("uid") == "0",
            manager = when {
                value("ksu") == "1" || su.contains("KernelSU", true) -> "KernelSU $su".replace(":KernelSU", "").trim()
                else -> su
            },
            framework = modules.firstOrNull { (id, _) -> id == "zygisk_vector" || id.contains("lsposed", true) }?.second.orEmpty(),
            hasCli = value("cli") == "1",
            zygisk = modules.firstOrNull { (id, _) -> id != "zygisk_vector" && !id.contains("lsposed", true) && Regex("zygisk|zygisksu", RegexOption.IGNORE_CASE).containsMatchIn(id) }?.second.orEmpty(),
        )
    }

    /** Packages in this module's scope, or null if Vector could not tell. */
    fun scope(): Set<String>? {
        val r = run("sh $CLI scope ls ${BuildConfig.APPLICATION_ID}")
        return if (r.ok) parseScope(r.output, user) else null
    }

    internal fun parseScope(table: String, user: Int): Set<String> =
        table.lines().mapNotNull { Regex("^(\\S+)\\s+(\\d+)\\s*$").find(it.trim()) }
            .filter { it.groupValues[2].toInt() == user && packagePattern.matches(it.groupValues[1]) }
            .map { it.groupValues[1] }.toSet()

    fun setInScope(pkg: String, wanted: Boolean): Result {
        if (!packagePattern.matches(pkg)) return Result(false, "bad package name")
        val me = BuildConfig.APPLICATION_ID
        val change = if (wanted) "sh $CLI modules enable $me && sh $CLI scope add $me $pkg/$user" else "sh $CLI scope rm $me $pkg/$user"
        val r = run(change)
        if (!r.ok) return r
        // Trust what Vector has stored, not the exit code.
        val now = scope() ?: return Result(false, r.output)
        if ((pkg in now) != wanted) return Result(false, r.output)
        // Vector rebuilds its list in the background; give it a moment before the app starts again.
        Thread.sleep(700)
        return restart(pkg)
    }

    fun restart(pkg: String): Result =
        if (packagePattern.matches(pkg)) run("am force-stop --user $user $pkg") else Result(false, "bad package name")

    fun allowOverlay() = run("appops set --user $user ${BuildConfig.APPLICATION_ID} SYSTEM_ALERT_WINDOW allow")

    class AudioFile(val path: String, val size: Long) { val name get() = path.substringAfterLast('/') }

    /** Audio files in Downloads and its subfolders, or null without root. */
    fun downloads(): List<AudioFile>? {
        val r = run(listScript("/data/media/$user/Download"))
        return if (r.ok) parseFiles(r.output) else null
    }

    /** Copies each file over an empty one that the app has already created, so the app stays its owner. */
    fun read(files: List<Pair<AudioFile, File>>): Boolean = run(copyScript(files.map { (from, to) -> from.path to to.path })).ok

    internal fun listScript(dir: String): String {
        val names = AUDIO.joinToString(" -o ") { "-iname '*.$it'" }
        return "cd ${quote(dir)} || exit 1\nfind ${quote(dir)} -maxdepth 4 -type f \\( $names \\) -size -40960 -exec stat -c '%s|%n' {} + 2>/dev/null\nexit 0"
    }

    internal fun parseFiles(output: String): List<AudioFile> = output.lines().mapNotNull { l ->
        val m = Regex("^(\\d+)\\|(/.+)$").find(l) ?: return@mapNotNull null
        AudioFile(m.groupValues[2], m.groupValues[1].toLong()).takeIf { f ->
            f.size > 0 && !f.name.startsWith(".") && f.name.substringAfterLast('.').lowercase() in AUDIO
        }
    }.sortedBy { it.name.lowercase() }

    internal fun copyScript(files: List<Pair<String, String>>) =
        files.joinToString("\n") { (from, to) -> "cat ${quote(from)} > ${quote(to)} || true" }

    /** File names can contain anything, including things a shell would run. */
    private fun quote(s: String) = "'" + s.replace("'", "'\\''") + "'"

    private val AUDIO = listOf("mp3", "m4a", "aac", "ogg", "oga", "opus", "wav", "flac", "amr", "3gp")

    /** Runs a script as root. Blocking: never call it from the main thread. */
    private fun run(script: String): Result = try {
        val p = ProcessBuilder("su").redirectErrorStream(true).start()
        val out = StringBuilder()
        val reader = thread { runCatching { p.inputStream.bufferedReader().forEachLine { synchronized(out) { out.appendLine(it) } } } }
        runCatching { p.outputStream.use { it.write((script + "\nexit \$?\n").toByteArray()) } }
        // Generous, because the root manager may be asking the user.
        if (!p.waitFor(30, TimeUnit.SECONDS)) {
            p.destroy()
            Result(false, "timeout")
        } else {
            reader.join(2000)
            Result(p.exitValue() == 0, synchronized(out) { out.toString() })
        }
    } catch (e: Exception) {
        Result(false, e.message.orEmpty())   // no su: not rooted, or not allowed in KernelSU yet
    }
}
