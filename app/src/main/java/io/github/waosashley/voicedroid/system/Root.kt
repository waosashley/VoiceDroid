package io.github.waosashley.voicedroid.system

import io.github.waosashley.voicedroid.BuildConfig
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

/**
 * Everything VoiceDroid does with root, all of it in this file:
 *  - look at which root manager and Xposed framework are installed;
 *  - add or remove an app in Vector's list for this module, with Vector's own command line tool;
 *  - restart an app, so that it picks the module up.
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
