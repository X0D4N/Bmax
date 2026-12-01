package app.bmax.ui

import android.Manifest
import android.content.pm.PackageManager
import android.graphics.Bitmap
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.ImageCapture
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import app.bmax.core.ModelException
import app.bmax.core.ModelHub
import app.bmax.core.ModelInput
import app.bmax.core.ModelSpec
import app.bmax.core.Output
import app.bmax.core.Pcm
import app.bmax.media.Audio
import app.bmax.ui.screens.CameraPreview
import app.bmax.ui.screens.takeBitmap
import app.bmax.ui.theme.Bmax
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * How much recent audio each model looks at while live. Transcribers and Who see the whole
 * session (so the transcript and speaker map grow), the rest look at a short rolling window.
 */
private fun liveWindowSeconds(id: String) = when (id) {
    "whistle", "voz", "align", "who" -> 30.0
    "uhm" -> 15.0
    "ear" -> 6.0
    "clear" -> 4.0
    else -> 10.0
}

private fun liveGapMs(id: String) = when (id) {
    "ear", "clear" -> 600L
    "who", "align" -> 1_500L
    else -> 900L
}

/** Thread-safe rolling buffer the mic thread writes and the model loop reads. */
private class Ring(seconds: Int) {
    private val data = FloatArray(Audio.RATE * seconds)
    private var written = 0L
    @Synchronized fun add(src: FloatArray, n: Int) {
        for (i in 0 until n) data[((written + i) % data.size).toInt()] = src[i]
        written += n
    }
    @Synchronized fun total() = written
    @Synchronized fun last(seconds: Double): FloatArray {
        val n = minOf(written, (seconds * Audio.RATE).toLong(), data.size.toLong()).toInt()
        val out = FloatArray(n)
        val start = written - n
        for (i in 0 until n) out[i] = data[((start + i) % data.size).toInt()]
        return out
    }
}

/**
 * Open-mic live mode: records continuously and re-runs [spec] on the latest audio about once a
 * second, so results update while you talk. Stopping hands the full recording back via [onDone].
 */
@Composable
fun LiveMic(spec: ModelSpec, onOutput: (Output) -> Unit, onError: (String) -> Unit, onDone: (Pcm) -> Unit) {
    val c = Bmax.colors
    val ctx = LocalContext.current
    var on by remember { mutableStateOf(false) }
    var stop by remember { mutableStateOf(false) }
    var latency by remember { mutableStateOf<Long?>(null) }
    val levels = remember { mutableStateListOf<Float>() }
    val mic = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { if (it) { stop = false; on = true } else onError("Bmax needs the microphone for live mode.") }

    LaunchedEffect(on) {
        if (!on) return@LaunchedEffect
        val ring = Ring(60)
        levels.clear()
        try {
            coroutineScope {
                val loop = launch {
                    var seen = 0L
                    while (true) {
                        delay(liveGapMs(spec.id))
                        val total = ring.total()
                        if (total - seen < Audio.RATE / 4 || total < Audio.RATE * 0.8) continue // nothing new yet
                        seen = total
                        val t0 = System.currentTimeMillis()
                        try {
                            onOutput(ModelHub.run(spec.id, ModelInput.Audio(Pcm(ring.last(liveWindowSeconds(spec.id)), Audio.RATE))))
                            latency = System.currentTimeMillis() - t0
                        } catch (e: ModelException) { /* too short / silent: keep listening */ }
                    }
                }
                val full = Audio.record(
                    onLevel = { v -> launch { levels.add(v); if (levels.size > 96) levels.removeAt(0) } },
                    shouldStop = { stop },
                    onChunk = { buf, n -> ring.add(buf, n) },
                )
                loop.cancel()
                // One last pass over the whole take so the final answer covers everything said.
                if (full.seconds >= 0.5) runCatching { onOutput(ModelHub.run(spec.id, ModelInput.Audio(full))) }
                onDone(full)
            }
        } catch (e: ModelException) { onError(e.message ?: "The microphone stopped.") }
        on = false
    }

    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp)).background(c.surface).border(1.dp, if (on) c.accent else c.line, RoundedCornerShape(20.dp)).padding(20.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        LevelStrip(levels, Modifier.fillMaxWidth().height(56.dp), if (on) c.accent else c.faint)
        Spacer(Modifier.height(12.dp))
        Meta(
            when {
                on && latency != null -> "Live · updates every ${"%.1f".format((liveGapMs(spec.id) + latency!!) / 1000.0)} s"
                on -> "Live · listening"
                else -> "Tap to go live"
            },
            color = if (on) c.accent else c.muted,
        )
        Spacer(Modifier.height(16.dp))
        Box(
            Modifier.size(68.dp).clip(CircleShape).background(if (on) c.accent else c.ink)
                .press {
                    if (on) stop = true
                    else if (hasMic(ctx)) { stop = false; latency = null; on = true } else mic.launch(Manifest.permission.RECORD_AUDIO)
                }
                .semanticsLabel(if (on) "Stop live mode" else "Start live mode"),
            contentAlignment = Alignment.Center,
        ) { Icon(if (on) Glyph.Stop else Glyph.Mic, if (on) c.onAccent else c.bg, size = 26.dp) }
    }
}

/**
 * Live camera: captures a frame, runs [spec] on it, shows the answer, and repeats while on screen.
 * For two-photo models (Face) the live frame is compared against [reference].
 */
@Composable
fun LiveCamera(spec: ModelSpec, reference: Bitmap?, onOutput: (Output) -> Unit, onError: (String) -> Unit) {
    val c = Bmax.colors
    val ctx = LocalContext.current
    var granted by remember { mutableStateOf(ContextCompat.checkSelfPermission(ctx, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) }
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted = it }
    var latency by remember { mutableStateOf<Long?>(null) }
    val capture = remember { ImageCapture.Builder().setCaptureMode(ImageCapture.CAPTURE_MODE_MINIMIZE_LATENCY).build() }

    if (!granted) {
        Button("Allow camera for live mode", { ask.launch(Manifest.permission.CAMERA) }, modifier = Modifier.fillMaxWidth(), glyph = Glyph.Aperture)
        return
    }
    LaunchedEffect(spec.id, reference) {
        delay(800) // let the camera settle
        while (true) {
            val t0 = System.currentTimeMillis()
            try {
                val frame = shrink(capture.takeBitmap(ctx))
                val input = if (spec.input == app.bmax.core.InputKind.IMAGE_PAIR) {
                    val ref = reference ?: run { onError("Pick a reference face first, then the camera checks everyone it sees against it."); return@LaunchedEffect }
                    ModelInput.ImagePair(ref, frame)
                } else ModelInput.Image(frame)
                onOutput(ModelHub.run(spec.id, input))
                latency = System.currentTimeMillis() - t0
            } catch (e: ModelException) { onError(e.message ?: "") } catch (e: Exception) { delay(500) }
            delay(250)
        }
    }
    Box(Modifier.fillMaxWidth().aspectRatio(0.8f).clip(RoundedCornerShape(20.dp)).border(1.dp, c.accent, RoundedCornerShape(20.dp))) {
        CameraPreview(capture)
        Row(
            Modifier.align(Alignment.TopStart).padding(12.dp).clip(RoundedCornerShape(100)).background(c.bg.copy(alpha = 0.85f)).padding(horizontal = 12.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Box(Modifier.size(8.dp).clip(CircleShape).background(c.accent))
            Meta(latency?.let { "Live · ${"%.1f".format(it / 1000.0)} s per frame" } ?: "Live · starting", color = c.ink)
        }
    }
}

/** Live frames don't need full sensor resolution; 1024 px keeps every model fast. */
private fun shrink(b: Bitmap): Bitmap {
    val s = 1024f / maxOf(b.width, b.height)
    return if (s >= 1f) b else Bitmap.createScaledBitmap(b, (b.width * s).toInt(), (b.height * s).toInt(), true)
}
