@file:OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)

package com.xart.sh.manager.ui.screens

import com.xart.sh.manager.ui.components.LocalApp

import android.media.MediaPlayer
import android.media.MediaRecorder
import android.net.Uri
import android.os.Build
import android.provider.OpenableColumns
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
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
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Error
import androidx.compose.material.icons.filled.DateRange
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.DoneAll
import androidx.compose.material.icons.filled.Videocam
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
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
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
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
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.FileProvider
import com.xart.sh.manager.R
import com.xart.sh.manager.core.AppResult
import com.xart.sh.manager.core.TelegramThemeParser
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.imePadding
import com.xart.sh.manager.data.Message
import com.xart.sh.manager.data.MessageStatus
import com.xart.sh.manager.data.MessageType
import com.xart.sh.manager.ui.components.AccountAvatarBadge
import com.xart.sh.manager.ui.components.Avatar
import com.xart.sh.manager.ui.components.PhoneAwareText
import com.xart.sh.manager.ui.components.TgIcon
import com.xart.sh.manager.ui.components.copyToClipboard
import com.xart.sh.manager.ui.components.formatClock
import com.xart.sh.manager.ui.components.formatTime
import com.xart.sh.manager.ui.theme.AppTheme
import com.xart.sh.manager.ui.theme.XArtColors
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Locale

/**
 * Private conversation screen built on Telegram's chat architecture:
 * floating pill header, grouped bubbles with tails, date separators,
 * long-press action sheet with reaction row, in-chat search with date
 * decorations, composer whose emoji slot is replaced by Quick Messages, attachments
 * (gallery/camera/file), real voice recording + playback, and file
 * download. Every operation goes through the chat's owning Shad account.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
@Deprecated("Legacy v1.09 UI; runtime uses com.xart.sh.manager.tgx.TgxChatScreen")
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
    LaunchedEffect(chatId) { currentChat = app.container.messaging.chatById(chatId) }
    val messages by app.container.messaging.observeMessages(chatId)
        .collectAsState(initial = emptyList())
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
    var quickQuery by remember { mutableStateOf("") }
    var quickCategory by remember { mutableStateOf("") }
    var phoneReplyFor by remember { mutableStateOf<String?>(null) }
    var chatEntity by remember { mutableStateOf<com.xart.sh.manager.data.Chat?>(null) }
    var accountPhone by remember { mutableStateOf("") }
    val phoneSource by app.container.prefs.phoneSource.collectAsState(initial = "CONTACT")
    LaunchedEffect(chatId) {
        val c = app.container.db.chatDao().byId(chatId)
        chatEntity = c
        accountPhone = c?.let { app.container.db.accountDao().byId(it.accountId)?.phone } ?: ""
        // One-shot composer prefill from Numbers & Contacts / quick templates.
        // The user always reviews and edits before sending.
        app.container.pendingDraft.remove(chatId)?.let { draft ->
            if (draft.isNotBlank()) input = draft
        }
    }

    /**
     * Expand quick-message variables with REAL values at use time:
     * {phone} = tapped number, or the number chosen by the `{phone}` source
     * setting (contact number by default, or the sending account's number),
     * {account_phone} = the sending account's number, {contact_phone},
     * {name}, {username}, {date}, {time}. A variable whose value is not
     * available is left literally in the composer — never fabricated —
     * and the result is always placed in the composer where it stays
     * visible and editable before sending.
     */
    fun applyQuickTemplate(body: String, tappedPhone: String? = null): String {
        var out = body
        val now = System.currentTimeMillis()
        fun enDigits(s: String): String = s.map { ch ->
            when (ch) {
                in '۰'..'۹' -> ('0'.code + (ch.code - '۰'.code)).toChar()
                in '٠'..'٩' -> ('0'.code + (ch.code - '٠'.code)).toChar()
                else -> ch
            }
        }.joinToString("")
        val contactPhone = chatEntity?.contactPhone?.takeIf { it.isNotBlank() }
        val accountNum = accountPhone.takeIf { it.isNotBlank() }
        val chosenPhone = if (phoneSource == "ACCOUNT") accountNum ?: contactPhone else contactPhone
        val phone = tappedPhone?.takeIf { it.isNotBlank() } ?: chosenPhone
        if (phone != null) out = out.replace("{phone}", phone)
        if (contactPhone != null) out = out.replace("{contact_phone}", contactPhone)
        if (accountPhone.isNotBlank()) out = out.replace("{account_phone}", accountPhone)
        chatEntity?.title?.takeIf { it.isNotBlank() }?.let { out = out.replace("{name}", it) }
        chatEntity?.contactUsername?.takeIf { it.isNotBlank() }?.let { out = out.replace("{username}", it.trimStart('@')) }
        out = out.replace("{date}", enDigits(java.text.SimpleDateFormat("yyyy/MM/dd", java.util.Locale("fa", "IR")).format(java.util.Date(now))))
        out = out.replace("{time}", enDigits(java.text.SimpleDateFormat("HH:mm", java.util.Locale("fa", "IR")).format(java.util.Date(now))))
        return out
    }
    var headerMenu by remember { mutableStateOf(false) }
    var confirmDelete by remember { mutableStateOf<Message?>(null) }
    var attachMenuOpen by remember { mutableStateOf(false) }
    var searchOpen by remember { mutableStateOf(false) }
    var searchQuery by remember { mutableStateOf("") }
    var searchFrom by remember { mutableStateOf(0L) }
    var searchDecorationOpen by remember { mutableStateOf(false) }
    var forwardTarget by remember { mutableStateOf<Message?>(null) }

    var account by remember { mutableStateOf<com.xart.sh.manager.data.ShadAccount?>(null) }
    LaunchedEffect(currentChat?.accountId) {
        val cid = currentChat?.accountId ?: return@LaunchedEffect
        account = app.container.messaging.accountById(cid)
    }
    LaunchedEffect(chatId) { app.container.messaging.markRead(chatId) }
    DisposableEffect(chatId) {
        com.xart.sh.manager.notifications.OpenChatTracker.openChatId = chatId
        onDispose {
            if (com.xart.sh.manager.notifications.OpenChatTracker.openChatId == chatId) {
                com.xart.sh.manager.notifications.OpenChatTracker.openChatId = null
            }
        }
    }
    LaunchedEffect(currentChat?.id, account?.id) {
        val c = currentChat ?: return@LaunchedEffect
        val a = account ?: return@LaunchedEffect
        runCatching { app.container.messaging.syncHistory(a, c.shadGuid) }
    }

    // ---------- voice recording ----------
    var recorder by remember { mutableStateOf<MediaRecorder?>(null) }
    var recordingFile by remember { mutableStateOf<File?>(null) }
    var recording by remember { mutableStateOf(false) }
    var recSeconds by remember { mutableStateOf(0) }
    LaunchedEffect(recording) {
        if (recording) {
            recSeconds = 0
            while (true) { delay(1000); recSeconds++ }
        }
    }
    fun startRecording() {
        try {
            val dir = File(context.cacheDir, "voice").apply { mkdirs() }
            val f = File(dir, "voice_${System.currentTimeMillis()}.m4a")
            @Suppress("DEPRECATION")
            val rec = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) MediaRecorder(context) else MediaRecorder()
            rec.setAudioSource(MediaRecorder.AudioSource.MIC)
            rec.setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
            rec.setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
            rec.setAudioSamplingRate(44100)
            rec.setOutputFile(f.absolutePath)
            rec.prepare(); rec.start()
            recorder = rec; recordingFile = f; recording = true
        } catch (e: Exception) {
            scope.launch { snackbar.showSnackbar("شروع ضبط ناموفق بود: ${e.message}") }
        }
    }
    fun stopRecording(send: Boolean) {
        val rec = recorder; val f = recordingFile
        recorder = null; recording = false; recSeconds = 0
        try { rec?.stop() } catch (_: Exception) { }
        try { rec?.release() } catch (_: Exception) { }
        recordingFile = null
        if (f == null) return
        if (!send) { f.delete(); return }
        scope.launch {
            val bytes = withContext(Dispatchers.IO) { runCatching { f.readBytes() }.getOrNull() }
            if (bytes == null || bytes.isEmpty()) {
                snackbar.showSnackbar("فایل صوتی خوانده نشد.")
                return@launch
            }
            val res = app.container.messaging.sendFile(chatId, bytes, f.name, "audio/mp4", "")
            if (res is AppResult.Err) snackbar.showSnackbar(res.message)
            else snackbar.showSnackbar("پیام صوتی ارسال شد.")
            f.delete()
        }
    }
    val micPermission = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) startRecording()
        else scope.launch { snackbar.showSnackbar("دسترسی میکروفون لازم است.") }
    }

    // ---------- voice playback ----------
    var player by remember { mutableStateOf<MediaPlayer?>(null) }
    var playingId by remember { mutableStateOf<String?>(null) }
    DisposableEffect(Unit) {
        onDispose {
            try { player?.stop() } catch (_: Exception) { }
            try { player?.release() } catch (_: Exception) { }
        }
    }
    fun togglePlay(msg: Message) {
        scope.launch {
            if (playingId == msg.id) {
                try { player?.pause() } catch (_: Exception) { }
                playingId = null
                return@launch
            }
            try { player?.stop() } catch (_: Exception) { }
            player?.release()
            val local = withContext(Dispatchers.IO) {
                val cached = File(File(context.cacheDir, "files"), "f_${msg.id}.bin")
                if (cached.exists() && cached.length() > 0) cached
                else {
                    val bytes = app.container.messaging.downloadMessageFile(msg)
                    if (bytes != null) {
                        cached.parentFile?.mkdirs()
                        cached.writeBytes(bytes)
                        cached
                    } else null
                }
            }
            if (local == null) {
                snackbar.showSnackbar("دانلود فایل صوتی ناموفق بود.")
                return@launch
            }
            try {
                val mp = MediaPlayer()
                mp.setDataSource(local.absolutePath)
                mp.setOnCompletionListener { playingId = null }
                mp.prepare(); mp.start()
                player = mp; playingId = msg.id
            } catch (e: Exception) {
                snackbar.showSnackbar("پخش ناموفق بود: ${e.message}")
            }
        }
    }
    fun downloadTo(msg: Message, label: String) {
        scope.launch {
            snackbar.showSnackbar("در حال دانلود $label…")
            val saved = withContext(Dispatchers.IO) {
                runCatching {
                    val bytes = app.container.messaging.downloadMessageFile(msg)
                        ?: return@runCatching null
                    val dir = File(context.cacheDir, "files").apply { mkdirs() }
                    val out = File(dir, msg.fileName.ifBlank { "file.bin" })
                    out.writeBytes(bytes)
                    out
                }.getOrNull()
            }
            if (saved == null) snackbar.showSnackbar("دانلود ناموفق بود.")
            else snackbar.showSnackbar("دانلود شد: ${saved.name}")
        }
    }

    // ---------- .attheme tap-to-apply ----------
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

    // ---------- attachments ----------
    fun sendPickedBytes(bytes: ByteArray, name: String, mime: String) {
        scope.launch {
            val caption = input.trim()
            input = ""
            val res = app.container.messaging.sendFile(chatId, bytes, name, mime, caption)
            if (res is AppResult.Err) snackbar.showSnackbar(res.message)
            else snackbar.showSnackbar("فایل ارسال شد.")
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
                        sendPickedBytes(bytes, name, mime)
                    }
                } catch (e: Exception) {
                    snackbar.showSnackbar(e.message ?: "ارسال فایل ناموفق بود.")
                }
            }
        }
    }
    var cameraFile by remember { mutableStateOf<File?>(null) }
    val cameraLauncher = rememberLauncherForActivityResult(ActivityResultContracts.TakePicture()) { ok ->
        val f = cameraFile
        if (ok && f != null && f.exists()) {
            scope.launch {
                val bytes = withContext(Dispatchers.IO) { runCatching { f.readBytes() }.getOrNull() }
                if (bytes != null) sendPickedBytes(bytes, f.name, "image/jpeg")
                f.delete()
            }
        }
        cameraFile = null
    }
    fun launchCamera() {
        try {
            val dir = File(context.cacheDir, "camera").apply { mkdirs() }
            val f = File(dir, "photo_${System.currentTimeMillis()}.jpg")
            cameraFile = f
            val uri: Uri = FileProvider.getUriForFile(
                context, context.packageName + ".fileprovider", f
            )
            cameraLauncher.launch(uri)
        } catch (e: Exception) {
            scope.launch { snackbar.showSnackbar("باز کردن دوربین ناموفق بود.") }
        }
    }

    val listState = androidx.compose.foundation.lazy.rememberLazyListState()
    LaunchedEffect(messages.size) {
        if (messages.isNotEmpty() && !searchOpen) {
            runCatching { listState.animateScrollToItem(messages.lastIndex) }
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
                        .background(XArtColors.Surface)
                        .border(1.dp, XArtColors.Divider.copy(alpha = 0.5f), RoundedCornerShape(30.dp))
                        .padding(horizontal = 4.dp, vertical = 2.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    IconButton(onClick = { searchOpen = false; searchQuery = ""; searchFrom = 0L }) {
                        TgIcon(R.drawable.ic_ab_back, "بازگشت", tint = XArtColors.Text, modifier = Modifier.size(24.dp))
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
                Box(modifier = Modifier.fillMaxWidth()) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(XArtColors.Header)
                            .padding(horizontal = 6.dp, vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        IconButton(onClick = onBack, modifier = Modifier.size(40.dp)) {
                            TgIcon(R.drawable.ic_ab_back, "بازگشت", tint = XArtColors.Text, modifier = Modifier.size(24.dp))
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
                                Avatar(name = currentChat?.title ?: "؟", seed = chatId, online = currentChat?.isOnline == true, size = 38)
                                account?.let { acc ->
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
                                    text = currentChat?.title ?: "…",
                                    color = XArtColors.Text,
                                    fontSize = 15.sp,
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
                                    color = if (currentChat?.isOnline == true) Color(0xFF31C24B) else XArtColors.Text2,
                                    fontSize = 11.sp
                                )
                            }
                        }
                        IconButton(onClick = { searchOpen = true }, modifier = Modifier.size(40.dp)) {
                            TgIcon(R.drawable.msg_search, "جستجو", tint = XArtColors.Text, modifier = Modifier.size(24.dp))
                        }
                        Box {
                            IconButton(onClick = { headerMenu = true }, modifier = Modifier.size(40.dp)) {
                                TgIcon(R.drawable.ic_ab_other, "منو", tint = XArtColors.Text, modifier = Modifier.size(24.dp))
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
                if (recording) {
                    // recording pill
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 10.dp, vertical = 8.dp)
                            .clip(RoundedCornerShape(28.dp))
                            .background(XArtColors.Surface)
                        .border(1.dp, XArtColors.Divider.copy(alpha = 0.5f), RoundedCornerShape(30.dp))
                            .padding(horizontal = 14.dp, vertical = 10.dp)
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Box(Modifier.size(10.dp).clip(CircleShape).background(Color(0xFFE53935)))
                            Spacer(Modifier.width(10.dp))
                            Text("در حال ضبط… $recSeconds ثانیه", color = XArtColors.Text, fontSize = 14.sp, modifier = Modifier.weight(1f))
                            TextButton(onClick = { stopRecording(send = false) }) { Text("لغو", color = XArtColors.Danger) }
                            TextButton(onClick = { stopRecording(send = true) }) { Text("ارسال", color = XArtColors.Accent, fontWeight = FontWeight.Bold) }
                        }
                    }
                } else {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .imePadding()
                            .navigationBarsPadding()
                            .padding(horizontal = 10.dp, vertical = 8.dp)
                            .clip(RoundedCornerShape(30.dp))
                            .background(XArtColors.Surface2)
                            .border(1.dp, XArtColors.Divider.copy(alpha = 0.5f), RoundedCornerShape(30.dp))
                            .padding(horizontal = 6.dp, vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        // xArt Sh: the Emoji slot is replaced by Quick Messages.
                        // No emoji picker is opened; tapping inserts a real,
                        // variable-expanded template into the composer only.
                        IconButton(onClick = { showQuick = true }, modifier = Modifier.size(42.dp)) {
                            TgIcon(R.drawable.msg_saved, "پیام‌های آماده", tint = XArtColors.Text2, modifier = Modifier.size(24.dp))
                        }
                        OutlinedTextField(
                            value = input,
                            onValueChange = { input = it },
                            placeholder = { Text("پیام…") },
                            modifier = Modifier.weight(1f),
                            shape = RoundedCornerShape(24.dp),
                            singleLine = false,
                            maxLines = 5,
                            colors = TextFieldDefaults.colors(
                                focusedContainerColor = Color.Transparent,
                                unfocusedContainerColor = Color.Transparent,
                                focusedIndicatorColor = Color.Transparent,
                                unfocusedIndicatorColor = Color.Transparent
                            ),
                            leadingIcon = {
                                Box {
                                    IconButton(onClick = { attachMenuOpen = true }) {
                                        TgIcon(R.drawable.input_attach, "پیوست", tint = XArtColors.Text2, modifier = Modifier.size(24.dp))
                                    }
                                    DropdownMenu(expanded = attachMenuOpen, onDismissRequest = { attachMenuOpen = false }) {
                                        DropdownMenuItem(
                                            text = { Text("گالری") },
                                            leadingIcon = { TgIcon(R.drawable.msg_photos, null, modifier = Modifier.size(22.dp)) },
                                            onClick = { attachMenuOpen = false; filePicker.launch("image/*") }
                                        )
                                        DropdownMenuItem(
                                            text = { Text("ویدیو") },
                                            leadingIcon = { Icon(Icons.Filled.Videocam, contentDescription = null) },
                                            onClick = { attachMenuOpen = false; filePicker.launch("video/*") }
                                        )
                                        DropdownMenuItem(
                                            text = { Text("دوربین") },
                                            leadingIcon = { TgIcon(R.drawable.msg_camera, null, modifier = Modifier.size(22.dp)) },
                                            onClick = { attachMenuOpen = false; launchCamera() }
                                        )
                                        DropdownMenuItem(
                                            text = { Text("فایل") },
                                            leadingIcon = { TgIcon(R.drawable.files_folder, null, modifier = Modifier.size(22.dp)) },
                                            onClick = { attachMenuOpen = false; filePicker.launch("*/*") }
                                        )
                                    }
                                }
                            }
                        )
                        Box(
                            modifier = Modifier
                                .size(40.dp)
                                .clip(CircleShape)
                                .background(XArtColors.Accent)
                                .clickable {
                                    if (input.isBlank()) {
                                        micPermission.launch(android.Manifest.permission.RECORD_AUDIO)
                                    } else {
                                        val text = input.trim()
                                        input = ""
                                        val reply = replyTo
                                        replyTo = null
                                        scope.launch {
                                            val res = app.container.messaging.sendText(chatId, text, reply)
                                            if (res is AppResult.Err) snackbar.showSnackbar(res.message)
                                        }
                                    }
                                },
                            contentAlignment = Alignment.Center
                        ) {
                            if (input.isBlank()) {
                                TgIcon(R.drawable.input_mic, "پیام صوتی", tint = Color.White, modifier = Modifier.size(24.dp))
                            } else {
                                TgIcon(R.drawable.ic_send, "ارسال", tint = Color.White, modifier = Modifier.size(24.dp))
                            }
                        }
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
                .padding(horizontal = 12.dp, vertical = 6.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp)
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
                        isPlaying = playingId == row.id,
                        onLongPress = { selected = row },
                        onPhoneTap = { phone -> phoneReplyFor = phone },
                        onApplyTheme = { applyThemeFromMessage(row) },
                        onPlayVoice = { togglePlay(row) },
                        onDownloadFile = { downloadTo(row, row.fileName.ifBlank { "فایل" }) }
                    )
                }
            }
        }
    }

    // ---- long-press menu: reaction row + actions ----
    if (selected != null) {
        val msg = selected!!
        ModalBottomSheet(onDismissRequest = { selected = null }, sheetState = rememberModalBottomSheetState()) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp),
                horizontalArrangement = Arrangement.SpaceEvenly
            ) {
                listOf("❤️", "👍", "😂", "😮", "😡", "👏").forEach { e ->
                    Box(
                        modifier = Modifier
                            .size(44.dp)
                            .clip(CircleShape)
                            .background(XArtColors.Surface2.copy(alpha = 0.55f))
                            .clickable {
                                selected = null
                                scope.launch {
                                    val res = app.container.messaging.reactToMessage(msg, e)
                                    if (res is AppResult.Err) snackbar.showSnackbar(res.message)
                                    else snackbar.showSnackbar("واکنش ثبت شد.")
                                }
                            },
                        contentAlignment = Alignment.Center
                    ) {
                        Text(e, fontSize = 20.sp)
                    }
                }
            }
            Spacer(Modifier.height(8.dp))
            MenuAction(R.drawable.msg_reply_small, "پاسخ") { replyTo = msg; selected = null }
            MenuAction(R.drawable.msg_copy, "کپی") {
                copyToClipboard(context, msg.text)
                selected = null
            }
            if (msg.fileId.isNotBlank()) {
                MenuAction(R.drawable.files_folder, "دانلود فایل") {
                    selected = null
                    downloadTo(msg, msg.fileName.ifBlank { "فایل" })
                }
            }
            if (msg.isMine) {
                MenuAction(R.drawable.msg_edit, "ویرایش") { editTarget = msg; editText = msg.text; selected = null }
            }
            MenuAction(R.drawable.msg_forward, "بازنشر") { forwardTarget = msg; selected = null }
            MenuAction(R.drawable.msg_delete, "حذف", tint = XArtColors.Danger) { confirmDelete = msg; selected = null }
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
                                if (res is AppResult.Err) snackbar.showSnackbar(res.message)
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
                        if (res is AppResult.Err) snackbar.showSnackbar(res.message)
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
                            if (res is AppResult.Err) snackbar.showSnackbar(res.message)
                        }
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = XArtColors.Danger)
                ) { Text("حذف") }
            },
            dismissButton = { TextButton(onClick = { confirmDelete = null }) { Text("لغو") } }
        )
    }

    // ---- Quick Messages panel (replaces the Emoji picker entirely) ----
    if (showQuick) {
        ModalBottomSheet(
            onDismissRequest = { showQuick = false },
            sheetState = rememberModalBottomSheetState()
        ) {
            val enabled = quickMessages.filter { it.enabled }
            val categories = listOf("") + enabled.map { it.category.trim() }
                .filter { it.isNotEmpty() }.distinct().sorted()
            val visible = enabled.filter { qm ->
                (quickCategory.isBlank() || qm.category.trim() == quickCategory) &&
                    (quickQuery.isBlank() ||
                        qm.title.contains(quickQuery, ignoreCase = true) ||
                        qm.body.contains(quickQuery, ignoreCase = true) ||
                        qm.category.contains(quickQuery, ignoreCase = true))
            }
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp)
                    .padding(bottom = 20.dp)
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        "پیام‌های آماده",
                        fontWeight = FontWeight.Bold,
                        fontSize = 17.sp,
                        color = XArtColors.Text,
                        modifier = Modifier.weight(1f)
                    )
                    IconButton(onClick = { showQuick = false }, modifier = Modifier.size(32.dp)) {
                        Icon(Icons.Filled.Close, contentDescription = "بستن", tint = XArtColors.Text2, modifier = Modifier.size(18.dp))
                    }
                }
                Text(
                    "با انتخاب پیام، متن کامل با متغیرهای واقعی در کادر نوشتن قرار می‌گیرد و بدون ارسال خودکار قابل ویرایش است.",
                    color = XArtColors.Text2,
                    fontSize = 11.sp
                )
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(
                    value = quickQuery,
                    onValueChange = { quickQuery = it },
                    placeholder = { Text("جستجو در پیام‌های آماده…", fontSize = 13.sp) },
                    leadingIcon = { Icon(Icons.Filled.Search, contentDescription = null, modifier = Modifier.size(18.dp)) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                if (categories.size > 1) {
                    Spacer(Modifier.height(8.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        categories.forEach { cat ->
                            AssistChip(
                                onClick = { quickCategory = cat },
                                label = { Text(if (cat.isBlank()) "همه" else cat, fontSize = 12.sp) }
                            )
                        }
                    }
                }
                Spacer(Modifier.height(8.dp))
                Column(modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState())) {
                    if (visible.isEmpty()) {
                        Text(
                            "پیام آماده‌ای یافت نشد. از تنظیمات ← پیام‌های آماده اضافه کنید.",
                            color = XArtColors.Text2,
                            fontSize = 13.sp,
                            modifier = Modifier.padding(vertical = 16.dp)
                        )
                    }
                    visible.forEach { qm ->
                        val expanded = applyQuickTemplate(qm.body)
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(16.dp))
                                .background(XArtColors.Surface2.copy(alpha = 0.55f))
                                .border(1.dp, XArtColors.Divider.copy(alpha = 0.5f), RoundedCornerShape(16.dp))
                                .clickable {
                                    input = expanded
                                    showQuick = false
                                }
                                .padding(horizontal = 12.dp, vertical = 10.dp)
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(
                                    qm.title,
                                    color = XArtColors.Text,
                                    fontWeight = FontWeight.SemiBold,
                                    fontSize = 14.sp,
                                    modifier = Modifier.weight(1f)
                                )
                                if (qm.category.isNotBlank()) {
                                    Text(qm.category, color = XArtColors.Accent, fontSize = 11.sp)
                                }
                            }
                            Spacer(Modifier.height(4.dp))
                            // Full text is always shown; the expanded preview
                            // reveals exactly what will be inserted.
                            Text(qm.body, color = XArtColors.Text, fontSize = 13.sp)
                            if (expanded != qm.body) {
                                Spacer(Modifier.height(4.dp))
                                Text(
                                    "پیش‌نمایش: $expanded",
                                    color = XArtColors.Accent,
                                    fontSize = 12.sp
                                )
                            }
                        }
                        Spacer(Modifier.height(6.dp))
                    }
                }
            }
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
                        // Insert the variable-expanded reply into the
                        // composer: visible and editable before sending,
                        // never fired off blindly.
                        input = applyQuickTemplate(pr.body, tappedPhone = phone)
                        phoneReplyFor = null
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
private fun MenuAction(iconRes: Int, label: String, tint: Color = XArtColors.Text, onClick: () -> Unit) {
    TextButton(onClick = onClick, modifier = Modifier.fillMaxWidth()) {
        TgIcon(iconRes, contentDescription = null, tint = if (tint == XArtColors.Danger) XArtColors.Danger else XArtColors.Text2, modifier = Modifier.size(22.dp))
        Spacer(Modifier.width(14.dp))
        Text(label, color = tint, modifier = Modifier.weight(1f))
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
                .background(XArtColors.Surface2)
                .padding(horizontal = 12.dp, vertical = 4.dp)
        ) {
            Text(label, color = XArtColors.Text2, fontSize = 12.sp)
        }
    }
}

private fun formatBytes(size: Long): String = when {
    size <= 0L -> ""
    size < 1024 -> "$size B"
    size < 1024 * 1024 -> "${size / 1024} KB"
    else -> String.format(Locale("fa"), "%.1f MB", size / (1024.0 * 1024.0))
}

@Composable
private fun MessageBubble(
    message: Message,
    isPlaying: Boolean,
    onLongPress: () -> Unit,
    onPhoneTap: (String) -> Unit,
    onApplyTheme: () -> Unit = {},
    onPlayVoice: () -> Unit = {},
    onDownloadFile: () -> Unit = {}
) {
    val mine = message.isMine
    val bubbleText = if (mine) XArtColors.OwnText else XArtColors.OtherText
    val isVoice = message.type == MessageType.VOICE || message.type == MessageType.AUDIO ||
        message.mimeType.startsWith("audio", ignoreCase = true)
    val isMedia = message.type == MessageType.IMAGE || message.type == MessageType.VIDEO
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = if (mine) Arrangement.End else Arrangement.Start
    ) {
        Box(
            modifier = Modifier
                .combinedClickable(onClick = {}, onLongClick = onLongPress)
                .widthIn(max = 310.dp)
                .clip(
                    RoundedCornerShape(
                        topStart = 18.dp, topEnd = 18.dp,
                        bottomStart = if (mine) 18.dp else 4.dp,
                        bottomEnd = if (mine) 4.dp else 18.dp
                    )
                )
                .background(if (mine) XArtColors.OwnBubble else XArtColors.OtherBubble)
                .padding(horizontal = 12.dp, vertical = 7.dp)
        ) {
            Column {
                if (!message.replyToText.isNullOrBlank()) {
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(8.dp))
                            .background(Color.Black.copy(alpha = 0.22f))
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
                                color = bubbleText.copy(alpha = 0.75f),
                                fontSize = 12.sp,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                    Spacer(Modifier.height(4.dp))
                }
                if (message.isDeleted) {
                    Text("پیام حذف شد", color = bubbleText.copy(alpha = 0.65f), fontSize = 13.sp)
                } else if (isVoice) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(
                            modifier = Modifier
                                .size(40.dp)
                                .clip(CircleShape)
                                .background(if (mine) Color.White.copy(alpha = 0.25f) else XArtColors.Accent)
                                .clickable { onPlayVoice() },
                            contentAlignment = Alignment.Center
                        ) {
                            TgIcon(
                                if (isPlaying) R.drawable.ic_pause else R.drawable.ic_play,
                                contentDescription = "پخش پیام صوتی",
                                tint = if (mine) Color.White else Color.White,
                                modifier = Modifier.size(20.dp)
                            )
                        }
                        Spacer(Modifier.width(10.dp))
                        Column {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(2.dp),
                                modifier = Modifier.height(28.dp)
                            ) {
                                val bars = remember(message.id) {
                                    val rnd = java.util.Random(message.id.hashCode().toLong())
                                    List(22) { 6 + rnd.nextInt(18) }
                                }
                                bars.forEach { h ->
                                    Box(
                                        Modifier
                                            .width(2.dp)
                                            .height(h.dp)
                                            .clip(RoundedCornerShape(1.dp))
                                            .background(bubbleText.copy(alpha = 0.6f))
                                    )
                                }
                            }
                            Text(
                                text = listOf(message.fileName, formatBytes(message.fileSize)).filter { it.isNotBlank() }.joinToString(" • "),
                                color = bubbleText.copy(alpha = 0.7f),
                                fontSize = 11.sp
                            )
                        }
                    }
                    if (message.text.isNotBlank()) {
                        Spacer(Modifier.height(4.dp))
                        PhoneAwareText(text = message.text, color = bubbleText, onPhoneTap = onPhoneTap)
                    }
                } else if (isMedia) {
                    Box(
                        modifier = Modifier
                            .size(160.dp, 110.dp)
                            .clip(RoundedCornerShape(12.dp))
                            .background(Color.Black.copy(alpha = 0.3f))
                            .clickable { onDownloadFile() },
                        contentAlignment = Alignment.Center
                    ) {
                        TgIcon(
                            if (message.type == MessageType.VIDEO) R.drawable.ic_pause else R.drawable.msg_photos,
                            contentDescription = null,
                            tint = Color.White,
                            modifier = Modifier.size(34.dp)
                        )
                    }
                    Spacer(Modifier.height(4.dp))
                    if (message.fileName.isNotBlank()) {
                        Text(message.fileName, color = bubbleText.copy(alpha = 0.85f), fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                    }
                    if (message.text.isNotBlank()) {
                        PhoneAwareText(text = message.text, color = bubbleText, onPhoneTap = onPhoneTap)
                    }
                } else {
                    if (message.fileName.isNotBlank()) {
                        Text(
                            text = message.fileName,
                            color = bubbleText.copy(alpha = 0.85f),
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.clickable { onDownloadFile() }
                        )
                        Spacer(Modifier.height(2.dp))
                    }
                    if (message.text.isNotBlank()) {
                        PhoneAwareText(text = message.text, color = bubbleText, onPhoneTap = onPhoneTap)
                    }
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
                        formatClock(message.timestamp),
                        color = bubbleText.copy(alpha = 0.6f),
                        fontSize = 11.sp
                    )
                    if (mine) {
                        Spacer(Modifier.width(4.dp))
                        if (message.status == MessageStatus.FAILED) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Icon(
                                    Icons.Filled.Error,
                                    contentDescription = "ارسال ناموفق",
                                    tint = XArtColors.Danger,
                                    modifier = Modifier.size(13.dp)
                                )
                                Spacer(Modifier.width(3.dp))
                                Text("ناموفق", color = XArtColors.Danger, fontSize = 10.sp)
                            }
                        } else {
                            Icon(
                                when (message.status) {
                                    MessageStatus.READ -> Icons.Filled.DoneAll
                                    MessageStatus.SENDING -> Icons.Filled.DateRange
                                    else -> Icons.Filled.Check
                                },
                                contentDescription = null,
                                tint = when (message.status) {
                                    MessageStatus.READ -> XArtColors.Accent
                                    MessageStatus.SENDING -> bubbleText.copy(alpha = 0.35f)
                                    else -> bubbleText.copy(alpha = 0.6f)
                                },
                                modifier = Modifier.size(13.dp)
                            )
                        }
                    }
                    if (message.isEdited) {
                        Spacer(Modifier.width(4.dp))
                        Text("ویرایش‌شده", color = bubbleText.copy(alpha = 0.6f), fontSize = 10.sp)
                    }
                }
            }
        }
    }
}
