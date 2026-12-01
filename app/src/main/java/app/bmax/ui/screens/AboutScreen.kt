package app.bmax.ui.screens

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.background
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
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import app.bmax.BuildConfig
import app.bmax.ui.Glyph
import app.bmax.ui.Icon
import app.bmax.ui.IconButton
import app.bmax.ui.Meta
import app.bmax.ui.T
import app.bmax.ui.press
import app.bmax.ui.theme.Bmax

@Composable
fun AboutScreen(onBack: () -> Unit) {
    val c = Bmax.colors
    val ctx = LocalContext.current
    fun open(url: String) = ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))

    Column(
        Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.statusBars).verticalScroll(rememberScrollState())
            .windowInsetsPadding(WindowInsets.navigationBars),
    ) {
        Row(Modifier.padding(horizontal = 12.dp, vertical = 8.dp)) { IconButton(Glyph.Back, onBack, description = "Back") }
        Column(Modifier.padding(horizontal = 24.dp)) {
            T("About", Bmax.type.display)
            Spacer(Modifier.height(8.dp))
            Meta("Bmax ${BuildConfig.VERSION_NAME}")
            Spacer(Modifier.height(28.dp))

            Section("Privacy") {
                T("Every model runs on this phone. Bmax sends nothing you type, say or photograph to any server.", Bmax.type.body)
                Spacer(Modifier.height(8.dp))
                T("The network is used to download models and for Desert Ant Labs' licence check, which counts devices, not content.", Bmax.type.small, c.muted)
            }

            Section("Powered by") {
                Credit("Desert Ant Labs", "16 on-device models: Redact, Emo, Tongue, Gist, Toxic, Title, Eye, Face, Moderator, Voz, Ear, Who, Clear, Uhm, Align, Shapes.") { open("https://desertant.com") }
                Credit("Cactus", "Mirage, Whistle and Needle 3, plus the Cactus runtime. Apache License 2.0.") { open("https://cactuscompute.com") }
                Credit("NVIDIA Parakeet TDT 0.6B v3", "Base model for Voz. Licensed under CC BY 4.0.") { open("https://creativecommons.org/licenses/by/4.0/") }
            }

            Section("Type") {
                Credit("Instrument Sans", "SIL Open Font License 1.1") { open("https://openfontlicense.org") }
                Credit("JetBrains Mono", "SIL Open Font License 1.1") { open("https://openfontlicense.org") }
            }

            if (BuildConfig.DAL_API_KEY.isEmpty()) {
                Section("Developer note") {
                    T("No Desert Ant API key is set, so their models run in development mode. Add DAL_API_KEY to local.properties before you publish.", Bmax.type.small, c.muted)
                }
            }
            Spacer(Modifier.height(48.dp))
        }
    }
}

@Composable
private fun Section(title: String, content: @Composable () -> Unit) {
    Meta(title)
    Spacer(Modifier.height(12.dp))
    content()
    Spacer(Modifier.height(32.dp))
}

@Composable
private fun Credit(name: String, line: String, onClick: () -> Unit) {
    val c = Bmax.colors
    Row(Modifier.fillMaxWidth().padding(bottom = 8.dp).clip(RoundedCornerShape(16.dp)).background(c.surface).press(onClick = onClick).padding(16.dp)) {
        Column(Modifier.weight(1f)) {
            T(name, Bmax.type.bodyStrong)
            Spacer(Modifier.height(2.dp))
            T(line, Bmax.type.small, c.muted)
        }
        Box(Modifier.padding(start = 8.dp)) { Icon(Glyph.Action, c.faint, size = 16.dp) }
    }
}
