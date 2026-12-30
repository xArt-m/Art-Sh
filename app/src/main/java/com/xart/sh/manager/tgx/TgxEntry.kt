package com.xart.sh.manager.tgx

import android.app.Activity
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import com.xart.sh.manager.core.AppResult
import com.xart.sh.manager.data.Archive
import com.xart.sh.manager.tgx.ShadUiAdapter.UiAccount
import com.xart.sh.manager.ui.components.Avatar
import com.xart.sh.manager.ui.components.LocalApp
import com.xart.sh.manager.ui.screens.ArchiveScreen
import com.xart.sh.manager.ui.screens.ContactProfileScreen
import com.xart.sh.manager.ui.screens.LoginFlowDialog
import com.xart.sh.manager.ui.screens.PhonesScreen
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Root of the xArt Sh runtime (v1.10).
 *
 * Telegram X UI over the existing Shad engine. There is NO bottom navigation
 * and NO legacy ChatsScreen/ChatScreen: the main screen is
 * [TgxChatsScreen] with the [TgxDrawer] overlay, and every message,
 * account, contact and notification comes from the Shad engine.
 */
@Composable
fun TgxApp(
    palette: TgxPalette,
    deepChatId: String?,
    onToggleTheme: () -> Unit
) {
    val app = LocalApp()
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val nav = rememberNavController()
    var drawerOpen by remember { mutableStateOf(false) }
    var showLogin by remember { mutableStateOf(false) }

    val accounts by app.container.accountManager.observeAccounts().collectAsState(initial = emptyList())
    val activeAccount = accounts.firstOrNull { it.isActive } ?: accounts.firstOrNull()
    val chatEntities by app.container.messaging.observeChats(Archive.MAIN).collectAsState(initial = emptyList())
    val uiAccounts = remember(accounts) { accounts.map(ShadUiAdapter::account) }
    val uiChats = remember(chatEntities, accounts) {
        val ownerById = accounts.associateBy { it.id }
        chatEntities.map { ShadUiAdapter.chat(it, ownerById[it.accountId]) }
    }

    LaunchedEffect(deepChatId) {
        if (!deepChatId.isNullOrBlank()) nav.navigate("chat/$deepChatId")
    }

    Box(modifier = Modifier.fillMaxSize().background(palette.bg)) {
        NavHost(navController = nav, startDestination = "chats", modifier = Modifier.fillMaxSize()) {
            composable("chats") {
                TgxChatsScreen(
                    accounts = uiAccounts,
                    chats = uiChats,
                    onOpenDrawer = { drawerOpen = true },
                    onOpenChat = { nav.navigate("chat/$it") },
                    onOpenContacts = { nav.navigate("contacts") },
                    onOpenFolder = { nav.navigate("folder/$it") },
                    onOpenNewMessage = { nav.navigate("newMessage") },
                    onOpenLogin = { showLogin = true }
                )
            }
            composable("chat/{chatId}", arguments = listOf(navArgument("chatId") { type = NavType.StringType })) { entry ->
                val chatId = entry.arguments?.getString("chatId") ?: return@composable
                TgxChatScreen(chatId = chatId, onBack = { nav.popBackStack() }, onOpenProfile = { nav.navigate("profile/$it") })
            }
            composable("contacts") {
                TgxContactsScreen(onBack = { nav.popBackStack() }, onOpenChat = { nav.navigate("chat/$it") })
            }
            composable("folder/{archive}", arguments = listOf(navArgument("archive") { type = NavType.IntType })) { entry ->
                ArchiveScreen(archive = entry.arguments?.getInt("archive") ?: Archive.ONE,
                    onBack = { nav.popBackStack() }, onOpenChat = { nav.navigate("chat/$it") })
            }
            composable("profile/{chatId}", arguments = listOf(navArgument("chatId") { type = NavType.StringType })) { entry ->
                ContactProfileScreen(chatId = entry.arguments?.getString("chatId") ?: return@composable,
                    onBack = { nav.popBackStack() }, onOpenChat = { nav.navigate("chat/$it") })
            }
            composable("phones") {
                PhonesScreen(onBack = { nav.popBackStack() }, onOpenChat = { nav.navigate("chat/$it") })
            }
            composable("settings") {
                TgxSettingsScreen(accounts = uiAccounts, onBack = { nav.popBackStack() },
                    onOpenPhones = { nav.navigate("phones") }, onOpenLogin = { showLogin = true })
            }
            composable("newMessage") {
                NewMessageScreen(contacts = uiChats, onBack = { nav.popBackStack() }, onOpenChat = { nav.navigate("chat/$it") })
            }
        }

        if (drawerOpen) {
            Box(
                modifier = Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.45f))
                    .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) { drawerOpen = false }
            )
            val width = minOf(304.dp, LocalConfiguration.current.screenWidthDp.dp * 0.86f)
            Column(
                modifier = Modifier.fillMaxHeight().width(width).background(palette.sidebar)
                    .statusBarsPadding().navigationBarsPadding()
                    .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) { }
            ) {
                TgxDrawer(
                    accounts = uiAccounts,
                    activeAccount = activeAccount?.let(ShadUiAdapter::account),
                    dark = palette.dark,
                    onSelectAccount = { id ->
                        scope.launch {
                            withContext(Dispatchers.IO) { app.container.accountManager.setActive(id) }
                            drawerOpen = false
                        }
                    },
                    onAddAccount = { showLogin = true },
                    onLogoutAccount = { id ->
                        scope.launch { withContext(Dispatchers.IO) { app.container.accountManager.removeAccount(id) } }
                    },
                    onOpenContacts = { drawerOpen = false; nav.navigate("contacts") },
                    onOpenSavedMessages = {
                        drawerOpen = false
                        val acc = activeAccount
                        if (acc == null) {
                            android.widget.Toast.makeText(ctx, "ابتدا یک حساب شاد اضافه کنید", android.widget.Toast.LENGTH_SHORT).show()
                        } else {
                            scope.launch {
                                when (val res = withContext(Dispatchers.IO) { app.container.messaging.savedMessagesChat(acc) }) {
                                    is AppResult.Ok -> nav.navigate("chat/${res.value.id}")
                                    is AppResult.Err -> android.widget.Toast.makeText(ctx, res.message, android.widget.Toast.LENGTH_LONG).show()
                                }
                            }
                        }
                    },
                    onOpenSettings = { drawerOpen = false; nav.navigate("settings") },
                    onOpenHelp = { drawerOpen = false; nav.navigate("settings") },
                    onToggleTheme = { onToggleTheme() }
                )
            }
        }
    }

    if (showLogin) {
        LoginFlowDialog(
            onDismiss = { showLogin = false },
            onDone = {
                showLogin = false
                scope.launch { runCatching { withContext(Dispatchers.IO) { app.container.messaging.syncAllAccounts() } } }
            },
            onError = { msg -> android.widget.Toast.makeText(ctx, msg, android.widget.Toast.LENGTH_LONG).show() }
        )
    }
}

/** Telegram X "New Message" page: only real Shad conversations are listed. */
@Composable
private fun NewMessageScreen(
    contacts: List<ShadUiAdapter.UiChat>,
    onBack: () -> Unit,
    onOpenChat: (String) -> Unit
) {
    val c = Tgx.colors
    Column(modifier = Modifier.fillMaxSize().background(c.bg).statusBarsPadding()) {
        Row(
            modifier = Modifier.fillMaxWidth().background(c.header).padding(horizontal = 4.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(onClick = onBack) { Icon(Icons.Filled.ArrowBack, "بازگشت", tint = c.accent) }
            Text("پیام جدید", color = c.text, fontSize = 18.sp)
        }
        Box(Modifier.fillMaxWidth().height(1.dp).background(c.divider))
        LazyColumn(modifier = Modifier.fillMaxWidth()) {
            items(contacts.size) { index ->
                val contact = contacts[index]
                Row(
                    modifier = Modifier.fillMaxWidth().clickable { onOpenChat(contact.id) }
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Avatar(name = contact.title, seed = contact.id, size = 46, online = contact.isOnline)
                    Spacer(Modifier.width(11.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(contact.title, color = c.text, fontSize = 15.sp)
                        if (contact.contactPhone.isNotBlank()) {
                            Text(contact.contactPhone, color = c.muted, fontSize = 12.sp)
                        }
                    }
                }
            }
        }
    }
}
