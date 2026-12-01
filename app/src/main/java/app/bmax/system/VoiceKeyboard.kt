package app.bmax.system

import android.content.Intent
import android.inputmethodservice.InputMethodService
import android.view.KeyEvent
import android.view.View
import android.view.inputmethod.EditorInfo
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.unit.dp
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
import app.bmax.core.ModelException
import app.bmax.core.ModelHub
import app.bmax.core.ModelInput
import app.bmax.media.Audio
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
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/** An offline voice keyboard: tap, speak, and the words land in whatever field has focus. */
class VoiceKeyboard : InputMethodService(), LifecycleOwner, SavedStateRegistryOwner, ViewModelStoreOwner {
    private val lifecycleRegistry = LifecycleRegistry(this)
    private val savedState = SavedStateRegistryController.create(this)
    private val store = ViewModelStore()
    override val lifecycle: Lifecycle get() = lifecycleRegistry
    override val savedStateRegistry: SavedStateRegistry get() = savedState.savedStateRegistry
    override val viewModelStore: ViewModelStore get() = store

    override fun onCreate() {
        super.onCreate()
        savedState.performRestore(null)
        lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_CREATE)
    }

    override fun onCreateInputView(): View {
        window.window?.decorView?.let {
            it.setViewTreeLifecycleOwner(this)
            it.setViewTreeSavedStateRegistryOwner(this)
            it.setViewTreeViewModelStoreOwner(this)
        }
        return ComposeView(this).apply { setContent { BmaxTheme { Keyboard() } } }
    }

    override fun onStartInputView(info: EditorInfo?, restarting: Boolean) {
        super.onStartInputView(info, restarting)
        lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_RESUME)
    }

    override fun onFinishInputView(finishingInput: Boolean) {
        super.onFinishInputView(finishingInput)
        lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_PAUSE)
    }

    override fun onDestroy() {
        lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_DESTROY)
        store.clear()
        super.onDestroy()
    }

    private fun commit(text: String) {
        val ic = currentInputConnection ?: return
        val before = ic.getTextBeforeCursor(1, 0)?.toString().orEmpty()
        val spacer = if (before.isNotEmpty() && !before.last().isWhitespace()) " " else ""
        ic.commitText(spacer + text.trim(), 1)
    }

    private fun key(code: Int) {
        currentInputConnection?.apply {
            sendKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, code))
            sendKeyEvent(KeyEvent(KeyEvent.ACTION_UP, code))
        }
    }

    @Composable
    private fun Keyboard() {
        val c = Bmax.colors
        val scope = rememberCoroutineScope()
        var job by remember { mutableStateOf<Job?>(null) }
        var stop by remember { mutableStateOf(false) }
        var working by remember { mutableStateOf(false) }
        var status by remember { mutableStateOf<String?>(null) }
        val levels = remember { mutableStateListOf<Float>() }
        val model = ModelHub.speechModel()
        val listening = job != null

        fun toggle() {
            if (listening) { stop = true; return }
            if (model == null) { status = "Open Bmax and download Whistle or Voz"; return }
            if (!hasMic(this)) {
                startActivity(Intent(this, VoiceActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                return
            }
            stop = false; levels.clear(); status = null
            job = scope.launch {
                try {
                    val pcm = Audio.record({ v -> scope.launch { levels.add(v) } }, { stop })
                    job = null; working = true
                    val text = ModelHub.run(model, ModelInput.Audio(pcm)).headline
                    if (text.isNotBlank() && text != "No speech heard.") commit(text) else status = "Didn't catch that"
                } catch (e: ModelException) { status = e.message }
                job = null; working = false
            }
        }

        Column(
            Modifier.fillMaxWidth().background(c.bg).windowInsetsPadding(WindowInsets.navigationBars).padding(horizontal = 16.dp, vertical = 14.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Meta("bmax voice" + (model?.let { " · $it" } ?: ""))
                Spacer(Modifier.weight(1f))
                Meta(status ?: if (listening) "Listening" else if (working) "Writing" else "Offline", color = if (status != null) c.accent else c.faint)
            }
            Spacer(Modifier.height(10.dp))
            LevelStrip(levels, Modifier.fillMaxWidth().height(40.dp), if (listening) c.accent else c.line)
            Spacer(Modifier.height(12.dp))
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                Key(Glyph.Swap, "Switch keyboard") { if (!switchToPreviousInputMethod()) requestShowSelf(0) }
                Key(null, "Space", wide = true) { currentInputConnection?.commitText(" ", 1) }
                Box(
                    Modifier.size(64.dp).clip(CircleShape).background(if (listening) c.accent else c.ink).press { toggle() }
                        .semanticsLabel(if (listening) "Stop dictation" else "Start dictation"),
                    contentAlignment = Alignment.Center,
                ) {
                    if (working) ProgressRing(null, 28.dp) else Icon(if (listening) Glyph.Stop else Glyph.Mic, if (listening) c.onAccent else c.bg, size = 24.dp)
                }
                Key(Glyph.Back, "Delete") { key(KeyEvent.KEYCODE_DEL) }
                Key(Glyph.Forward, "Enter") { key(KeyEvent.KEYCODE_ENTER) }
            }
        }
    }

    @Composable
    private fun Key(glyph: Glyph?, label: String, wide: Boolean = false, onClick: () -> Unit) {
        val c = Bmax.colors
        Box(
            Modifier.size(if (wide) 84.dp else 52.dp, 48.dp).clip(RoundedCornerShape(14.dp)).background(c.surface).press(onClick = onClick).semanticsLabel(label),
            contentAlignment = Alignment.Center,
        ) {
            if (glyph != null) Icon(glyph, c.ink, size = 20.dp) else T("space", Bmax.type.label, c.muted)
        }
    }
}
