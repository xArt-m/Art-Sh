@file:OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
package com.xart.sh.manager.ui.screens

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Archive
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.DoneAll
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.xart.sh.manager.R
import com.xart.sh.manager.XArtApp
import com.xart.sh.manager.data.AccountStatus
import com.xart.sh.manager.data.Archive
import com.xart.sh.manager.data.Chat
import com.xart.sh.manager.data.MessageStatus
import com.xart.sh.manager.data.ShadAccount
import com.xart.sh.manager.ui.components.AccountBadge
import com.xart.sh.manager.ui.components.Avatar
import com.xart.sh.manager.ui.components.formatTime
import com.xart.sh.manager.ui.theme.XArtColors
import kotlinx.coroutines.launch

// Groups/channels are not exposed anywhere in the UI: xArt Sh manages
// private conversations only, so the inbox hard-filters them out below.
enum class ChatFilter { ALL, UNREAD }

/**
 * Main screen: unified inbox aggregating private conversations from ALL
 * connected Shad accounts. No Stories section. Header shows the xArt Sh
 * logo, title, connection status, search and menu.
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
    val snackbar = remember { SnackbarHostState() }

    val accounts by app.container.accountManager.observeAccounts().collectAsState(initial = emptyList())
    val chats by app.container.messaging.observeChats(Archive.MAIN).collectAsState(initial = emptyList())

    var filter by remember { mutableStateOf(ChatFilter.ALL) }
    var query by remember { mutableStateOf("") }
    var searching by remember { mutableStateOf(false) }
    var menuOpen by remember { mutableStateOf(false) }
    var refreshing by remember { mutableStateOf(false) }

    // Re-collects the search flow whenever the query changes.
    val searchResults by produceState<List<Chat>>(
        initialValue = emptyList(),
        searching, query
    ) {
        if (searching && query.isNotBlank()) {
            app.container.messaging.observeSearch(query).collect { value = it }
        } else {
            value = emptyList()
        }
    }

    val accountById = remember(accounts) { accounts.associateBy { it.id } }
    val anyConnected = accounts.any { it.status == AccountStatus.CONNECTED }

    val visible = remember(chats, filter, query, searching, searchResults) {
        val base = if (searching && query.isNotBlank()) searchResults else chats
        base.filter { chat ->
            // Private conversations only - groups/channels never appear.
            !chat.isGroup && !chat.isChannel &&
                (filter == ChatFilter.ALL || chat.unreadCount > 0)
        }
    }

    Scaffold(
        snackbarHost = { SnackbarHost(snackbar) },
        containerColor = XArtColors.Bg,
        topBar = {
            Column(modifier = Modifier.background(XArtColors.Header)) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Image(
                        painter = painterResource(R.drawable.app_logo),
                        contentDescription = null,
                        modifier = Modifier
                            .size(36.dp)
                            .clip(CircleShape)
                    )
                    Spacer(Modifier.width(10.dp))
                    Column {
                        Text(
                            text = stringResource(R.string.app_name),
                            color = XArtColors.Text,
                            fontSize = 19.sp,
                            fontWeight = FontWeight.Bold
                        )
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Box(
                                modifier = Modifier
                                    .size(7.dp)
                                    .clip(CircleShape)
                                    .background(if (anyConnected) XArtColors.Online else XArtColors.Text2)
                            )
                            Spacer(Modifier.width(5.dp))
                            Text(
                                text = if (accounts.isEmpty()) "حسابی متصل نیست"
                                else if (anyConnected) "${accounts.size} حساب متصل"
                                else "در حال اتصال…",
                                color = XArtColors.Text2,
                                fontSize = 11.sp
                            )
                        }
                    }
                    Spacer(Modifier.weight(1f))
                    IconButton(onClick = { searching = !searching }) {
                        Icon(Icons.Filled.Search, contentDescription = "جستجو", tint = XArtColors.Text)
                    }
                    Box {
                        IconButton(onClick = { menuOpen = true }) {
                            Icon(Icons.Filled.MoreVert, contentDescription = "منو", tint = XArtColors.Text)
                        }
                        DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                            DropdownMenuItem(
                                text = { Text("بایگانی ۱") },
                                leadingIcon = { Icon(Icons.Filled.Archive, null) },
                                onClick = { menuOpen = false; onOpenArchive(Archive.ONE) }
                            )
                            DropdownMenuItem(
                                text = { Text("بایگانی ۲") },
                                leadingIcon = { Icon(Icons.Filled.Archive, null) },
                                onClick = { menuOpen = false; onOpenArchive(Archive.TWO) }
                            )
                            DropdownMenuItem(
                                text = { Text("مدیریت حساب‌ها") },
                                onClick = { menuOpen = false; onOpenAccounts() }
                            )
                        }
                    }
                }
                if (searching) {
                    TextField(
                        value = query,
                        onValueChange = { query = it },
                        placeholder = { Text(stringResource(R.string.search_hint)) },
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 4.dp),
                        shape = RoundedCornerShape(14.dp),
                        colors = TextFieldDefaults.colors(
                            focusedContainerColor = XArtColors.Surface,
                            unfocusedContainerColor = XArtColors.Surface,
                            focusedIndicatorColor = Color.Transparent,
                            unfocusedIndicatorColor = Color.Transparent
                        ),
                        singleLine = true
                    )
                }
                SegmentedTabs(
                    selected = if (filter == ChatFilter.UNREAD) 3 else 0,
                    onSelect = { idx ->
                        when (idx) {
                            0 -> filter = ChatFilter.ALL
                            1 -> onOpenArchive(Archive.ONE)
                            2 -> onOpenArchive(Archive.TWO)
                            else -> filter = ChatFilter.UNREAD
                        }
                    }
                )
            }
        }
    ) { padding ->
        Box(modifier = Modifier.fillMaxSize().padding(padding)) {
            if (accounts.isEmpty()) {
                EmptyState("هنوز حسابی اضافه نشده است", "برای شروع، از بخش حساب‌ها یک حساب شاد اضافه کنید.")
            } else if (visible.isEmpty()) {
                EmptyState(stringResource(R.string.no_chats), "پیام‌های جدید اینجا نمایش داده می‌شوند.")
            } else {
                PullToRefreshBox(
                    isRefreshing = refreshing,
                    onRefresh = {
                        refreshing = true
                        scope.launch {
                            for (acc in accounts) app.container.messaging.syncAccount(acc)
                            refreshing = false
                        }
                    }
                ) {
                    LazyColumn(modifier = Modifier.fillMaxSize()) {
                        items(visible, key = { it.id }) { chat ->
                            ChatRow(
                                chat = chat,
                                account = accountById[chat.accountId],
                                onClick = { onOpenChat(chat.id) },
                                onArchive = { archive ->
                                    scope.launch {
                                        app.container.messaging.moveToArchive(chat.id, archive)
                                        snackbar.showSnackbar(
                                            if (archive == Archive.ONE) "به بایگانی ۱ منتقل شد" else "به بایگانی ۲ منتقل شد"
                                        )
                                    }
                                }
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SegmentedTabs(selected: Int, onSelect: (Int) -> Unit) {
    val labels = listOf("تمامی گفتگوها", "بایگانی ۱", "بایگانی ۲", "خوانده‌نشده")
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 6.dp)
            .clip(RoundedCornerShape(24.dp))
            .background(XArtColors.Surface2.copy(alpha = 0.55f))
            .padding(4.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        labels.forEachIndexed { idx, label ->
            val isSel = idx == selected
            Box(
                modifier = Modifier
                    .weight(1f)
                    .clip(RoundedCornerShape(20.dp))
                    .background(if (isSel) XArtColors.Accent.copy(alpha = 0.28f) else Color.Transparent)
                    .clickable { onSelect(idx) }
                    .padding(vertical = 8.dp),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = label,
                    color = if (isSel) XArtColors.Accent else XArtColors.Text2,
                    fontSize = 13.sp,
                    fontWeight = if (isSel) FontWeight.SemiBold else FontWeight.Normal,
                    maxLines = 1
                )
            }
        }
    }
}

@Composable
private fun ChatRow(
    chat: Chat,
    account: ShadAccount?,
    onClick: () -> Unit,
    onArchive: (Int) -> Unit
) {
    var menu by remember { mutableStateOf(false) }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .combinedClickable(onClick = onClick, onLongClick = { menu = true })
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box {
            Avatar(name = chat.title, seed = chat.id, online = chat.isOnline, size = 54)
            if (account != null) {
                Box(
                    modifier = Modifier
                        .align(Alignment.BottomStart)
                        .offset(x = (-2).dp, y = 2.dp)
                        .size(20.dp)
                        .clip(CircleShape)
                        .background(com.xart.sh.manager.ui.components.avatarColor(account.id))
                        .border(2.dp, XArtColors.Bg, CircleShape),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = (account.displayName.ifBlank { account.phone }).trim().firstOrNull()?.uppercase() ?: "?",
                        color = Color.White,
                        fontSize = 10.sp,
                        fontWeight = FontWeight.Bold
                    )
                }
            }
        }
        Spacer(Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = chat.title,
                    color = XArtColors.Text,
                    fontSize = 16.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false)
                )
                if (chat.isTyping) {
                    Text("در حال نوشتن…", color = XArtColors.Accent, fontSize = 12.sp)
                } else {
                    Text(formatTime(chat.lastMessageAt), color = XArtColors.Text2, fontSize = 12.sp)
                }
            }
            Spacer(Modifier.height(3.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (chat.lastMessageStatus == MessageStatus.READ && chat.lastMessage.isNotEmpty()) {
                    Icon(
                        Icons.Filled.DoneAll,
                        contentDescription = null,
                        tint = XArtColors.Accent,
                        modifier = Modifier.size(15.dp)
                    )
                    Spacer(Modifier.width(3.dp))
                } else if (chat.lastMessageStatus == MessageStatus.SENT && chat.lastMessage.isNotEmpty()) {
                    Icon(
                        Icons.Filled.Check,
                        contentDescription = null,
                        tint = XArtColors.Text2,
                        modifier = Modifier.size(15.dp)
                    )
                    Spacer(Modifier.width(3.dp))
                }
                Text(
                    text = chat.lastMessage.ifBlank { "—" },
                    color = XArtColors.Text2,
                    fontSize = 14.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false)
                )
                if (chat.unreadCount > 0) {
                    Box(
                        modifier = Modifier
                            .clip(CircleShape)
                            .background(XArtColors.Accent)
                            .padding(horizontal = 7.dp, vertical = 2.dp)
                    ) {
                        Text(
                            text = chat.unreadCount.toString(),
                            color = Color.White,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }
            }
        }
        Box {
            DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                DropdownMenuItem(text = { Text("انتقال به بایگانی ۱") }, onClick = { menu = false; onArchive(Archive.ONE) })
                DropdownMenuItem(text = { Text("انتقال به بایگانی ۲") }, onClick = { menu = false; onArchive(Archive.TWO) })
            }
        }
    }
}

@Composable
fun EmptyState(title: String, subtitle: String) {
    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text(title, color = XArtColors.Text, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.height(6.dp))
            Text(subtitle, color = XArtColors.Text2, fontSize = 13.sp)
        }
    }
}

@Composable
fun LocalApp(): XArtApp =
    androidx.compose.ui.platform.LocalContext.current.applicationContext as XArtApp
