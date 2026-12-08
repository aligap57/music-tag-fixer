@file:OptIn(androidx.compose.animation.ExperimentalSharedTransitionApi::class, androidx.compose.material3.ExperimentalMaterial3Api::class)
package ir.musictag.app

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.AnimatedVisibilityScope
import androidx.compose.animation.SharedTransitionLayout
import androidx.compose.animation.SharedTransitionScope
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp

enum class AppTab { LIBRARY, PLAYER, SETTINGS }

val LocalSharedScope = compositionLocalOf<SharedTransitionScope?> { null }
val LocalPlayerAnimScope = compositionLocalOf<AnimatedVisibilityScope?> { null }

/** Mini player <-> Now Playing shared element (cover) / shared bounds (container). No-op in previews. */
@Composable
fun Modifier.sharedPlayer(key: String, bounds: Boolean = false): Modifier {
    val shared = LocalSharedScope.current ?: return this
    val anim = LocalPlayerAnimScope.current ?: return this
    return with(shared) {
        val state = rememberSharedContentState(key)
        if (bounds) this@sharedPlayer.sharedBounds(state, anim, enter = fadeIn(tween(260)), exit = fadeOut(tween(200)),
            resizeMode = SharedTransitionScope.ResizeMode.RemeasureToBounds)
        else this@sharedPlayer.sharedElement(state, anim)
    }
}

fun BrowseState.tab(): AppTab = when {
    settingsOpen.value -> AppTab.SETTINGS
    playerMode.value -> AppTab.PLAYER
    else -> AppTab.LIBRARY
}

fun BrowseState.selectTab(t: AppTab) {
    when (t) {
        AppTab.LIBRARY -> { setSettingsOpen(false); setPlayerMode(false) }
        AppTab.PLAYER -> { setSettingsOpen(false); setPlayerMode(true) }
        AppTab.SETTINGS -> setSettingsOpen(true)
    }
}

/** Library / Player / Settings with a bottom navigation bar, the mini player above it and Now Playing on top. */
@Composable
fun AppShell(vm: MainViewModel) {
    val browse = vm.browse
    val tab = browse.tab()
    val npOpen = Playback.nowPlayingOpen.value && Playback.current.value != null
    SharedTransitionLayout(Modifier.fillMaxSize()) {
        CompositionLocalProvider(LocalSharedScope provides this) {
            Box(Modifier.fillMaxSize()) {
                Column(Modifier.fillMaxSize()) {
                    Box(Modifier.weight(1f).fillMaxWidth()) {
                        when (tab) {
                            AppTab.LIBRARY -> MainScreen(vm)
                            AppTab.PLAYER -> PlayerHome(vm)
                            AppTab.SETTINGS -> SettingsScreen(vm)
                        }
                    }
                    AnimatedVisibility(visible = !npOpen && Playback.current.value != null,
                        enter = fadeIn(tween(220)), exit = fadeOut(tween(160))) {
                        CompositionLocalProvider(LocalPlayerAnimScope provides this) { MiniPlayerBar() }
                    }
                    AppNavigationBar(tab) { browse.selectTab(it) }
                }
                AnimatedVisibility(visible = npOpen, enter = fadeIn(tween(260)) + slideInVertically(tween(320)) { it / 6 },
                    exit = fadeOut(tween(200)) + slideOutVertically(tween(260)) { it / 6 }) {
                    CompositionLocalProvider(LocalPlayerAnimScope provides this) { NowPlayingScreen() }
                }
            }
        }
    }
}

@Composable
fun AppNavigationBar(tab: AppTab, onSelect: (AppTab) -> Unit) {
    val scheme = MaterialTheme.colorScheme
    NavigationBar(containerColor = scheme.surfaceContainer, tonalElevation = 0.dp, windowInsets = WindowInsets.navigationBars) {
        val colors = NavigationBarItemDefaults.colors(
            selectedIconColor = scheme.onPrimaryContainer, selectedTextColor = scheme.onSurface,
            indicatorColor = scheme.primaryContainer, unselectedIconColor = scheme.onSurfaceVariant,
            unselectedTextColor = scheme.onSurfaceVariant,
        )
        for ((t, icon, label) in listOf(
            Triple(AppTab.LIBRARY, AppIcons.Library, R.string.nav_library),
            Triple(AppTab.PLAYER, AppIcons.QueueMusic, R.string.nav_player),
            Triple(AppTab.SETTINGS, Icons.Default.Settings, R.string.nav_settings),
        )) {
            NavigationBarItem(selected = tab == t, onClick = { onSelect(t) },
                icon = { Icon(icon, null, Modifier.size(IconSize.Medium)) },
                label = { Text(stringResource(label), maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis) },
                colors = colors)
        }
    }
}

/** Shared top bar look: flat surface, bold title. */
@Composable
fun appBarColors() = TopAppBarDefaults.topAppBarColors(
    containerColor = MaterialTheme.colorScheme.background,
    scrolledContainerColor = MaterialTheme.colorScheme.surfaceContainer,
    titleContentColor = MaterialTheme.colorScheme.onSurface,
    navigationIconContentColor = MaterialTheme.colorScheme.onSurface,
    actionIconContentColor = MaterialTheme.colorScheme.onSurfaceVariant,
)

@Composable
fun SettingsScreen(vm: MainViewModel) {
    val browse = vm.browse
    BackHandler { browse.setSettingsOpen(false) }
    Scaffold(
        topBar = { TopAppBar(title = { Text(stringResource(R.string.settings), fontWeight = FontWeight.Bold) }, colors = appBarColors(),
            windowInsets = WindowInsets.statusBars) },
        contentWindowInsets = WindowInsets(0),
    ) { pad -> Box(Modifier.padding(pad).fillMaxSize()) { SettingsContent(vm, onDismiss = { browse.setSettingsOpen(false) }) } }
}
