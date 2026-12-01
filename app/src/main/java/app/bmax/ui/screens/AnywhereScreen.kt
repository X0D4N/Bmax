package app.bmax.ui.screens

import android.app.StatusBarManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.drawable.Icon as AndroidIcon
import android.os.Build
import android.provider.Settings
import android.view.inputmethod.InputMethodManager
import androidx.compose.foundation.background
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import app.bmax.R
import app.bmax.system.BubbleService
import app.bmax.system.LensTile
import app.bmax.system.VoiceKeyboard
import app.bmax.system.VoiceTile
import app.bmax.ui.Chip
import app.bmax.ui.Glyph
import app.bmax.ui.Icon
import app.bmax.ui.Meta
import app.bmax.ui.T
import app.bmax.ui.theme.Bmax

private class Integration(val glyph: Glyph, val title: String, val how: String, val on: Boolean?, val action: String? = null, val run: (() -> Unit)? = null)

@Composable
fun AnywhereScreen(bottomInset: Dp) {
    val c = Bmax.colors
    val ctx = LocalContext.current
    // Re-read system state whenever the user comes back from Settings.
    var tick by remember { mutableIntStateOf(0) }
    val owner = LocalLifecycleOwner.current
    LaunchedEffect(owner) { owner.repeatOnLifecycle(Lifecycle.State.RESUMED) { tick++ } }

    val items = remember(tick) {
        listOf(
            Integration(Glyph.Text, "Text selection", "Select text in any app or website, then pick Bmax from the menu to redact it, tag it, find its language, check its tone or add emoji.", on = true),
            Integration(Glyph.Swap, "Share sheet", "Share text, a photo or a voice note to Bmax from any app and choose which model reads it.", on = true),
            Integration(
                Glyph.Mic, "Voice keyboard", "Dictate into any text field with Whistle or Voz, fully offline. Switch to it from the keyboard icon in your navigation bar.",
                on = keyboardEnabled(ctx), action = "Turn on",
                run = { ctx.startActivity(Intent(Settings.ACTION_INPUT_METHOD_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) },
            ),
            Integration(
                Glyph.Sliders, "Quick Settings tiles", "Bmax Voice and Bmax Lens in your notification shade. Voice copies what you say to the clipboard.",
                on = null, action = if (Build.VERSION.SDK_INT >= 33) "Add tiles" else null,
                run = if (Build.VERSION.SDK_INT >= 33) ({ addTiles(ctx) }) else null,
            ),
            Integration(
                Glyph.Spark, "Assistant", "Make Bmax your assist app, then long-press home or swipe from a corner to ask it to do things.",
                on = null, action = "Open settings",
                run = { ctx.startActivity(Intent(Settings.ACTION_VOICE_INPUT_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) },
            ),
            Integration(
                Glyph.Spark, "Floating bubble",
                "A bubble over any app. Tap it to run a text model on the screen you're looking at. Drag it onto the X to close it, or hide it to the edge. Needs the \"Display over other apps\" permission.",
                on = BubbleService.running,
                action = if (BubbleService.running) "Turn off" else "Turn on",
                run = {
                    toggleBubble(ctx)
                    // Refresh the label once the service has actually started or stopped.
                    android.os.Handler(android.os.Looper.getMainLooper()).postDelayed({ tick++ }, 700)
                },
            ),
            Integration(Glyph.Action, "Home screen shortcuts", "Long-press the Bmax icon to jump straight to Ask, Lens or Voice. Drag one out to pin it.", on = true),
        )
    }

    LazyColumn(Modifier.windowInsetsPadding(WindowInsets.statusBars), contentPadding = PaddingValues(start = 24.dp, end = 24.dp, top = 24.dp, bottom = bottomInset + 24.dp)) {
        item {
            T("Anywhere", Bmax.type.display)
            Spacer(Modifier.height(10.dp))
            T("Bmax models work outside this app too. Turn on the parts you want.", Bmax.type.body, c.muted)
            Spacer(Modifier.height(24.dp))
        }
        items.forEach { it ->
            item {
                Column(Modifier.padding(bottom = 10.dp).fillMaxWidth().clip(RoundedCornerShape(20.dp)).background(c.surface).padding(20.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(it.glyph, c.ink, size = 20.dp)
                        Spacer(Modifier.width(12.dp))
                        T(it.title, Bmax.type.bodyStrong, modifier = Modifier.weight(1f))
                        when (it.on) {
                            true -> Row(verticalAlignment = Alignment.CenterVertically) {
                                androidx.compose.foundation.layout.Box(Modifier.size(7.dp).clip(CircleShape).background(c.good))
                                Spacer(Modifier.width(6.dp)); Meta("On", color = c.good)
                            }
                            false -> Meta("Off", color = c.faint)
                            null -> Unit
                        }
                    }
                    Spacer(Modifier.height(8.dp))
                    T(it.how, Bmax.type.small, c.muted)
                    if (it.action != null && it.run != null && (it.on != true || it.action == "Turn off")) {
                        Spacer(Modifier.height(14.dp))
                        Chip(it.action, Glyph.Forward, onClick = it.run)
                    }
                }
            }
        }
    }
}

/** Starts or stops the floating bubble. Without the overlay permission it opens that Android setting instead. */
private fun toggleBubble(ctx: Context) {
    if (BubbleService.running) { BubbleService.stop(ctx); return }
    if (BubbleService.canDraw(ctx)) {
        BubbleService.start(ctx)
    } else {
        ctx.startActivity(
            Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, android.net.Uri.parse("package:${ctx.packageName}"))
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        )
    }
}

private fun keyboardEnabled(ctx: Context): Boolean {
    val imm = ctx.getSystemService(InputMethodManager::class.java)
    return imm.enabledInputMethodList.any { it.packageName == ctx.packageName && it.serviceName == VoiceKeyboard::class.java.name }
}

private fun addTiles(ctx: Context) {
    if (Build.VERSION.SDK_INT < 33) return
    val sbm = ctx.getSystemService(StatusBarManager::class.java)
    val exec = ctx.mainExecutor
    sbm.requestAddTileService(ComponentName(ctx, VoiceTile::class.java), "Bmax Voice", AndroidIcon.createWithResource(ctx, R.drawable.ic_tile_voice), exec) {
        sbm.requestAddTileService(ComponentName(ctx, LensTile::class.java), "Bmax Lens", AndroidIcon.createWithResource(ctx, R.drawable.ic_tile_lens), exec) {}
    }
}
