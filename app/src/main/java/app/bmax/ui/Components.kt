package app.bmax.ui

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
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
import androidx.compose.ui.composed
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.bmax.core.ModelState
import app.bmax.core.Output
import app.bmax.media.Audio
import app.bmax.ui.theme.Bmax
import app.bmax.ui.theme.Motion
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import java.util.Locale
import androidx.compose.material3.Text as M3Text

/** Text with Bmax defaults. */
@Composable
fun T(
    text: String,
    style: androidx.compose.ui.text.TextStyle = Bmax.type.body,
    color: Color = Bmax.colors.ink,
    modifier: Modifier = Modifier,
    maxLines: Int = Int.MAX_VALUE,
) = M3Text(text, modifier, color = color, style = style, maxLines = maxLines, overflow = TextOverflow.Ellipsis)

/** Uppercase mono caption used for metadata. */
@Composable
fun Meta(text: String, modifier: Modifier = Modifier, color: Color = Bmax.colors.muted) =
    T(text.uppercase(Locale.ROOT), Bmax.type.meta, color, modifier, maxLines = 1)

/** Press feedback: a slight sink plus a haptic tick. Replaces ripples everywhere. */
fun Modifier.press(enabled: Boolean = true, role: Role = Role.Button, onClick: () -> Unit): Modifier = composed {
    val source = remember { MutableInteractionSource() }
    val pressed by source.collectIsPressedAsState()
    val scale by animateFloatAsState(if (pressed) 0.965f else 1f, Motion.snappy(), label = "press")
    val haptic = LocalHapticFeedback.current
    this
        .graphicsLayer { scaleX = scale; scaleY = scale }
        .clickable(source, indication = null, enabled = enabled, role = role) {
            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
            onClick()
        }
}

@Composable
fun Button(
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    glyph: Glyph? = null,
    primary: Boolean = true,
    enabled: Boolean = true,
) {
    val c = Bmax.colors
    val bg = if (primary) c.ink else Color.Transparent
    val fg = if (primary) c.bg else c.ink
    Row(
        modifier
            .graphicsLayer { alpha = if (enabled) 1f else 0.4f }
            .clip(RoundedCornerShape(100))
            .background(bg)
            .then(if (primary) Modifier else Modifier.border(1.dp, c.line, RoundedCornerShape(100)))
            .press(enabled, onClick = onClick)
            .padding(horizontal = 20.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Center,
    ) {
        if (glyph != null) {
            Icon(glyph, fg, size = 18.dp)
            Spacer(Modifier.width(8.dp))
        }
        T(label, Bmax.type.label, fg, maxLines = 1)
    }
}

@Composable
fun IconButton(glyph: Glyph, onClick: () -> Unit, modifier: Modifier = Modifier, tint: Color = Bmax.colors.ink, description: String? = null) {
    Box(
        modifier
            .size(44.dp)
            .clip(CircleShape)
            .press(onClick = onClick)
            .then(if (description != null) Modifier.semanticsLabel(description) else Modifier),
        contentAlignment = Alignment.Center,
    ) { Icon(glyph, tint) }
}

fun Modifier.semanticsLabel(label: String) = semantics { contentDescription = label }

/** Download state as one control: Get → progress ring → check. */
@Composable
fun DownloadControl(state: ModelState, sizeLabel: String, onGet: () -> Unit, onCancel: () -> Unit, compact: Boolean = true) {
    val c = Bmax.colors
    AnimatedContent(
        targetState = state::class,
        transitionSpec = { (fadeIn(Motion.fade(180)) + scaleIn(initialScale = 0.85f)) togetherWith (fadeOut(Motion.fade(120)) + scaleOut(targetScale = 0.85f)) },
        label = "dl",
    ) { kind ->
        when (kind) {
            ModelState.Ready::class -> Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(28.dp).clip(CircleShape).background(c.ink), contentAlignment = Alignment.Center) {
                    Icon(Glyph.Check, c.bg, size = 16.dp, weight = 2.2f)
                }
            }
            ModelState.Downloading::class -> {
                val p = (state as? ModelState.Downloading)?.progress
                Box(Modifier.size(34.dp).clip(CircleShape).press(onClick = onCancel).semanticsLabel("Cancel download"), contentAlignment = Alignment.Center) {
                    ProgressRing(p, 30.dp)
                    Box(Modifier.size(8.dp).background(c.ink, RoundedCornerShape(1.5.dp)))
                }
            }
            ModelState.Unavailable::class -> Meta("Soon", color = c.faint)
            else -> {
                val failed = state is ModelState.Failed
                Row(
                    Modifier
                        .clip(RoundedCornerShape(100))
                        .background(if (failed) c.accent else c.raised)
                        .press(onClick = onGet)
                        .padding(horizontal = if (compact) 14.dp else 18.dp, vertical = if (compact) 8.dp else 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(Glyph.Download, if (failed) c.onAccent else c.ink, size = 16.dp, weight = 2f)
                    Spacer(Modifier.width(6.dp))
                    T(if (failed) "Retry" else sizeLabel, Bmax.type.label, if (failed) c.onAccent else c.ink, maxLines = 1)
                }
            }
        }
    }
}

@Composable
fun ProgressRing(progress: Float?, size: Dp, stroke: Dp = 2.5.dp) {
    val c = Bmax.colors
    val spin = rememberInfiniteTransition(label = "spin")
    val angle by spin.animateFloat(0f, 360f, infiniteRepeatable(tween(1100, easing = LinearEasing)), label = "a")
    val sweep by animateFloatAsState((progress ?: 0.28f) * 360f, Motion.soft(), label = "sweep")
    Canvas(Modifier.size(size)) {
        val s = stroke.toPx()
        drawCircle(c.line, radius = this.size.minDimension / 2 - s / 2, style = Stroke(s))
        drawArc(
            c.accent, startAngle = if (progress == null) angle else -90f, sweepAngle = sweep.coerceAtLeast(6f), useCenter = false,
            topLeft = Offset(s / 2, s / 2), size = Size(this.size.width - s, this.size.height - s),
            style = Stroke(s, cap = StrokeCap.Round),
        )
    }
}

/** Live input level as a scrolling bar strip. */
@Composable
fun LevelStrip(levels: List<Float>, modifier: Modifier = Modifier, color: Color = Bmax.colors.accent) {
    Canvas(modifier) {
        val bars = 48
        val gap = size.width / bars
        val w = gap * 0.42f
        val recent = levels.takeLast(bars)
        recent.forEachIndexed { i, v ->
            val h = (size.height * (0.06f + v * 0.94f)).coerceAtMost(size.height)
            val x = (bars - recent.size + i) * gap + (gap - w) / 2
            drawRoundRect(color, Offset(x, (size.height - h) / 2), Size(w, h), CornerRadius(w / 2))
        }
    }
}

/** Canvas for finger drawing; reports strokes as (x, y, seconds). */
@Composable
fun InkPad(onChange: (List<List<Triple<Float, Float, Double>>>) -> Unit, modifier: Modifier = Modifier, clearSignal: Int = 0) {
    val c = Bmax.colors
    val strokes = remember(clearSignal) { mutableStateListOf<List<Triple<Float, Float, Double>>>() }
    var current by remember(clearSignal) { mutableStateOf<List<Triple<Float, Float, Double>>>(emptyList()) }
    val t0 = remember { System.nanoTime() }
    fun now() = (System.nanoTime() - t0) / 1e9
    Canvas(
        modifier
            .clip(RoundedCornerShape(20.dp))
            .background(c.surface)
            .border(1.dp, c.line, RoundedCornerShape(20.dp))
            .pointerInput(clearSignal) {
                detectDragGestures(
                    onDragStart = { current = listOf(Triple(it.x, it.y, now())) },
                    onDrag = { ch, _ -> current = current + Triple(ch.position.x, ch.position.y, now()) },
                    onDragEnd = { strokes.add(current); current = emptyList(); onChange(strokes.toList()) },
                )
            },
    ) {
        val st = Stroke(3.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round)
        (strokes + listOf(current)).forEach { s ->
            if (s.size < 2) return@forEach
            val path = Path().apply { moveTo(s[0].first, s[0].second); s.drop(1).forEach { lineTo(it.first, it.second) } }
            drawPath(path, c.ink, style = st)
        }
    }
}

/** Renders any model's Output. */
@Composable
fun OutputView(out: Output, modifier: Modifier = Modifier) {
    val c = Bmax.colors
    val clipboard = LocalClipboardManager.current
    val scope = rememberCoroutineScope()
    var playing by remember { mutableStateOf<Job?>(null) }
    var showRaw by remember { mutableStateOf(false) }

    Column(modifier.fillMaxWidth()) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Meta("Result")
            Spacer(Modifier.weight(1f))
            Meta("${out.millis} ms · on device", color = c.faint)
        }
        Spacer(Modifier.height(12.dp))
        SelectionContainer { T(out.headline, Bmax.type.heading) }
        out.detail?.let {
            Spacer(Modifier.height(6.dp))
            SelectionContainer { T(it, Bmax.type.body, c.muted) }
        }

        if (out.calls.isNotEmpty()) {
            Spacer(Modifier.height(14.dp))
            out.calls.forEach { call ->
                Column(Modifier.fillMaxWidth().padding(vertical = 4.dp).clip(RoundedCornerShape(14.dp)).background(c.raised).padding(14.dp)) {
                    T(call.name + "(" + call.arguments.entries.joinToString(", ") { "${it.key}: ${it.value}" } + ")", Bmax.type.data, c.ink)
                    Spacer(Modifier.height(4.dp))
                    T(call.outcome, Bmax.type.small, c.muted)
                }
            }
        }

        if (out.scores.isNotEmpty()) {
            Spacer(Modifier.height(16.dp))
            out.scores.forEachIndexed { i, s -> ScoreBar(s.label, s.value, i) }
        }

        if (out.segments.isNotEmpty()) {
            Spacer(Modifier.height(16.dp))
            Timeline(out.segments)
        }

        out.audio?.let { pcm ->
            Spacer(Modifier.height(16.dp))
            Button(
                if (playing?.isActive == true) "Stop" else "Play cleaned audio",
                onClick = {
                    val j = playing
                    if (j?.isActive == true) j.cancel() else playing = scope.launch { Audio.play(pcm) }
                },
                glyph = if (playing?.isActive == true) Glyph.Stop else Glyph.Play,
                primary = false,
            )
        }

        Spacer(Modifier.height(16.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (out.headline.isNotBlank()) Chip("Copy", Glyph.Copy) { clipboard.setText(AnnotatedString(out.copyText)) }
            if (out.json != null) Chip(if (showRaw) "Hide raw" else "Raw output", Glyph.Text) { showRaw = !showRaw }
        }
        AnimatedVisibility(showRaw && out.json != null, enter = fadeIn() + expandVertically()) {
            Box(Modifier.padding(top = 12.dp).fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(c.raised).horizontalScroll(rememberScrollState()).padding(14.dp)) {
                SelectionContainer { T(out.json.orEmpty(), Bmax.type.data, c.ink) }
            }
        }
    }
}

@Composable
fun Chip(label: String, glyph: Glyph? = null, selected: Boolean = false, onClick: () -> Unit) {
    val c = Bmax.colors
    val bg by androidx.compose.animation.animateColorAsState(if (selected) c.ink else Color.Transparent, Motion.fade(), label = "chipbg")
    val fg by androidx.compose.animation.animateColorAsState(if (selected) c.bg else c.ink, Motion.fade(), label = "chipfg")
    Row(
        Modifier
            .clip(RoundedCornerShape(100))
            .background(bg)
            .border(1.dp, if (selected) Color.Transparent else c.line, RoundedCornerShape(100))
            .press(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (glyph != null) { Icon(glyph, fg, size = 15.dp, weight = 1.9f); Spacer(Modifier.width(6.dp)) }
        T(label, Bmax.type.label, fg, maxLines = 1)
    }
}

@Composable
private fun ScoreBar(label: String, value: Double, index: Int) {
    val c = Bmax.colors
    val anim = remember { Animatable(0f) }
    LaunchedEffect(value) {
        kotlinx.coroutines.delay(40L * index)
        anim.animateTo(value.toFloat().coerceIn(0f, 1f), Motion.soft())
    }
    Column(Modifier.fillMaxWidth().padding(vertical = 6.dp)) {
        Row {
            T(label, Bmax.type.small, c.ink, Modifier.weight(1f), maxLines = 1)
            T("%.0f%%".format(Locale.US, value * 100), Bmax.type.data, c.muted)
        }
        Spacer(Modifier.height(6.dp))
        Box(Modifier.fillMaxWidth().height(4.dp).clip(RoundedCornerShape(2.dp)).background(c.line)) {
            Box(Modifier.fillMaxWidth(anim.value).height(4.dp).clip(RoundedCornerShape(2.dp)).background(if (index == 0) c.accent else c.ink))
        }
    }
}

@Composable
private fun Timeline(segments: List<app.bmax.core.Segment>) {
    val c = Bmax.colors
    val end = segments.maxOf { it.end }.coerceAtLeast(0.1)
    val labels = segments.map { it.label }.distinct()
    val speakerMode = labels.size in 2..6 && labels.size < segments.size
    BoxWithConstraints(Modifier.fillMaxWidth().height(if (speakerMode) (labels.size * 16 + 8).dp else 28.dp)) {
        val w = maxWidth
        segments.forEach { s ->
            val row = if (speakerMode) labels.indexOf(s.label) else 0
            Box(
                Modifier
                    .padding(start = w * (s.start / end).toFloat(), top = (row * 16).dp)
                    .width((w * ((s.end - s.start) / end).toFloat()).coerceAtLeast(2.dp))
                    .height(if (speakerMode) 10.dp else 24.dp)
                    .clip(RoundedCornerShape(3.dp))
                    .background(if (row % 2 == 0) c.accent else c.ink),
            )
        }
    }
    Spacer(Modifier.height(6.dp))
    Row { Meta("0:00"); Spacer(Modifier.weight(1f)); Meta("%d:%02d".format(end.toInt() / 60, end.toInt() % 60)) }
    if (!speakerMode && segments.size <= 400 && segments.any { it.label.length > 1 && it.label != "filler" }) {
        Spacer(Modifier.height(10.dp))
        T(segments.joinToString("  ") { "${it.label} %.2f".format(Locale.US, it.start) }, Bmax.type.data, c.muted, maxLines = 6)
    }
}

@Composable
fun Screen(content: @Composable () -> Unit) {
    Box(Modifier.fillMaxSize().background(Bmax.colors.bg)) { content() }
}
