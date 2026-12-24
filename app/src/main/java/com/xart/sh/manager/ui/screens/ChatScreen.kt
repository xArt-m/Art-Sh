@file:OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
package com.xart.sh.manager.ui.screens

import androidx.compose.foundation.background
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

    Scaffold(
        snackbarHost = { SnackbarHost(snackbar) },
        containerColor = XArtColors.ChatBg,
        topBar = {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(XArtColors.Header)
                    .padding(horizontal = 8.dp, vertical = 8.dp),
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
                    Avatar(name = currentChat?.title ?: "؟", seed = chatId, online = currentChat?.isOnline == true, size = 40)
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
                                else -> currentChat?.contactUsername?.ifBlank { "آخرین بازدید" } ?: "آخرین بازدید"
                            },
                            color = XArtColors.Text2,
                            fontSize = 12.sp
                        )
                    }
                }
                account?.let { acc ->
                    AccountBadge(label = acc.displayName.ifBlank { acc.phone })
                    Spacer(Modifier.width(6.dp))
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
                            text = { Text("جستجوی پیام‌ها") },
                            onClick = { headerMenu = false }
                        )
                        DropdownMenuItem(
                            text = { Text("بی‌صدا کردن") },
                            onClick = { headerMenu = false }
                        )
                    }
                }
            }
        },
        bottomBar = {
            Column(modifier = Modifier.background(XArtColors.Surface)) {
                if (replyTo != null) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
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
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 8.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    IconButton(onClick = {
                        scope.launch {
                            snackbar.showSnackbar("انتخاب فایل در نسخه فعلی از طریق API شاد در حال بررسی است.")
                        }
                    }) {
                        Icon(Icons.Filled.AttachFile, contentDescription = "پیوست", tint = XArtColors.Text2)
                    }
                    // General quick messages button (replaces the emoji slot).
                    IconButton(onClick = { showQuick = true }) {
                        Icon(Icons.Filled.Edit, contentDescription = "پیام‌های آماده", tint = XArtColors.Accent)
                    }
                    OutlinedTextField(
                        value = input,
                        onValueChange = { input = it },
                        placeholder = { Text("پیام…") },
                        modifier = Modifier.weight(1f),
                        shape = RoundedCornerShape(24.dp),
                        singleLine = false,
                        maxLines = 5
                    )
                    if (input.isBlank()) {
                        IconButton(onClick = {
                            scope.launch {
                                snackbar.showSnackbar("ضبط صدا پس از تأیید پشتیبانی سرور فعال می‌شود.")
                            }
                        }) {
                            Icon(Icons.Filled.Mic, contentDescription = "صدا", tint = XArtColors.Text2)
                        }
                    } else {
                        IconButton(onClick = {
                            val text = input.trim()
                            if (text.isEmpty()) return@IconButton
                            input = ""
                            val reply = replyTo
                            replyTo = null
                            scope.launch {
                                val res = app.container.messaging.sendText(chatId, text, reply)
                                if (res is com.xart.sh.manager.core.AppResult.Err) {
                                    snackbar.showSnackbar(res.message)
                                }
                            }
                        }) {
                            Icon(Icons.Filled.Send, contentDescription = "ارسال", tint = XArtColors.Accent)
                        }
                    }
                }
            }
        }
    ) { padding ->
        LazyColumn(
            state = listState,
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .padding(horizontal = 12.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            items(messages, key = { it.id }) { msg ->
                MessageBubble(
                    message = msg,
                    onLongPress = { selected = msg },
                    onPhoneTap = { phone -> phoneReplyFor = phone }
                )
            }
        }
    }

    // ---- long-press message menu ----
    if (selected != null) {
        val msg = selected!!
        AlertDialog(
            onDismissRequest = { selected = null },
            title = { Text("پیام") },
            text = {
                Column {
                    TextButton(onClick = { replyTo = msg; selected = null }) { Text("پاسخ") }
                    TextButton(onClick = {
                        com.xart.sh.manager.ui.components.copyToClipboard(context, msg.text)
                        selected = null
                    }) { Text("کپی") }
                    TextButton(onClick = {
                        editTarget = msg; editText = msg.text; selected = null
                    }) { Text("ویرایش") }
                    TextButton(onClick = { confirmDelete = msg; selected = null }) { Text("حذف") }
                    TextButton(onClick = { selected = null }) { Text("بازنشر") }
                }
            },
            confirmButton = {},
            dismissButton = { TextButton(onClick = { selected = null }) { Text("بستن") } }
        )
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

    // ---- general quick messages sheet ----
    if (showQuick) {
        ModalBottomSheet(onDismissRequest = { showQuick = false }, sheetState = rememberModalBottomSheetState()) {
            Text("پیام‌های آماده", fontWeight = FontWeight.Bold, fontSize = 17.sp, modifier = Modifier.padding(16.dp))
            quickMessages.filter { it.enabled }.forEach { qm ->
                TextButton(
                    onClick = {
                        showQuick = false
                        scope.launch {
                            val res = app.container.messaging.sendText(chatId, qm.body)
                            if (res is com.xart.sh.manager.core.AppResult.Err) snackbar.showSnackbar(res.message)
                        }
                    },
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(modifier = Modifier.fillMaxWidth()) {
                        Text(qm.title, fontWeight = FontWeight.SemiBold)
                        Text(qm.body, color = XArtColors.Text2, fontSize = 13.sp)
                    }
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

@Composable
private fun MessageBubble(
    message: Message,
    onLongPress: () -> Unit,
    onPhoneTap: (String) -> Unit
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
                    PhoneAwareText(
                        text = message.text,
                        color = if (mine) XArtColors.OwnText else XArtColors.OtherText,
                        onPhoneTap = onPhoneTap
                    )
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
