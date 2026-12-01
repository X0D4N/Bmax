package app.bmax.system

import android.app.role.RoleManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Color as AColor
import android.graphics.Matrix
import android.graphics.SweepGradient
import android.graphics.drawable.ColorDrawable
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.service.voice.VoiceInteractionService
import android.service.voice.VoiceInteractionSession
import android.service.voice.VoiceInteractionSessionService
import android.speech.RecognitionService
import android.speech.SpeechRecognizer
import android.util.Log
import android.view.HapticFeedbackConstants
import android.view.View
import android.view.WindowManager
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathMeasure
import androidx.compose.ui.graphics.ShaderBrush
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.ViewModelStoreOwner
import androidx.lifecycle.setViewTreeLifecycleOwner
import androidx.lifecycle.setViewTreeViewModelStoreOwner
import androidx.savedstate.SavedStateRegistry
import androidx.savedstate.SavedStateRegistryController
import androidx.savedstate.SavedStateRegistryOwner
import androidx.savedstate.setViewTreeSavedStateRegistryOwner
import app.bmax.core.Jarvis
import app.bmax.core.ModelHub
import app.bmax.core.ModelInput
import app.bmax.media.Audio
import app.bmax.ui.T
import app.bmax.ui.hasMic
import app.bmax.ui.theme.Bmax
import app.bmax.ui.theme.BmaxTheme
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlin.math.PI

/**
 * Bmax as the phone's digital assistant. Long-press the power button (or the assist gesture)
 * and Max opens over any app: an orange glow runs around the screen edge while it listens.
 */
class MaxAssistService : VoiceInteractionService() {
    override fun onReady() { super.onReady(); instance = this; Log.d("Max", "assistant ready") }
    override fun onShutdown() { instance = null; super.onShutdown() }

    companion object {
        @Volatile private var instance: MaxAssistService? = null
        val bound: Boolean get() = instance != null

        /** Opens the overlay. With a [command] it runs it straight away; without one it listens. */
        fun show(command: String? = null): Boolean {
            val s = instance ?: return false
            return runCatching {
                s.showSession(Bundle().apply { command?.let { putString(ARG_COMMAND, it) } }, 0); true
            }.getOrDefault(false)
        }

        fun isDefault(ctx: Context): Boolean =
            if (Build.VERSION.SDK_INT >= 29) ctx.getSystemService(RoleManager::class.java)?.isRoleHeld(RoleManager.ROLE_ASSISTANT) == true
            else Settings.Secure.getString(ctx.contentResolver, "voice_interaction_service")?.startsWith(ctx.packageName) == true

        /** "Default apps" settings, where the user picks Bmax as the digital assistant. */
        fun openSetup(ctx: Context) {
            val tries = listOf(Settings.ACTION_MANAGE_DEFAULT_APPS_SETTINGS, Settings.ACTION_VOICE_INPUT_SETTINGS, Settings.ACTION_SETTINGS)
            for (a in tries) if (runCatching { ctx.startActivity(Intent(a).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }.isSuccess) return
        }

        internal const val ARG_COMMAND = "command"
    }
}

class MaxSessionService : VoiceInteractionSessionService() {
    override fun onNewSession(args: Bundle?): VoiceInteractionSession = MaxSession(this)
}

/** The overlay: glow + a small status pill. Tap anywhere to dismiss. */
class MaxSession(context: Context) : VoiceInteractionSession(context), LifecycleOwner, SavedStateRegistryOwner, ViewModelStoreOwner {
    private val lifecycleRegistry = LifecycleRegistry(this)
    private val savedState = SavedStateRegistryController.create(this)
    private val store = ViewModelStore()
    override val lifecycle: Lifecycle get() = lifecycleRegistry
    override val savedStateRegistry: SavedStateRegistry get() = savedState.savedStateRegistry
    override val viewModelStore: ViewModelStore get() = store

    enum class Stage { Listening, Thinking, Done, Failed }
    private val stage = MutableStateFlow(Stage.Listening)
    private val text = MutableStateFlow("Listening")
    private val level = MutableStateFlow(0f)
    private val showCount = MutableStateFlow(0)
    private var scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var job: Job? = null
    @Volatile private var stop = false

    override fun onCreate() {
        super.onCreate()
        savedState.performRestore(null)
        lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_CREATE)
        window.window?.let { w ->
            w.setBackgroundDrawable(ColorDrawable(AColor.TRANSPARENT))
            w.clearFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND)
            w.addFlags(WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN)
            WindowCompat.setDecorFitsSystemWindows(w, false)
            if (Build.VERSION.SDK_INT >= 28) w.attributes = w.attributes.apply {
                layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            }
        }
    }

    override fun onCreateContentView(): View {
        window.window?.decorView?.let {
            it.setViewTreeLifecycleOwner(this)
            it.setViewTreeSavedStateRegistryOwner(this)
            it.setViewTreeViewModelStoreOwner(this)
        }
        return ComposeView(context).apply {
            setViewTreeLifecycleOwner(this@MaxSession)
            setViewTreeSavedStateRegistryOwner(this@MaxSession)
            setViewTreeViewModelStoreOwner(this@MaxSession)
            setContent { BmaxTheme { Overlay() } }
        }
    }

    override fun onShow(args: Bundle?, showFlags: Int) {
        super.onShow(args, showFlags)
        lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_RESUME)
        Jarvis.sessionActive.value = true
        showCount.value++
        window.window?.decorView?.performHapticFeedback(HapticFeedbackConstants.CONFIRM)
        if (Jarvis.alwaysOn(context) && hasMic(context)) runCatching { JarvisService.start(context) } // keep always-on alive
        val preset = args?.getString(MaxAssistService.ARG_COMMAND)
        job?.cancel()
        stop = false
        job = scope.launch { converse(preset) }
    }

    private suspend fun converse(preset: String?) {
        try {
            val missing = Jarvis.missing()
            if (missing.isNotEmpty()) { finish(Stage.Failed, "Open Bmax and download Whistle and Needle 3"); return }
            val command = preset ?: run {
                if (!hasMic(context)) { finish(Stage.Failed, "Open Bmax and allow the microphone"); return }
                stage.value = Stage.Listening; text.value = "Listening"
                val pcm = Audio.listenUtterance(
                    onLevel = { v -> level.value = v },
                    shouldStop = { stop },
                    endSilenceMs = 1_000,
                    waitForSpeechMs = 6_000,
                )
                level.value = 0f
                if (pcm == null) { finish(Stage.Failed, "Didn't hear anything"); return }
                stage.value = Stage.Thinking; text.value = "…"
                val heard = Jarvis.hearCommand(context, pcm, { stop }, { v -> level.value = v },
                    onPartial = { p -> stage.value = Stage.Listening; text.value = "$p …" })
                    ?: run { finish(Stage.Failed, "Didn't catch that"); return }
                Jarvis.afterWake(heard)?.takeIf { it.isNotBlank() } ?: heard
            }
            stage.value = Stage.Thinking; text.value = "“${command.trim()}”"
            val app = context.applicationContext
            val e = Jarvis.work.async { Jarvis.execute(app, command) }.await()
            finish(if (e.ok) Stage.Done else Stage.Failed, e.result)
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e("Max", "session", e)
            finish(Stage.Failed, e.message ?: "Something went wrong")
        }
    }

    private suspend fun finish(s: Stage, message: String) {
        stage.value = s; text.value = message
        delay(if (s == Stage.Done) 1_300 else 2_000)
        hide()
    }

    override fun onHide() {
        stop = true
        job?.cancel()
        Jarvis.sessionActive.value = false
        lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_PAUSE)
        super.onHide()
    }

    override fun onDestroy() {
        Jarvis.sessionActive.value = false
        scope.cancel()
        lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_DESTROY)
        store.clear()
        super.onDestroy()
    }

    @Composable
    private fun Overlay() {
        val st by stage.collectAsState()
        val msg by text.collectAsState()
        val lv by level.collectAsState()
        val shows by showCount.collectAsState()
        Box(
            Modifier.fillMaxSize().clickable(remember { MutableInteractionSource() }, indication = null) { hide() },
        ) {
            EdgeGlow(lv, st, shows)
            Pill(st, msg, lv, Modifier.align(Alignment.BottomCenter).windowInsetsPadding(WindowInsets.navigationBars).padding(bottom = 26.dp, start = 24.dp, end = 24.dp))
        }
    }

    @Composable
    private fun Pill(st: Stage, msg: String, lv: Float, modifier: Modifier) {
        val c = Bmax.colors
        val orange = Color(0xFFFF5A1F)
        val pulse = rememberInfiniteTransition(label = "dot")
        val p by pulse.animateFloat(0.75f, 1.2f, infiniteRepeatable(tween(650), RepeatMode.Reverse), label = "p")
        Row(
            modifier.widthIn(max = 420.dp).clip(RoundedCornerShape(100)).background(Color(0xF0121212))
                .padding(horizontal = 18.dp, vertical = 13.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                Modifier.size(10.dp).scale(if (st == Stage.Listening) p + lv * 0.8f else 1f).clip(CircleShape)
                    .background(when (st) { Stage.Done -> c.good; Stage.Failed -> Color(0xFFFFB199); else -> orange }),
            )
            Spacer(Modifier.width(12.dp))
            T("max", Bmax.type.label, orange)
            Spacer(Modifier.width(10.dp))
            AnimatedContent(msg, transitionSpec = { (fadeIn(tween(180)) + slideInVertically { it / 3 }) togetherWith fadeOut(tween(120)) }, label = "msg") { m ->
                T(m, Bmax.type.label, Color(0xFFF2F0E9), maxLines = 2)
            }
        }
    }

    /**
     * Thin orange light around the screen edge. It draws itself in from the bottom centre (where
     * your thumb is), then a bright highlight sweeps round; it swells with your voice and spins
     * faster while thinking.
     */
    @Composable
    private fun EdgeGlow(level: Float, st: Stage, shows: Int) {
        val view = LocalView.current
        val density = view.resources.displayMetrics.density
        val corner = remember(view) {
            val r = if (Build.VERSION.SDK_INT >= 31) view.rootWindowInsets?.getRoundedCorner(android.view.RoundedCorner.POSITION_TOP_LEFT)?.radius else null
            (r?.toFloat()?.takeIf { it > 0 } ?: (44 * density))
        }
        val reveal = remember { Animatable(0f) }
        LaunchedEffect(shows) { reveal.snapTo(0f); reveal.animateTo(1f, tween(620, easing = FastOutSlowInEasing)) }
        val inf = rememberInfiniteTransition(label = "glow")
        val spin by inf.animateFloat(0f, 360f, infiniteRepeatable(tween(if (st == Stage.Thinking) 1100 else 2600, easing = LinearEasing)), label = "spin")
        val breathe by inf.animateFloat(0f, 1f, infiniteRepeatable(tween(1300), RepeatMode.Reverse), label = "b")
        val lv by animateFloatAsState(level, spring(stiffness = 400f), label = "lv")
        val tint = when (st) { Stage.Done -> Color(0xFF59D18C); else -> Color(0xFFFF5A1F) }

        Canvas(Modifier.fillMaxSize()) {
            val w = size.width; val h = size.height
            val inset = 1.2f * density
            val r = corner - inset
            val path = Path().apply { addRoundRect(RoundRect(inset, inset, w - inset, h - inset, CornerRadius(r))) }
            val pm = PathMeasure().apply { setPath(path, false) }
            val len = pm.length
            // Distance along the path to the bottom centre (path starts at the top-left, after the corner, clockwise).
            val straightW = w - 2 * inset - 2 * r
            val straightH = h - 2 * inset - 2 * r
            val arc = (PI * r / 2).toFloat()
            val bottomCentre = straightW + arc + straightH + arc + straightW / 2
            val half = reveal.value * len / 2
            val seg = Path()
            fun piece(from: Float, to: Float) {
                var a = from; val b = to
                while (a < b) {
                    val s = ((a % len) + len) % len
                    val e = minOf(len, s + (b - a))
                    pm.getSegment(s, e, seg, true)
                    a += e - s
                }
            }
            piece(bottomCentre - half, bottomCentre + half)

            val cx = w / 2; val cy = h / 2
            val shader = SweepGradient(cx, cy,
                intArrayOf(tint.copy(alpha = 0.35f).toArgb(), tint.toArgb(), Color(0xFFFFC27A).toArgb(), tint.toArgb(), tint.copy(alpha = 0.35f).toArgb()),
                floatArrayOf(0f, 0.18f, 0.25f, 0.32f, 1f))
            shader.setLocalMatrix(Matrix().apply { setRotate(spin, cx, cy) })
            val brush = ShaderBrush(shader)
            val swell = 0.7f + lv * 1.6f + breathe * 0.25f
            drawPath(seg, brush, alpha = 0.16f, style = Stroke(22f * density * swell, cap = StrokeCap.Round))
            drawPath(seg, brush, alpha = 0.32f, style = Stroke(10f * density * swell, cap = StrokeCap.Round))
            drawPath(seg, brush, alpha = 1f, style = Stroke(3.2f * density, cap = StrokeCap.Round))
        }
    }

    private fun Color.toArgb(): Int = android.graphics.Color.argb((alpha * 255).toInt(), (red * 255).toInt(), (green * 255).toInt(), (blue * 255).toInt())
}

/** Bmax also works as the phone's offline speech recogniser (Whistle), which the assistant role requires. */
class MaxRecognitionService : RecognitionService() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var job: Job? = null
    @Volatile private var stop = false

    override fun onStartListening(intent: Intent?, cb: Callback) {
        if (!hasMic(this)) { runCatching { cb.error(SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS) }; return }
        val model = ModelHub.speechModel() ?: run { runCatching { cb.error(SpeechRecognizer.ERROR_SERVER) }; return }
        stop = false
        job?.cancel()
        job = scope.launch {
            try {
                runCatching { cb.readyForSpeech(Bundle()) }
                var began = false
                val pcm = Audio.listenUtterance(
                    onLevel = { v -> if (!began && v > 0.15f) { began = true; runCatching { cb.beginningOfSpeech() } }; runCatching { cb.rmsChanged(v * 10f) } },
                    shouldStop = { stop }, waitForSpeechMs = 6_000,
                )
                runCatching { cb.endOfSpeech() }
                if (pcm == null) { runCatching { cb.error(SpeechRecognizer.ERROR_SPEECH_TIMEOUT) }; return@launch }
                val heard = ModelHub.run(model, ModelInput.Audio(pcm)).headline
                runCatching {
                    cb.results(Bundle().apply {
                        putStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION, arrayListOf(heard))
                        putFloatArray(SpeechRecognizer.CONFIDENCE_SCORES, floatArrayOf(0.9f))
                    })
                }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                runCatching { cb.error(SpeechRecognizer.ERROR_CLIENT) }
            }
        }
    }

    override fun onStopListening(cb: Callback) { stop = true }
    override fun onCancel(cb: Callback) { stop = true; job?.cancel() }
    override fun onDestroy() { scope.cancel(); super.onDestroy() }
}
