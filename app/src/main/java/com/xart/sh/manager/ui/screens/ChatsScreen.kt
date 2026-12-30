package com.xart.sh.manager.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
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
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.DoneAll
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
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
import com.xart.sh.manager.data.Chat
import com.xart.sh.manager.data.MessageStatus
import androidx.compose.material.icons.filled.Call
import androidx.compose.material.icons.filled.Search
import com.xart.sh.manager.core.DigitNormalizer
import com.xart.sh.manager.data.AccountStatus
import com.xart.sh.manager.ui.components.AccountAvatarBadge
import com.xart.sh.manager.ui.components.AccountSwitcherSheet
import com.xart.sh.manager.ui.components.ActiveAccountAvatar
import com.xart.sh.manager.ui.components.Avatar
import com.xart.sh.manager.ui.components.EmptyState
import com.xart.sh.manager.ui.components.LocalApp
import com.xart.sh.manager.ui.components.TgIcon
import com.xart.sh.manager.ui.components.accountStatusColor
import com.xart.sh.manager.ui.components.accountStatusLabel
import com.xart.sh.manager.ui.components.formatTime
import com.xart.sh.manager.ui.theme.XArtColors
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

private enum class ChatFilter { ALL, UNREAD }

/**
 * Unified inbox (liquid-glass, compact).
 *
 * Long-press a row to enter selection mode: several chats can then be
 * moved to Archive 1/2 together, muted/unmuted, marked read or deleted
 * from the list in one go. Back closes selection mode.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
@Deprecated("Legacy v1.09 UI; runtime uses com.xart.sh.manager.tgx.TgxChatsScreen")
fun ChatsScreen(
    onOpenChat: (String) -> Unit,
    onOpenArchive: (Int) -> Unit,
    onOpenAccounts: () -> Unit,
    onOpenPhones: () -> Unit
) {
    val app = LocalApp()
    val scope = rememberCoroutineScope()
    var filter by remember { mutableStateOf(ChatFilter.ALL) }
    var accountFilter by remember { mutableStateOf<String?>(null) }
    var query by remember { mutableStateOf("") }
    var selectedIds by remember { mutableStateOf<Set<String>>(emptySet()) }
    var confirmDelete by remember { mutableStateOf(false) }
    var showSwitcher by remember { mutableStateOf(false) }
    var showLogin by remember { mutableStateOf(false) }
    val searchFocus = remember { FocusRequester() }
    val selecting = selectedIds.isNotEmpty()

    val accounts by app.container.accountManager.observeAccounts()
        .collectAsState(initial = emptyList())
    val accountById = remember(accounts) { accounts.associateBy { it.id } }
    val activeAccount = accounts.firstOrNull { it.isActive } ?: accounts.firstOrNull()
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
                (accountFilter == null || chat.accountId == accountFilter) &&
                (query.isNotBlank() || filter == ChatFilter.ALL || chat.unreadCount > 0)
        }
    val visibleIds = chats.map { it.id }
    val allVisibleSelected = visibleIds.isNotEmpty() && selectedIds.containsAll(visibleIds)
    val selectedChats = chats.filter { it.id in selectedIds }

    // ---- sync (auto on entry when stale + refresh button) ----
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

    fun toggle(id: String) {
        selectedIds = if (id in selectedIds) selectedIds - id else selectedIds + id
    }
    fun runBatch(block: suspend (List<String>) -> Unit) {
        val ids = selectedIds.toList()
        if (ids.isEmpty()) return
        scope.launch {
            block(ids)
            selectedIds = emptySet()
        }
    }

    BackHandler(enabled = selecting) { selectedIds = emptySet() }

    Column(modifier = Modifier.fillMaxSize().background(XArtColors.Bg)) {
        if (selecting) {
            // ---- selection header ----
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 8.dp)
                    .clip(RoundedCornerShape(24.dp))
                    .background(XArtColors.Header)
                    .border(1.dp, XArtColors.Divider.copy(alpha = 0.5f), RoundedCornerShape(24.dp))
                    .padding(horizontal = 8.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconButton(
                    onClick = { selectedIds = emptySet() },
                    modifier = Modifier.size(38.dp)
                ) {
                    Icon(Icons.Filled.Close, contentDescription = "لغو انتخاب", tint = XArtColors.Text, modifier = Modifier.size(20.dp))
                }
                Text(
                    text = "${selectedIds.size} گفتگو انتخاب شده",
                    color = XArtColors.Text,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.weight(1f)
                )
                TextButton(onClick = {
                    selectedIds = if (allVisibleSelected) emptySet() else visibleIds.toSet()
                }) {
                    Text(if (allVisibleSelected) "هیچ‌کدام" else "انتخاب همه", color = XArtColors.Accent, fontSize = 13.sp)
                }
            }
        } else {
            // ---- Telegram X style top bar: account avatar in the TOP CORNER ----
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(XArtColors.Header)
                    .padding(start = 10.dp, end = 8.dp, top = 8.dp, bottom = 4.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                ActiveAccountAvatar(account = activeAccount, onClick = { showSwitcher = true })
                Spacer(Modifier.width(10.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text("xArt Sh", color = XArtColors.Text, fontSize = 20.sp, fontWeight = FontWeight.Bold)
                    val subtitle = when {
                        activeAccount == null -> "هنوز حسابی وارد نشده است"
                        unreadTotal > 0 -> "${DigitNormalizer.normalizePhone(activeAccount.phone)} • $unreadTotal خوانده‌نشده"
                        else -> DigitNormalizer.normalizePhone(activeAccount.phone)
                    }
                    Text(
                        subtitle,
                        color = if (activeAccount != null && activeAccount.status != AccountStatus.CONNECTED)
                            accountStatusColor(activeAccount.status) else XArtColors.Text2,
                        fontSize = 12.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                IconButton(onClick = onOpenPhones, modifier = Modifier.size(38.dp)) {
                    Icon(Icons.Filled.Call, contentDescription = "شماره‌ها و مخاطبین", tint = XArtColors.Text, modifier = Modifier.size(20.dp))
                }
                IconButton(onClick = { runCatching { searchFocus.requestFocus() } }, modifier = Modifier.size(38.dp)) {
                    Icon(Icons.Filled.Search, contentDescription = "جستجو", tint = XArtColors.Text, modifier = Modifier.size(20.dp))
                }
                Box(
                    modifier = Modifier
                        .size(38.dp)
                        .clip(CircleShape)
                        .clickable { syncNow() },
                    contentAlignment = Alignment.Center
                ) {
                    if (syncing) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(18.dp),
                            color = XArtColors.Accent, strokeWidth = 2.dp
                        )
                    } else {
                        Icon(Icons.Filled.Refresh, contentDescription = "همگام‌سازی", tint = XArtColors.Text, modifier = Modifier.size(19.dp))
                    }
                }
            }
            if (activeAccount != null && activeAccount.status != AccountStatus.CONNECTED) {
                Text(
                    accountStatusLabel(activeAccount.status),
                    color = accountStatusColor(activeAccount.status),
                    fontSize = 11.sp,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 2.dp)
                )
            }

            // ---- search pill ----
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp, vertical = 6.dp)
                    .clip(RoundedCornerShape(22.dp))
                    .background(XArtColors.Surface2.copy(alpha = 0.55f))
                    .border(1.dp, XArtColors.Divider.copy(alpha = 0.45f), RoundedCornerShape(22.dp))
                    .padding(horizontal = 14.dp, vertical = 9.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                TgIcon(R.drawable.msg_search, contentDescription = null, tint = XArtColors.Text2, modifier = Modifier.size(20.dp))
                Spacer(Modifier.width(9.dp))
                Box(modifier = Modifier.weight(1f)) {
                    if (query.isEmpty()) {
                        Text("جستجو", color = XArtColors.Text2, fontSize = 15.sp)
                    }
                    BasicTextField(
                        value = query,
                        onValueChange = { query = it },
                        textStyle = TextStyle(color = XArtColors.Text, fontSize = 15.sp),
                        cursorBrush = SolidColor(XArtColors.Accent),
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth().focusRequester(searchFocus)
                    )
                }
                if (query.isNotEmpty()) {
                    IconButton(onClick = { query = "" }, modifier = Modifier.size(28.dp)) {
                        Icon(Icons.Filled.Close, contentDescription = "پاک کردن", tint = XArtColors.Text2, modifier = Modifier.size(16.dp))
                    }
                }
            }

            // ---- folder tabs ----
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp, vertical = 4.dp)
                    .clip(RoundedCornerShape(20.dp))
                    .background(XArtColors.Surface)
                    .border(1.dp, XArtColors.Divider.copy(alpha = 0.45f), RoundedCornerShape(20.dp))
                    .padding(3.dp),
                horizontalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                FolderTab("همه", filter == ChatFilter.ALL && query.isBlank(), 0, Modifier.weight(1f)) { filter = ChatFilter.ALL }
                FolderTab("خوانده‌نشده", filter == ChatFilter.UNREAD, unreadTotal, Modifier.weight(1f)) { filter = ChatFilter.UNREAD }
                FolderTab("بایگانی ۱", false, 0, Modifier.weight(1f)) { onOpenArchive(Archive.ONE) }
                FolderTab("بایگانی ۲", false, 0, Modifier.weight(1f)) { onOpenArchive(Archive.TWO) }
            }
        }

        if (!selecting && accounts.size > 1) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
                    .padding(horizontal = 14.dp, vertical = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                AccountChip(
                    label = "همه حساب‌ها",
                    selected = accountFilter == null,
                    onClick = { accountFilter = null }
                )
                accounts.forEach { acc ->
                    AccountChip(
                        label = acc.displayName.ifBlank { acc.phone },
                        selected = accountFilter == acc.id,
                        onClick = { accountFilter = if (accountFilter == acc.id) null else acc.id }
                    )
                }
            }
        }

        // ---- list / empty states ----
        if (chats.isEmpty()) {
            Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
                if (accounts.isEmpty()) {
                    Column(
                        modifier = Modifier.fillMaxSize().padding(24.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Center
                    ) {
                        Text("هنوز حسابی اضافه نشده است", color = XArtColors.Text, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
                        Spacer(Modifier.height(8.dp))
                        Text("یک حساب شاد اضافه کنید تا همه گفتگوهایتان اینجا جمع شود.", color = XArtColors.Text2, fontSize = 13.sp)
                        Spacer(Modifier.height(16.dp))
                        TextButton(onClick = onOpenAccounts) { Text("افزودن حساب", color = XArtColors.Accent) }
                    }
                } else {
                    EmptyState(
                        if (query.isNotBlank()) "چیزی یافت نشد" else "گفتگویی نیست",
                        if (query.isNotBlank()) "با عبارت «$query» گفتگویی پیدا نشد." else "بعد از همگام‌سازی، گفتگوها اینجا نمایش داده می‌شوند."
                    )
                }
            }
        } else {
            LazyColumn(
                modifier = Modifier.weight(1f).fillMaxWidth(),
                contentPadding = PaddingValues(bottom = 10.dp, top = 2.dp)
            ) {
                items(chats, key = { it.id }) { chat ->
                    val isSel = chat.id in selectedIds
                    ChatRow(
                        chat = chat,
                        account = accountById[chat.accountId],
                        selected = isSel,
                        selecting = selecting,
                        onClick = { if (selecting) toggle(chat.id) else onOpenChat(chat.id) },
                        onLongPress = {
                            if (!selecting) selectedIds = setOf(chat.id) else toggle(chat.id)
                        }
                    )
                }
            }
        }

        // ---- batch actions bar (selection mode) ----
        if (selecting) {
            val targetMuted = selectedChats.any { !it.isMuted }
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 8.dp)
                    .clip(RoundedCornerShape(24.dp))
                    .background(XArtColors.Header)
                    .border(1.dp, XArtColors.Divider.copy(alpha = 0.5f), RoundedCornerShape(24.dp))
                    .padding(vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                BatchAction("بایگانی ۱", tint = XArtColors.Text, modifier = Modifier.weight(1f),
                    onClick = { runBatch { ids -> app.container.messaging.moveChatsToArchive(ids, Archive.ONE) } }) {
                    TgIcon(R.drawable.msg_archive, contentDescription = null, tint = XArtColors.Text, modifier = Modifier.size(22.dp))
                }
                BatchAction("بایگانی ۲", tint = XArtColors.Text, modifier = Modifier.weight(1f),
                    onClick = { runBatch { ids -> app.container.messaging.moveChatsToArchive(ids, Archive.TWO) } }) {
                    TgIcon(R.drawable.msg_archive, contentDescription = null, tint = XArtColors.Text, modifier = Modifier.size(22.dp))
                }
                BatchAction(if (targetMuted) "بی‌صدا" else "باصدا", tint = XArtColors.Text, modifier = Modifier.weight(1f),
                    onClick = { runBatch { ids -> app.container.messaging.setMuted(ids, targetMuted) } }) {
                    TgIcon(if (targetMuted) R.drawable.list_mute else R.drawable.list_unmute, contentDescription = null, tint = XArtColors.Text, modifier = Modifier.size(22.dp))
                }
                BatchAction("خوانده‌شده", tint = XArtColors.Text, modifier = Modifier.weight(1f),
                    onClick = { runBatch { ids -> app.container.messaging.markReadBatch(ids) } }) {
                    Icon(Icons.Filled.DoneAll, contentDescription = null, tint = XArtColors.Text, modifier = Modifier.size(22.dp))
                }
                BatchAction("حذف", tint = XArtColors.Danger, modifier = Modifier.weight(1f),
                    onClick = { confirmDelete = true }) {
                    TgIcon(R.drawable.msg_delete, contentDescription = null, tint = XArtColors.Danger, modifier = Modifier.size(22.dp))
                }
            }
        }
    }

    // ---- batch delete confirmation ----
    if (confirmDelete) {
        ModalBottomSheet(
            onDismissRequest = { confirmDelete = false },
            sheetState = rememberModalBottomSheetState()
        ) {
            Text(
                "حذف ${selectedIds.size} گفتگو از لیست؟",
                fontWeight = FontWeight.Bold, fontSize = 16.sp, color = XArtColors.Text,
                modifier = Modifier.padding(16.dp)
            )
            Text(
                "گفتگوها فقط از این دستگاه حذف می‌شوند؛ تاریخچه در شاد دست‌نخورده می‌ماند.",
                color = XArtColors.Text2, fontSize = 13.sp,
                modifier = Modifier.padding(horizontal = 16.dp)
            )
            Spacer(Modifier.height(10.dp))
            TextButton(
                onClick = {
                    confirmDelete = false
                    scope.launch {
                        val failures = app.container.messaging.deleteConversations(selectedIds.toList())
                        // Selection clears only when the server confirmed
                        // every deletion; otherwise it stays visible so
                        // the user can see the failure instead of a fake success.
                        if (failures == 0) selectedIds = emptySet()
                    }
                },
                modifier = Modifier.fillMaxWidth()
            ) { Text("حذف", color = XArtColors.Danger) }
            TextButton(
                onClick = { confirmDelete = false },
                modifier = Modifier.fillMaxWidth()
            ) { Text("لغو", color = XArtColors.Text) }
            Spacer(Modifier.height(20.dp))
        }
    }

    // ---- top-corner account switcher (Telegram X pattern) ----
    if (showSwitcher) {
        AccountSwitcherSheet(
            accounts = accounts,
            onDismiss = { showSwitcher = false },
            onSelect = { id -> scope.launch { app.container.accountManager.setActive(id) } },
            onAddAccount = { showLogin = true },
            onOpenAccounts = onOpenAccounts
        )
    }
    if (showLogin) {
        LoginFlowDialog(
            onDismiss = { showLogin = false },
            onDone = { showLogin = false },
            onError = { /* LoginFlowDialog already displays real server errors */ }
        )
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
            .clip(RoundedCornerShape(16.dp))
            .background(if (selected) Color.White else Color.Transparent)
            .clickable(onClick = onClick)
            .padding(vertical = 6.dp, horizontal = 4.dp),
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
private fun BatchAction(
    label: String,
    tint: Color,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
    icon: @Composable () -> Unit
) {
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(16.dp))
            .clickable(onClick = onClick)
            .padding(vertical = 4.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        icon()
        Spacer(Modifier.height(3.dp))
        Text(label, color = tint, fontSize = 10.sp, maxLines = 1)
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun ChatRow(
    chat: Chat,
    account: com.xart.sh.manager.data.ShadAccount?,
    selected: Boolean,
    selecting: Boolean,
    onClick: () -> Unit,
    onLongPress: () -> Unit
) {
    Column {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(
                    if (selected) XArtColors.Accent.copy(alpha = 0.14f) else Color.Transparent
                )
                .combinedClickable(onClick = onClick, onLongClick = onLongPress)
                .padding(horizontal = 14.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box {
                Avatar(name = chat.title, seed = chat.id, online = chat.isOnline, size = 48)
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
                        TgIcon(R.drawable.list_mute, contentDescription = "بی‌صدا", tint = XArtColors.Text2, modifier = Modifier.size(15.dp))
                        Spacer(Modifier.width(4.dp))
                    }
                    Text(
                        text = chat.title,
                        color = XArtColors.Text,
                        fontSize = 16.sp,
                        fontWeight = FontWeight.Medium,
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
                            modifier = Modifier.size(15.dp)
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
            if (selecting) {
                Box(
                    modifier = Modifier
                        .size(24.dp)
                        .clip(CircleShape)
                        .background(if (selected) XArtColors.Accent else Color.Transparent)
                        .border(
                            1.5.dp,
                            if (selected) XArtColors.Accent else XArtColors.Text2.copy(alpha = 0.6f),
                            CircleShape
                        ),
                    contentAlignment = Alignment.Center
                ) {
                    if (selected) {
                        Icon(Icons.Filled.Check, contentDescription = null, tint = Color.White, modifier = Modifier.size(15.dp))
                    }
                }
            } else {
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
                                .padding(horizontal = 6.dp, vertical = 1.dp)
                        ) {
                            Text("${chat.unreadCount}", color = Color.White, fontSize = 10.sp, fontWeight = FontWeight.Bold)
                        }
                    }
                }
            }
        }
        // Hairline divider indented past the avatar (Telegram pattern).
        Box(
            Modifier
                .fillMaxWidth()
                .padding(start = 74.dp)
                .height(1.dp)
                .background(XArtColors.Divider.copy(alpha = 0.55f))
        )
    }
}

@Composable
private fun AccountChip(label: String, selected: Boolean, onClick: () -> Unit) {
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(16.dp))
            .background(if (selected) XArtColors.Accent else XArtColors.Surface2.copy(alpha = 0.55f))
            .border(1.dp, XArtColors.Divider.copy(alpha = 0.45f), RoundedCornerShape(16.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 6.dp)
    ) {
        Text(
            label,
            color = if (selected) Color.White else XArtColors.Text,
            fontSize = 12.sp,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
            maxLines = 1
        )
    }
}
