package app.bmax.ui.screens

import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import app.bmax.core.Catalog
import app.bmax.core.Modality
import app.bmax.core.ModelHub
import app.bmax.core.ModelSpec
import app.bmax.core.ModelState
import app.bmax.ui.Chip
import app.bmax.ui.DownloadControl
import app.bmax.ui.Glyph
import app.bmax.ui.Icon
import app.bmax.ui.IconButton
import app.bmax.ui.Meta
import app.bmax.ui.T
import app.bmax.ui.press
import app.bmax.ui.theme.Bmax
import app.bmax.ui.theme.Motion
import kotlinx.coroutines.delay
import java.util.Locale
import androidx.compose.material3.Text as M3Text

@Composable
fun LibraryScreen(onOpen: (String) -> Unit, onAbout: () -> Unit, bottomInset: androidx.compose.ui.unit.Dp) {
    val c = Bmax.colors
    val states by ModelHub.states.collectAsState()
    var filter by rememberSaveable { mutableStateOf("All") }
    val readyCount = states.values.count { it == ModelState.Ready }
    val filters = listOf("All", "Ready") + Modality.entries.map { it.label }
    val models = Catalog.all.filter { m ->
        when (filter) {
            "All" -> true
            "Ready" -> states[m.id] == ModelState.Ready
            else -> m.modality.label == filter
        }
    }

    LazyColumn(
        Modifier.windowInsetsPadding(WindowInsets.statusBars),
        contentPadding = PaddingValues(bottom = bottomInset + 24.dp),
    ) {
        item {
            Row(Modifier.fillMaxWidth().padding(start = 24.dp, end = 12.dp, top = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                Spacer(Modifier.weight(1f))
                IconButton(Glyph.Sliders, onAbout, description = "About and settings")
            }
            Column(Modifier.padding(horizontal = 24.dp)) {
                M3Text(
                    buildAnnotatedString {
                        append("bmax")
                        withStyle(SpanStyle(color = c.accent)) { append(".") }
                    },
                    style = Bmax.type.display, color = c.ink,
                )
                Spacer(Modifier.height(10.dp))
                T("Every model runs on this phone. Nothing you type, say or show leaves it.", Bmax.type.body, c.muted)
                Spacer(Modifier.height(18.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(20.dp)) {
                    Stat("${Catalog.all.size}", "models")
                    Stat("$readyCount", "ready")
                    Stat("2", "sources")
                }
            }
            Spacer(Modifier.height(24.dp))
            Row(
                Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 24.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) { filters.forEach { f -> Chip(f, selected = f == filter) { filter = f } } }
            Spacer(Modifier.height(12.dp))
        }

        if (models.isEmpty()) item {
            T("Nothing here yet. Download a model and it shows up in Ready.", Bmax.type.body, c.muted, Modifier.padding(24.dp))
        }

        itemsIndexed(models, key = { _, m -> m.id }) { i, m ->
            Entrance(i) { ModelRow(Catalog.all.indexOf(m) + 1, m, states[m.id] ?: ModelState.Absent) { onOpen(m.id) } }
        }
    }
}

@Composable
private fun Stat(value: String, label: String) {
    Column {
        T(value, Bmax.type.heading)
        Meta(label)
    }
}

@Composable
private fun Entrance(index: Int, content: @Composable () -> Unit) {
    val a = remember { Animatable(0f) }
    LaunchedEffect(Unit) { delay(30L * index.coerceAtMost(12)); a.animateTo(1f, Motion.soft()) }
    Box(Modifier.graphicsLayer { alpha = a.value; translationY = (1f - a.value) * 36f }) { content() }
}

@Composable
private fun ModelRow(number: Int, m: ModelSpec, state: ModelState, onClick: () -> Unit) {
    val c = Bmax.colors
    Column(Modifier.press(onClick = onClick).animateContentSize()) {
        Box(Modifier.padding(horizontal = 24.dp).fillMaxWidth().height(1.dp).background(c.line))
        Row(Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 18.dp), verticalAlignment = Alignment.CenterVertically) {
            T("%02d".format(Locale.ROOT, number), Bmax.type.data, c.faint, Modifier.width(34.dp))
            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    T(m.name, Bmax.type.heading, if (m.unavailable != null) c.faint else c.ink, maxLines = 1)
                    Spacer(Modifier.width(8.dp))
                    Icon(Glyph.of(m.modality), c.faint, size = 15.dp, weight = 2f)
                }
                Spacer(Modifier.height(2.dp))
                T(m.task, Bmax.type.small, c.muted, maxLines = 2)
                Spacer(Modifier.height(6.dp))
                Meta(m.vendor.label + if (m.bundled) " · built in" else "", color = c.faint)
            }
            Spacer(Modifier.width(12.dp))
            if (m.bundled) {
                Box(Modifier.size(28.dp).clip(CircleShape).background(c.ink), contentAlignment = Alignment.Center) {
                    Icon(Glyph.Check, c.bg, size = 16.dp, weight = 2.2f)
                }
            } else {
                DownloadControl(state, sizeLabel(m.sizeMb), onGet = { ModelHub.download(m.id) }, onCancel = { ModelHub.cancel(m.id) })
            }
        }
    }
}

fun sizeLabel(mb: Double) = when {
    mb >= 1000 -> "%.1f GB".format(Locale.US, mb / 1000)
    mb >= 10 -> "%.0f MB".format(Locale.US, mb)
    else -> "%.1f MB".format(Locale.US, mb)
}
