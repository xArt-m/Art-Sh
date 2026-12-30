@file:OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)

package com.xart.sh.manager.tgx

import android.net.Uri
import android.provider.OpenableColumns
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AttachFile
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.DateRange
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.DoneAll
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Error
import androidx.compose.material.icons.filled.Reply
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Send
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.xart.sh.manager.R
import com.xart.sh.manager.core.AppResult
import com.xart.sh.manager.data.Chat
import com.xart.sh.manager.notifications.OpenChatTracker
import com.xart.sh.manager.tgx.ShadUiAdapter.UiChat
import com.xart.sh.manager.tgx.ShadUiAdapter.UiDelivery
import com.xart.sh.manager.tgx.ShadUiAdapter.UiMessage
import com.xart.sh.manager.ui.components.AccountAvatarBadge
import com.xart.sh.manager.ui.components.Avatar
import com.xart.sh.manager.ui.components.LocalApp
import com.xart.sh.manager.ui.components.PhoneAwareText
import com.xart.sh.manager.ui.components.TgIcon
import com.xart.sh.manager.ui.components.copyToClipboard
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Telegram X conversation screen backed exclusively by the Shad engine.
 * Header with real contact info, grouped bubbles with day separators, honest
 * delivery ticks, progressive older-history loading, message action menu,
 * and a composer whose Emoji slot is replaced by Quick Messages.
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
fun TgxChatScreen(
    chatId: String,
    onBack: () -> Unit,
    onOpenProfile: (String) -> Unit
) {
    val app = LocalApp()
    val scope = rememberCoroutineScope()
    val ctx = LocalContext.current
    val snackbar = remember { SnackbarHostState() }
    val c = Tgx.colors

    val chatEntity by app.container.messaging.observeChat(chatId).collectAsState(initial = null)
    val messages by app.container.messaging.observeMessages(chatId).collectAsState(initial = emptyList())
    val uiMessages = remember(messages) { messages.map(ShadUiAdapter::message) }
    val accounts by app.container.accountManager.observeAccounts().collectAsState(initial = emptyList())
    val accountById = remember(accounts) { accounts.associateBy { it.id } }
    val uiChat = remember(chatEntity, accounts) {
        chatEntity?.let { ShadUiAdapter.chat(it, accounts.firstOrNull { a -> a.id == it.accountId }) }
    }
    val phoneSource by app.container.prefs.phoneSource.collectAsState(initial = "CONTACT")

    var input by remember { mutableStateOf("") }
    var replyTo by remember { mutableStateOf<UiMessage?>(null) }
    var selected by remember { mutableStateOf<UiMessage?>(null) }
    var editTarget by remember { mutableStateOf<UiMessage?>(null) }
    var editText by remember { mutableStateOf("") }
    var showQuick by remember { mutableStateOf(false) }
    var confirmDelete by remember { mutableStateOf<UiMessage?>(null) }
    var headerMenu by remember { mutableStateOf(false) }
    var searchOpen by remember { mutableStateOf(false) }
    var searchQuery by remember { mutableStateOf("") }
    var historyLimit by remember { mutableStateOf(50) }
    var loadingOlder by remember { mutableStateOf(false) }
    var attachOpen by remember { mutableStateOf(false) }
    var muted by remember { mutableStateOf(false) }
    val listState = rememberLazyListState()

    LaunchedEffect(chatId) {
        val entity = app.container.messaging.chatById(chatId)
        muted = entity?.isMuted == true
        app.container.pendingDraft.remove(chatId)?.let { if (it.isNotBlank()) input = it }
        val acc = entity?.let { app.container.messaging.accountById(it.accountId) }
        if (acc != null && entity != null) {
            runCatching { withContext(Dispatchers.IO) { app.container.messaging.syncHistory(acc, entity.shadGuid, 50) } }
        }
        // Real read confirmation in Shad via seenChats; errors are never hidden.
        when (val res = withContext(Dispatchers.IO) { app.container.messaging.markRead(chatId) }) {
            is AppResult.Err -> snackbar.showSnackbar(res.message)
            is AppResult.Ok -> Unit
        }
    }

    DisposableEffect(chatId) {
        OpenChatTracker.openChatId = chatId
        onDispose { if (OpenChatTracker.openChatId == chatId) OpenChatTracker.openChatId = null }
    }

    fun loadOlder() {
        val entity = chatEntity ?: return
        if (loadingOlder || historyLimit >= 400) return
        val acc = accountById[entity.accountId] ?: return
        loadingOlder = true
        scope.launch {
            val next = (historyLimit + 50).coerceAtMost(400)
            val res = runCatching {
                withContext(Dispatchers.IO) { app.container.messaging.syncHistory(acc, entity.shadGuid, next) }
            }
            if (res.isSuccess) historyLimit = next
            else snackbar.showSnackbar("بارگذاری تاریخچه قدیمی‌تر ناموفق بود")
            loadingOlder = false
        }
    }

    val atTop by remember {
        derivedStateOf { listState.firstVisibleItemIndex == 0 && listState.firstVisibleItemScrollOffset < 40 }
    }
    LaunchedEffect(atTop) { if (atTop && uiMessages.size >= historyLimit) loadOlder() }

    LaunchedEffect(uiMessages.size) {
        if (uiMessages.isNotEmpty() && !searchOpen) {
            runCatching { listState.animateScrollToItem(uiMessages.lastIndex) }
        }
    }

    BackHandler(enabled = searchOpen) {
        searchOpen = false
        searchQuery = ""
    }

    val filePicker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri: Uri? ->
        if (uri == null || chatEntity == null) return@rememberLauncherForActivityResult
        val name = ctx.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cur ->
            if (cur.moveToFirst()) cur.getString(0) ?: "file" else "file"
        } ?: "file"
        val bytes = runCatching { ctx.contentResolver.openInputStream(uri)?.use { it.readBytes() } }.getOrNull()
        if (bytes == null) {
            scope.launch { snackbar.showSnackbar("خواندن فایل ناموفق بود") }
            return@rememberLauncherForActivityResult
        }
        val mime = ctx.contentResolver.getType(uri) ?: "application/octet-stream"
        scope.launch {
            when (val res = withContext(Dispatchers.IO) {
                app.container.messaging.sendFile(chatId, bytes, name, mime)
            }) {
                is AppResult.Err -> snackbar.showSnackbar(res.message)
                is AppResult.Ok -> Unit
            }
        }
    }

    fun sendText() {
        val text = input.trim()
        if (text.isBlank()) return
        input = ""
        val reply = replyTo
        replyTo = null
        scope.launch {
            val replyDomain = reply?.let { r -> messages.firstOrNull { it.id == r.id } }
            when (val res = withContext(Dispatchers.IO) {
                app.container.messaging.sendText(chatId, text, replyDomain)
            }) {
                is AppResult.Err -> snackbar.showSnackbar(res.message)
                is AppResult.Ok -> Unit
            }
        }
    }

    Scaffold(
        snackbarHost = { SnackbarHost(snackbar) },
        containerColor = c.bg,
        topBar = {
            if (searchOpen) {
                Row(
                    modifier = Modifier.fillMaxWidth().background(c.header).padding(horizontal = 6.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    IconButton(onClick = { searchOpen = false; searchQuery = "" }) {
                        TgIcon(R.drawable.ic_ab_back, "بازگشت", tint = c.accent, modifier = Modifier.size(24.dp))
                    }
                    OutlinedTextField(
                        value = searchQuery, onValueChange = { searchQuery = it },
                        placeholder = { Text("جستجو در پیام‌ها", color = c.muted, fontSize = 14.sp) },
                        singleLine = true, modifier = Modifier.weight(1f),
                        colors = TextFieldDefaults.colors(
                            focusedContainerColor = Color.Transparent, unfocusedContainerColor = Color.Transparent,
                            focusedIndicatorColor = Color.Transparent, unfocusedIndicatorColor = Color.Transparent
                        )
                    )
                    IconButton(onClick = { searchOpen = false; searchQuery = "" }) {
                        Icon(Icons.Filled.Close, "بستن", tint = c.muted)
                    }
                }
            } else {
                Row(
                    modifier = Modifier.fillMaxWidth().background(c.header).padding(horizontal = 4.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    IconButton(onClick = onBack) {
                        TgIcon(R.drawable.ic_ab_back, "بازگشت", tint = c.accent, modifier = Modifier.size(24.dp))
                    }
                    Row(
                        modifier = Modifier.weight(1f).clickable { uiChat?.let { onOpenProfile(it.id) } },
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Box {
                            Avatar(name = uiChat?.title ?: "؟", seed = chatId,
                                online = uiChat?.isOnline == true, size = 38)
                            accountById[chatEntity?.accountId]?.let { acc ->
                                AccountAvatarBadge(
                                    accountName = acc.displayName.ifBlank { acc.phone },
                                    accountId = acc.id,
                                    modifier = Modifier.align(Alignment.BottomStart)
                                )
                            }
                        }
                        Spacer(Modifier.width(10.dp))
                        Column {
                            Text(
                                uiChat?.title ?: "…", color = c.text, fontSize = 15.sp,
                                fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                when {
                                    uiChat?.isOnline == true -> "آنلاین"
                                    (uiChat?.contactUsername?.isNotBlank() == true) -> "@${uiChat!!.contactUsername}"
                                    (uiChat?.ownerLabel?.isNotBlank() == true) -> "حساب: ${uiChat!!.ownerLabel}"
                                    else -> "پیام‌رسان شاد"
                                },
                                color = if (uiChat?.isOnline == true) c.online else c.muted, fontSize = 11.sp
                            )
                        }
                    }
                    IconButton(onClick = { searchOpen = true }) {
                        Icon(Icons.Filled.Search, "جستجو", tint = c.accent)
                    }
                    Box {
                        IconButton(onClick = { headerMenu = true }) {
                            TgIcon(R.drawable.ic_ab_other, "منو", tint = c.accent, modifier = Modifier.size(24.dp))
                        }
                        DropdownMenu(expanded = headerMenu, onDismissRequest = { headerMenu = false }) {
                            DropdownMenuItem(text = { Text("اطلاعات مخاطب") }, onClick = {
                                headerMenu = false; onOpenProfile(chatId)
                            })
                            DropdownMenuItem(text = {
                                Text(if (muted) "باصدا کردن گفتگو" else "بی‌صدا کردن گفتگو")
                            }, onClick = {
                                headerMenu = false
                                scope.launch {
                                    chatEntity?.let { app.container.messaging.setMuted(listOf(it.id), !muted) }
                                    muted = !muted
                                }
                            })
                            DropdownMenuItem(text = { Text("حذف تاریخچه در شاد") }, onClick = {
                                headerMenu = false
                                scope.launch {
                                    when (val res = withContext(Dispatchers.IO) {
                                        app.container.messaging.deleteConversation(chatId)
                                    }) {
                                        is AppResult.Err -> snackbar.showSnackbar(res.message)
                                        is AppResult.Ok -> onBack()
                                    }
                                }
                            })
                        }
                    }
                }
            }
        },
        bottomBar = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(c.header)
                    .imePadding()
                    .navigationBarsPadding()
            ) {
                if (replyTo != null) {
                    Row(
                        modifier = Modifier.fillMaxWidth().background(c.surface).padding(horizontal = 14.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(Icons.Filled.Reply, null, tint = c.accent, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(8.dp))
                        Text(
                            "پاسخ به: ${replyTo!!.text.take(60)}", color = c.muted, fontSize = 12.sp,
                            maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f)
                        )
                        IconButton(onClick = { replyTo = null }, modifier = Modifier.size(24.dp)) {
                            Icon(Icons.Filled.Close, null, tint = c.muted, modifier = Modifier.size(16.dp))
                        }
                    }
                }
                Row(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 6.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    // xArt Sh: Emoji button replaced by Quick Messages.
                    IconButton(onClick = { showQuick = true }, modifier = Modifier.size(42.dp)) {
                        TgIcon(R.drawable.msg_saved, "پیام‌های آماده", tint = c.accent, modifier = Modifier.size(24.dp))
                    }
                    Box(modifier = Modifier.weight(1f)) {
                        OutlinedTextField(
                            value = input, onValueChange = { input = it },
                            placeholder = { Text("پیام…", color = c.muted) },
                            modifier = Modifier.fillMaxWidth(),
                            maxLines = 5,
                            shape = RoundedCornerShape(22.dp),
                            colors = TextFieldDefaults.colors(
                                focusedContainerColor = c.input, unfocusedContainerColor = c.input,
                                focusedIndicatorColor = Color.Transparent, unfocusedIndicatorColor = Color.Transparent
                            )
                        )
                        Box {
                            IconButton(onClick = { attachOpen = true }, modifier = Modifier.size(40.dp)) {
                                Icon(Icons.Filled.AttachFile, "پیوست", tint = c.muted, modifier = Modifier.size(20.dp))
                            }
                            DropdownMenu(expanded = attachOpen, onDismissRequest = { attachOpen = false }) {
                                DropdownMenuItem(text = { Text("گالری / ویدیو / فایل") }, onClick = {
                                    attachOpen = false; filePicker.launch("*/*")
                                })
                            }
                        }
                    }
                    IconButton(
                        onClick = { if (input.isBlank()) attachOpen = true else sendText() },
                        modifier = Modifier.size(42.dp)
                    ) {
                        Icon(
                            if (input.isBlank()) Icons.Filled.AttachFile else Icons.Filled.Send,
                            contentDescription = if (input.isBlank()) "پیوست" else "ارسال",
                            tint = c.accent, modifier = Modifier.size(22.dp)
                        )
                    }
                }
            }
        }
    ) { padding ->
        val q = searchQuery.trim()
        val shown = if (q.isEmpty()) uiMessages else uiMessages.filter { it.text.contains(q, true) }
        val rows: List<Any> = shown.groupBy { ShadUiAdapter.dayKey(it.timestamp) }
            .entries.flatMap { (day, msgs) -> listOf<Any>(day) + msgs }

        LazyColumn(
            state = listState,
            modifier = Modifier.fillMaxSize().padding(padding).padding(horizontal = 8.dp),
            contentPadding = PaddingValues(vertical = 6.dp)
        ) {
            item(key = "older-loader") {
                if (q.isEmpty() && historyLimit < 400) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp),
                        horizontalArrangement = Arrangement.Center,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        if (loadingOlder) {
                            CircularProgressIndicator(modifier = Modifier.size(18.dp), color = c.accent, strokeWidth = 2.dp)
                        } else {
                            TextButton(onClick = { loadOlder() }) {
                                Text("بارگذاری پیام‌های قدیمی‌تر", color = c.accent, fontSize = 12.sp)
                            }
                        }
                    }
                }
            }
            items(rows, key = { row ->
                when (row) {
                    is Long -> "day-$row"
                    is UiMessage -> row.id
                    else -> row.hashCode().toString()
                }
            }) { row ->
                when (row) {
                    is Long -> DatePill(ShadUiAdapter.dayLabel(row))
                    is UiMessage -> TgxBubble(
                        message = row,
                        onLongPress = { selected = row },
                        onPhoneTap = { phone ->
                            // One-tap real phone insertion into composer, never auto-sent.
                            input = phone
                        }
                    )
                }
            }
        }
    }

    // ---- Message action sheet ----
    if (selected != null) {
        val m = selected!!
        ModalBottomSheet(onDismissRequest = { selected = null }, containerColor = c.surface) {
            Column(modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp).padding(bottom = 20.dp)) {
                Text(m.text.take(160).ifBlank { m.fileName.ifBlank { "پیام" } }, color = c.text, fontSize = 13.sp,
                    maxLines = 3, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(8.dp))
                ActionRow(Icons.Filled.Reply, "پاسخ") { replyTo = m; selected = null }
                ActionRow(Icons.Filled.ContentCopy, "کپی متن") {
                    copyToClipboard(ctx, m.text); selected = null
                }
                if (m.isMine && m.text.isNotBlank() && m.shadMessageId.isNotBlank()) {
                    ActionRow(Icons.Filled.Edit, "ویرایش در شاد") {
                        editTarget = m; editText = m.text; selected = null
                    }
                }
                if (m.shadMessageId.isNotBlank()) {
                    ActionRow(Icons.Filled.Delete, "حذف واقعی در شاد", danger = true) {
                        confirmDelete = m; selected = null
                    }
                }
                ActionRow(Icons.Filled.DateRange, "جزئیات پیام") {
                    scope.launch {
                        snackbar.showSnackbar("حساب: ${m.accountId.take(8)}… • شناسه شاد: ${m.shadMessageId.ifBlank { "—" }} • وضعیت: ${m.status}")
                    }
                    selected = null
                }
            }
        }
    }

    if (confirmDelete != null) {
        val m = confirmDelete!!
        AlertDialog(
            onDismissRequest = { confirmDelete = null },
            title = { Text("حذف پیام") },
            text = { Text("این پیام با حساب مالک گفتگو از سرور شاد حذف می‌شود.") },
            confirmButton = {
                TextButton(onClick = {
                    confirmDelete = null
                    scope.launch {
                        val entity = chatEntity ?: return@launch
                        val original = messages.firstOrNull { it.id == m.id } ?: return@launch
                        when (val res = withContext(Dispatchers.IO) {
                            app.container.messaging.deleteMessage(original)
                        }) {
                            is AppResult.Err -> snackbar.showSnackbar(res.message)
                            is AppResult.Ok -> Unit
                        }
                    }
                }) { Text("حذف", color = c.danger) }
            },
            dismissButton = { TextButton(onClick = { confirmDelete = null }) { Text("لغو", color = c.text) } }
        )
    }

    if (editTarget != null) {
        AlertDialog(
            onDismissRequest = { editTarget = null },
            title = { Text("ویرایش پیام در شاد") },
            text = {
                OutlinedTextField(value = editText, onValueChange = { editText = it }, modifier = Modifier.fillMaxWidth())
            },
            confirmButton = {
                TextButton(onClick = {
                    val target = editTarget!!
                    val newText = editText.trim()
                    editTarget = null
                    if (newText.isBlank()) return@TextButton
                    scope.launch {
                        val original = messages.firstOrNull { it.id == target.id } ?: return@launch
                        when (val res = withContext(Dispatchers.IO) {
                            app.container.messaging.editMessage(original, newText)
                        }) {
                            is AppResult.Err -> snackbar.showSnackbar(res.message)
                            is AppResult.Ok -> Unit
                        }
                    }
                }) { Text("ذخیره", color = c.accent) }
            },
            dismissButton = { TextButton(onClick = { editTarget = null }) { Text("لغو", color = c.text) } }
        )
    }

    if (showQuick && uiChat != null) {
        val accPhone = accountById[chatEntity?.accountId]?.phone.orEmpty()
        TgxQuickMessagesSheet(
            previewExpander = { body -> ShadUiAdapter.expandQuickTemplate(body, uiChat, accPhone, phoneSource) },
            onPick = { input = it },
            onDismiss = { showQuick = false }
        )
    }
}

@Composable
private fun DatePill(label: String) {
    val c = Tgx.colors
    Box(
        modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            label, color = Color.White, fontSize = 11.sp,
            modifier = Modifier.clip(RoundedCornerShape(14.dp)).background(c.accent.copy(alpha = 0.85f))
                .padding(horizontal = 12.dp, vertical = 4.dp)
        )
    }
}

@Composable
private fun ActionRow(icon: androidx.compose.ui.graphics.vector.ImageVector, label: String,
                      danger: Boolean = false, onClick: () -> Unit) {
    val c = Tgx.colors
    Row(
        modifier = Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 12.dp, vertical = 11.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        Icon(icon, null, tint = if (danger) c.danger else c.accent, modifier = Modifier.size(20.dp))
        Text(label, color = if (danger) c.danger else c.text, fontSize = 15.sp)
    }
}

@Composable
private fun TgxBubble(
    message: UiMessage,
    onLongPress: () -> Unit,
    onPhoneTap: (String) -> Unit
) {
    val c = Tgx.colors
    val mine = message.isMine
    val bubble = if (mine) c.ownBubble else c.otherBubble
    val textColor = if (mine) c.ownText else c.otherText
    val shape = if (mine)
        RoundedCornerShape(topStart = 14.dp, topEnd = 14.dp, bottomStart = 14.dp, bottomEnd = 4.dp)
    else
        RoundedCornerShape(topStart = 14.dp, topEnd = 14.dp, bottomStart = 4.dp, bottomEnd = 14.dp)

    Row(
        modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp),
        horizontalArrangement = if (mine) Arrangement.End else Arrangement.Start
    ) {
        Column(
            modifier = Modifier
                .widthIn(max = 290.dp)
                .clip(shape)
                .background(bubble)
                .combinedClickable(onClick = {}, onLongClick = onLongPress)
                .padding(horizontal = 11.dp, vertical = 7.dp)
        ) {
            if (message.replyToText != null) {
                Text(
                    message.replyToText, color = c.accent, fontSize = 11.sp, maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier
                        .border(2.dp, c.accent, RoundedCornerShape(3.dp))
                        .padding(start = 6.dp, bottom = 3.dp)
                )
            }
            if (message.text.isNotBlank()) {
                PhoneAwareText(text = message.text, color = textColor, onPhoneTap = onPhoneTap)
            }
            if (message.fileName.isNotBlank()) {
                Text("📎 ${message.fileName}", color = textColor, fontSize = 12.sp)
            }
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.align(Alignment.End)) {
                if (message.isEdited) {
                    Text("ویرایش‌شده", color = textColor.copy(alpha = 0.6f), fontSize = 10.sp)
                    Spacer(Modifier.width(4.dp))
                }
                Text(ShadUiAdapter.formatMessageTime(message.timestamp),
                    color = textColor.copy(alpha = 0.65f), fontSize = 10.sp)
                if (mine) {
                    Spacer(Modifier.width(4.dp))
                    DeliveryTick(message.status, textColor, c)
                }
            }
        }
    }
}

@Composable
private fun DeliveryTick(status: UiDelivery, base: Color, c: TgxPalette) {
    when (status) {
        UiDelivery.FAILED -> {
            Icon(Icons.Filled.Error, contentDescription = "ارسال ناموفق", tint = c.danger, modifier = Modifier.size(12.dp))
            Spacer(Modifier.width(2.dp))
            Text("ناموفق", color = c.danger, fontSize = 9.sp)
        }
        UiDelivery.PENDING -> Icon(Icons.Filled.DateRange, contentDescription = "در حال ارسال",
            tint = base.copy(alpha = 0.4f), modifier = Modifier.size(12.dp))
        UiDelivery.SENT -> Icon(Icons.Filled.Check, contentDescription = "ارسال شد",
            tint = base.copy(alpha = 0.7f), modifier = Modifier.size(13.dp))
        UiDelivery.DELIVERED, UiDelivery.READ -> Icon(Icons.Filled.DoneAll,
            contentDescription = if (status == UiDelivery.READ) "خوانده شد" else "تحویل شد",
            tint = c.accent, modifier = Modifier.size(14.dp))
    }
}
