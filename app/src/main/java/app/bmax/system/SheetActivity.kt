package app.bmax.system

import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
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
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import app.bmax.core.Catalog
import app.bmax.core.FlowRun
import app.bmax.core.Flows
import app.bmax.core.InputKind
import app.bmax.core.ModelException
import app.bmax.core.ModelHub
import app.bmax.core.ModelInput
import app.bmax.core.ModelState
import app.bmax.core.Output
import app.bmax.media.Audio
import app.bmax.media.Images
import app.bmax.ui.Button
import app.bmax.ui.Chip
import app.bmax.ui.Glyph
import app.bmax.ui.Meta
import app.bmax.ui.OutputView
import app.bmax.ui.ProgressRing
import app.bmax.ui.T
import app.bmax.ui.press
import app.bmax.ui.theme.Bmax
import app.bmax.ui.theme.BmaxTheme
import app.bmax.ui.theme.Motion

/**
 * One translucent sheet for everything that arrives from other apps:
 * selected text (ACTION_PROCESS_TEXT) and shared text, photos or audio (ACTION_SEND).
 */
class SheetActivity : ComponentActivity() {

    // Single models plus multi-model flows ("flow:<id>") for each kind of input, most useful first.
    private val textModels = listOf("redact", "title", "needle3", "flow:read_room", "toxic", "emo", "tongue", "gist")
    private val imageModels = listOf("mirage", "flow:photo_act", "flow:photo_scrub", "flow:safe_share", "moderator")
    private val audioModels = listOf("hear", "flow:note", "flow:meeting", "flow:clean_transcribe", "flow:private", "who", "ear", "clear", "uhm")

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        val i = intent
        val readOnly = i.getBooleanExtra(Intent.EXTRA_PROCESS_TEXT_READONLY, true)
        val processText = i.action == Intent.ACTION_PROCESS_TEXT
        val text = (if (processText) i.getCharSequenceExtra(Intent.EXTRA_PROCESS_TEXT) else i.getCharSequenceExtra(Intent.EXTRA_TEXT))?.toString()
        // SEND puts the file in EXTRA_STREAM; "Open with" / "Edit" from Photos or Files put it in data.
        val stream: Uri? = (if (Build.VERSION.SDK_INT >= 33) i.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java)
                           else @Suppress("DEPRECATION") i.getParcelableExtra(Intent.EXTRA_STREAM)) ?: i.data
        val type = (i.type ?: stream?.let { contentResolver.getType(it) }).orEmpty()
        // Text-selection entries ("Hide personal info", "Summarize", "Ask Max") open on their model.
        val preset = when (i.component?.className?.substringAfterLast('.')) {
            "HideInfo" -> "redact"; "Summarize" -> "title"; "AskMax" -> "needle3"; else -> null
        }

        setContent {
            BmaxTheme {
                var input by remember { mutableStateOf<ModelInput?>(text?.let { ModelInput.Text(it) }) }
                var loadError by remember { mutableStateOf<String?>(null) }
                LaunchedEffect(stream) {
                    if (stream == null) return@LaunchedEffect
                    try {
                        input = when {
                            type.startsWith("image/") -> ModelInput.Image(Images.load(this@SheetActivity, stream))
                            type.startsWith("audio/") || type.startsWith("video/") -> ModelInput.Audio(Audio.decode(this@SheetActivity, stream))
                            else -> null
                        }
                    } catch (e: ModelException) { loadError = e.message }
                }
                val models = when (input) {
                    is ModelInput.Text -> textModels
                    is ModelInput.Image -> imageModels
                    is ModelInput.Audio -> audioModels
                    else -> emptyList()
                }
                Sheet(
                    input = input, models = models, preset = preset, loadError = loadError,
                    canReplace = processText && !readOnly,
                    onReplace = { out -> setResult(RESULT_OK, Intent().putExtra(Intent.EXTRA_PROCESS_TEXT, out.copyText)); finish() },
                    onDismiss = { finish() },
                )
            }
        }
    }
}

@Composable
private fun Sheet(
    input: ModelInput?,
    models: List<String>,
    preset: String?,
    loadError: String?,
    canReplace: Boolean,
    onReplace: (Output) -> Unit,
    onDismiss: () -> Unit,
) {
    val c = Bmax.colors
    val states by ModelHub.states.collectAsState()
    // "hear" = the most accurate installed speech model (Voz, else Whistle).
    fun model(id: String): String? = if (id == "hear") listOf("voz", "whistle").firstOrNull { states[it] == ModelState.Ready } ?: "whistle" else id
    fun isReady(id: String): Boolean = when {
        id.startsWith("flow:") -> { @Suppress("UNUSED_EXPRESSION") states; Flows[id.removePrefix("flow:")].missing.isEmpty() }
        else -> model(id)?.let { states[it] == ModelState.Ready || Catalog[it].bundled } == true
    }
    fun label(id: String): String = when {
        id.startsWith("flow:") -> Flows[id.removePrefix("flow:")].name
        id == "hear" -> "Transcribe"
        id == "needle3" -> "Do it"
        id == "title" -> "Summarize"
        id == "redact" -> "Hide personal info"
        else -> Catalog[id].name
    }
    var chosen by remember(models) { mutableStateOf(preset?.takeIf { it in models } ?: models.firstOrNull { isReady(it) } ?: models.firstOrNull()) }
    var output by remember { mutableStateOf<Output?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    val ready = chosen?.let { isReady(it) } == true

    LaunchedEffect(chosen, input, ready) {
        output = null; error = null
        val id = chosen ?: return@LaunchedEffect
        if (input == null || !ready) return@LaunchedEffect
        busy = true
        try {
            output = if (id.startsWith("flow:")) {
                val flow = Flows[id.removePrefix("flow:")]
                flow.run(FlowRun(flow) { _, _ -> }, input).output
            } else ModelHub.run(model(id)!!, input)
        } catch (e: ModelException) { error = e.message }
        busy = false
    }

    Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.45f)).press(role = androidx.compose.ui.semantics.Role.Button, onClick = onDismiss)) {
        Column(
            Modifier.align(Alignment.BottomCenter).fillMaxWidth().clip(RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp))
                .background(c.bg).press(onClick = {}).windowInsetsPadding(WindowInsets.navigationBars).padding(top = 10.dp, bottom = 16.dp),
        ) {
            Box(Modifier.align(Alignment.CenterHorizontally).width(36.dp).height(4.dp).clip(RoundedCornerShape(2.dp)).background(c.line))
            Spacer(Modifier.height(16.dp))
            Row(Modifier.padding(horizontal = 24.dp), verticalAlignment = Alignment.CenterVertically) {
                T("bmax", Bmax.type.heading)
                T(".", Bmax.type.heading, c.accent)
                Spacer(Modifier.weight(1f))
                (input as? ModelInput.Text)?.let { Meta("${it.text.length} characters") }
                (input as? ModelInput.Audio)?.let { Meta("%.1f s audio".format(it.pcm.seconds)) }
            }
            Spacer(Modifier.height(14.dp))
            Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 24.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                models.forEach { id -> Chip(label(id), selected = id == chosen) { chosen = id } }
            }
            Column(Modifier.padding(horizontal = 24.dp).padding(top = 18.dp).heightIn(min = 120.dp, max = 460.dp).verticalScroll(rememberScrollState())) {
                when {
                    loadError != null -> T(loadError, Bmax.type.body, c.accent)
                    input == null -> Row(verticalAlignment = Alignment.CenterVertically) { ProgressRing(null, 20.dp); Spacer(Modifier.width(10.dp)); T("Opening", Bmax.type.label, c.muted) }
                    models.isEmpty() -> T("Bmax can't read this kind of file yet.", Bmax.type.body, c.muted)
                    chosen != null && !ready -> {
                        val ch = chosen!!
                        val spec = Catalog[if (ch.startsWith("flow:")) Flows[ch.removePrefix("flow:")].missing.first() else model(ch)!!]
                        T("${spec.name}: ${spec.task.lowercase()}", Bmax.type.bodyStrong)
                        Spacer(Modifier.height(6.dp))
                        T("Download it once and it works here from then on.", Bmax.type.small, c.muted)
                        Spacer(Modifier.height(16.dp))
                        val st = states[spec.id]
                        if (st is ModelState.Downloading) Row(verticalAlignment = Alignment.CenterVertically) {
                            ProgressRing(st.progress, 24.dp); Spacer(Modifier.width(10.dp)); T("Downloading", Bmax.type.label, c.muted)
                        } else Button("Download ${spec.name}", { ModelHub.download(spec.id) }, glyph = Glyph.Download)
                    }
                    else -> AnimatedContent(
                        Triple(busy, output, error),
                        transitionSpec = { (fadeIn(Motion.fade()) + slideInVertically { it / 10 }) togetherWith fadeOut(Motion.fade(100)) },
                        label = "sheet",
                    ) { (b, o, e) ->
                        when {
                            b -> Row(verticalAlignment = Alignment.CenterVertically) { ProgressRing(null, 20.dp); Spacer(Modifier.width(10.dp)); T("Running on your phone", Bmax.type.label, c.muted) }
                            e != null -> T(e, Bmax.type.body, c.accent)
                            o != null -> OutputView(o)
                        }
                    }
                }
            }
            if (canReplace && output != null && input is ModelInput.Text) {
                Spacer(Modifier.height(12.dp))
                Button("Replace selection", { onReplace(output!!) }, Modifier.padding(horizontal = 24.dp).fillMaxWidth(), glyph = Glyph.Swap)
            }
        }
    }
}
