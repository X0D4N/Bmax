package app.bmax.system

import android.Manifest
import android.content.ClipData
import android.content.ClipboardManager
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import app.bmax.core.ModelException
import app.bmax.core.ModelHub
import app.bmax.core.ModelInput
import app.bmax.media.Audio
import app.bmax.ui.Button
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
import app.bmax.ui.theme.BmaxTheme
import kotlinx.coroutines.launch

/** Quick capture from the Quick Settings tile or a shortcut: speak, get text on the clipboard, or run it as a command. */
class VoiceActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        setContent { BmaxTheme { VoiceSheet(onDone = ::finish) } }
    }
}

private enum class Phase { Idle, Listening, Working, Done }

@Composable
private fun VoiceSheet(onDone: () -> Unit) {
    val c = Bmax.colors
    val ctx = androidx.compose.ui.platform.LocalContext.current
    val scope = rememberCoroutineScope()
    var phase by remember { mutableStateOf(Phase.Idle) }
    var stop by remember { mutableStateOf(false) }
    var heard by remember { mutableStateOf("") }
    var note by remember { mutableStateOf<String?>(null) }
    val levels = remember { mutableStateListOf<Float>() }
    val model = ModelHub.speechModel()

    fun listen() {
        val m = model ?: return
        phase = Phase.Listening; stop = false; levels.clear(); note = null
        scope.launch {
            try {
                val pcm = Audio.record({ v -> scope.launch { levels.add(v) } }, { stop })
                phase = Phase.Working
                heard = ModelHub.run(m, ModelInput.Audio(pcm)).headline
                ctx.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("Bmax", heard))
                note = "Copied to clipboard"
            } catch (e: ModelException) { note = e.message }
            phase = Phase.Done
        }
    }
    val mic = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { if (it) listen() else note = "Microphone access is off for Bmax." }
    LaunchedEffect(Unit) { if (model != null) { if (hasMic(ctx)) listen() else mic.launch(Manifest.permission.RECORD_AUDIO) } }

    Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.45f)).press(onClick = onDone)) {
        Column(
            Modifier.align(Alignment.BottomCenter).fillMaxWidth().clip(RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp)).background(c.bg)
                .press(onClick = {}).windowInsetsPadding(WindowInsets.navigationBars).padding(24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Meta(if (model == null) "Voice" else "Voice · ${model.replaceFirstChar { it.uppercase() }}")
            Spacer(Modifier.height(18.dp))
            when {
                model == null -> {
                    T("Download Whistle or Voz in Bmax to use voice anywhere.", Bmax.type.body, c.muted)
                    Spacer(Modifier.height(16.dp))
                    Button("Get Whistle (17 MB)", { ModelHub.download("whistle") }, glyph = Glyph.Download)
                }
                phase == Phase.Listening -> {
                    LevelStrip(levels, Modifier.fillMaxWidth().height(64.dp))
                    Spacer(Modifier.height(20.dp))
                    Box(
                        Modifier.size(72.dp).clip(CircleShape).background(c.accent).press { stop = true }.semanticsLabel("Stop"),
                        contentAlignment = Alignment.Center,
                    ) { Icon(Glyph.Stop, c.onAccent, size = 26.dp) }
                }
                phase == Phase.Working -> Row(verticalAlignment = Alignment.CenterVertically) {
                    ProgressRing(null, 22.dp); Spacer(Modifier.size(10.dp)); T("Transcribing on device", Bmax.type.label, c.muted)
                }
                else -> {
                    T(heard.ifBlank { "Nothing heard" }, Bmax.type.heading)
                    note?.let { Spacer(Modifier.height(6.dp)); T(it, Bmax.type.small, c.muted) }
                    Spacer(Modifier.height(20.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        Button("Again", { listen() }, glyph = Glyph.Mic, primary = false)
                        if (ModelHub.isReady("needle3") && heard.isNotBlank()) {
                            Button("Do it", {
                                scope.launch {
                                    note = try { ModelHub.run("needle3", ModelInput.Text(heard)).headline } catch (e: ModelException) { e.message }
                                }
                            }, glyph = Glyph.Spark)
                        }
                    }
                }
            }
        }
    }
}
