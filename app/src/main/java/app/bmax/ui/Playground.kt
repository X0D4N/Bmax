package app.bmax.ui

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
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
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import app.bmax.core.InputKind
import app.bmax.core.ModelException
import app.bmax.core.ModelHub
import app.bmax.core.ModelInput
import app.bmax.core.ModelSpec
import app.bmax.core.ModelState
import app.bmax.core.Output
import app.bmax.core.Pcm
import app.bmax.media.Audio
import app.bmax.media.Images
import app.bmax.ui.theme.Bmax
import app.bmax.ui.theme.Motion
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import java.io.File

/** Interactive demo for one model. [preset] pre-fills the input (from share sheet, text selection, etc). */
@Composable
fun Playground(spec: ModelSpec, preset: ModelInput? = null, autoRun: Boolean = false) {
    val c = Bmax.colors
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val state by ModelHub.states.collectAsState()
    val ready = state[spec.id] == ModelState.Ready || spec.bundled

    var text by remember(spec.id) { mutableStateOf((preset as? ModelInput.Text)?.text ?: spec.sample.orEmpty()) }
    var image by remember(spec.id) { mutableStateOf((preset as? ModelInput.Image)?.bitmap) }
    var image2 by remember(spec.id) { mutableStateOf<Bitmap?>(null) }
    var pcm by remember(spec.id) { mutableStateOf((preset as? ModelInput.Audio)?.pcm) }
    var ink by remember(spec.id) { mutableStateOf<List<List<Triple<Float, Float, Double>>>>(emptyList()) }
    var inkReset by remember { mutableIntStateOf(0) }

    var running by remember { mutableStateOf(false) }
    var output by remember(spec.id) { mutableStateOf<Output?>(null) }
    var error by remember(spec.id) { mutableStateOf<String?>(null) }

    fun input(): ModelInput? = when (spec.input) {
        InputKind.TEXT -> text.takeIf { it.isNotBlank() }?.let { ModelInput.Text(it) }
        InputKind.IMAGE -> image?.let { ModelInput.Image(it) }
        InputKind.IMAGE_PAIR -> if (image != null && image2 != null) ModelInput.ImagePair(image!!, image2!!) else null
        InputKind.AUDIO -> pcm?.let { ModelInput.Audio(it) }
        InputKind.INK -> ink.takeIf { it.isNotEmpty() }?.let { ModelInput.Ink(it) }
        InputKind.NONE -> null
    }

    fun run() {
        val i = input() ?: return
        running = true; error = null
        scope.launch {
            try { output = ModelHub.run(spec.id, i) } catch (e: ModelException) { error = e.message; output = null }
            running = false
        }
    }

    LaunchedEffect(ready, preset) { if (autoRun && ready && preset != null) run() }

    // Live mode: text re-runs as you type, voice runs on the open mic, photos run on the camera feed.
    val canLive = ready && spec.input in setOf(InputKind.TEXT, InputKind.AUDIO, InputKind.IMAGE, InputKind.IMAGE_PAIR)
    var live by remember(spec.id) { mutableStateOf(false) }
    LaunchedEffect(live, text) {
        if (live && spec.input == InputKind.TEXT && text.isNotBlank()) {
            kotlinx.coroutines.delay(300)
            try { output = ModelHub.run(spec.id, ModelInput.Text(text)); error = null } catch (e: ModelException) { error = e.message }
        }
    }

    Column(Modifier.fillMaxWidth()) {
        if (canLive) {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(bottom = 12.dp)) {
                T(
                    if (live) when (spec.input) { InputKind.TEXT -> "Updates as you type"; InputKind.AUDIO -> "Runs while you talk"; else -> "Runs on the camera feed" }
                    else "Try it once, or go live",
                    Bmax.type.small, c.muted, Modifier.weight(1f),
                )
                Chip("Live", Glyph.Play, selected = live) { live = !live; output = null; error = null }
            }
        }
        if (live && spec.input == InputKind.AUDIO) {
            LiveMic(spec, onOutput = { output = it; error = null }, onError = { error = it }, onDone = { pcm = it })
        } else if (live && spec.input == InputKind.IMAGE) {
            LiveCamera(spec, null, onOutput = { output = it; error = null }, onError = { error = it })
        } else if (live && spec.input == InputKind.IMAGE_PAIR) {
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Box(Modifier.weight(1f)) { ImageSlot(image, "Reference face") { image = it; output = null } }
                Box(Modifier.weight(1.4f)) { LiveCamera(spec, image, onOutput = { output = it; error = null }, onError = { error = it }) }
            }
        } else when (spec.input) {
            InputKind.TEXT -> TextInput(text) { text = it }
            InputKind.IMAGE -> ImageSlot(image, "Photo") { image = it; output = null }
            InputKind.IMAGE_PAIR -> Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Box(Modifier.weight(1f)) { ImageSlot(image, "First face") { image = it; output = null } }
                Box(Modifier.weight(1f)) { ImageSlot(image2, "Second face") { image2 = it; output = null } }
            }
            InputKind.AUDIO -> Recorder(pcm) { pcm = it; output = null }
            InputKind.INK -> {
                InkPad(
                    onChange = { ink = it; if (ready) run() },
                    modifier = Modifier.fillMaxWidth().aspectRatio(1.2f),
                    clearSignal = inkReset,
                )
                Spacer(Modifier.height(10.dp))
                Row { Spacer(Modifier.weight(1f)); Chip("Clear", Glyph.Close) { ink = emptyList(); inkReset++; output = null } }
            }
            InputKind.NONE -> Unit
        }

        if (spec.input != InputKind.INK && spec.input != InputKind.NONE && !live) {
            Spacer(Modifier.height(16.dp))
            Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                if (running) {
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(vertical = 12.dp)) {
                        ProgressRing(null, 22.dp)
                        Spacer(Modifier.size(10.dp))
                        T("Running on your phone", Bmax.type.label, c.muted)
                    }
                } else {
                    Button(
                        if (ready) "Run ${spec.name}" else "Download ${spec.name} to try it",
                        onClick = { if (ready) run() else ModelHub.download(spec.id) },
                        modifier = Modifier.fillMaxWidth(),
                        glyph = if (ready) Glyph.Play else Glyph.Download,
                        enabled = !ready || input() != null,
                    )
                }
            }
        }

        AnimatedVisibility(error != null, enter = fadeIn() + slideInVertically { -it / 3 }, exit = fadeOut()) {
            Row(
                Modifier.padding(top = 14.dp).fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(c.accent.copy(alpha = 0.12f)).padding(14.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(Modifier.size(6.dp).clip(CircleShape).background(c.accent))
                Spacer(Modifier.size(10.dp))
                T(error.orEmpty(), Bmax.type.small, c.ink)
            }
        }

        AnimatedContent(
            output,
            transitionSpec = { (fadeIn(Motion.fade(320)) + slideInVertically(Motion.snappy()) { it / 8 }) togetherWith fadeOut(Motion.fade(120)) },
            label = "out",
        ) { out ->
            if (out != null) {
                Column(Modifier.padding(top = 24.dp).fillMaxWidth().clip(RoundedCornerShape(22.dp)).background(c.surface).border(1.dp, c.line, RoundedCornerShape(22.dp)).padding(20.dp)) {
                    OutputView(out)
                }
            }
        }
    }
}

@Composable
fun TextInput(value: String, onChange: (String) -> Unit) {
    val c = Bmax.colors
    Box(
        Modifier.fillMaxWidth().heightIn(min = 130.dp).clip(RoundedCornerShape(20.dp)).background(c.surface)
            .border(1.dp, c.line, RoundedCornerShape(20.dp)).padding(18.dp),
    ) {
        if (value.isEmpty()) T("Type or paste text", Bmax.type.body, c.faint)
        BasicTextField(
            value, onChange,
            textStyle = Bmax.type.body.copy(color = c.ink),
            cursorBrush = SolidColor(c.accent),
            modifier = Modifier.fillMaxWidth(),
        )
        if (value.isNotEmpty()) {
            Box(Modifier.align(Alignment.BottomEnd)) { IconButton(Glyph.Close, { onChange("") }, tint = c.faint, description = "Clear text") }
        }
    }
}

@Composable
fun ImageSlot(bitmap: Bitmap?, label: String, onPick: (Bitmap) -> Unit) {
    val c = Bmax.colors
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val photoUri = remember { mutableStateOf<Uri?>(null) }
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        uri?.let { scope.launch { runCatching { Images.load(ctx, it) }.onSuccess(onPick) } }
    }
    val shoot = rememberLauncherForActivityResult(ActivityResultContracts.TakePicture()) { ok ->
        val u = photoUri.value
        if (ok && u != null) scope.launch { runCatching { Images.load(ctx, u) }.onSuccess(onPick) }
    }
    Box(
        Modifier.fillMaxWidth().aspectRatio(1f).clip(RoundedCornerShape(20.dp)).background(c.surface).border(1.dp, c.line, RoundedCornerShape(20.dp)),
        contentAlignment = Alignment.Center,
    ) {
        if (bitmap != null) {
            Image(bitmap.asImageBitmap(), label, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
        }
        Row(
            Modifier.align(if (bitmap == null) Alignment.Center else Alignment.BottomCenter).padding(12.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            RoundTool(Glyph.Image, "Choose ${label.lowercase()}") { pick.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) }
            RoundTool(Glyph.Aperture, "Take ${label.lowercase()}") {
                val u = cameraUri(ctx); photoUri.value = u; shoot.launch(u)
            }
        }
        if (bitmap == null) Meta(label, Modifier.align(Alignment.TopStart).padding(16.dp))
    }
}

@Composable
private fun RoundTool(glyph: Glyph, description: String, onClick: () -> Unit) {
    val c = Bmax.colors
    Box(
        Modifier.size(48.dp).clip(CircleShape).background(c.bg.copy(alpha = 0.92f)).border(1.dp, c.line, CircleShape)
            .press(onClick = onClick).semanticsLabel(description),
        contentAlignment = Alignment.Center,
    ) { Icon(glyph, c.ink, size = 20.dp) }
}

@Composable
fun Recorder(pcm: Pcm?, onAudio: (Pcm) -> Unit) {
    val c = Bmax.colors
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var job by remember { mutableStateOf<Job?>(null) }
    var stop by remember { mutableStateOf(false) }
    val levels = remember { mutableStateListOf<Float>() }
    var elapsed by remember { mutableStateOf(0.0) }
    var err by remember { mutableStateOf<String?>(null) }
    val recording = job?.isActive == true

    fun start() {
        levels.clear(); stop = false; err = null; elapsed = 0.0
        job = scope.launch {
            try {
                val started = System.nanoTime()
                val audio = Audio.record(onLevel = { v ->
                    scope.launch { levels.add(v); if (levels.size > 96) levels.removeAt(0); elapsed = (System.nanoTime() - started) / 1e9 }
                }, shouldStop = { stop })
                onAudio(audio)
            } catch (e: ModelException) { err = e.message }
            job = null
        }
    }
    val mic = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) start() else err = "Bmax needs the microphone for this. You can allow it in Settings."
    }
    val file = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        uri?.let { scope.launch { try { onAudio(Audio.decode(ctx, it)) } catch (e: Exception) { err = e.message ?: "Couldn't read that file." } } }
    }

    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp)).background(c.surface).border(1.dp, c.line, RoundedCornerShape(20.dp)).padding(20.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        LevelStrip(levels, Modifier.fillMaxWidth().height(56.dp), if (recording) c.accent else c.faint)
        Spacer(Modifier.height(12.dp))
        val status = when {
            recording -> "%d:%02d".format(elapsed.toInt() / 60, elapsed.toInt() % 60)
            pcm != null -> "%.1f s ready".format(pcm.seconds)
            else -> "Tap to record"
        }
        Meta(status, color = if (recording) c.accent else c.muted)
        Spacer(Modifier.height(16.dp))
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            Box(
                Modifier.size(68.dp).clip(CircleShape).background(if (recording) c.accent else c.ink)
                    .press {
                        if (recording) stop = true
                        else if (hasMic(ctx)) start() else mic.launch(Manifest.permission.RECORD_AUDIO)
                    }
                    .semanticsLabel(if (recording) "Stop recording" else "Start recording"),
                contentAlignment = Alignment.Center,
            ) {
                AnimatedContent(recording, label = "mic") { r -> Icon(if (r) Glyph.Stop else Glyph.Mic, if (r) c.onAccent else c.bg, size = 26.dp) }
            }
            if (!recording) RoundTool(Glyph.Plus, "Open audio file") { file.launch("audio/*") }
        }
        err?.let { Spacer(Modifier.height(12.dp)); T(it, Bmax.type.small, c.accent) }
    }
}

fun hasMic(ctx: Context) = ContextCompat.checkSelfPermission(ctx, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED

private fun cameraUri(ctx: Context): Uri {
    val f = File(File(ctx.cacheDir, "shots").apply { mkdirs() }, "shot_${System.currentTimeMillis()}.jpg")
    return FileProvider.getUriForFile(ctx, "${ctx.packageName}.files", f)
}
