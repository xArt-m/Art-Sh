@file:OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)

package com.xart.sh.manager.ui.screens

import com.xart.sh.manager.ui.components.EmptyState

import com.xart.sh.manager.ui.components.LocalApp

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.DoneAll
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.xart.sh.manager.R
import com.xart.sh.manager.data.Archive
import com.xart.sh.manager.data.Chat
import com.xart.sh.manager.data.MessageStatus
import com.xart.sh.manager.ui.components.AccountAvatarBadge
import com.xart.sh.manager.ui.components.Avatar
import com.xart.sh.manager.ui.components.TgIcon
import com.xart.sh.manager.ui.components.formatTime
import com.xart.sh.manager.ui.theme.XArtColors
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

private enum class ChatFilter { ALL, UNREAD }

/**
 * Unified inbox: private chats from every connected Shad account, with
 * Telegram-style header search, folder tabs (All / Archive 1 / Archive 2 /
 * Unread), per-account badges and long-press actions. Every row keeps its
 * owning account; opening a chat always routes through that account.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ChatsScreen(
    onOpenChat: (String) -> Unit,
    onOpenArchive: (Int) -> Unit,
    onOpenAccounts: () -> Unit
) {
    val app = LocalApp()
    val scope = rememberCoroutineScope()
    var filter by remember { mutableStateOf(ChatFilter.ALL) }
    var query by remember { mutableStateOf("") }
    var menuFor by remember { mutableStateOf<Chat?>(null) }
    var confirmDelete by remember { mutableStateOf<Chat?>(null) }
    var syncing by remember { mutableStateOf(false) }
    fun syncNow() {
        if (syncing) return
        syncing = true
        scope.launch {
            try { app.container.messaging.syncAllAccounts() } finally { syncing = false }
        }
    }
    LaunchedEffect(Unit) {
        if (runCatching { app.container.messaging.needsSync() }.getOrDefault(false)) syncNow()
    }

    val accounts by app.container.accountManager.observeAccounts()
        .collectAsState(initial = emptyList())
    val accountById = remember(accounts) { accounts.associateBy { it.id } }
    val allChats by app.container.messaging.observeChats(Archive.MAIN)
        .collectAsState(initial = emptyList())
    val searchResults by produceState<List<Chat>>(emptyList(), query) {
        value = if (query.isBlank()) emptyList()
        else app.container.messaging.observeSearch(query).first()
    }

    val unreadTotal = allChats.filter { !it.isGroup && !it.isChannel }
        .sumOf { it.unreadCount }
    val chats = (if (query.isNotBlank()) searchResults else allChats)
        .filter { chat ->
            !chat.isGroup && !chat.isChannel &&
                (query.isNotBlank() || filter == ChatFilter.ALL || chat.unreadCount > 0)
        }

    Column(modifier = Modifier.fillMaxSize().background(XArtColors.Bg)) {
        // ---- header: glass search pill + refresh ----
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
        Row(
            modifier = Modifier
                .weight(1f)
                .clip(RoundedCornerShape(24.dp))
                .background(XArtColors.Surface2.copy(alpha = 0.6f))
                .border(1.dp, XArtColors.Divider.copy(alpha = 0.45f), RoundedCornerShape(24.dp))
                .padding(horizontal = 14.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            TgIcon(R.drawable.msg_search, contentDescription = null, tint = XArtColors.Text2, modifier = Modifier.size(22.dp))
            Spacer(Modifier.width(10.dp))
            Box(modifier = Modifier.weight(1f)) {
                if (query.isEmpty()) {
                    Text("جستجو", color = XArtColors.Text2, fontSize = 16.sp)
                }
                BasicTextField(
                    value = query,
                    onValueChange = { query = it },
                    textStyle = TextStyle(color = XArtColors.Text, fontSize = 16.sp),
                    cursorBrush = SolidColor(XArtColors.Accent),
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
            }
            if (query.isNotEmpty()) {
                IconButton(onClick = { query = "" }, modifier = Modifier.size(32.dp)) {
                    Icon(Icons.Filled.Close, contentDescription = "پاک کردن", tint = XArtColors.Text2, modifier = Modifier.size(18.dp))
                }
            }
        }

            Spacer(Modifier.width(8.dp))
            Box(
                modifier = Modifier
                    .size(46.dp)
                    .clip(CircleShape)
                    .background(XArtColors.Surface2.copy(alpha = 0.6f))
                    .border(1.dp, XArtColors.Divider.copy(alpha = 0.5f), CircleShape)
                    .clickable { syncNow() },
                contentAlignment = Alignment.Center
            ) {
                if (syncing) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(20.dp),
                        color = XArtColors.Accent, strokeWidth = 2.dp
                    )
                } else {
                    Icon(Icons.Filled.Refresh, contentDescription = "همگام‌سازی", tint = XArtColors.Text, modifier = Modifier.size(22.dp))
                }
            }
        }

        // ---- folder tabs ----
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 4.dp)
                .clip(RoundedCornerShape(24.dp))
                .background(XArtColors.Surface)
                .border(1.dp, XArtColors.Divider.copy(alpha = 0.45f), RoundedCornerShape(24.dp))
                .padding(4.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            FolderTab(
                label = "تمامی گفتگوها",
                selected = filter == ChatFilter.ALL && query.isBlank(),
                count = 0,
                modifier = Modifier.weight(1f)
            ) { filter = ChatFilter.ALL }
            FolderTab(
                label = "بایگانی ۱",
                selected = false,
                count = 0,
                modifier = Modifier.weight(1f)
            ) { onOpenArchive(Archive.ONE) }
            FolderTab(
                label = "بایگانی ۲",
                selected = false,
                count = 0,
                modifier = Modifier.weight(1f)
            ) { onOpenArchive(Archive.TWO) }
            FolderTab(
                label = "خوانده‌نشده",
                selected = filter == ChatFilter.UNREAD,
                count = unreadTotal,
                modifier = Modifier.weight(1f)
            ) { filter = ChatFilter.UNREAD }
        }

        Spacer(Modifier.height(6.dp))

        if (chats.isEmpty()) {
            if (accounts.isEmpty()) {
                Column(
                    modifier = Modifier.fillMaxSize().padding(24.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center
                ) {
                    Text("هنوز حسابی اضافه نشده است", color = XArtColors.Text, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
                    Spacer(Modifier.height(8.dp))
                    Text(
                        "یک حساب شاد اضافه کنید تا همه گفتگوهایتان اینجا جمع شود.",
                        color = XArtColors.Text2,
                        fontSize = 13.sp
                    )
                    Spacer(Modifier.height(16.dp))
                    TextButton(onClick = onOpenAccounts) { Text("افزودن حساب", color = XArtColors.Accent) }
                }
            } else {
                EmptyState(
                    if (query.isNotBlank()) "چیزی یافت نشد" else "گفتگویی نیست",
                    if (query.isNotBlank()) "با عبارت «$query» گفتگویی پیدا نشد." else "بعد از همگام‌سازی، گفتگوها اینجا نمایش داده می‌شوند."
                )
            }
        } else {
            LazyColumn(modifier = Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 20.dp, top = 4.dp)) {
                items(chats, key = { it.id }) { chat ->
                    ChatRow(
                        chat = chat,
                        account = accountById[chat.accountId],
                        onClick = { onOpenChat(chat.id) },
                        onLongPress = { menuFor = chat }
                    )
                }
            }
        }
    }

    // ---- long-press actions sheet ----
    if (menuFor != null) {
        val chat = menuFor!!
        val acc = accountById[chat.accountId]
        ModalBottomSheet(
            onDismissRequest = { menuFor = null },
            sheetState = rememberModalBottomSheetState()
        ) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Avatar(name = chat.title, seed = chat.id, size = 44)
                Spacer(Modifier.width(12.dp))
                Column {
                    Text(chat.title, color = XArtColors.Text, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
                    Text(
                        acc?.let { "از طریق ${it.displayName.ifBlank { it.phone }}" } ?: "",
                        color = XArtColors.Text2,
                        fontSize = 12.sp
                    )
                }
            }
            SheetAction(R.drawable.msg_archive, if (chat.isMuted) "با‌صدا کردن" else "بی‌صدا کردن") {
                menuFor = null
                scope.launch { app.container.messaging.setMuted(chat.id, !chat.isMuted) }
            }
            SheetAction(R.drawable.msg_archive, "انتقال به بایگانی ۱") {
                menuFor = null
                scope.launch { app.container.messaging.moveToArchive(chat.id, Archive.ONE) }
            }
            SheetAction(R.drawable.msg_archive, "انتقال به بایگانی ۲") {
                menuFor = null
                scope.launch { app.container.messaging.moveToArchive(chat.id, Archive.TWO) }
            }
            SheetAction(R.drawable.msg_delete, "حذف گفتگو از لیست") {
                menuFor = null
                confirmDelete = chat
            }
            Spacer(Modifier.height(20.dp))
        }
    }

    if (confirmDelete != null) {
        val chat = confirmDelete!!
        ModalBottomSheet(
            onDismissRequest = { confirmDelete = null },
            sheetState = rememberModalBottomSheetState()
        ) {
            Text("حذف «${chat.title}» از لیست؟", fontWeight = FontWeight.Bold, fontSize = 17.sp, color = XArtColors.Text, modifier = Modifier.padding(16.dp))
            Text(
                "گفتگو فقط از این دستگاه حذف می‌شود؛ تاریخچه در شاد دست‌نخورده می‌ماند.",
                color = XArtColors.Text2,
                fontSize = 13.sp,
                modifier = Modifier.padding(horizontal = 16.dp)
            )
            Spacer(Modifier.height(10.dp))
            TextButton(
                onClick = {
                    confirmDelete = null
                    scope.launch { app.container.messaging.deleteConversation(chat.id) }
                },
                modifier = Modifier.fillMaxWidth()
            ) { Text("حذف از لیست", color = XArtColors.Danger) }
            TextButton(onClick = { confirmDelete = null }, modifier = Modifier.fillMaxWidth()) {
                Text("لغو", color = XArtColors.Text)
            }
            Spacer(Modifier.height(20.dp))
        }
    }
}

@Composable
private fun FolderTab(
    label: String,
    selected: Boolean,
    count: Int,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    Box(
        modifier = modifier
            .clip(RoundedCornerShape(20.dp))
            .background(if (selected) Color.White else Color.Transparent)
            .clickable(onClick = onClick)
            .padding(vertical = 8.dp, horizontal = 4.dp),
        contentAlignment = Alignment.Center
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = label,
                color = if (selected) Color(0xFF0B0F19) else XArtColors.Text2,
                fontSize = 13.sp,
                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                maxLines = 1
            )
            if (count > 0) {
                Spacer(Modifier.width(5.dp))
                Box(
                    modifier = Modifier
                        .clip(CircleShape)
                        .background(XArtColors.Accent)
                        .padding(horizontal = 5.dp, vertical = 1.dp)
                ) {
                    Text("$count", color = Color.White, fontSize = 10.sp, fontWeight = FontWeight.Bold)
                }
            }
        }
    }
}

@Composable
private fun SheetAction(iconRes: Int, label: String, tint: Color = XArtColors.Text, onClick: () -> Unit) {
    TextButton(onClick = onClick, modifier = Modifier.fillMaxWidth()) {
        TgIcon(iconRes, contentDescription = null, tint = XArtColors.Text2, modifier = Modifier.size(22.dp))
        Spacer(Modifier.width(14.dp))
        Text(label, color = tint, modifier = Modifier.weight(1f))
    }
}

@Composable
private fun ChatRow(
    chat: Chat,
    account: com.xart.sh.manager.data.ShadAccount?,
    onClick: () -> Unit,
    onLongPress: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 5.dp)
            .clip(RoundedCornerShape(22.dp))
            .background(XArtColors.Surface)
            .border(1.dp, XArtColors.Divider.copy(alpha = 0.45f), RoundedCornerShape(22.dp))
            .combinedClickable(onClick = onClick, onLongClick = onLongPress)
            .padding(horizontal = 14.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box {
            Avatar(name = chat.title, seed = chat.id, online = chat.isOnline, size = 54)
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
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (chat.isMuted) {
                    TgIcon(R.drawable.list_mute, contentDescription = "بی‌صدا", tint = XArtColors.Text2, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(4.dp))
                }
                Text(
                    text = chat.title,
                    color = XArtColors.Text,
                    fontSize = 16.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false)
                )
            }
            Spacer(Modifier.height(3.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (chat.lastMessageStatus == MessageStatus.READ && chat.lastMessage.isNotBlank()) {
                    Icon(
                        Icons.Filled.DoneAll,
                        contentDescription = null,
                        tint = XArtColors.Accent,
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(Modifier.width(4.dp))
                }
                Text(
                    text = chat.lastMessage.ifBlank { "—" },
                    color = XArtColors.Text2,
                    fontSize = 14.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
            }
        }
        Spacer(Modifier.width(8.dp))
        Column(horizontalAlignment = Alignment.End) {
            Text(
                text = formatTime(chat.lastMessageAt),
                color = if (chat.unreadCount > 0) XArtColors.Accent else XArtColors.Text2,
                fontSize = 12.sp
            )
            Spacer(Modifier.height(6.dp))
            if (chat.unreadCount > 0) {
                Box(
                    modifier = Modifier
                        .clip(CircleShape)
                        .background(if (chat.isMuted) XArtColors.Text2 else XArtColors.Accent)
                        .padding(horizontal = 6.dp, vertical = 2.dp)
                ) {
                    Text("${chat.unreadCount}", color = Color.White, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                }
            }
        }
    }
}
