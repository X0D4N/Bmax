package app.bmax.ui.screens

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
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.dp
import app.bmax.core.Catalog
import app.bmax.core.InputKind
import app.bmax.core.ModelHub
import app.bmax.core.ModelState
import app.bmax.ui.Chip
import app.bmax.ui.DownloadControl
import app.bmax.ui.Glyph
import app.bmax.ui.Icon
import app.bmax.ui.IconButton
import app.bmax.ui.Meta
import app.bmax.ui.Playground
import app.bmax.ui.T
import app.bmax.ui.theme.Bmax

@Composable
fun ModelScreen(id: String, onBack: () -> Unit) {
    val c = Bmax.colors
    val spec = Catalog[id]
    val states by ModelHub.states.collectAsState()
    val state = states[id] ?: ModelState.Absent

    Column(
        Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.statusBars).imePadding().verticalScroll(rememberScrollState())
            .windowInsetsPadding(WindowInsets.navigationBars),
    ) {
        Row(Modifier.padding(horizontal = 12.dp, vertical = 8.dp)) { IconButton(Glyph.Back, onBack, description = "Back") }

        Column(Modifier.padding(horizontal = 24.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Glyph.of(spec.modality), c.accent, size = 16.dp, weight = 2f)
                Spacer(Modifier.width(8.dp))
                Meta("${spec.vendor.label} · ${spec.modality.label}")
            }
            Spacer(Modifier.height(14.dp))
            T(spec.name, Bmax.type.display)
            Spacer(Modifier.height(14.dp))
            T(spec.about, Bmax.type.body, c.muted)
            Spacer(Modifier.height(24.dp))

            Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(c.surface).padding(vertical = 16.dp)) {
                Spec("Size", if (spec.bundled) "Built in" else if (spec.sizeMb > 0) "~" + sizeLabel(spec.sizeMb) else "—", Modifier.weight(1f))
                Spec("Input", inputLabel(spec.input), Modifier.weight(1f))
                Spec("Runs", "On device", Modifier.weight(1f))
            }
            Spacer(Modifier.height(20.dp))

            if (spec.unavailable != null) {
                T(spec.unavailable, Bmax.type.bodyStrong)
                Spacer(Modifier.height(6.dp))
                T("Bmax adds it as soon as ${spec.vendor.label} ships it.", Bmax.type.body, c.muted)
            } else if (!spec.bundled) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    T(
                        when (state) {
                            ModelState.Ready -> "On this phone"
                            is ModelState.Downloading -> state.progress?.let { "Downloading ${(it * 100).toInt()}%" } ?: "Downloading"
                            is ModelState.Failed -> state.message
                            else -> "Not downloaded"
                        },
                        Bmax.type.label, if (state is ModelState.Failed) c.accent else c.ink, Modifier.weight(1f),
                    )
                    if (ModelHub.canDelete(id)) {
                        Chip("Remove", Glyph.Trash) { ModelHub.delete(id) }
                        Spacer(Modifier.width(8.dp))
                    }
                    DownloadControl(state, sizeLabel(spec.sizeMb), { ModelHub.download(id) }, { ModelHub.cancel(id) }, compact = false)
                }
            }

            if (spec.input != InputKind.NONE) {
                Spacer(Modifier.height(36.dp))
                Meta("Try it")
                Spacer(Modifier.height(14.dp))
                Playground(spec)
            }
            Spacer(Modifier.height(48.dp))
        }
    }
}

@Composable
private fun Spec(label: String, value: String, modifier: Modifier) {
    Column(modifier.padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Meta(label)
        T(value, Bmax.type.label, maxLines = 1)
    }
}

private fun inputLabel(k: InputKind) = when (k) {
    InputKind.TEXT -> "Text"
    InputKind.IMAGE -> "Photo"
    InputKind.IMAGE_PAIR -> "Two photos"
    InputKind.AUDIO -> "Voice"
    InputKind.INK -> "Drawing"
    InputKind.NONE -> "—"
}
