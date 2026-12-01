package app.bmax.ui.screens

import android.Manifest
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Matrix
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageCapture
import androidx.camera.core.ImageCaptureException
import androidx.camera.core.ImageProxy
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import app.bmax.core.Catalog
import app.bmax.core.ModelException
import app.bmax.core.ModelHub
import app.bmax.core.ModelInput
import app.bmax.core.ModelState
import app.bmax.core.Output
import app.bmax.ui.Button
import app.bmax.ui.Chip
import app.bmax.ui.Glyph
import app.bmax.ui.Icon
import app.bmax.ui.IconButton
import app.bmax.ui.Meta
import app.bmax.ui.OutputView
import app.bmax.ui.ProgressRing
import app.bmax.ui.T
import app.bmax.ui.press
import app.bmax.ui.semanticsLabel
import app.bmax.ui.theme.Bmax
import kotlinx.coroutines.launch
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlin.coroutines.suspendCoroutine

private val lensModels = listOf("mirage", "moderator")

@Composable
fun LensScreen(bottomInset: Dp) {
    val c = Bmax.colors
    val ctx = LocalContext.current
    var granted by remember { mutableStateOf(ContextCompat.checkSelfPermission(ctx, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) }
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted = it }

    if (!granted) {
        Column(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.statusBars).padding(24.dp), verticalArrangement = Arrangement.Center) {
            T("Lens", Bmax.type.display)
            Spacer(Modifier.height(12.dp))
            T("Point your camera at anything and Mirage, Eye or Moderator reads it on the spot. Bmax needs camera access for this.", Bmax.type.body, c.muted)
            Spacer(Modifier.height(24.dp))
            Button("Allow camera", { ask.launch(Manifest.permission.CAMERA) }, glyph = Glyph.Aperture)
        }
        return
    }

    val states by ModelHub.states.collectAsState()
    var model by rememberSaveable { mutableStateOf(lensModels.firstOrNull { states[it] == ModelState.Ready } ?: "mirage") }
    var busy by remember { mutableStateOf(false) }
    var output by remember { mutableStateOf<Output?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    val capture = remember { ImageCapture.Builder().setCaptureMode(ImageCapture.CAPTURE_MODE_MINIMIZE_LATENCY).build() }
    val ready = states[model] == ModelState.Ready
    var live by rememberSaveable { mutableStateOf(false) }

    // Live: keep capturing and analysing frames back to back while the toggle is on.
    androidx.compose.runtime.LaunchedEffect(live, model, ready) {
        if (!live || !ready) return@LaunchedEffect
        kotlinx.coroutines.delay(600)
        while (true) {
            try {
                val bmp = capture.takeBitmap(ctx).let { b -> val s = 1024f / maxOf(b.width, b.height); if (s >= 1f) b else Bitmap.createScaledBitmap(b, (b.width * s).toInt(), (b.height * s).toInt(), true) }
                output = ModelHub.run(model, ModelInput.Image(bmp)); error = null
            } catch (e: ModelException) { error = e.message } catch (e: Exception) { kotlinx.coroutines.delay(500) }
            kotlinx.coroutines.delay(250)
        }
    }

    Box(Modifier.fillMaxSize().background(Color.Black)) {
        CameraPreview(capture)

        Row(
            Modifier.windowInsetsPadding(WindowInsets.statusBars).padding(16.dp).horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            lensModels.forEach { id ->
                Box(Modifier.clip(RoundedCornerShape(100)).background(c.bg.copy(alpha = if (id == model) 1f else 0.6f))) {
                    Chip(Catalog[id].name, selected = id == model) { model = id; output = null; error = null }
                }
            }
            Box(Modifier.clip(RoundedCornerShape(100)).background(if (live) c.accent else c.bg.copy(alpha = 0.6f))) {
                Chip(if (live) "Live on" else "Live", Glyph.Play, selected = live) { live = !live; output = null; error = null }
            }
        }

        Column(Modifier.align(Alignment.BottomCenter).padding(bottom = bottomInset + 12.dp).fillMaxWidth()) {
            AnimatedVisibility(output != null || error != null, enter = fadeIn() + slideInVertically { it / 3 }, exit = fadeOut() + slideOutVertically { it / 3 }) {
                Column(
                    Modifier.padding(horizontal = 12.dp).fillMaxWidth().heightIn(max = 380.dp).clip(RoundedCornerShape(24.dp))
                        .background(c.bg).verticalScroll(rememberScrollState()).padding(20.dp),
                ) {
                    Row(verticalAlignment = Alignment.Top) {
                        Box(Modifier.weight(1f)) {
                            output?.let { OutputView(it) } ?: T(error.orEmpty(), Bmax.type.body, c.accent)
                        }
                        IconButton(Glyph.Close, { output = null; error = null }, description = "Dismiss")
                    }
                }
            }
            Spacer(Modifier.height(16.dp))
            Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                if (!ready) {
                    val st = states[model]
                    Button(
                        if (st is ModelState.Downloading) "Downloading ${Catalog[model].name}…" else "Download ${Catalog[model].name}",
                        { ModelHub.download(model) }, glyph = Glyph.Download, enabled = st !is ModelState.Downloading,
                    )
                } else if (!live) {
                    Box(
                        Modifier.size(78.dp).clip(CircleShape).border(3.dp, Color.White, CircleShape).padding(6.dp).clip(CircleShape)
                            .background(if (busy) c.accent else Color.White)
                            .press(enabled = !busy) {
                                busy = true; error = null
                                scope.launch {
                                    try {
                                        val bmp = capture.takeBitmap(ctx)
                                        output = ModelHub.run(model, ModelInput.Image(bmp))
                                    } catch (e: ModelException) { error = e.message } catch (e: Exception) { error = "The camera didn't return a picture. Try again." }
                                    busy = false
                                }
                            }
                            .semanticsLabel("Capture and analyse"),
                        contentAlignment = Alignment.Center,
                    ) { if (busy) ProgressRing(null, 34.dp) }
                }
            }
        }
    }
}

@Composable
internal fun CameraPreview(capture: ImageCapture) {
    val ctx = LocalContext.current
    val owner = LocalLifecycleOwner.current
    val view = remember { PreviewView(ctx).apply { scaleType = PreviewView.ScaleType.FILL_CENTER } }
    DisposableEffect(owner) {
        val future = ProcessCameraProvider.getInstance(ctx)
        future.addListener({
            val provider = future.get()
            val preview = Preview.Builder().build().also { it.surfaceProvider = view.surfaceProvider }
            runCatching {
                provider.unbindAll()
                provider.bindToLifecycle(owner, CameraSelector.DEFAULT_BACK_CAMERA, preview, capture)
            }
        }, ContextCompat.getMainExecutor(ctx))
        onDispose { runCatching { future.get().unbindAll() } }
    }
    AndroidView({ view }, Modifier.fillMaxSize())
}

internal suspend fun ImageCapture.takeBitmap(ctx: android.content.Context): Bitmap = suspendCoroutine { cont ->
    takePicture(ContextCompat.getMainExecutor(ctx), object : ImageCapture.OnImageCapturedCallback() {
        override fun onCaptureSuccess(image: ImageProxy) {
            val rot = image.imageInfo.rotationDegrees
            val raw = image.toBitmap()
            image.close()
            val upright = if (rot == 0) raw else Bitmap.createBitmap(raw, 0, 0, raw.width, raw.height, Matrix().apply { postRotate(rot.toFloat()) }, true)
            cont.resume(upright)
        }
        override fun onError(e: ImageCaptureException) = cont.resumeWithException(e)
    })
}
