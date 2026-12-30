package com.xart.sh.manager.tgx

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.DoneAll
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Menu
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.xart.sh.manager.R
import com.xart.sh.manager.data.Archive
import com.xart.sh.manager.data.MessageStatus
import com.xart.sh.manager.tgx.ShadUiAdapter.UiAccount
import com.xart.sh.manager.tgx.ShadUiAdapter.UiChat
import com.xart.sh.manager.ui.components.AccountAvatarBadge
import com.xart.sh.manager.ui.components.Avatar
import com.xart.sh.manager.ui.components.LocalApp
import com.xart.sh.manager.ui.components.TgIcon
import com.xart.sh.manager.ui.components.formatTime
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

private enum class TgxTab(val label: String) { CHATS("چت‌ها"), CONTACTS("مخاطبین"), FOLDER1("پوشه ۱"), FOLDER2("پوشه ۲") }

/**
 * Telegram X main screen: hamburger menu, horizontal folder tabs with unread
 * counter, search, dense chat list with round avatars and unread badges, and a
 * floating compose button. NO bottom navigation, NO floating account menu.
 * Shows ALL chats of ALL Shad accounts in ONE list.
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
fun TgxChatsScreen(
    accounts: List<UiAccount>,
    chats: List<UiChat>,
    onOpenDrawer: () -> Unit,
    onOpenChat: (String) -> Unit,
    onOpenContacts: () -> Unit,
    onOpenFolder: (Int) -> Unit,
    onOpenNewMessage: () -> Unit,
    onOpenLogin: () -> Unit
) {
    val app = LocalApp()
    val scope = rememberCoroutineScope()
    val c = Tgx.colors
    var tab by remember { mutableStateOf(TgxTab.CHATS) }
    var searchOpen by remember { mutableStateOf(false) }
    var query by remember { mutableStateOf("") }
    var accountFilter by remember { mutableStateOf<String?>(null) }
    var selected by remember { mutableStateOf<Set<String>>(emptySet()) }
    var showDeleteConfirm by remember { mutableStateOf(false) }
    var syncing by remember { mutableStateOf(false) }
    var searchResults by remember { mutableStateOf<List<UiChat>>(emptyList()) }

    LaunchedEffect(query) {
        searchResults = if (query.isBlank()) emptyList()
        else app.container.messaging.observeSearch(query).first().map { ShadUiAdapter.chat(it, null) }
    }

    fun syncNow() {
        if (syncing) return
        syncing = true
        scope.launch {
            try { app.container.messaging.syncAllAccounts() } finally { syncing = false }
        }
    }

    val accountById = remember(accounts) { accounts.associateBy { it.id } }
    val unreadTotal = chats.filter { !it.isGroup && !it.isChannel }.sumOf { it.unreadCount }
    val visible = (if (query.isNotBlank()) searchResults else chats).filter { chat ->
        accountFilter == null || chat.accountId == accountFilter
    }
    val selecting = selected.isNotEmpty()

    androidx.activity.compose.BackHandler(enabled = selecting) { selected = emptySet() }

    Box(modifier = Modifier.fillMaxSize().background(c.bg)) {
        Column(modifier = Modifier.fillMaxSize().statusBarsPadding()) {
            // ---- Top bar with hamburger menu (Telegram X) ----
            Row(
                modifier = Modifier.fillMaxWidth().background(c.header).padding(horizontal = 4.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconButton(onClick = onOpenDrawer) {
                    Icon(Icons.Filled.Menu, contentDescription = "منو", tint = c.accent)
                }
                if (!searchOpen && !selecting) {
                    Text(
                        "xArt Sh",
                        color = c.text,
                        fontSize = 20.sp,
                        fontWeight = FontWeight.Medium,
                        modifier = Modifier.weight(1f)
                    )
                    IconButton(onClick = { searchOpen = true }) {
                        Icon(Icons.Filled.Search, contentDescription = "جستجو", tint = c.accent)
                    }
                    IconButton(onClick = { syncNow() }) {
                        if (syncing) {
                            CircularProgressIndicator(modifier = Modifier.size(18.dp), color = c.accent, strokeWidth = 2.dp)
                        } else {
                            Icon(Icons.Filled.Refresh, contentDescription = "همگام‌سازی", tint = c.accent, modifier = Modifier.size(20.dp))
                        }
                    }
                } else if (selecting) {
                    IconButton(onClick = { selected = emptySet() }) {
                        Icon(Icons.Filled.Close, contentDescription = "لغو", tint = c.accent)
                    }
                    Text("${selected.size} گفتگو", color = c.text, fontSize = 17.sp, modifier = Modifier.weight(1f))
                    TextButton(onClick = { showDeleteConfirm = true }) {
                        Text("حذف", color = c.danger, fontSize = 13.sp)
                    }
                } else {
                    BasicTextField(
                        value = query.trimStart(),
                        onValueChange = { query = it },
                        textStyle = TextStyle(color = c.text, fontSize = 16.sp),
                        cursorBrush = SolidColor(c.accent),
                        singleLine = true,
                        modifier = Modifier.weight(1f).padding(horizontal = 8.dp)
                    )
                    IconButton(onClick = { query = ""; searchOpen = false }) {
                        Icon(Icons.Filled.Close, contentDescription = "پاک کردن", tint = c.muted)
                    }
                }
            }

            if (!selecting) {
                // ---- Horizontal folder tabs with unread counter ----
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(c.header)
                        .horizontalScroll(rememberScrollState())
                        .padding(horizontal = 8.dp, vertical = 2.dp),
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    FolderChip("چت‌ها", unreadTotal, tab == TgxTab.CHATS) { tab = TgxTab.CHATS }
                    FolderChip("مخاطبین", 0, tab == TgxTab.CONTACTS) { tab = TgxTab.CONTACTS; onOpenContacts() }
                    FolderChip("پوشه ۱", 0, tab == TgxTab.FOLDER1) { tab = TgxTab.FOLDER1; onOpenFolder(Archive.ONE) }
                    FolderChip("پوشه ۲", 0, tab == TgxTab.FOLDER2) { tab = TgxTab.FOLDER2; onOpenFolder(Archive.TWO) }
                }

                // ---- Optional account filter (all accounts remain in the DB/list) ----
                if (accounts.size > 1) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(c.header)
                            .horizontalScroll(rememberScrollState())
                            .padding(horizontal = 8.dp, vertical = 3.dp),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        FilterChip("همه حساب‌ها", accountFilter == null) { accountFilter = null }
                        accounts.forEach { acc ->
                            FilterChip(acc.label, accountFilter == acc.id) {
                                accountFilter = if (accountFilter == acc.id) null else acc.id
                            }
                        }
                    }
                }
                Spacer(Modifier.height(1.dp).background(c.divider).fillMaxWidth())
            }

            // ---- Dense chat list ----
            if (visible.isEmpty()) {
                Box(modifier = Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.padding(28.dp)) {
                        Text(
                            if (accounts.isEmpty()) "هنوز حسابی اضافه نشده است"
                            else if (query.isNotBlank()) "نتیجه‌ای یافت نشد"
                            else "گفتگویی نیست",
                            color = c.text, fontSize = 16.sp, fontWeight = FontWeight.Medium
                        )
                        Spacer(Modifier.height(6.dp))
                        Text(
                            if (accounts.isEmpty()) "یک حساب واقعی شاد اضافه کنید تا گفتگوهایتان اینجا نمایش داده شوند."
                            else "پس از همگام‌سازی با شاد، گفتگوها نمایش داده می‌شوند.",
                            color = c.muted, fontSize = 13.sp
                        )
                        if (accounts.isEmpty()) {
                            Spacer(Modifier.height(14.dp))
                            TextButton(onClick = onOpenLogin) { Text("افزودن حساب شاد", color = c.accent) }
                        }
                    }
                }
            } else {
                LazyColumn(
                    modifier = Modifier.weight(1f).fillMaxWidth(),
                    contentPadding = PaddingValues(bottom = 84.dp)
                ) {
                    items(visible, key = { it.id }) { chat ->
                        TgxChatRow(
                            chat = chat,
                            owner = accountById[chat.accountId],
                            selected = chat.id in selected,
                            selecting = selecting,
                            onClick = {
                                if (selecting) {
                                    selected = if (chat.id in selected) selected - chat.id else selected + chat.id
                                } else onOpenChat(chat.id)
                            },
                            onLongPress = {
                                selected = if (chat.id in selected) selected - chat.id else selected + chat.id
                            }
                        )
                    }
                }
            }
        }

        // ---- Floating compose button (Telegram X FAB) ----
        if (!selecting) {
            Box(
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .navigationBarsPadding()
                    .padding(end = 16.dp, bottom = 20.dp)
                    .size(54.dp)
                    .clip(CircleShape)
                    .background(c.fab)
                    .clickable(onClick = onOpenNewMessage),
                contentAlignment = Alignment.Center
            ) {
                Icon(Icons.Filled.Edit, contentDescription = "نوشتن پیام", tint = Color.White, modifier = Modifier.size(23.dp))
            }
        }
    }

    if (showDeleteConfirm) {
        ModalBottomSheet(onDismissRequest = { showDeleteConfirm = false }, containerColor = c.surface) {
            Text("حذف ${selected.size} گفتگو از شاد؟", color = c.text, fontSize = 16.sp,
                fontWeight = FontWeight.Bold, modifier = Modifier.padding(16.dp))
            Text(
                "حذف واقعی از سرور شاد انجام می‌شود و در صورت عدم پشتیبانی، خطای سرور نمایش داده می‌شود.",
                color = c.muted, fontSize = 13.sp, modifier = Modifier.padding(horizontal = 16.dp)
            )
            TextButton(onClick = {
                showDeleteConfirm = false
                scope.launch {
                    val failures = app.container.messaging.deleteConversations(selected.toList())
                    if (failures == 0) selected = emptySet()
                }
            }, modifier = Modifier.fillMaxWidth()) { Text("حذف", color = c.danger) }
            TextButton(onClick = { showDeleteConfirm = false }, modifier = Modifier.fillMaxWidth()) {
                Text("لغو", color = c.text)
            }
            Spacer(Modifier.height(20.dp))
        }
    }
}

@Composable
private fun FolderChip(label: String, unread: Int, selected: Boolean, onClick: () -> Unit) {
    val c = Tgx.colors
    Row(
        modifier = Modifier
            .clip(RoundedCornerShape(18.dp))
            .background(if (selected) c.accent.copy(alpha = 0.16f) else Color.Transparent)
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(label, color = if (selected) c.accent else c.muted, fontSize = 14.sp,
            fontWeight = if (selected) FontWeight.Medium else FontWeight.Normal)
        if (unread > 0) {
            Spacer(Modifier.width(6.dp))
            Box(
                modifier = Modifier.clip(CircleShape).background(if (selected) c.accent else c.muted)
                    .padding(horizontal = 5.dp, vertical = 1.dp)
            ) { Text("$unread", color = if (selected) Color.White else c.bg, fontSize = 10.sp, fontWeight = FontWeight.Bold) }
        }
    }
}

@Composable
private fun FilterChip(label: String, selected: Boolean, onClick: () -> Unit) {
    val c = Tgx.colors
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(14.dp))
            .background(if (selected) c.accent else c.surface)
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 4.dp)
    ) {
        Text(label, color = if (selected) Color.White else c.muted, fontSize = 11.sp, maxLines = 1)
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun TgxChatRow(
    chat: UiChat,
    owner: UiAccount?,
    selected: Boolean,
    selecting: Boolean,
    onClick: () -> Unit,
    onLongPress: () -> Unit
) {
    val c = Tgx.colors
    Column {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(if (selected) c.accent.copy(alpha = 0.14f) else Color.Transparent)
                .combinedClickable(onClick = onClick, onLongClick = onLongPress)
                .padding(horizontal = 12.dp, vertical = 7.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box {
                Avatar(name = chat.title, seed = chat.id, online = chat.isOnline, size = 50)
                if (owner != null) {
                    AccountAvatarBadge(
                        accountName = owner.label,
                        accountId = owner.id,
                        modifier = Modifier.align(Alignment.BottomStart)
                    )
                }
            }
            Spacer(Modifier.width(11.dp))
            Column(modifier = Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (chat.isMuted) {
                        TgIcon(R.drawable.list_mute, contentDescription = "بی‌صدا", tint = c.muted, modifier = Modifier.size(13.dp))
                        Spacer(Modifier.width(4.dp))
                    }
                    Text(
                        chat.title,
                        color = c.text,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Medium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false)
                    )
                }
                Spacer(Modifier.height(3.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (chat.lastMessageStatus == MessageStatus.READ && chat.lastMessage.isNotBlank()) {
                        Icon(Icons.Filled.DoneAll, contentDescription = null, tint = c.accent, modifier = Modifier.size(14.dp))
                        Spacer(Modifier.width(3.dp))
                    }
                    Text(
                        chat.lastMessage.ifBlank { "—" },
                        color = c.muted,
                        fontSize = 13.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )
                }
            }
            Spacer(Modifier.width(8.dp))
            if (selecting) {
                Box(
                    modifier = Modifier.size(22.dp).clip(CircleShape)
                        .background(if (selected) c.accent else Color.Transparent)
                        .border(1.5.dp, if (selected) c.accent else c.muted, CircleShape),
                    contentAlignment = Alignment.Center
                ) { if (selected) Icon(Icons.Filled.Check, null, tint = Color.White, modifier = Modifier.size(14.dp)) }
            } else {
                Column(horizontalAlignment = Alignment.End) {
                    Text(formatTime(chat.lastMessageAt), color = if (chat.unreadCount > 0) c.accent else c.muted, fontSize = 11.sp)
                    Spacer(Modifier.height(7.dp))
                    if (chat.unreadCount > 0) {
                        Box(modifier = Modifier.clip(CircleShape)
                            .background(if (chat.isMuted) c.muted else c.unreadBadge)
                            .padding(horizontal = 6.dp, vertical = 1.dp)) {
                            Text("${chat.unreadCount}", color = Color.White, fontSize = 10.sp, fontWeight = FontWeight.Bold)
                        }
                    }
                }
            }
        }
        Box(
            Modifier.fillMaxWidth().padding(start = 73.dp).height(0.6.dp)
                .background(c.divider.copy(alpha = 0.8f))
        )
    }
}
