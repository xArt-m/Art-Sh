package com.xart.sh.manager

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.padding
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
import androidx.compose.runtime.rememberCoroutineScope
import com.xart.sh.manager.ui.screens.LocalApp
import kotlinx.coroutines.launch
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

/**
 * Single-activity app. Bottom navigation has exactly three destinations:
 * Chats, Accounts, Settings. Profiles and chat screens are pushed pages.
 */
class MainActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        installSplashScreen()
        super.onCreate(savedInstanceState)
        // Notification deep link: xartsh://chat/{accountId}/{chatGuid}
        val deepChatId = intent?.data?.let { uri ->
            val parts = uri.pathSegments
            if (parts.size >= 2) "${parts[0]}:${parts[1]}" else null
        }
        setContent {
            var theme by remember { mutableStateOf(AppTheme.DARK) }
            XArtTheme(theme = theme) {
                XArtNav(deepChatId = deepChatId)
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
    }
}

private val TABS = listOf("chats", "accounts", "settings")

@Composable
private fun XArtNav(deepChatId: String?) {
    val nav = rememberNavController()
    val start = if (deepChatId != null) "chat/$deepChatId" else "chats"

    Scaffold(
        containerColor = XArtColors.Bg,
        bottomBar = {
            NavigationBar(containerColor = XArtColors.Surface) {
                TABS.forEach { tab ->
                    val selected = tab == "chats" && (start == "chats")
                    NavigationBarItem(
                        selected = selected,
                        onClick = { nav.navigate(tab) { popUpTo("chats") { saveState = true }; restoreState = true } },
                        icon = {
                            Icon(
                                when (tab) {
                                    "chats" -> Icons.Filled.Chat
                                    "accounts" -> Icons.Filled.Person
                                    else -> Icons.Filled.Settings
                                },
                                contentDescription = null
                            )
                        },
                        label = {
                            Text(
                                when (tab) {
                                    "chats" -> stringResource(com.xart.sh.manager.R.string.tab_chats)
                                    "accounts" -> stringResource(com.xart.sh.manager.R.string.tab_accounts)
                                    else -> stringResource(com.xart.sh.manager.R.string.tab_settings)
                                }
                            )
                        }
                    )
                }
            }
        }
    ) { padding ->
        NavHost(
            navController = nav,
            startDestination = start,
            modifier = Modifier.padding(padding)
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
                    theme = AppTheme.DARK,
                    onThemeChange = {},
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
                MyProfileScreen(onBack = { nav.popBackStack() })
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
