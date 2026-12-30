package com.xart.sh.manager

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.padding
import androidx.compose.ui.unit.sp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.ui.Alignment
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.clickable
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Chat
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.rememberCoroutineScope
import androidx.navigation.compose.currentBackStackEntryAsState
import com.xart.sh.manager.core.TelegramThemeParser
import com.xart.sh.manager.ui.components.LocalApp
import com.xart.sh.manager.ui.theme.Palette
import com.xart.sh.manager.ui.theme.toPalette
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.delay
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.lifecycle.Lifecycle
import kotlinx.coroutines.withContext
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.core.splashscreen.SplashScreen.Companion.installSplashScreen
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import com.xart.sh.manager.ui.screens.AccountsScreen
import com.xart.sh.manager.ui.screens.ArchiveScreen
import com.xart.sh.manager.ui.screens.ChatScreen
import com.xart.sh.manager.ui.screens.ChatsScreen
import com.xart.sh.manager.ui.screens.ContactProfileScreen
import com.xart.sh.manager.ui.screens.MyProfileScreen
import com.xart.sh.manager.ui.screens.PhonesScreen
import com.xart.sh.manager.ui.screens.SettingsScreen
import com.xart.sh.manager.ui.theme.AppTheme
import com.xart.sh.manager.ui.theme.XArtColors
import com.xart.sh.manager.ui.theme.XArtTheme
import androidx.core.view.WindowCompat
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.imePadding

/**
 * Single-activity app. Bottom navigation has exactly three destinations:
 * Chats, Accounts, Settings. Profiles and chat screens are pushed pages.
 */
class MainActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        installSplashScreen()
        super.onCreate(savedInstanceState)
        // True edge-to-edge: content draws behind the system bars and
        // pads itself with window insets (root statusBarsPadding,
        // composer ime/navigation padding), so nothing hides under the
        // status bar, gesture bar or keyboard on any screen size.
        WindowCompat.setDecorFitsSystemWindows(window, false)
        window.statusBarColor = android.graphics.Color.TRANSPARENT
        window.navigationBarColor = android.graphics.Color.TRANSPARENT
        // Notification deep link: xartsh://chat/{accountId}/{chatGuid}
        val deepChatId = intent?.data?.let { uri ->
            val parts = uri.pathSegments
            if (parts.size >= 2) "${parts[0]}:${parts[1]}" else null
        }
        setContent {
            val app = applicationContext as XArtApp
            val theme by app.container.prefs.theme.collectAsState(initial = AppTheme.GLASS)
            val customName by app.container.prefs.customThemeName.collectAsState(initial = null)
            val customVersion by app.container.prefs.customThemeVersion.collectAsState(initial = 0L)
            // Parse the imported Telegram theme off the main thread whenever
            // the custom theme becomes active or its file changes.
            val customPalette by produceState<Palette?>(
                initialValue = null,
                theme, customVersion
            ) {
                value = withContext(Dispatchers.IO) {
                    if (theme == AppTheme.CUSTOM) {
                        app.container.prefs.loadCustomThemeBytes()?.let { bytes ->
                            TelegramThemeParser.parse(bytes, customName ?: "theme.attheme")
                                ?.toPalette()
                        }
                    } else {
                        // Built-in presets ARE Telegram's official bundled
                        // theme files (assets/themes/*.attheme), parsed live.
                        val asset = when (theme) {
                            AppTheme.TELEGRAM_DARK -> "themes/night.attheme"
                            AppTheme.ARCTIC_BLUE -> "themes/arctic.attheme"
                            AppTheme.BLACK -> "themes/darkblue.attheme"
                            AppTheme.BLUE -> "themes/bluebubbles.attheme"
                            AppTheme.DAY -> "themes/day.attheme"
                            AppTheme.GLASS -> null
                            AppTheme.CUSTOM -> null
                        }
                        asset?.let { name ->
                            runCatching { app.assets.open(name).use { it.readBytes() } }
                                .getOrNull()
                                ?.let { bytes -> TelegramThemeParser.parse(bytes, name)?.toPalette() }
                        }
                    }
                }
            }
            val themeMode by app.container.prefs.themeMode.collectAsState(initial = "SYSTEM")
            val effectiveTheme = resolveEffectiveTheme(theme, themeMode, isSystemInDarkTheme())
            XArtTheme(theme = effectiveTheme, custom = customPalette) {
                XArtNav(deepChatId = deepChatId, theme = theme)
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
    }
}

private val TABS = listOf("chats", "accounts", "settings")

/**
 * Resolves the stored preset + display mode (SYSTEM/LIGHT/DARK) into the
 * preset actually applied. A custom Telegram theme always wins; a mode
 * that contradicts the stored preset falls back to GLASS (dark) or DAY
 * (light), so Dark/Light/System switching is honoured instantly.
 */
private fun resolveEffectiveTheme(stored: AppTheme, mode: String, systemDark: Boolean): AppTheme {
    if (stored == AppTheme.CUSTOM) return stored
    val wantDark = when (mode) {
        "LIGHT" -> false
        "DARK" -> true
        else -> systemDark
    }
    return if (stored.dark == wantDark) stored else if (wantDark) AppTheme.GLASS else AppTheme.DAY
}

@Composable
private fun XArtNav(deepChatId: String?, theme: AppTheme) {
    val nav = rememberNavController()
    val app = LocalApp()
    val scope = rememberCoroutineScope()

    // Foreground sync: full sync on resume, then smart polling (light
    // first-page polls every 30s, full safety-net sync every ~5 min)
    // while foregrounded. This is the documented substitute for a
    // live push channel (Shad has no verified multi-account WebSocket
    // feed); per-account failures stay isolated inside syncAccount.
    val lifecycleOwner = LocalLifecycleOwner.current
    val lifecycleState by lifecycleOwner.lifecycle.currentStateFlow
        .collectAsState(initial = Lifecycle.State.INITIALIZED)
    LaunchedEffect(lifecycleState) {
        if (lifecycleState.isAtLeast(Lifecycle.State.RESUMED)) {
            runCatching { app.container.messaging.syncAllAccounts() }
            var ticks = 0
            while (true) {
                delay(30_000L)
                ticks++
                if (ticks % 10 == 0) {
                    runCatching { app.container.messaging.syncAllAccounts() }
                } else {
                    runCatching { app.container.messaging.pollAllAccounts() }
                }
            }
        }
    }
    val start = if (deepChatId != null) "chat/$deepChatId" else "chats"
    val backStack by nav.currentBackStackEntryAsState()
    val currentRoute = backStack?.destination?.route

    fun tabSelected(tab: String): Boolean = when {
        currentRoute == tab -> true
        tab == "chats" && currentRoute != null &&
            (currentRoute.startsWith("chat/") ||
                currentRoute.startsWith("profile/") ||
                currentRoute.startsWith("archive/")) -> true
        tab == "settings" && (currentRoute == "myProfile" || currentRoute == "phones") -> true
        else -> false
    }

    Scaffold(
        containerColor = Color.Transparent,
        bottomBar = {
            // Tab bar only on top-level screens — inside a conversation or
            // profile it disappears completely.
            if (currentRoute == null || currentRoute == "chats" ||
                currentRoute == "accounts" || currentRoute == "settings") {
            // Flat, edge-to-edge navigation bar for the three top-level
            // destinations only. There is NO floating menu and NO account
            // switching here: account switching lives exclusively in the
            // top-corner avatar on the chats screen, as in Telegram X.
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .imePadding()
                    .background(XArtColors.Header)
            ) {
                Box(
                    Modifier
                        .fillMaxWidth()
                        .height(1.dp)
                        .background(XArtColors.Divider.copy(alpha = 0.7f))
                )
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .navigationBarsPadding()
                        .padding(vertical = 4.dp),
                    horizontalArrangement = Arrangement.SpaceEvenly,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    TABS.forEach { tab ->
                        val selected = tabSelected(tab)
                        val label = stringResource(
                            when (tab) {
                                "chats" -> com.xart.sh.manager.R.string.tab_chats
                                "accounts" -> com.xart.sh.manager.R.string.tab_accounts
                                else -> com.xart.sh.manager.R.string.tab_settings
                            }
                        )
                        Column(
                            modifier = Modifier
                                .weight(1f)
                                .clickable { nav.navigate(tab) { popUpTo("chats") { saveState = true }; restoreState = true } }
                                .padding(vertical = 4.dp),
                            horizontalAlignment = Alignment.CenterHorizontally
                        ) {
                            Icon(
                                when (tab) {
                                    "chats" -> Icons.Filled.Chat
                                    "accounts" -> Icons.Filled.Person
                                    else -> Icons.Filled.Settings
                                },
                                contentDescription = null,
                                tint = if (selected) XArtColors.Accent else XArtColors.Text2,
                                modifier = Modifier.size(21.dp)
                            )
                            Spacer(Modifier.height(2.dp))
                            Text(
                                label,
                                color = if (selected) XArtColors.Accent else XArtColors.Text2,
                                fontSize = 11.sp,
                                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal
                            )
                        }
                    }
                }
            }
            }
        }
    ) { padding ->
        // Uniform full-screen base: ONE solid app background from edge
        // to edge, including behind the transparent system bars. No
        // gradient/glow filler anywhere. statusBarsPadding only places
        // content below the status bar; the background itself always
        // extends behind both bars.
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(XArtColors.Bg.copy(alpha = 1f))
                .statusBarsPadding()
                .padding(padding)
        ) {
            NavHost(
                navController = nav,
                startDestination = start,
                modifier = Modifier.fillMaxSize()
            ) {
            composable("chats") {
                ChatsScreen(
                    onOpenChat = { nav.navigate("chat/$it") },
                    onOpenArchive = { nav.navigate("archive/$it") },
                    onOpenAccounts = { nav.navigate("accounts") },
                    onOpenPhones = { nav.navigate("phones") }
                )
            }
            composable("accounts") {
                AccountsScreen(onOpenMyProfile = { nav.navigate("myProfile") })
            }
            composable("settings") {
                SettingsScreen(
                    theme = theme,
                    onThemeChange = { next ->
                        scope.launch { app.container.prefs.setTheme(next) }
                    },
                    onOpenMyProfile = { nav.navigate("myProfile") },
                    onOpenAccounts = { nav.navigate("accounts") },
                    onOpenPhones = { nav.navigate("phones") }
                )
            }
            composable("phones") {
                PhonesScreen(
                    onBack = { nav.popBackStack() },
                    onOpenChat = { nav.navigate("chat/$it") }
                )
            }
            composable(
                "chat/{chatId}",
                arguments = listOf(navArgument("chatId") { type = NavType.StringType })
            ) { entry ->
                val chatId = entry.arguments?.getString("chatId") ?: return@composable
                ChatScreen(
                    chatId = chatId,
                    onBack = { nav.popBackStack() },
                    onOpenProfile = { nav.navigate("profile/$it") }
                )
            }
            composable(
                "profile/{chatId}",
                arguments = listOf(navArgument("chatId") { type = NavType.StringType })
            ) { entry ->
                val chatId = entry.arguments?.getString("chatId") ?: return@composable
                ContactProfileScreen(
                    chatId = chatId,
                    onBack = { nav.popBackStack() },
                    onOpenChat = { nav.navigate("chat/$it") }
                )
            }
            composable("myProfile") {
                MyProfileScreen(
                    onBack = { nav.popBackStack() },
                    onOpenSettings = {
                        nav.navigate("settings") { popUpTo("chats") { saveState = true }; restoreState = true }
                    },
                    onAddAccount = {
                        nav.navigate("accounts") { popUpTo("chats") { saveState = true }; restoreState = true }
                    }
                )
            }
            composable(
                "archive/{archive}",
                arguments = listOf(navArgument("archive") { type = NavType.IntType })
            ) { entry ->
                val archive = entry.arguments?.getInt("archive") ?: 1
                ArchiveScreen(
                    archive = archive,
                    onBack = { nav.popBackStack() },
                    onOpenChat = { nav.navigate("chat/$it") }
                )
            }
            }
        }
    }
}

