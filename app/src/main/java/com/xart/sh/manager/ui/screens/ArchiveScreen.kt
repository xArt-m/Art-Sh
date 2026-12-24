package com.xart.sh.manager.ui.screens

import com.xart.sh.manager.ui.components.EmptyState

import com.xart.sh.manager.ui.components.LocalApp

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.IconButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.xart.sh.manager.R
import com.xart.sh.manager.data.Archive
import com.xart.sh.manager.ui.components.AccountAvatarBadge
import com.xart.sh.manager.ui.components.Avatar
import com.xart.sh.manager.ui.components.TgIcon
import com.xart.sh.manager.ui.components.formatTime
import com.xart.sh.manager.ui.theme.XArtColors
import kotlinx.coroutines.launch

/**
 * Archive 1 / Archive 2 (local organization only). Archiving never deletes
 * the Shad conversation: history, account ownership and incoming messages
 * are preserved; conversations can move between archives or back to main.
 */
@Composable
fun ArchiveScreen(archive: Int, onBack: () -> Unit, onOpenChat: (String) -> Unit) {
    val app = LocalApp()
    val scope = rememberCoroutineScope()
    val chats by app.container.messaging.observeChats(archive).collectAsState(initial = emptyList())
    val accounts by app.container.accountManager.observeAccounts().collectAsState(initial = emptyList())
    val accountById = remember(accounts) { accounts.associateBy { it.id } }
    val title = if (archive == Archive.ONE) "بایگانی ۱" else "بایگانی ۲"
    val other = if (archive == Archive.ONE) Archive.TWO else Archive.ONE

    Scaffold(
        containerColor = XArtColors.Bg,
        topBar = {
            Box(modifier = Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 8.dp)) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(30.dp))
                        .background(XArtColors.Surface.copy(alpha = 0.97f))
                        .padding(horizontal = 6.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    IconButton(onClick = onBack) {
                        TgIcon(R.drawable.ic_ab_back, "بازگشت", tint = XArtColors.Text, modifier = Modifier.size(24.dp))
                    }
                    Text(title, fontSize = 17.sp, fontWeight = FontWeight.Medium, color = XArtColors.Text)
                }
            }
        }
    ) { padding ->
        Column(modifier = Modifier.fillMaxSize().padding(padding)) {
            if (chats.isEmpty()) {
                EmptyState("خالی است", "گفتگوهای بایگانی‌شده اینجا نمایش داده می‌شوند.")
            } else {
                LazyColumn(modifier = Modifier.fillMaxSize()) {
                    items(chats, key = { it.id }) { chat ->
                        var menu by remember { mutableStateOf(false) }
                        val account = accountById[chat.accountId]
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { onOpenChat(chat.id) }
                                .padding(horizontal = 12.dp, vertical = 9.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Box {
                                Avatar(name = chat.title, seed = chat.id, size = 54)
                                if (account != null) {
                                    AccountAvatarBadge(
                                        accountName = account.displayName.ifBlank { account.phone },
                                        accountId = account.id,
                                        modifier = Modifier.align(Alignment.BottomStart)
                                    )
                                }
                            }
                            Spacer(Modifier.width(12.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    chat.title,
                                    color = XArtColors.Text,
                                    fontSize = 16.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Text(
                                    chat.lastMessage,
                                    color = XArtColors.Text2,
                                    fontSize = 14.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Text(
                                    text = "حساب: ${account?.displayName?.ifBlank { account.phone } ?: "؟"} • ${formatTime(chat.lastMessageAt)}",
                                    color = XArtColors.Text2,
                                    fontSize = 11.sp
                                )
                            }
                            Box {
                                IconButton(onClick = { menu = true }) {
                                    TgIcon(R.drawable.ic_ab_other, contentDescription = null, tint = XArtColors.Text2, modifier = Modifier.size(22.dp))
                                }
                                DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                                    DropdownMenuItem(
                                        text = { Text("باز کردن") },
                                        onClick = { menu = false; onOpenChat(chat.id) }
                                    )
                                    DropdownMenuItem(
                                        text = { Text("بازگشت به لیست اصلی") },
                                        onClick = {
                                            menu = false
                                            scope.launch { app.container.messaging.restoreToMain(chat.id) }
                                        }
                                    )
                                    DropdownMenuItem(
                                        text = { Text(if (other == Archive.ONE) "انتقال به بایگانی ۱" else "انتقال به بایگانی ۲") },
                                        onClick = {
                                            menu = false
                                            scope.launch { app.container.messaging.moveToArchive(chat.id, other) }
                                        }
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
