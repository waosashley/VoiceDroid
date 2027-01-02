package io.github.waosashley.voicedroid.system

import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.IBinder
import android.provider.Settings
import android.text.TextUtils
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import io.github.waosashley.voicedroid.R
import io.github.waosashley.voicedroid.audio.SoundBoard
import io.github.waosashley.voicedroid.data.Store
import kotlin.math.abs

/**
 * A small button over other apps that opens into voices and sounds.
 *
 * It only draws its own window. It cannot see what is on the screen or what is typed or touched
 * outside of it, and it is there only while the user keeps it on.
 */
class FloatingButton : Service() {
    private val store by lazy { Store.get(this) }
    private val sounds by lazy { SoundBoard.get(this) }
    private val windows by lazy { getSystemService(WindowManager::class.java) }
    internal var root: FrameLayout? = null; private set
    private lateinit var place: WindowManager.LayoutParams

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == STOP || !Settings.canDrawOverlays(this)) { stopSelf(); return START_NOT_STICKY }
        if (Build.VERSION.SDK_INT >= 34) startForeground(1, notification(), ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        else startForeground(1, notification())
        if (root == null) show()
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        root?.let { runCatching { windows.removeView(it) } }
        root = null
        running = false
        super.onDestroy()
    }

    private fun show() {
        // Not focusable: the keyboard and the gestures stay with the app underneath.
        place = WindowManager.LayoutParams(
            WRAP_CONTENT, WRAP_CONTENT, WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or WindowManager.LayoutParams.FLAG_SPLIT_TOUCH,
            PixelFormat.TRANSLUCENT,
        ).apply { gravity = Gravity.TOP or Gravity.START; x = dp(8); y = dp(180) }
        val box = FrameLayout(this)
        runCatching { windows.addView(box, place) }.onFailure { stopSelf(); return }
        root = box
        running = true
        collapse()
    }

    private fun collapse() = fill(
        text(store.current.emoji, 26f).apply {
            gravity = Gravity.CENTER
            background = round(28, intArrayOf(VIOLET, TEAL)).apply { if (!store.enabled) alpha = 150 }
            layoutParams = FrameLayout.LayoutParams(dp(56), dp(56))
            contentDescription = getString(R.string.app_name)
            draggable { expand() }
        }
    )

    internal fun expand() = fill(panel())

    private fun fill(v: View) { root?.run { removeAllViews(); addView(v) } }

    private fun panel(): View = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        background = round(20, intArrayOf(BACK, BACK)).apply { setStroke(dp(1), LINE) }
        setPadding(dp(10), dp(8), dp(10), dp(10))
        val screen = resources.displayMetrics
        layoutParams = FrameLayout.LayoutParams(minOf(dp(300), screen.widthPixels - dp(16)), WRAP_CONTENT)

        addView(row {
            addView(text("⠿  VoiceDroid", 15f).apply { bold(); setPadding(dp(6), dp(10), 0, dp(10)); draggable {} }, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
            addView(chip("⏹", false, getString(R.string.stop_all)) { sounds.stop() })
            addView(chip("✕", false, getString(R.string.floating_remove)) { stopSelf() })
            addView(chip("—", false, getString(R.string.floating_shrink)) { collapse() })
        })

        // Voices: real voice first, then favourites, then the rest.
        val strip = row {}
        fun fillVoices() {
            strip.removeAllViews()
            strip.addView(chip(getString(R.string.my_real_voice), !store.enabled) { store.turn(false); fillVoices() })
            store.voices.sortedBy { it.id !in store.favorites }.forEach { v ->
                strip.addView(chip("${v.emoji} ${v.name}", store.enabled && v.id == store.currentId) { store.select(v.id); store.turn(true); fillVoices() })
            }
        }
        fillVoices()
        addView(HorizontalScrollView(context).apply { isHorizontalScrollBarEnabled = false; addView(strip) })

        val grid = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        sounds.list.chunked(3).forEach { line ->
            grid.addView(row {
                repeat(3) { i ->
                    val s = line.getOrNull(i)
                    val cell = if (s == null) View(context) else text("${s.emoji}\n${s.name}", 12f).apply {
                        gravity = Gravity.CENTER; maxLines = 2; ellipsize = TextUtils.TruncateAt.END
                        background = round(12, intArrayOf(CARD, CARD))
                        setPadding(dp(4), dp(10), dp(4), dp(10))
                        setOnClickListener { sounds.play(s); animate().scaleX(.9f).scaleY(.9f).setDuration(70).withEndAction { animate().scaleX(1f).scaleY(1f) } }
                    }
                    addView(cell, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f).apply { setMargins(dp(3), dp(3), dp(3), dp(3)) })
                }
            })
        }
        val scroll = ScrollView(context).apply { addView(grid) }
        // About four rows, and never taller than half of the screen (games are played sideways).
        grid.measure(View.MeasureSpec.makeMeasureSpec(dp(280), View.MeasureSpec.EXACTLY), View.MeasureSpec.UNSPECIFIED)
        addView(scroll, LinearLayout.LayoutParams(MATCH_PARENT, minOf(grid.measuredHeight, dp(250), screen.heightPixels / 2)))
    }

    /** Moves the window with the finger; a touch that does not move is a [tap]. */
    @SuppressLint("ClickableViewAccessibility")
    private fun View.draggable(tap: () -> Unit) {
        val slop = ViewConfiguration.get(context).scaledTouchSlop
        var fromX = 0f; var fromY = 0f; var startX = 0; var startY = 0; var moved = false
        setOnClickListener { tap() }
        setOnTouchListener { v, e ->
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> { fromX = e.rawX; fromY = e.rawY; startX = place.x; startY = place.y; moved = false }
                MotionEvent.ACTION_MOVE -> {
                    val dx = e.rawX - fromX; val dy = e.rawY - fromY
                    if (moved || abs(dx) > slop || abs(dy) > slop) {
                        moved = true
                        val s = resources.displayMetrics
                        place.x = (startX + dx.toInt()).coerceIn(0, maxOf(0, s.widthPixels - (root?.width ?: 0)))
                        place.y = (startY + dy.toInt()).coerceIn(0, maxOf(0, s.heightPixels - (root?.height ?: 0)))
                        root?.let { runCatching { windows.updateViewLayout(it, place) } }
                    }
                }
                MotionEvent.ACTION_UP -> if (!moved) v.performClick()
            }
            true
        }
    }

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()
    private fun round(radius: Int, colors: IntArray) = GradientDrawable(GradientDrawable.Orientation.TL_BR, colors).apply { cornerRadius = dp(radius).toFloat() }
    private fun text(t: String, size: Float) = TextView(this).apply { text = t; textSize = size; setTextColor(Color.WHITE) }
    private fun TextView.bold() { setTypeface(typeface, android.graphics.Typeface.BOLD) }
    private fun row(content: LinearLayout.() -> Unit) = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL; content() }
    private fun chip(label: String, on: Boolean, description: String? = null, click: () -> Unit) = text(label, 14f).apply {
        background = round(16, if (on) intArrayOf(VIOLET, TEAL) else intArrayOf(CARD, CARD))
        setPadding(dp(14), dp(10), dp(14), dp(10))
        contentDescription = description
        layoutParams = LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply { setMargins(dp(3), dp(3), dp(3), dp(3)) }
        setOnClickListener { click() }
    }

    private fun notification(): Notification {
        getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel(CHANNEL, getString(R.string.floating), NotificationManager.IMPORTANCE_MIN)
        )
        val off = PendingIntent.getService(this, 1, Intent(this, FloatingButton::class.java).setAction(STOP), PendingIntent.FLAG_IMMUTABLE)
        return Notification.Builder(this, CHANNEL).setSmallIcon(R.drawable.ic_voice).setContentTitle(getString(R.string.floating_on))
            .setContentText(getString(R.string.floating_tap_remove)).setContentIntent(off).setOngoing(true).build()
    }

    companion object {
        private const val STOP = "stop"
        private const val CHANNEL = "floating"
        private val VIOLET = Color.parseColor("#8B5CF6")
        private val TEAL = Color.parseColor("#0891B2")
        private val BACK = Color.parseColor("#F2171228")
        private val CARD = Color.parseColor("#2E2747")
        private val LINE = Color.parseColor("#4B4368")

        var running by mutableStateOf(false); private set
        fun start(c: Context) { c.startForegroundService(Intent(c, FloatingButton::class.java)) }
        fun stop(c: Context) { c.stopService(Intent(c, FloatingButton::class.java)) }
    }
}
