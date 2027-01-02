package io.github.waosashley.voicedroid.system

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import io.github.waosashley.voicedroid.core.BridgeConfig
import io.github.waosashley.voicedroid.data.Store

/** Receives "I am running and this is what works here" from the hooked apps. Informational only. */
class StatusReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val pkg = intent.getStringExtra(PACKAGE)?.take(200) ?: return
        val process = intent.getStringExtra(PROCESS)?.take(200) ?: pkg
        Store.get(context).onStatus(pkg, process, intent.getIntExtra(HOOKS, 0), intent.getLongArrayExtra(FRAMES)?.sum() ?: 0, intent.getIntExtra(RECORDERS, 0))
    }

    companion object {
        const val PACKAGE = "pkg"
        const val PROCESS = "process"
        const val HOOKS = "hooks"
        /** How many times the app has used MediaRecorder, which cannot be changed yet. */
        const val RECORDERS = "recorders"
        const val FRAMES = "frames"

        /** Tells the hooked apps to read the settings again, and asks them to say hello. */
        fun sync(context: Context) {
            // Mutable so that the apps can fill in the extras; the destination is fixed.
            val flags = PendingIntent.FLAG_UPDATE_CURRENT or if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0
            val reply = PendingIntent.getBroadcast(context, 0, Intent(context, StatusReceiver::class.java), flags)
            context.sendBroadcast(
                Intent(BridgeConfig.ACTION_SYNC).putExtra(BridgeConfig.EXTRA_REPLY, reply).addFlags(Intent.FLAG_RECEIVER_FOREGROUND)
            )
        }
    }
}
