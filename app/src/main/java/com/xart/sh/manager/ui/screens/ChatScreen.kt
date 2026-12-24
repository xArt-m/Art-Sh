@file:OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
package com.xart.sh.manager.ui.screens

import androidx.compose.foundation.background
import java.util.Locale
import java.util.Calendar
import java.text.SimpleDateFormat
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.material.icons.filled.Videocam
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Reply
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.EmojiEmotions
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.DateRange
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.clickable
import androidx.compose.foundation.border
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.compose.rememberLauncherForActivityResult
import android.provider.OpenableColumns
import androidx.compose.foundation.combinedClickable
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
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.AttachFile
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.DoneAll
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Forward
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Send
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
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
import androidx.compose.material3.rememberModalBottomSheetState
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.xart.sh.manager.core.PhoneDetector
import com.xart.sh.manager.data.Message
import com.xart.sh.manager.data.MessageStatus
import com.xart.sh.manager.ui.components.AccountBadge
import com.xart.sh.manager.ui.components.Avatar
import com.xart.sh.manager.ui.components.PhoneAwareText
import com.xart.sh.manager.ui.components.formatTime
import com.xart.sh.manager.ui.theme.XArtColors
import kotlinx.coroutines.launch
import com.xart.sh.manager.ui.theme.AppTheme
import com.xart.sh.manager.core.TelegramThemeParser
import java.io.File
import kotlinx.coroutines.withContext
import kotlinx.coroutines.Dispatchers

/**
 * Private conversation screen (Telegram-style chat architecture):
 * header with contact + owning account, message bubbles with grouping,
 * long-press context menu (reply/copy/forward/delete/edit/select),
 * composer with attachment, voice, general quick messages and
 * phone-based quick replies.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ChatScreen(
    chatId: String,
    onBack: () -> Unit,
    onOpenProfile: (String) -> Unit
) {
    val app = LocalApp()
    val scope = rememberCoroutineScope()
    val snackbar = remember { SnackbarHostState() }
    val context = LocalContext.current

    var currentChat by remember { mutableStateOf<com.xart.sh.manager.data.Chat?>(null) }
    LaunchedEffect(chatId) {
        currentChat = app.container.messaging.chatById(chatId)
    }
    val messages by app.container.messaging.observeMessages(chatId).collectAsState(initial = emptyList())
    val quickMessages by app.container.db.templateDao().observeQuickMessages()
        .collectAsState(initial = emptyList())
    val phoneReplies by app.container.db.templateDao().observePhoneReplies()
        .collectAsState(initial = emptyList())

    var input by remember { mutableStateOf("") }
    var replyTo by remember { mutableStateOf<Message?>(null) }
    var selected by remember { mutableStateOf<Message?>(null) }
    var editTarget by remember { mutableStateOf<Message?>(null) }
    var editText by remember { mutableStateOf("") }
    var showQuick by remember { mutableStateOf(false) }
    var phoneReplyFor by remember { mutableStateOf<String?>(null) }
    var headerMenu by remember { mutableStateOf(false) }
    var confirmDelete by remember { mutableStateOf<Message?>(null) }
    var attachMenuOpen by remember { mutableStateOf(false) }
    var searchOpen by remember { mutableStateOf(false) }
    var searchQuery by remember { mutableStateOf("") }
    var searchFrom by remember { mutableStateOf(0L) }
    var searchDecorationOpen by remember { mutableStateOf(false) }
    var forwardTarget by remember { mutableStateOf<Message?>(null) }

    val listState = rememberLazyListState()
    LaunchedEffect(messages.size) {
        if (messages.isNotEmpty()) listState.animateScrollToItem(messages.lastIndex)
    }
    LaunchedEffect(chatId) {
        app.container.messaging.markRead(chatId)
    }

    var account by remember { mutableStateOf<com.xart.sh.manager.data.ShadAccount?>(null) }
    LaunchedEffect(currentChat?.accountId) {
        val cid = currentChat?.accountId ?: return@LaunchedEffect
        account = app.container.messaging.accountById(cid)
    }

    fun applyThemeFromMessage(msg: Message) {
        scope.launch {
            snackbar.showSnackbar("در حال دریافت فایل تم…")
            val name = msg.fileName.ifBlank { "theme.attheme" }
            val bytes = withContext(Dispatchers.IO) {
                runCatching {
                    val local = msg.localPath.takeIf { it.isNotBlank() }?.let { File(it) }
                    if (local != null && local.exists()) local.readBytes()
                    else app.container.messaging.downloadMessageFile(msg)
                }.getOrNull()
            }
            if (bytes == null) {
                snackbar.showSnackbar("دریافت فایل تم ناموفق بود؛ از تنظیمات هم می‌توانید تم وارد کنید.")
            } else {
                val parsed = TelegramThemeParser.parse(bytes, name)
                if (parsed == null || parsed.colors.isEmpty()) {
                    snackbar.showSnackbar("این فایل یک تم معتبر تلگرام نیست.")
                } else {
                    app.container.prefs.importCustomTheme(bytes, name)
                    app.container.prefs.setTheme(AppTheme.CUSTOM)
                    snackbar.showSnackbar("تم «" + parsed.name + "» روی کل برنامه اعمال شد.")
                }
            }
        }
    }

    val filePicker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) {
            scope.launch {
                try {
                    val bytes = context.contentResolver.openInputStream(uri)?.readBytes()
                    if (bytes == null) {
                        snackbar.showSnackbar("خواندن فایل ناموفق بود.")
                    } else {
                        var name = "file"
                        context.contentResolver.query(uri, null, null, null, null)?.use { c ->
                            val idx = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                            if (idx >= 0 && c.moveToFirst()) name = c.getString(idx) ?: name
                        }
                        val mime = context.contentResolver.getType(uri) ?: "application/octet-stream"
                        val caption = input.trim()
                        input = ""
                        val res = app.container.messaging.sendFile(chatId, bytes, name, mime, caption)
                        if (res is com.xart.sh.manager.core.AppResult.Err) snackbar.showSnackbar(res.message)
                        else snackbar.showSnackbar("فایل ارسال شد.")
                    }
                } catch (e: Exception) {
                    snackbar.showSnackbar(e.message ?: "ارسال فایل ناموفق بود.")
                }
            }
        }
    }

    Scaffold(
        snackbarHost = { SnackbarHost(snackbar) },
        containerColor = XArtColors.ChatBg,
        topBar = {
            if (searchOpen) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 8.dp, vertical = 8.dp)
                        .clip(RoundedCornerShape(30.dp))
                        .background(XArtColors.Surface.copy(alpha = 0.97f))
                        .padding(horizontal = 4.dp, vertical = 2.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    IconButton(onClick = { searchOpen = false; searchQuery = ""; searchFrom = 0L }) {
                        Icon(Icons.Filled.ArrowBack, contentDescription = "بازگشت", tint = XArtColors.Text)
                    }
                    OutlinedTextField(
                        value = searchQuery,
                        onValueChange = { searchQuery = it },
                        placeholder = { Text("جستجو در پیام‌ها") },
                        modifier = Modifier.weight(1f),
                        singleLine = true,
                        shape = RoundedCornerShape(24.dp),
                        colors = TextFieldDefaults.colors(
                            focusedContainerColor = Color.Transparent,
                            unfocusedContainerColor = Color.Transparent,
                            focusedIndicatorColor = Color.Transparent,
                            unfocusedIndicatorColor = Color.Transparent
                        )
                    )
                    IconButton(onClick = { searchDecorationOpen = true }) {
                        Icon(Icons.Filled.DateRange, contentDescription = "تقویم", tint = XArtColors.Text2)
                    }
                }
            } else {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 10.dp, vertical = 8.dp)
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(30.dp))
                            .background(XArtColors.Surface.copy(alpha = 0.97f))
                            .padding(horizontal = 6.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        IconButton(onClick = onBack) {
                            Icon(Icons.Filled.ArrowBack, contentDescription = "بازگشت", tint = XArtColors.Text)
                        }
                        Row(
                            modifier = Modifier
                                .weight(1f)
                                .combinedClickable(
                                    onClick = { currentChat?.let { onOpenProfile(it.id) } },
                                    onLongClick = {}
                                ),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Box {
                                Avatar(name = currentChat?.title ?: "؟", seed = chatId, online = currentChat?.isOnline == true, size = 42)
                                account?.let { acc ->
                                    Box(
                                        modifier = Modifier
                                            .align(Alignment.BottomStart)
                                            .size(18.dp)
                                            .clip(CircleShape)
                                            .background(com.xart.sh.manager.ui.components.avatarColor(acc.id))
                                            .border(2.dp, XArtColors.Surface, CircleShape),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Text(
                                            text = (acc.displayName.ifBlank { acc.phone }).trim().firstOrNull()?.uppercase() ?: "?",
                                            color = Color.White,
                                            fontSize = 9.sp,
                                            fontWeight = FontWeight.Bold
                                        )
                                    }
                                }
                            }
                            Spacer(Modifier.width(10.dp))
                            Column {
                                Text(
                                    text = currentChat?.title ?: "…",
                                    color = XArtColors.Text,
                                    fontSize = 16.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Text(
                                    text = when {
                                        currentChat?.isTyping == true -> "در حال نوشتن…"
                                        currentChat?.isOnline == true -> "آنلاین"
                                        (currentChat?.lastSeenAt ?: 0L) > 0L -> "آخرین بازدید " + formatTime(currentChat!!.lastSeenAt)
                                        currentChat?.contactUsername?.isNotBlank() == true -> "@" + currentChat!!.contactUsername
                                        else -> "آخرین بازدید"
                                    },
                                    color = if (currentChat?.isOnline == true) XArtColors.Accent else XArtColors.Text2,
                                    fontSize = 12.sp
                                )
                            }
                        }
                        IconButton(onClick = { searchOpen = true }) {
                            Icon(Icons.Filled.Search, contentDescription = "جستجو", tint = XArtColors.Text)
                        }
                        Box {
                            IconButton(onClick = { headerMenu = true }) {
                                Icon(Icons.Filled.MoreVert, contentDescription = "منو", tint = XArtColors.Text)
                            }
                            DropdownMenu(expanded = headerMenu, onDismissRequest = { headerMenu = false }) {
                                DropdownMenuItem(
                                    text = { Text("پروفایل مخاطب") },
                                    onClick = { headerMenu = false; currentChat?.let { onOpenProfile(it.id) } }
                                )
                                DropdownMenuItem(
                                    text = { Text("جستجو در پیام‌ها") },
                                    onClick = { headerMenu = false; searchOpen = true }
                                )
                                DropdownMenuItem(
                                    text = { Text(if (currentChat?.isMuted == true) "با‌صدا کردن" else "بی‌صدا کردن") },
                                    onClick = {
                                        headerMenu = false
                                        val target = !(currentChat?.isMuted ?: false)
                                        scope.launch {
                                            app.container.messaging.setMuted(chatId, target)
                                            currentChat = app.container.messaging.chatById(chatId)
                                            snackbar.showSnackbar(if (target) "گفتگو بی‌صدا شد." else "گفتگو با‌صدا شد.")
                                        }
                                    }
                                )
                            }
                        }
                    }
                }
            }
        },
        bottomBar = {
            Column(modifier = Modifier.fillMaxWidth()) {
                if (replyTo != null) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 10.dp, vertical = 4.dp)
                            .clip(RoundedCornerShape(18.dp))
                            .background(XArtColors.Surface.copy(alpha = 0.96f))
                            .padding(horizontal = 14.dp, vertical = 8.dp)
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = if (replyTo?.isMine == true) "شما" else (currentChat?.title ?: ""),
                                    color = XArtColors.Accent,
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.SemiBold
                                )
                                Text(
                                    text = replyTo?.text ?: "",
                                    color = XArtColors.Text2,
                                    fontSize = 13.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            IconButton(onClick = { replyTo = null }) {
                                Icon(Icons.Filled.Close, contentDescription = null, tint = XArtColors.Text2)
                            }
                        }
                    }
                }
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 8.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .size(48.dp)
                            .clip(CircleShape)
                            .background(XArtColors.Surface.copy(alpha = 0.96f))
                            .clickable { showQuick = true },
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            Icons.Filled.EmojiEmotions,
                            contentDescription = "ایموجی و پیام‌های آماده",
                            tint = XArtColors.Text2,
                            modifier = Modifier.size(26.dp)
                        )
                    }
                    OutlinedTextField(
                        value = input,
                        onValueChange = { input = it },
                        placeholder = { Text("پیام…") },
                        modifier = Modifier.weight(1f),
                        shape = RoundedCornerShape(28.dp),
                        singleLine = false,
                        maxLines = 5,
                        colors = TextFieldDefaults.colors(
                            focusedContainerColor = XArtColors.Surface.copy(alpha = 0.96f),
                            unfocusedContainerColor = XArtColors.Surface.copy(alpha = 0.96f),
                            focusedIndicatorColor = Color.Transparent,
                            unfocusedIndicatorColor = Color.Transparent
                        ),
                        leadingIcon = {
                            Box {
                                IconButton(onClick = { attachMenuOpen = true }) {
                                    Icon(Icons.Filled.AttachFile, contentDescription = "پیوست", tint = XArtColors.Text2)
                                }
                                DropdownMenu(expanded = attachMenuOpen, onDismissRequest = { attachMenuOpen = false }) {
                                    DropdownMenuItem(
                                        text = { Text("گالری") },
                                        leadingIcon = { Icon(Icons.Filled.Image, contentDescription = null) },
                                        onClick = { attachMenuOpen = false; filePicker.launch("image/*") }
                                    )
                                    DropdownMenuItem(
                                        text = { Text("ویدیو") },
                                        leadingIcon = { Icon(Icons.Filled.Videocam, contentDescription = null) },
                                        onClick = { attachMenuOpen = false; filePicker.launch("video/*") }
                                    )
                                    DropdownMenuItem(
                                        text = { Text("فایل") },
                                        leadingIcon = { Icon(Icons.Filled.Folder, contentDescription = null) },
                                        onClick = { attachMenuOpen = false; filePicker.launch("*/*") }
                                    )
                                }
                            }
                        }
                    )
                    Box(
                        modifier = Modifier
                            .size(48.dp)
                            .clip(CircleShape)
                            .background(XArtColors.Accent)
                            .clickable {
                                if (input.isBlank()) {
                                    scope.launch {
                                        snackbar.showSnackbar("ضبط صدا پس از تأیید پشتیبانی سرور فعال می‌شود.")
                                    }
                                } else {
                                    val text = input.trim()
                                    input = ""
                                    val reply = replyTo
                                    replyTo = null
                                    scope.launch {
                                        val res = app.container.messaging.sendText(chatId, text, reply)
                                        if (res is com.xart.sh.manager.core.AppResult.Err) snackbar.showSnackbar(res.message)
                                    }
                                }
                            },
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            if (input.isBlank()) Icons.Filled.Mic else Icons.Filled.Send,
                            contentDescription = if (input.isBlank()) "صدا" else "ارسال",
                            tint = Color.White,
                            modifier = Modifier.size(24.dp)
                        )
                    }
                }
            }
        }
    ) { padding ->
        val query = searchQuery.trim()
        val filtered = messages.filter { m ->
            (!searchOpen || query.isEmpty() || m.text.contains(query, ignoreCase = true)) &&
                (!searchOpen || searchFrom == 0L || m.timestamp >= searchFrom)
        }
        val rows: List<Any> = filtered.groupBy { dayStartMillis(it.timestamp) }
            .entries.flatMap { (day, msgs) -> listOf<Any>(day) + msgs }
        LazyColumn(
            state = listState,
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .padding(horizontal = 12.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            items(rows, key = { row ->
                when (row) {
                    is Long -> "day-$row"
                    is Message -> row.id
                    else -> row.hashCode().toString()
                }
            }) { row ->
                when (row) {
                    is Long -> DateSeparator(label = dayLabel(row))
                    is Message -> MessageBubble(
                        message = row,
                        onLongPress = { selected = row },
                        onPhoneTap = { phone -> phoneReplyFor = phone },
                        onApplyTheme = { applyThemeFromMessage(row) }
                    )
                }
            }
        }
    }

    // ---- long-press message menu (Telegram reaction row + actions) ----
    if (selected != null) {
        val msg = selected!!
        ModalBottomSheet(onDismissRequest = { selected = null }, sheetState = rememberModalBottomSheetState()) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp),
                horizontalArrangement = Arrangement.SpaceEvenly
            ) {
                val reactions = listOf("❤️", "👍", "😂", "😮", "😡", "👏")
                reactions.forEach { e ->
                    Box(
                        modifier = Modifier
                            .size(44.dp)
                            .clip(CircleShape)
                            .background(XArtColors.Surface2.copy(alpha = 0.55f))
                            .clickable {
                                selected = null
                                scope.launch {
                                    snackbar.showSnackbar("واکنش در شاد پشتیبانی نمی‌شود؛ در صورت نیاز پیام را پاسخ دهید.")
                                }
                            },
                        contentAlignment = Alignment.Center
                    ) {
                        Text(e, fontSize = 20.sp)
                    }
                }
            }
            Spacer(Modifier.height(8.dp))
            TextButton(onClick = { replyTo = msg; selected = null }, modifier = Modifier.fillMaxWidth()) {
                Icon(Icons.Filled.Reply, contentDescription = null, tint = XArtColors.Text2, modifier = Modifier.size(20.dp))
                Spacer(Modifier.width(12.dp))
                Text("پاسخ", color = XArtColors.Text, modifier = Modifier.weight(1f))
            }
            TextButton(onClick = {
                com.xart.sh.manager.ui.components.copyToClipboard(context, msg.text)
                selected = null
            }, modifier = Modifier.fillMaxWidth()) {
                Icon(Icons.Filled.ContentCopy, contentDescription = null, tint = XArtColors.Text2, modifier = Modifier.size(20.dp))
                Spacer(Modifier.width(12.dp))
                Text("کپی", color = XArtColors.Text, modifier = Modifier.weight(1f))
            }
            if (msg.isMine) {
                TextButton(onClick = { editTarget = msg; editText = msg.text; selected = null }, modifier = Modifier.fillMaxWidth()) {
                    Icon(Icons.Filled.Edit, contentDescription = null, tint = XArtColors.Text2, modifier = Modifier.size(20.dp))
                    Spacer(Modifier.width(12.dp))
                    Text("ویرایش", color = XArtColors.Text, modifier = Modifier.weight(1f))
                }
            }
            TextButton(onClick = { forwardTarget = msg; selected = null }, modifier = Modifier.fillMaxWidth()) {
                Icon(Icons.Filled.Forward, contentDescription = null, tint = XArtColors.Text2, modifier = Modifier.size(20.dp))
                Spacer(Modifier.width(12.dp))
                Text("بازنشر", color = XArtColors.Text, modifier = Modifier.weight(1f))
            }
            TextButton(onClick = { confirmDelete = msg; selected = null }, modifier = Modifier.fillMaxWidth()) {
                Icon(Icons.Filled.Delete, contentDescription = null, tint = XArtColors.Danger, modifier = Modifier.size(20.dp))
                Spacer(Modifier.width(12.dp))
                Text("حذف", color = XArtColors.Danger, modifier = Modifier.weight(1f))
            }
            Spacer(Modifier.height(24.dp))
        }
    }

    // ---- forward picker ----
    if (forwardTarget != null) {
        val msg = forwardTarget!!
        val allChats by app.container.messaging.observeChats().collectAsState(initial = emptyList())
        ModalBottomSheet(onDismissRequest = { forwardTarget = null }, sheetState = rememberModalBottomSheetState()) {
            Text("بازنشر به…", fontWeight = FontWeight.Bold, fontSize = 17.sp, modifier = Modifier.padding(16.dp))
            allChats.filter { it.accountId == msg.accountId && it.id != msg.chatId }.forEach { dest ->
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable {
                            forwardTarget = null
                            scope.launch {
                                val res = app.container.messaging.forwardMessage(msg, dest.id)
                                if (res is com.xart.sh.manager.core.AppResult.Err) snackbar.showSnackbar(res.message)
                                else snackbar.showSnackbar("پیام بازنشر شد.")
                            }
                        }
                        .padding(horizontal = 16.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Avatar(name = dest.title, seed = dest.id, size = 44)
                    Spacer(Modifier.width(12.dp))
                    Text(dest.title, color = XArtColors.Text, fontSize = 15.sp)
                }
            }
            Spacer(Modifier.height(24.dp))
        }
    }

    // ---- edit dialog ----
    if (editTarget != null) {
        AlertDialog(
            onDismissRequest = { editTarget = null },
            title = { Text("ویرایش پیام") },
            text = { OutlinedTextField(value = editText, onValueChange = { editText = it }, label = { Text("متن جدید") }) },
            confirmButton = {
                Button(onClick = {
                    val target = editTarget!!
                    val newText = editText
                    editTarget = null
                    scope.launch {
                        val res = app.container.messaging.editMessage(target, newText)
                        if (res is com.xart.sh.manager.core.AppResult.Err) snackbar.showSnackbar(res.message)
                    }
                }) { Text("ذخیره") }
            },
            dismissButton = { TextButton(onClick = { editTarget = null }) { Text("لغو") } }
        )
    }

    // ---- delete confirm ----
    if (confirmDelete != null) {
        AlertDialog(
            onDismissRequest = { confirmDelete = null },
            title = { Text("حذف پیام؟") },
            text = { Text("این پیام از گفتگو حذف می‌شود.") },
            confirmButton = {
                Button(
                    onClick = {
                        val target = confirmDelete!!
                        confirmDelete = null
                        scope.launch {
                            val res = app.container.messaging.deleteMessage(target)
                            if (res is com.xart.sh.manager.core.AppResult.Err) snackbar.showSnackbar(res.message)
                        }
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = XArtColors.Danger)
                ) { Text("حذف") }
            },
            dismissButton = { TextButton(onClick = { confirmDelete = null }) { Text("لغو") } }
        )
    }

    // ---- emoji + general quick messages sheet ----
    if (showQuick) {
        ModalBottomSheet(onDismissRequest = { showQuick = false }, sheetState = rememberModalBottomSheetState()) {
            Text("ایموجی", fontWeight = FontWeight.Bold, fontSize = 17.sp, modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp))
            val emojis = listOf("😀", "😂", "😍", "😎", "😢", "😡", "👍", "👏", "🙏", "❤️", "🔥", "🎉", "✅", "⭐", "💯", "🤔", "😴", "🥳", "😘", "🤣", "👌", "💪", "🌹", "☕")
            emojis.chunked(6).forEach { row ->
                Row(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp),
                    horizontalArrangement = Arrangement.SpaceEvenly
                ) {
                    row.forEach { e ->
                        Text(e, fontSize = 26.sp, modifier = Modifier.padding(6.dp).clickable { input += e })
                    }
                }
            }
            Text("پیام‌های آماده", fontWeight = FontWeight.SemiBold, fontSize = 15.sp, modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp))
            quickMessages.filter { it.enabled }.forEach { qm ->
                TextButton(onClick = { input = qm.body; showQuick = false }, modifier = Modifier.fillMaxWidth()) {
                    Column(modifier = Modifier.fillMaxWidth()) {
                        Text(qm.title, fontWeight = FontWeight.SemiBold)
                        Text(qm.body, color = XArtColors.Text2, fontSize = 13.sp)
                    }
                }
            }
            Spacer(Modifier.height(24.dp))
        }
    }

    // ---- in-chat search decorations (date jumps) ----
    if (searchDecorationOpen) {
        ModalBottomSheet(onDismissRequest = { searchDecorationOpen = false }, sheetState = rememberModalBottomSheetState()) {
            Text("جستجو بر اساس تاریخ", fontWeight = FontWeight.Bold, fontSize = 17.sp, modifier = Modifier.padding(16.dp))
            val now = System.currentTimeMillis()
            val dayMs = 24L * 60L * 60L * 1000L
            val options = listOf(
                "امروز" to dayStartMillis(now),
                "دیروز" to dayStartMillis(now - dayMs),
                "هفته گذشته" to dayStartMillis(now - 7 * dayMs),
                "ماه گذشته" to dayStartMillis(now - 30 * dayMs),
                "همه پیام‌ها" to 0L
            )
            options.forEach { (label, from) ->
                TextButton(onClick = { searchFrom = from; searchDecorationOpen = false }, modifier = Modifier.fillMaxWidth()) {
                    Text(label, color = if (searchFrom == from) XArtColors.Accent else XArtColors.Text, modifier = Modifier.weight(1f))
                }
            }
            Spacer(Modifier.height(24.dp))
        }
    }

    // ---- phone-based quick replies sheet ----
    if (phoneReplyFor != null) {
        val phone = phoneReplyFor!!
        ModalBottomSheet(onDismissRequest = { phoneReplyFor = null }, sheetState = rememberModalBottomSheetState()) {
            Text("پاسخ سریع برای شماره", fontWeight = FontWeight.Bold, fontSize = 17.sp, modifier = Modifier.padding(16.dp))
            Text(phone, color = XArtColors.Accent, fontSize = 15.sp, modifier = Modifier.padding(horizontal = 16.dp))
            phoneReplies.filter { it.enabled }.forEach { pr ->
                TextButton(
                    onClick = {
                        phoneReplyFor = null
                        scope.launch {
                            val res = app.container.messaging.sendText(chatId, pr.body)
                            if (res is com.xart.sh.manager.core.AppResult.Err) snackbar.showSnackbar(res.message)
                        }
                    },
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(modifier = Modifier.fillMaxWidth()) {
                        Text(pr.title, fontWeight = FontWeight.SemiBold)
                        Text(pr.body, color = XArtColors.Text2, fontSize = 13.sp)
                    }
                }
            }
            Spacer(Modifier.height(24.dp))
        }
    }
}

private fun dayStartMillis(ts: Long): Long {
    val c = Calendar.getInstance()
    c.timeInMillis = ts
    c.set(Calendar.HOUR_OF_DAY, 0)
    c.set(Calendar.MINUTE, 0)
    c.set(Calendar.SECOND, 0)
    c.set(Calendar.MILLISECOND, 0)
    return c.timeInMillis
}

private fun dayLabel(ts: Long): String =
    SimpleDateFormat("d MMMM yyyy", Locale("fa", "IR")).format(java.util.Date(ts))

@Composable
private fun DateSeparator(label: String) {
    Box(
        modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp),
        contentAlignment = Alignment.Center
    ) {
        Box(
            modifier = Modifier
                .clip(RoundedCornerShape(12.dp))
                .background(Color.Black.copy(alpha = 0.35f))
                .padding(horizontal = 12.dp, vertical = 4.dp)
        ) {
            Text(label, color = Color.White, fontSize = 12.sp)
        }
    }
}

@Composable
private fun MessageBubble(
    message: Message,
    onLongPress: () -> Unit,
    onPhoneTap: (String) -> Unit,
    onApplyTheme: () -> Unit = {}
) {
    val mine = message.isMine
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = if (mine) Arrangement.End else Arrangement.Start
    ) {
        Box(
            modifier = Modifier
                .combinedClickable(onClick = {}, onLongClick = onLongPress)
                .clip(
                    RoundedCornerShape(
                        topStart = 18.dp, topEnd = 18.dp,
                        bottomStart = if (mine) 18.dp else 6.dp,
                        bottomEnd = if (mine) 6.dp else 18.dp
                    )
                )
                .background(if (mine) XArtColors.OwnBubble else XArtColors.OtherBubble)
                .padding(horizontal = 12.dp, vertical = 8.dp)
        ) {
            Column {
                if (!message.replyToText.isNullOrBlank()) {
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(8.dp))
                            .background(Color.Black.copy(alpha = 0.25f))
                            .padding(horizontal = 8.dp, vertical = 4.dp)
                    ) {
                        Column {
                            Text(
                                text = message.replyToSender ?: "",
                                color = XArtColors.Accent,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.SemiBold
                            )
                            Text(
                                text = message.replyToText,
                                color = (if (mine) XArtColors.OwnText else XArtColors.OtherText)
                                    .copy(alpha = 0.7f),
                                fontSize = 12.sp,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                    Spacer(Modifier.height(4.dp))
                }
                if (message.isDeleted) {
                    Text(
                        "پیام حذف شد",
                        color = (if (mine) XArtColors.OwnText else XArtColors.OtherText)
                            .copy(alpha = 0.65f),
                        fontSize = 13.sp
                    )
                } else {
                    if (message.fileName.isNotBlank()) {
                        Text(
                            text = message.fileName,
                            color = (if (mine) XArtColors.OwnText else XArtColors.OtherText).copy(alpha = 0.85f),
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                        Spacer(Modifier.height(2.dp))
                    }
                    PhoneAwareText(
                        text = message.text,
                        color = if (mine) XArtColors.OwnText else XArtColors.OtherText,
                        onPhoneTap = onPhoneTap
                    )
                    val isThemeFile = message.fileName.endsWith(".attheme", ignoreCase = true) ||
                        message.fileName.endsWith(".tdesktop-theme", ignoreCase = true)
                    if (isThemeFile) {
                        Spacer(Modifier.height(6.dp))
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(12.dp))
                                .background(XArtColors.Accent.copy(alpha = 0.25f))
                                .clickable { onApplyTheme() }
                                .padding(horizontal = 10.dp, vertical = 6.dp)
                        ) {
                            Text("اعمال تم تلگرام", color = XArtColors.Accent, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                        }
                    }
                }
                Spacer(Modifier.height(2.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        formatTime(message.timestamp),
                        color = (if (mine) XArtColors.OwnText else XArtColors.OtherText)
                            .copy(alpha = 0.6f),
                        fontSize = 10.sp
                    )
                    if (mine) {
                        Spacer(Modifier.width(4.dp))
                        Icon(
                            if (message.status == MessageStatus.READ) Icons.Filled.DoneAll else Icons.Filled.Check,
                            contentDescription = null,
                            tint = if (message.status == MessageStatus.READ) XArtColors.Accent else XArtColors.Text2,
                            modifier = Modifier.size(13.dp)
                        )
                    }
                    if (message.isEdited) {
                        Spacer(Modifier.width(4.dp))
                        Text("ویرایش‌شده", color = XArtColors.Text2, fontSize = 10.sp)
                    }
                }
            }
        }
    }
}
