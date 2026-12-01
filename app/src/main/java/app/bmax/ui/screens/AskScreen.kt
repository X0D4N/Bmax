package app.bmax.ui.screens

import android.Manifest
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.bmax.core.Jarvis
import app.bmax.core.ModelException
import app.bmax.system.JarvisService
import app.bmax.core.ModelHub
import app.bmax.core.ModelInput
import app.bmax.core.ModelState
import app.bmax.core.Output
import app.bmax.media.Audio
import app.bmax.ui.Button
import app.bmax.ui.Chip
import app.bmax.ui.Glyph
import app.bmax.ui.Icon
import app.bmax.ui.LevelStrip
import app.bmax.ui.Meta
import app.bmax.ui.ProgressRing
import app.bmax.ui.T
import app.bmax.ui.hasMic
import app.bmax.ui.press
import app.bmax.ui.semanticsLabel
import app.bmax.ui.theme.Bmax
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

private data class Turn(val said: String, val out: Output?, val error: String?)

private val examples = listOf("Set a timer for 10 minutes", "Turn on the flashlight", "Directions to the nearest pharmacy", "Open Spotify")

@Composable
fun AskScreen(bottomInset: Dp, initialText: String? = null) {
    val c = Bmax.colors
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val states by ModelHub.states.collectAsState()
    val needleReady = states["needle3"] == ModelState.Ready
    val speech = listOf("whistle", "voz").firstOrNull { states[it] == ModelState.Ready }

    val turns = remember { mutableStateListOf<Turn>() }
    var text by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var listening by remember { mutableStateOf<Job?>(null) }
    var stop by remember { mutableStateOf(false) }
    val levels = remember { mutableStateListOf<Float>() }
    val list = rememberLazyListState()

    fun send(request: String) {
        if (request.isBlank() || busy) return
        busy = true; text = ""
        scope.launch {
            val t = try { Turn(request, ModelHub.run("needle3", ModelInput.Text(request)), null) } catch (e: ModelException) { Turn(request, null, e.message) }
            turns.add(t); busy = false
            list.animateScrollToItem(turns.size)
        }
    }

    fun listen() {
        val model = speech ?: return
        stop = false; levels.clear()
        listening = scope.launch {
            try {
                val pcm = Audio.record({ v -> scope.launch { levels.add(v) } }, { stop })
                listening = null
                val heard = ModelHub.run(model, ModelInput.Audio(pcm)).headline
                if (heard.isNotBlank() && heard != "No speech heard.") send(heard)
            } catch (e: ModelException) { turns.add(Turn("…", null, e.message)) }
            listening = null
        }
    }

    val mic = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { if (it) listen() }
    val handsFreeMic = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { if (it) JarvisService.start(ctx) }
    val jarvisPhase by Jarvis.phase.collectAsState()
    LaunchedEffect(initialText, needleReady) { if (needleReady && !initialText.isNullOrBlank()) send(initialText) }

    Column(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.statusBars).imePadding().padding(bottom = bottomInset)) {
        LazyColumn(Modifier.weight(1f), state = list, contentPadding = PaddingValues(24.dp)) {
            item {
                T("Ask", Bmax.type.display)
                Spacer(Modifier.height(10.dp))
                T("Say what you want done. Needle 3 picks the action and your phone does it.", Bmax.type.body, c.muted)
                Spacer(Modifier.height(16.dp))
                if (needleReady && speech != null) {
                    val jarvisOn = jarvisPhase != Jarvis.Phase.Off
                    Chip(if (jarvisOn) "Hands-free is on · Stop" else "Go hands-free (Max)", Glyph.Mic, selected = jarvisOn) {
                        when {
                            jarvisOn -> JarvisService.stop(ctx)
                            hasMic(ctx) -> JarvisService.start(ctx)
                            else -> handsFreeMic.launch(Manifest.permission.RECORD_AUDIO)
                        }
                    }
                    Spacer(Modifier.height(20.dp))
                }
                if (!needleReady) {
                    Setup("Needle 3 runs your requests", states["needle3"]) { ModelHub.download("needle3") }
                }
                if (speech == null) {
                    Setup("Whistle lets you speak instead of type", states["whistle"]) { ModelHub.download("whistle") }
                }
                if (turns.isEmpty() && needleReady) {
                    Meta("Try")
                    Spacer(Modifier.height(10.dp))
                    examples.forEach { ex ->
                        T("“$ex”", Bmax.type.bodyStrong, c.ink, Modifier.fillMaxWidth().press { send(ex) }.padding(vertical = 10.dp))
                    }
                }
            }
            items(turns) { t ->
                Column(Modifier.padding(top = 20.dp).animateContentSize()) {
                    Meta("You")
                    Spacer(Modifier.height(4.dp))
                    T(t.said, Bmax.type.heading)
                    Spacer(Modifier.height(10.dp))
                    if (t.error != null) T(t.error, Bmax.type.body, c.accent)
                    t.out?.let { o ->
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Box(Modifier.size(8.dp).clip(CircleShape).background(if (o.calls.isNotEmpty()) c.good else c.faint))
                            Spacer(Modifier.width(10.dp))
                            T(o.headline, Bmax.type.bodyStrong)
                        }
                        o.calls.firstOrNull()?.let { call ->
                            Spacer(Modifier.height(6.dp))
                            T(call.name + " " + call.arguments.entries.joinToString(" ") { "${it.key}=${it.value}" }, Bmax.type.data, c.muted)
                        }
                        o.detail?.let { Spacer(Modifier.height(4.dp)); T(it, Bmax.type.small, c.muted) }
                    }
                }
            }
            if (busy) item { Row(Modifier.padding(top = 20.dp), verticalAlignment = Alignment.CenterVertically) { ProgressRing(null, 20.dp); Spacer(Modifier.width(10.dp)); T("Thinking on device", Bmax.type.label, c.muted) } }
        }

        // Composer
        Row(
            Modifier.padding(horizontal = 16.dp, vertical = 8.dp).fillMaxWidth().clip(RoundedCornerShape(30.dp)).background(c.surface)
                .border(1.dp, c.line, RoundedCornerShape(30.dp)).padding(start = 20.dp, end = 6.dp, top = 6.dp, bottom = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(Modifier.weight(1f).padding(vertical = 10.dp)) {
                if (listening != null) {
                    LevelStrip(levels, Modifier.fillMaxWidth().height(24.dp))
                } else {
                    if (text.isEmpty()) T(if (needleReady) "Ask Bmax to do something" else "Download Needle 3 first", Bmax.type.body, c.faint)
                    BasicTextField(
                        text, { text = it }, enabled = needleReady, singleLine = true,
                        textStyle = Bmax.type.body.copy(color = c.ink), cursorBrush = SolidColor(c.accent),
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                        keyboardActions = KeyboardActions(onSend = { send(text) }),
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }
            val showSend = text.isNotBlank()
            val pulse = rememberInfiniteTransition(label = "pulse")
            val s by pulse.animateFloat(1f, 1.12f, infiniteRepeatable(tween(700), RepeatMode.Reverse), label = "s")
            Box(
                Modifier.size(48.dp).scale(if (listening != null) s else 1f).clip(CircleShape)
                    .background(if (listening != null) c.accent else c.ink)
                    .press(enabled = needleReady) {
                        when {
                            showSend -> send(text)
                            listening != null -> stop = true
                            speech == null -> ModelHub.download("whistle")
                            hasMic(ctx) -> listen()
                            else -> mic.launch(Manifest.permission.RECORD_AUDIO)
                        }
                    }
                    .semanticsLabel(if (showSend) "Send" else if (listening != null) "Stop listening" else "Speak"),
                contentAlignment = Alignment.Center,
            ) {
                Icon(if (showSend) Glyph.Forward else if (listening != null) Glyph.Stop else Glyph.Mic, if (listening != null) c.onAccent else c.bg, size = 20.dp)
            }
        }
    }
}

@Composable
private fun Setup(line: String, state: ModelState?, onGet: () -> Unit) {
    val c = Bmax.colors
    Row(
        Modifier.padding(bottom = 10.dp).fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(c.surface).padding(16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        T(line, Bmax.type.label, modifier = Modifier.weight(1f))
        Spacer(Modifier.width(10.dp))
        if (state is ModelState.Downloading) ProgressRing(state.progress, 26.dp)
        else Chip(if (state is ModelState.Failed) "Retry" else "Get", Glyph.Download, onClick = onGet)
    }
}
