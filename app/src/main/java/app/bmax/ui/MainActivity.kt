package app.bmax.ui

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.unit.dp
import androidx.core.splashscreen.SplashScreen.Companion.installSplashScreen
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import app.bmax.ui.screens.AboutScreen
import app.bmax.ui.screens.AnywhereScreen
import app.bmax.ui.screens.AskScreen
import app.bmax.ui.screens.FlowScreen
import app.bmax.ui.screens.FlowsScreen
import app.bmax.ui.screens.LensScreen
import app.bmax.ui.screens.LibraryScreen
import app.bmax.ui.screens.ModelScreen
import app.bmax.ui.theme.Bmax
import app.bmax.ui.theme.BmaxTheme
import app.bmax.ui.theme.Motion

private enum class Tab(val route: String, val label: String, val glyph: Glyph) {
    Library("library", "Models", Glyph.Library),
    Lens("lens", "Lens", Glyph.Aperture),
    Ask("ask", "Ask", Glyph.Spark),
    Flows("flows", "Flows", Glyph.Flow),
    Anywhere("anywhere", "Anywhere", Glyph.Anywhere),
}

class MainActivity : ComponentActivity() {
    private val startRoute = mutableStateOf<String?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        installSplashScreen()
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        startRoute.value = routeFor(intent)
        setContent { BmaxTheme { Screen { App(startRoute.value) } } }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        startRoute.value = routeFor(intent)
    }

    private fun routeFor(i: Intent?): String? = when {
        i?.action == Intent.ACTION_ASSIST || i?.action == Intent.ACTION_VOICE_COMMAND -> "ask"
        i?.action == android.provider.MediaStore.INTENT_ACTION_STILL_IMAGE_CAMERA ||
            i?.action == android.provider.MediaStore.INTENT_ACTION_STILL_IMAGE_CAMERA_SECURE -> "lens"
        else -> i?.getStringExtra(EXTRA_ROUTE)
    }

    override fun onResume() {
        super.onResume()
        // "Always listening" comes back whenever Bmax is opened (also after a restart or a crash).
        if (app.bmax.core.Jarvis.alwaysOn(this) && app.bmax.core.Jarvis.missing().isEmpty() && hasMic(this))
            runCatching { app.bmax.system.JarvisService.start(this) }
    }

    companion object { const val EXTRA_ROUTE = "route" }
}

@Composable
private fun App(deepLink: String?) {
    val nav = rememberNavController()
    val entry by nav.currentBackStackEntryAsState()
    val route = entry?.destination?.route
    val tab = Tab.entries.firstOrNull { it.route == route }
    val barHeight = 96.dp

    androidx.compose.runtime.LaunchedEffect(deepLink) {
        if (deepLink != null && Tab.entries.any { it.route == deepLink }) go(nav, deepLink)
    }

    Box {
        NavHost(
            nav, startDestination = Tab.Library.route,
            enterTransition = { fadeIn(Motion.fade(260)) + slideInHorizontally(Motion.snappy()) { it / 12 } },
            exitTransition = { fadeOut(Motion.fade(160)) },
            popEnterTransition = { fadeIn(Motion.fade(260)) },
            popExitTransition = { fadeOut(Motion.fade(160)) + slideOutHorizontally(Motion.snappy()) { it / 12 } },
        ) {
            composable(Tab.Library.route) { LibraryScreen(onOpen = { nav.navigate("model/$it") }, onAbout = { nav.navigate("about") }, bottomInset = barHeight) }
            composable(Tab.Lens.route) { LensScreen(barHeight) }
            composable(Tab.Ask.route) { AskScreen(barHeight) }
            composable(Tab.Flows.route) { FlowsScreen(barHeight) { nav.navigate("flow/$it") } }
            composable(Tab.Anywhere.route) { AnywhereScreen(barHeight) }
            composable("flow/{id}") { FlowScreen(it.arguments?.getString("id")!!) { nav.popBackStack() } }
            composable("model/{id}") { ModelScreen(it.arguments?.getString("id")!!) { nav.popBackStack() } }
            composable("about") { AboutScreen { nav.popBackStack() } }
        }

        AnimatedVisibility(
            visible = tab != null,
            modifier = Modifier.align(Alignment.BottomCenter),
            enter = slideInVertically(Motion.snappy()) { it } + fadeIn(),
            exit = slideOutVertically(Motion.snappy()) { it } + fadeOut(),
        ) {
            TabBar(tab ?: Tab.Library) { go(nav, it.route) }
        }
    }
}

private fun go(nav: NavHostController, route: String) = nav.navigate(route) {
    popUpTo(Tab.Library.route) { saveState = true }
    launchSingleTop = true
    restoreState = true
}

@Composable
private fun TabBar(selected: Tab, onSelect: (Tab) -> Unit) {
    val c = Bmax.colors
    Row(
        Modifier
            .windowInsetsPadding(WindowInsets.navigationBars)
            .padding(bottom = 14.dp)
            .shadow(24.dp, RoundedCornerShape(100), ambientColor = c.ink.copy(alpha = 0.25f), spotColor = c.ink.copy(alpha = 0.25f))
            .clip(RoundedCornerShape(100))
            .background(c.ink)
            .padding(6.dp),
        horizontalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        Tab.entries.forEach { t ->
            val on = t == selected
            val bg by animateColorAsState(if (on) c.bg else c.ink, Motion.fade(), label = "tabbg")
            val fg by animateColorAsState(if (on) c.ink else c.bg.copy(alpha = 0.7f), Motion.fade(), label = "tabfg")
            val padH by animateDpAsState(if (on) 18.dp else 14.dp, Motion.snappy(), label = "pad")
            Row(
                Modifier.clip(RoundedCornerShape(100)).background(bg).press { onSelect(t) }.semanticsLabel(t.label)
                    .padding(horizontal = padH, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(t.glyph, fg, size = 20.dp)
                AnimatedVisibility(on, enter = expandHorizontally(Motion.snappy()) + fadeIn(), exit = shrinkHorizontally(Motion.snappy()) + fadeOut()) {
                    Row {
                        Spacer(Modifier.width(8.dp))
                        T(t.label, Bmax.type.label, fg, maxLines = 1)
                    }
                }
            }
        }
    }
}
