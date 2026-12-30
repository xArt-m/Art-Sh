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
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.geometry.Offset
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
import androidx.compose.foundation.Canvas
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
import com.xart.sh.manager.ui.screens.SettingsScreen
import com.xart.sh.manager.ui.theme.AppTheme
import com.xart.sh.manager.ui.theme.XArtColors
import com.xart.sh.manager.ui.theme.XArtTheme
import androidx.core.view.WindowCompat
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.statusBarsPadding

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
        tab == "settings" && currentRoute == "myProfile" -> true
        else -> false
    }

    Scaffold(
        containerColor = Color.Transparent,
        bottomBar = {
            // Tab bar only on top-level screens — inside a conversation or
            // profile it disappears completely.
            if (currentRoute == null || currentRoute == "chats" ||
                currentRoute == "accounts" || currentRoute == "settings") {
            // Small floating tab bar — compact and centered (Telegram pattern).
            val accounts by app.container.accountManager.observeAccounts()
                .collectAsState(initial = emptyList())
            val activeAccount = accounts.firstOrNull { it.isActive } ?: accounts.firstOrNull()
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .navigationBarsPadding()
                    .padding(vertical = 8.dp),
                contentAlignment = Alignment.Center
            ) {
                Row(
                    modifier = Modifier
                        .shadow(
                            elevation = 16.dp,
                            shape = RoundedCornerShape(28.dp),
                            ambientColor = Color.Black.copy(alpha = 0.5f),
                            spotColor = Color.Black.copy(alpha = 0.5f)
                        )
                        .clip(RoundedCornerShape(28.dp))
                        .background(XArtColors.Header.copy(alpha = 0.95f))
                        .border(1.dp, XArtColors.Divider, RoundedCornerShape(28.dp))
                        .padding(4.dp),
                    horizontalArrangement = Arrangement.spacedBy(2.dp),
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
                                .width(58.dp)
                                .clip(RoundedCornerShape(22.dp))
                                .background(if (selected) XArtColors.Accent else Color.Transparent)
                                .clickable { nav.navigate(tab) { popUpTo("chats") { saveState = true }; restoreState = true } }
                                .padding(vertical = 5.dp),
                            horizontalAlignment = Alignment.CenterHorizontally
                        ) {
                            if (tab == "accounts" && activeAccount != null) {
                                val letter = (activeAccount.displayName.ifBlank { activeAccount.phone })
                                    .trim().firstOrNull()?.uppercase() ?: "?"
                                Box(
                                    modifier = Modifier.size(22.dp).clip(CircleShape)
                                        .background(if (selected) XArtColors.Accent else XArtColors.Surface2),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Text(letter, color = if (selected) Color.White else XArtColors.Text, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                                }
                            } else {
                                Icon(
                                    when (tab) {
                                        "chats" -> Icons.Filled.Chat
                                        "accounts" -> Icons.Filled.Person
                                        else -> Icons.Filled.Settings
                                    },
                                    contentDescription = null,
                                    tint = if (selected) Color.White else XArtColors.Text2,
                                    modifier = Modifier.size(20.dp)
                                )
                            }
                            Spacer(Modifier.height(2.dp))
                            Text(
                                label,
                                color = if (selected) Color.White else XArtColors.Text2,
                                fontSize = 9.sp,
                                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal
                            )
                        }
                    }
                }
            }
            }
        }
    ) { padding ->
        Box(modifier = Modifier.fillMaxSize().statusBarsPadding().padding(padding)) {
            GlassBackdrop()
            NavHost(
                navController = nav,
                startDestination = start,
                modifier = Modifier.fillMaxSize()
            ) {
            composable("chats") {
                ChatsScreen(
                    onOpenChat = { nav.navigate("chat/$it") },
                    onOpenArchive = { nav.navigate("archive/$it") },
                    onOpenAccounts = { nav.navigate("accounts") }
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
                    onOpenAccounts = { nav.navigate("accounts") }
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

/** Liquid-glass ambience: deep gradient plus soft colored glows. */
@Composable
private fun GlassBackdrop() {
    Canvas(modifier = Modifier.fillMaxSize()) {
        val w = size.width; val h = size.height
        drawRect(
            brush = Brush.verticalGradient(
                colors = listOf(Color(0xFF17141F), Color(0xFF121116), Color(0xFF0B0A0F))
            )
        )
        fun glow(color: Color, alpha: Float, cx: Float, cy: Float, r: Float) {
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(color.copy(alpha = alpha), Color.Transparent),
                    center = Offset(w * cx, h * cy), radius = w * r
                ),
                radius = w * r, center = Offset(w * cx, h * cy)
            )
        }
        glow(Color(0xFF5625BA), 0.45f, 0.10f, 0.00f, 0.80f)
        glow(Color(0xFFAD98FF), 0.20f, 0.98f, 0.32f, 0.72f)
        glow(Color(0xFF03A9F4), 0.12f, 0.20f, 1.02f, 0.78f)
    }
}
