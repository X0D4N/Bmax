package app.bmax.ui.screens

import android.Manifest
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import app.bmax.core.Catalog
import app.bmax.core.Flow
import app.bmax.core.FlowResult
import app.bmax.core.FlowRun
import app.bmax.core.Flows
import app.bmax.core.InputKind
import app.bmax.core.Jarvis
import app.bmax.core.ModelException
import app.bmax.core.ModelHub
import app.bmax.core.ModelInput
import app.bmax.core.ModelState
import app.bmax.core.Stage
import app.bmax.system.ControlService
import app.bmax.system.JarvisService
import app.bmax.system.MaxAssistService
import app.bmax.ui.Button
import app.bmax.ui.Chip
import app.bmax.ui.Glyph
import app.bmax.ui.Icon
import app.bmax.ui.IconButton
import app.bmax.ui.ImageSlot
import app.bmax.ui.Meta
import app.bmax.ui.OutputView
import app.bmax.ui.ProgressRing
import app.bmax.ui.Recorder
import app.bmax.ui.T
import app.bmax.ui.TextInput
import app.bmax.ui.hasMic
import app.bmax.ui.press
import app.bmax.ui.semanticsLabel
import app.bmax.ui.theme.Bmax
import app.bmax.ui.theme.Motion
import kotlinx.coroutines.launch

// ---------------------------------------------------------------- Flows tab

@Composable
fun FlowsScreen(bottomInset: Dp, onOpen: (String) -> Unit) {
    val c = Bmax.colors
    val states by ModelHub.states.collectAsState()
    LazyColumn(Modifier.windowInsetsPadding(WindowInsets.statusBars), contentPadding = PaddingValues(start = 24.dp, end = 24.dp, top = 24.dp, bottom = bottomInset + 24.dp)) {
        item {
            T("Flows", Bmax.type.display)
            Spacer(Modifier.height(10.dp))
            T("Models working together. One hands the result to the next, all on your phone.", Bmax.type.body, c.muted)
            Spacer(Modifier.height(24.dp))
            JarvisCard()
            Spacer(Modifier.height(28.dp))
            Meta("Combinations")
            Spacer(Modifier.height(12.dp))
        }
        items(Flows.all, key = { it.id }) { f ->
            @Suppress("UNUSED_EXPRESSION") states // recompose readiness when downloads change
            val missing = f.missing
            Column(
                Modifier.padding(bottom = 10.dp).fillMaxWidth().clip(RoundedCornerShape(20.dp)).background(c.surface)
                    .press { onOpen(f.id) }.padding(20.dp),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    T(f.name, Bmax.type.bodyStrong, modifier = Modifier.weight(1f))
                    Box(Modifier.size(7.dp).clip(CircleShape).background(if (missing.isEmpty()) c.good else c.faint))
                    Spacer(Modifier.width(6.dp))
                    Meta(if (missing.isEmpty()) "Ready" else "Get ${missing.size}", color = if (missing.isEmpty()) c.good else c.faint)
                }
                Spacer(Modifier.height(6.dp))
                T(f.line, Bmax.type.small, c.muted)
                Spacer(Modifier.height(14.dp))
                Chain(f)
            }
        }
    }
}

/** "Whistle → Needle 3" rendered as small pills joined by arrows. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Chain(f: Flow, active: Int = -1) {
    val c = Bmax.colors
    FlowRow(verticalArrangement = Arrangement.spacedBy(6.dp), itemVerticalAlignment = Alignment.CenterVertically) {
        f.steps.forEachIndexed { i, s ->
            val id = s.pick() ?: s.preferred
            val on = i == active
            val bg by animateColorAsState(if (on) c.accent else c.bg, Motion.fade(), label = "chain")
            Row(Modifier.clip(RoundedCornerShape(100)).background(bg).border(1.dp, if (on) c.accent else c.line, RoundedCornerShape(100)).padding(horizontal = 12.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically) {
                Icon(Glyph.of(Catalog[id].modality), if (on) c.onAccent else c.muted, size = 13.dp, weight = 2f)
                Spacer(Modifier.width(6.dp))
                T(Catalog[id].name, Bmax.type.label, if (on) c.onAccent else c.ink, maxLines = 1)
            }
            if (i < f.steps.lastIndex) Icon(Glyph.Forward, c.faint, Modifier.padding(horizontal = 6.dp), size = 14.dp)
        }
    }
}

// ---------------------------------------------------------------- Jarvis

@Composable
fun JarvisCard() {
    val c = Bmax.colors
    val ctx = LocalContext.current
    val phase by Jarvis.phase.collectAsState()
    val level by Jarvis.level.collectAsState()
    val log by Jarvis.log.collectAsState()
    val states by ModelHub.states.collectAsState()
    var wakeWord by remember { mutableStateOf(Jarvis.needsWakeWord(ctx)) }
    var control by remember { mutableStateOf(ControlService.enabled(ctx)) }
    var always by remember { mutableStateOf(Jarvis.alwaysOn(ctx)) }
    var screen by remember { mutableStateOf(app.bmax.system.ScreenService.enabled(ctx)) }
    var assistant by remember { mutableStateOf(MaxAssistService.isDefault(ctx)) }
    val owner = LocalLifecycleOwner.current
    LaunchedEffect(owner) {
        owner.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            control = ControlService.enabled(ctx); assistant = MaxAssistService.isDefault(ctx); always = Jarvis.alwaysOn(ctx)
            screen = app.bmax.system.ScreenService.enabled(ctx)
        }
    }

    @Suppress("UNUSED_EXPRESSION") states
    val missing = Jarvis.missing()
    val on = phase != Jarvis.Phase.Off

    val notify = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { JarvisService.start(ctx) }
    fun startNow() = if (Build.VERSION.SDK_INT >= 33 && !hasPermission(ctx, Manifest.permission.POST_NOTIFICATIONS)) notify.launch(Manifest.permission.POST_NOTIFICATIONS) else JarvisService.start(ctx)
    val mic = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { if (it) startNow() }

    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(26.dp)).background(Color(0xFFD9D8D4)).padding(22.dp).animateContentSize()) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Meta(listOfNotNull(
                    if (states["clear"] == ModelState.Ready) "Clear" else null,
                    if (states["voz"] == ModelState.Ready) "Voz" else "Whistle",
                    "Needle 3",
                ).joinToString(" → "), color = c.bg.copy(alpha = 0.55f))
                Spacer(Modifier.height(8.dp))
                T("Max", Bmax.type.heading, c.bg)
                Spacer(Modifier.height(6.dp))
                AnimatedContent(phase, transitionSpec = { fadeIn(Motion.fade(200)) togetherWith fadeOut(Motion.fade(120)) }, label = "phase") { p ->
                    T(when (p) {
                        Jarvis.Phase.Off -> "Hands-free voice control, in any app."
                        Jarvis.Phase.Waiting -> if (wakeWord) "Listening for “Max”" else "Listening. Just say it."
                        Jarvis.Phase.Hearing -> "Hearing you…"
                        Jarvis.Phase.Thinking -> "Thinking on device…"
                    }, Bmax.type.small, c.bg.copy(alpha = 0.7f))
                }
                val heard by Jarvis.heard.collectAsState()
                if (on && heard != null) {
                    Spacer(Modifier.height(6.dp))
                    T("Heard: “$heard”", Bmax.type.small, c.bg.copy(alpha = 0.5f), maxLines = 2)
                }
            }
            Spacer(Modifier.width(14.dp))
            Orb(on, phase == Jarvis.Phase.Thinking, level, enabled = missing.isEmpty()) {
                when {
                    on -> { always = false; Jarvis.setAlwaysOn(ctx, false); JarvisService.stop(ctx) }
                    hasMic(ctx) -> startNow()
                    else -> mic.launch(Manifest.permission.RECORD_AUDIO)
                }
            }
        }

        if (missing.isNotEmpty()) {
            Spacer(Modifier.height(16.dp))
            missing.forEach { id ->
                val s = states[id]
                Row(Modifier.padding(top = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                    T("${Catalog[id].name} · ${Catalog[id].task}", Bmax.type.small, c.bg.copy(alpha = 0.8f), Modifier.weight(1f))
                    if (s is ModelState.Downloading) ProgressRing(s.progress, 22.dp) else DarkChip("Get") { ModelHub.download(id) }
                }
            }
        }

        Spacer(Modifier.height(18.dp))
        @OptIn(ExperimentalLayoutApi::class)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            DarkChip("Always listening", selected = always) {
                if (missing.isNotEmpty()) return@DarkChip
                always = !always; Jarvis.setAlwaysOn(ctx, always)
                if (always) { wakeWord = true; if (hasMic(ctx)) startNow() else mic.launch(Manifest.permission.RECORD_AUDIO) }
                else JarvisService.stop(ctx)
            }
            DarkChip("Power button", selected = assistant) { MaxAssistService.openSetup(ctx) }
            if (!always) DarkChip("Wake word", selected = wakeWord) {
                wakeWord = !wakeWord; Jarvis.setNeedsWakeWord(ctx, wakeWord)
            }
            DarkChip("Phone control", selected = control) { ControlService.openSettings(ctx) }
            DarkChip("Screen actions", selected = screen) { app.bmax.system.ScreenAgent.openSettings(ctx) }
        }
        val tips = buildList {
            if (!screen) add("Screen actions lets Max work inside apps: “open WhatsApp then search Mom”, “tap Settings”, “type hello”, “scroll down”, “summarize this screen”. Turn on “Bmax screen actions” in the settings that open.")
            if (always) add("Always listening: say “Max, …” any time, in any app. Pauses below 15% battery. Say “Max, stop listening” to turn it off.")
            if (!assistant) add("Power button: in the settings that open, choose Digital assistant app → Bmax. Then in Settings → System → Gestures, set “Press and hold power button” to Digital assistant. Hold power, and Max appears over any app.")
            if (!control) add("Phone control lets Max go Home, go Back, close apps, lock the screen and take screenshots.")
        }
        tips.forEach {
            Spacer(Modifier.height(10.dp))
            T(it, Bmax.type.small, c.bg.copy(alpha = 0.55f))
        }
        // Hearing upgrades: Voz is the most accurate transcriber, Clear removes noise first.
        val upgrades = listOf("voz" to "Sharper hearing", "clear" to "Hears through noise").filter { states[it.first] != ModelState.Ready }
        if (missing.isEmpty() && upgrades.isNotEmpty()) {
            Spacer(Modifier.height(12.dp))
            upgrades.forEach { (id, why) ->
                val s = states[id]
                Row(Modifier.padding(top = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                    T("$why · ${Catalog[id].name} (${Catalog[id].sizeMb.toInt()} MB)", Bmax.type.small, c.bg.copy(alpha = 0.8f), Modifier.weight(1f))
                    if (s is ModelState.Downloading) ProgressRing(s.progress, 22.dp) else DarkChip("Get") { ModelHub.download(id) }
                }
            }
        }

        AnimatedVisibility(log.isNotEmpty(), enter = fadeIn() + slideInVertically { -it / 4 }) {
            Column(Modifier.padding(top = 18.dp)) {
                log.take(4).forEach { e ->
                    Row(Modifier.padding(vertical = 5.dp), verticalAlignment = Alignment.Top) {
                        Box(Modifier.padding(top = 7.dp).size(6.dp).clip(CircleShape).background(if (e.ok) c.good else c.accent))
                        Spacer(Modifier.width(10.dp))
                        Column {
                            T("“${e.heard}”", Bmax.type.small, c.bg.copy(alpha = 0.6f), maxLines = 2)
                            T(e.result, Bmax.type.label, c.bg, maxLines = 2)
                        }
                    }
                }
            }
        }
        if (on || log.isEmpty()) {
            Spacer(Modifier.height(14.dp))
            T(if (wakeWord) "Try: “Max, turn on the flashlight” · “Max, open YouTube” · “Max, go home” · “Max, stop listening”"
              else "Try: “Turn the volume up” · “Pause the music” · “Set a timer for five minutes” · “Stop listening”",
                Bmax.type.small, c.bg.copy(alpha = 0.45f))
        }
    }
}

@Composable
private fun Orb(on: Boolean, thinking: Boolean, level: Float, enabled: Boolean, onClick: () -> Unit) {
    val c = Bmax.colors
    val t = rememberInfiniteTransition(label = "orb")
    val breathe by t.animateFloat(0f, 1f, infiniteRepeatable(tween(1400), RepeatMode.Reverse), label = "b")
    val spin by t.animateFloat(0f, 360f, infiniteRepeatable(tween(1100)), label = "spin")
    val lv by animateFloatAsState(level, Motion.fade(90), label = "lv")
    Box(
        Modifier.size(76.dp).scale(if (on) 1f + lv * 0.12f else 1f).clip(CircleShape)
            .background(if (on) c.accent else c.bg.copy(alpha = if (enabled) 1f else 0.3f))
            .press(enabled, onClick = onClick)
            .semanticsLabel(if (on) "Stop Max" else "Start Max"),
        contentAlignment = Alignment.Center,
    ) {
        if (on) {
            val ring = c.onAccent
            Canvas(Modifier.size(76.dp)) {
                val r = size.minDimension / 2
                drawCircle(ring.copy(alpha = 0.18f + breathe * 0.15f), r * (0.78f + breathe * 0.08f), style = androidx.compose.ui.graphics.drawscope.Stroke(2.dp.toPx()))
                if (thinking) drawArc(ring, spin, 90f, false, Offset(r * 0.22f, r * 0.22f), androidx.compose.ui.geometry.Size(r * 1.56f, r * 1.56f),
                    style = androidx.compose.ui.graphics.drawscope.Stroke(2.5.dp.toPx(), cap = androidx.compose.ui.graphics.StrokeCap.Round))
            }
            Icon(Glyph.Stop, c.onAccent, size = 22.dp)
        } else {
            Icon(Glyph.Mic, c.ink, size = 26.dp)
        }
    }
}

@Composable
private fun DarkChip(label: String, selected: Boolean = false, onClick: () -> Unit) {
    val c = Bmax.colors
    Row(
        Modifier.clip(RoundedCornerShape(100)).background(if (selected) c.bg else Color.Transparent)
            .border(1.dp, c.bg.copy(alpha = if (selected) 1f else 0.3f), RoundedCornerShape(100))
            .press(onClick = onClick).padding(horizontal = 14.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(if (selected) Glyph.Check else Glyph.Plus, if (selected) c.ink else c.bg, size = 14.dp, weight = 2.2f)
        Spacer(Modifier.width(6.dp))
        T(label, Bmax.type.label, if (selected) c.ink else c.bg, maxLines = 1)
    }
}

// ---------------------------------------------------------------- One flow

@Composable
fun FlowScreen(id: String, onBack: () -> Unit) {
    val c = Bmax.colors
    val ctx = LocalContext.current
    val f = remember(id) { Flows[id] }
    val scope = rememberCoroutineScope()
    val states by ModelHub.states.collectAsState()
    @Suppress("UNUSED_EXPRESSION") states
    val missing = f.missing

    val stages = remember { mutableStateListOf<Stage>().apply { repeat(f.steps.size) { add(Stage.Waiting) } } }
    var running by remember { mutableStateOf(false) }
    var result by remember { mutableStateOf<FlowResult?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var text by remember { mutableStateOf(if (f.input == InputKind.TEXT) "honestly this is the worst plan ever, cant believe u did this" else "") }
    var image by remember { mutableStateOf<android.graphics.Bitmap?>(null) }
    var pcm by remember { mutableStateOf<app.bmax.core.Pcm?>(null) }
    var inputKey by remember { mutableIntStateOf(0) }

    fun run(input: ModelInput) {
        if (running || missing.isNotEmpty()) return
        running = true; result = null; error = null
        for (i in stages.indices) stages[i] = Stage.Waiting
        scope.launch {
            try {
                val r = f.run(FlowRun(f) { i, s -> stages[i] = s }, input)
                val total = stages.sumOf { (it as? Stage.Done)?.out?.millis ?: 0L } // whole chain, not just the last model
                result = FlowResult(r.output.copy(millis = total), r.share)
            } catch (e: ModelException) { error = e.message }
            running = false
        }
    }

    val active = stages.indexOfFirst { it is Stage.Running }

    Column(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.statusBars).imePadding().verticalScroll(rememberScrollState()).windowInsetsPadding(WindowInsets.navigationBars)) {
        Row(Modifier.padding(horizontal = 12.dp, vertical = 8.dp)) { IconButton(Glyph.Back, onBack, description = "Back") }
        Column(Modifier.padding(horizontal = 24.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Glyph.Flow, c.accent, size = 16.dp, weight = 2f)
                Spacer(Modifier.width(8.dp))
                Meta("Flow · ${f.steps.size} models")
            }
            Spacer(Modifier.height(14.dp))
            T(f.name, Bmax.type.display)
            Spacer(Modifier.height(12.dp))
            T(f.line, Bmax.type.body, c.muted)
            Spacer(Modifier.height(20.dp))
            Chain(f, active)

            if (missing.isNotEmpty()) {
                Spacer(Modifier.height(20.dp))
                Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(c.surface).padding(16.dp)) {
                    T("This flow needs ${missing.joinToString(" and ") { Catalog[it].name }}.", Bmax.type.label)
                    Spacer(Modifier.height(12.dp))
                    val downloading = missing.any { states[it] is ModelState.Downloading }
                    if (downloading) Row(verticalAlignment = Alignment.CenterVertically) { ProgressRing(null, 20.dp); Spacer(Modifier.width(10.dp)); T("Downloading", Bmax.type.label, c.muted) }
                    else Chip("Get " + if (missing.size == 1) Catalog[missing[0]].name else "all ${missing.size}", Glyph.Download) { missing.forEach(ModelHub::download) }
                }
            }

            Spacer(Modifier.height(28.dp))
            when (f.input) {
                InputKind.AUDIO -> Recorder(pcm) { pcm = it; run(ModelInput.Audio(it)) } // runs as soon as you stop talking
                InputKind.IMAGE -> ImageSlot(image, "Photo") { image = it; run(ModelInput.Image(it)) }
                InputKind.TEXT -> {
                    TextInput(text) { text = it }
                    Spacer(Modifier.height(14.dp))
                    Button("Run flow", { if (text.isNotBlank()) run(ModelInput.Text(text)) }, Modifier.fillMaxWidth(), glyph = Glyph.Play, enabled = missing.isEmpty() && text.isNotBlank() && !running)
                }
                else -> Unit
            }
            if (f.input != InputKind.TEXT && missing.isEmpty()) {
                Spacer(Modifier.height(10.dp))
                T(if (f.input == InputKind.AUDIO) "Starts as soon as you stop recording." else "Starts as soon as you pick a photo.", Bmax.type.small, c.faint)
            }

            // Stage-by-stage progress
            if (stages.any { it != Stage.Waiting }) {
                Spacer(Modifier.height(28.dp))
                Meta("Steps")
                Spacer(Modifier.height(8.dp))
                f.steps.forEachIndexed { i, s ->
                    val st = stages[i]
                    Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), verticalAlignment = Alignment.Top) {
                        Box(Modifier.size(24.dp), contentAlignment = Alignment.Center) {
                            when (st) {
                                is Stage.Running -> ProgressRing(null, 18.dp)
                                is Stage.Done -> Icon(Glyph.Check, c.good, size = 18.dp, weight = 2.2f)
                                is Stage.Failed -> Icon(Glyph.Close, c.accent, size = 16.dp, weight = 2.2f)
                                Stage.Waiting -> Box(Modifier.size(7.dp).clip(CircleShape).background(c.line))
                            }
                        }
                        Spacer(Modifier.width(12.dp))
                        Column(Modifier.weight(1f)) {
                            val model = when (st) { is Stage.Running -> st.model; is Stage.Done -> st.model; is Stage.Failed -> st.model; else -> s.pick() ?: s.preferred }
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                T(s.label, Bmax.type.label, modifier = Modifier.weight(1f))
                                Meta(Catalog[model].name + ((st as? Stage.Done)?.out?.millis?.let { " · ${it} ms" } ?: ""))
                            }
                            when (st) {
                                is Stage.Done -> T(st.out.headline, Bmax.type.small, c.muted, maxLines = 2)
                                is Stage.Failed -> T(st.message, Bmax.type.small, c.accent, maxLines = 3)
                                else -> Unit
                            }
                        }
                    }
                }
            }

            AnimatedVisibility(error != null && stages.none { it is Stage.Failed }) {
                T(error.orEmpty(), Bmax.type.small, c.accent, Modifier.padding(top = 14.dp))
            }

            AnimatedContent(result, transitionSpec = { (fadeIn(Motion.fade(320)) + slideInVertically(Motion.snappy()) { it / 8 }) togetherWith fadeOut(Motion.fade(120)) }, label = "res") { r ->
                if (r != null) Column(Modifier.padding(top = 20.dp).fillMaxWidth().clip(RoundedCornerShape(22.dp)).background(c.surface).border(1.dp, c.line, RoundedCornerShape(22.dp)).padding(20.dp)) {
                    OutputView(r.output)
                    r.share?.let { s ->
                        Spacer(Modifier.height(16.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Chip("Copy", Glyph.Copy) { copy(ctx, s) }
                            Chip("Share", Glyph.Share) { share(ctx, s) }
                        }
                    }
                }
            }
            Spacer(Modifier.height(48.dp))
        }
    }
}

private fun hasPermission(ctx: Context, p: String) = androidx.core.content.ContextCompat.checkSelfPermission(ctx, p) == android.content.pm.PackageManager.PERMISSION_GRANTED

private fun copy(ctx: Context, s: String) = ctx.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("Bmax", s))

private fun share(ctx: Context, s: String) = ctx.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, s), null).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
