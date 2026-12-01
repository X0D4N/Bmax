package app.bmax.system

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.IBinder
import android.provider.Settings
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import app.bmax.core.Catalog
import app.bmax.core.ModelException
import app.bmax.core.ModelHub
import app.bmax.core.ModelInput
import app.bmax.core.Output
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.abs

/**
 * Floating bubble that runs a text model on the screen you're looking at.
 * - Tap the bubble to open the model picker. Bmax reads the visible text through the screen-actions
 *   accessibility service and shows the model's answer.
 * - Drag it anywhere; on release it snaps to the nearest edge.
 * - "Hide" tucks it into a thin tab at the edge. Tap the tab to bring it back.
 */
class BubbleService : Service() {
    private val job = SupervisorJob()
    private val scope = CoroutineScope(job + Dispatchers.Main.immediate)
    private lateinit var wm: WindowManager
    private var bubble: View? = null
    private var panel: View? = null
    private var params: WindowManager.LayoutParams? = null
    private var hiddenSide: Int? = null // Gravity.LEFT or Gravity.RIGHT when tucked away

    // Palette taken from the app's dark theme.
    private val bgDark = Color.parseColor("#151513")
    private val raisedDark = Color.parseColor("#1F1E1B")
    private val lineDark = Color.parseColor("#2A2925")
    private val inkDark = Color.parseColor("#EEECE4")
    private val mutedDark = Color.parseColor("#8F8D84")
    private val accent = Color.parseColor("#FF6A3D")

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        wm = getSystemService(WINDOW_SERVICE) as WindowManager
        startForegroundCompat()
        addBubble()
        running = true
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int = START_STICKY

    override fun onDestroy() {
        running = false
        hideCloseTarget()
        removePanel()
        bubble?.let { runCatching { wm.removeView(it) } }
        bubble = null
        job.cancel()
        super.onDestroy()
    }

    private fun startForegroundCompat() {
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(CHANNEL, "Bmax bubble", NotificationManager.IMPORTANCE_MIN))
        val n: Notification = Notification.Builder(this, CHANNEL)
            .setContentTitle("Bmax bubble is on")
            .setContentText("Tap the bubble over any app to run a model on its screen.")
            .setSmallIcon(android.R.drawable.ic_menu_view)
            .setOngoing(true)
            .build()
        if (Build.VERSION.SDK_INT >= 34) startForeground(NOTE_ID, n, android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        else startForeground(NOTE_ID, n)
    }

    private fun overlayType() = WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
    private fun screenW() = resources.displayMetrics.widthPixels
    private fun bubbleSize() = dp(54)
    private fun tabWidth() = dp(16)

    private fun addBubble() {
        val size = bubbleSize()
        val b = TextView(this).apply {
            text = "B"
            setTextColor(accent)
            textSize = 20f
            gravity = Gravity.CENTER
            typeface = android.graphics.Typeface.DEFAULT_BOLD
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(bgDark)
                setStroke(dp(2), lineDark)
            }
            elevation = dp(6).toFloat()
        }
        val lp = WindowManager.LayoutParams(size, size, overlayType(),
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE, PixelFormat.TRANSLUCENT).apply {
            gravity = Gravity.TOP or Gravity.START
            x = dp(8); y = dp(300)
        }
        var downX = 0f; var downY = 0f; var startX = 0; var startY = 0; var moved = false
        b.setOnTouchListener { _, e ->
            when (e.action) {
                MotionEvent.ACTION_DOWN -> {
                    downX = e.rawX; downY = e.rawY; startX = lp.x; startY = lp.y; moved = false
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = e.rawX - downX; val dy = e.rawY - downY
                    if (abs(dx) > 10 || abs(dy) > 10) moved = true
                    if (moved) {
                        if (closeView == null) showCloseTarget()
                        hiddenSide = null
                        lp.x = startX + dx.toInt(); lp.y = startY + dy.toInt()
                        runCatching { wm.updateViewLayout(b, lp) }
                        highlightCloseTarget(overCloseTarget(lp))
                    }
                }
                MotionEvent.ACTION_UP -> when {
                    moved && overCloseTarget(lp) -> { hideCloseTarget(); stopSelf() }
                    moved -> { hideCloseTarget(); snapToEdge(lp, b) }
                    hiddenSide != null -> restore(lp, b)
                    else -> togglePanel()
                }
            }
            true
        }
        wm.addView(b, lp)
        bubble = b
        params = lp
    }

    /** The X shown at the bottom centre while the bubble is dragged. Dropping the bubble on it closes Bmax's bubble. */
    private var closeView: View? = null

    private fun closeSize() = dp(64)
    private fun closeCenterY() = resources.displayMetrics.heightPixels - dp(56) - closeSize() / 2

    private fun showCloseTarget() {
        val size = closeSize()
        val xv = TextView(this).apply {
            text = "✕"
            setTextColor(Color.parseColor("#FF6A3D"))
            textSize = 22f
            gravity = Gravity.CENTER
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(Color.parseColor("#1F1E1B"))
                setStroke(dp(2), Color.parseColor("#2A2925"))
            }
        }
        val lp = WindowManager.LayoutParams(size, size, overlayType(),
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE,
            PixelFormat.TRANSLUCENT).apply {
            gravity = Gravity.TOP or Gravity.START
            x = (screenW() - size) / 2
            y = closeCenterY() - size / 2
        }
        runCatching { wm.addView(xv, lp) }
        closeView = xv
    }

    /** While the bubble hovers over the X, the X grows and turns accent-coloured, like other bubble apps. */
    private fun highlightCloseTarget(over: Boolean) {
        val v = closeView ?: return
        val size = if (over) closeSize() + dp(14) else closeSize()
        val lp = v.layoutParams as WindowManager.LayoutParams
        lp.width = size; lp.height = size
        lp.x = (screenW() - size) / 2
        lp.y = closeCenterY() - size / 2
        (v as TextView).background = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(if (over) Color.parseColor("#FF6A3D") else Color.parseColor("#1F1E1B"))
            setStroke(dp(2), Color.parseColor("#2A2925"))
        }
        v.setTextColor(if (over) Color.parseColor("#0C0C0B") else Color.parseColor("#FF6A3D"))
        runCatching { wm.updateViewLayout(v, lp) }
    }

    private fun hideCloseTarget() {
        closeView?.let { runCatching { wm.removeView(it) } }
        closeView = null
    }

    /** True when the bubble's centre is over the X. */
    private fun overCloseTarget(lp: WindowManager.LayoutParams): Boolean {
        val cx = lp.x + bubbleSize() / 2
        val cy = lp.y + bubbleSize() / 2
        val tx = screenW() / 2
        val ty = closeCenterY()
        val dx = (cx - tx).toDouble(); val dy = (cy - ty).toDouble()
        return kotlin.math.sqrt(dx * dx + dy * dy) < closeSize() * 0.9
    }

    /** Moves the bubble to whichever edge it is nearest to, leaving it fully on screen. */
    private fun snapToEdge(lp: WindowManager.LayoutParams, v: View) {
        val left = lp.x + bubbleSize() / 2 < screenW() / 2
        lp.x = if (left) dp(4) else screenW() - bubbleSize() - dp(4)
        runCatching { wm.updateViewLayout(v, lp) }
    }

    /** Tucks the bubble into a thin tab at the chosen edge. Only the tab stays visible. */
    private fun hide(lp: WindowManager.LayoutParams, v: View) {
        removePanel()
        val left = lp.x + bubbleSize() / 2 < screenW() / 2
        hiddenSide = if (left) Gravity.LEFT else Gravity.RIGHT
        // A narrow tab flush with the edge, rounded on the inner side only.
        lp.width = tabWidth()
        lp.height = bubbleSize()
        lp.x = if (left) 0 else screenW() - tabWidth()
        (v as TextView).apply {
            text = if (left) "›" else "‹"
            textSize = 16f
            setPadding(0, 0, 0, 0)
            background = tabDrawable(left)
        }
        runCatching { wm.updateViewLayout(v, lp) }
    }

    /** Brings a tucked bubble back to a full bubble on the edge it was tucked into. */
    private fun restore(lp: WindowManager.LayoutParams, v: View) {
        val wasLeft = hiddenSide == Gravity.LEFT
        hiddenSide = null
        lp.width = bubbleSize()
        lp.height = bubbleSize()
        lp.x = if (wasLeft) dp(4) else screenW() - bubbleSize() - dp(4)
        (v as TextView).apply {
            text = "B"
            textSize = 20f
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(bgDark)
                setStroke(dp(2), lineDark)
            }
        }
        runCatching { wm.updateViewLayout(v, lp) }
    }

    private fun tabDrawable(left: Boolean) = GradientDrawable().apply {
        val r = dp(14).toFloat()
        cornerRadii = if (left) floatArrayOf(0f, 0f, r, r, r, r, 0f, 0f) else floatArrayOf(r, r, 0f, 0f, 0f, 0f, r, r)
        setColor(bgDark)
        setStroke(dp(2), lineDark)
    }

    private fun togglePanel() = if (panel == null) showPanel() else removePanel()

    private fun removePanel() {
        panel?.let { runCatching { wm.removeView(it) } }
        panel = null
    }

    private fun pill(label: String, primary: Boolean, onClick: () -> Unit) = Button(this).apply {
        text = label
        isAllCaps = false
        textSize = 13f
        setTextColor(if (primary) Color.parseColor("#0C0C0B") else inkDark)
        background = GradientDrawable().apply {
            cornerRadius = dp(100).toFloat()
            setColor(if (primary) accent else raisedDark)
            setStroke(dp(1), lineDark)
        }
        setOnClickListener { onClick() }
    }

    private fun showPanel() {
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18), dp(18), dp(18), dp(18))
            background = GradientDrawable().apply {
                cornerRadius = dp(22).toFloat()
                setColor(bgDark)
                setStroke(dp(1), lineDark)
            }
        }
        val header = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        header.addView(TextView(this).apply {
            text = "RUN ON THIS SCREEN"
            textSize = 11f
            setTextColor(mutedDark)
            letterSpacing = 0.12f
        }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        header.addView(pill("Hide", false) { params?.let { p -> bubble?.let { hide(p, it) } } })
        card.addView(header)

        val result = TextView(this).apply {
            textSize = 14f
            setTextColor(inkDark)
            setPadding(0, dp(12), 0, 0)
            text = "Pick a model to read the screen you're on."
        }
        val scroll = ScrollView(this).apply { addView(result) }

        val models = BUBBLE_MODELS.mapNotNull { id -> Catalog.runnable.firstOrNull { it.id == id } }
        models.chunked(3).forEach { chunk ->
            val r = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                setPadding(0, dp(8), 0, 0)
            }
            chunk.forEach { spec ->
                r.addView(pill(spec.name, false) { run(spec.id, result) },
                    LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { setMargins(dp(3), 0, dp(3), 0) })
            }
            card.addView(r)
        }
        card.addView(scroll, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(240)).apply { topMargin = dp(10) })
        card.addView(pill("Close", true) { removePanel() }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(10) })

        val lp = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.WRAP_CONTENT, overlayType(),
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE, PixelFormat.TRANSLUCENT,
        ).apply { gravity = Gravity.BOTTOM; x = 0; y = dp(24) }
        wm.addView(card, lp)
        panel = card
    }

    private fun run(id: String, out: TextView) {
        out.setTextColor(inkDark)
        out.text = "Reading this screen…"
        scope.launch {
            val raw = ScreenAgent.screenText(4000)
            if (raw.isNullOrBlank()) {
                out.setTextColor(accent)
                out.text = "Couldn't read this screen. Turn on Bmax's screen actions in Settings › Accessibility."
                return@launch
            }
            val screen = cleanScreenText(raw)
            if (screen.isBlank()) {
                out.setTextColor(accent)
                out.text = "There's no readable sentence on this screen to check."
                return@launch
            }
            out.text = "Running ${Catalog[id].name} on ${screen.length} characters of screen text…"
            try {
                val res: Output = withContext(Dispatchers.Default) {
                    if (id == "toxic") checkEachSentence(screen) else ModelHub.run(id, ModelInput.Text(screen))
                }
                out.text = buildString {
                    append(res.headline)
                    res.detail?.let { append("\n\n").append(it) }
                    if (res.scores.isNotEmpty()) append("\n\n").append(res.scores.take(6).joinToString("\n") { "${it.label}: ${"%.0f%%".format(it.value * 100)}" })
                }
            } catch (e: ModelException) {
                out.setTextColor(accent)
                out.text = e.message ?: "The model couldn't run."
            }
        }
    }

    /** Keeps the sentences a person wrote; drops URLs, menu labels, prices and other page noise. */
    private fun cleanScreenText(raw: String): String {
        val lines = raw.lines().map { it.trim() }.filter { line ->
            val words = line.split(Regex("\\s+")).filter { it.any(Char::isLetter) }
            line.length >= 12 && words.size >= 3 &&
                !line.contains("http", ignoreCase = true) && !line.contains("://") &&
                !line.contains("&") && !line.contains("=") && !line.matches(Regex(".*\\d{3,}.*")) &&
                line.count { it.isLetter() } >= line.length * 0.6
        }
        return lines.distinct().joinToString("\n").take(3000)
    }

    /** Toxic reads whole sentences best, so check each one on its own and report the worst. */
    private suspend fun checkEachSentence(text: String): Output {
        val sentences = text.split(Regex("(?<=[.!?])\\s+|\\n+")).map { it.trim() }.filter { it.length >= 8 }.take(60)
        if (sentences.isEmpty()) return ModelHub.run(BUBBLE_TOXIC, ModelInput.Text(text))
        val results = sentences.map { s -> s to ModelHub.run(BUBBLE_TOXIC, ModelInput.Text(s)) }
        val worst = results.filter { it.second.headline != "Looks fine" }.maxByOrNull { it.second.scores.firstOrNull()?.value ?: 0.0 }
        return if (worst == null) {
            Output(headline = "Looks fine", detail = "Checked ${sentences.size} sentence${if (sentences.size == 1) "" else "s"} on this screen.")
        } else {
            Output(
                headline = worst.second.headline,
                detail = "In: “${worst.first.take(160)}”",
                scores = worst.second.scores.take(5),
            )
        }
    }

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    companion object {
        /** True while the bubble is on screen. Read by Settings to show Turn on / Turn off. */
        @Volatile var running = false
        private const val CHANNEL = "bubble"
        private const val NOTE_ID = 41
        /** Text models that work on whatever screen text is visible. */
        val BUBBLE_MODELS = listOf("redact", "toxic", "gist", "title", "emo", "tongue")
        private const val BUBBLE_TOXIC = "toxic"

        fun canDraw(ctx: Context) = Settings.canDrawOverlays(ctx)

        fun start(ctx: Context) {
            ctx.startForegroundService(Intent(ctx, BubbleService::class.java))
        }

        fun stop(ctx: Context) {
            running = false // so the Settings button flips at once, before the service finishes shutting down
            ctx.stopService(Intent(ctx, BubbleService::class.java))
        }
    }
}
