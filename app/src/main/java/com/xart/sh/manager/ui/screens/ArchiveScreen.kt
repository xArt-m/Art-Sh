package com.xart.sh.manager.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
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
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.xart.sh.manager.R
import com.xart.sh.manager.data.Archive
import com.xart.sh.manager.data.Chat
import com.xart.sh.manager.ui.components.AccountAvatarBadge
import com.xart.sh.manager.ui.components.Avatar
import com.xart.sh.manager.ui.components.EmptyState
import com.xart.sh.manager.ui.components.LocalApp
import com.xart.sh.manager.ui.components.TgIcon
import com.xart.sh.manager.ui.components.formatTime
import com.xart.sh.manager.ui.theme.XArtColors
import kotlinx.coroutines.launch

/**
 * Archive 1 / Archive 2 (local organization only). Archiving never deletes
 * the Shad conversation: history, account ownership and incoming messages
 * are preserved; conversations can move between archives or back to main.
 * Long-press enters multi-select (batch restore / move / delete).
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ArchiveScreen(archive: Int, onBack: () -> Unit, onOpenChat: (String) -> Unit) {
    val app = LocalApp()
    val scope = rememberCoroutineScope()
    val chats by app.container.messaging.observeChats(archive).collectAsState(initial = emptyList())
    val accounts by app.container.accountManager.observeAccounts().collectAsState(initial = emptyList())
    val accountById = remember(accounts) { accounts.associateBy { it.id } }
    val title = if (archive == Archive.ONE) "بایگانی ۱" else "بایگانی ۲"
    val other = if (archive == Archive.ONE) Archive.TWO else Archive.ONE
    val otherTitle = if (other == Archive.ONE) "بایگانی ۱" else "بایگانی ۲"

    var selectedIds by remember { mutableStateOf<Set<String>>(emptySet()) }
    var confirmDelete by remember { mutableStateOf(false) }
    val selecting = selectedIds.isNotEmpty()

    fun runBatch(block: suspend (List<String>) -> Unit) {
        val ids = selectedIds.toList()
        if (ids.isEmpty()) return
        scope.launch {
            block(ids)
            selectedIds = emptySet()
        }
    }
    fun toggle(id: String) {
        selectedIds = if (id in selectedIds) selectedIds - id else selectedIds + id
    }

    BackHandler(enabled = selecting) { selectedIds = emptySet() }

    Scaffold(
        containerColor = Color.Transparent,
        topBar = {
            Box(modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp)) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(24.dp))
                        .background(XArtColors.Surface)
                        .border(1.dp, XArtColors.Divider.copy(alpha = 0.5f), RoundedCornerShape(24.dp))
                        .padding(horizontal = 8.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    if (selecting) {
                        IconButton(onClick = { selectedIds = emptySet() }, modifier = Modifier.size(38.dp)) {
                            Icon(Icons.Filled.Close, contentDescription = "لغو انتخاب", tint = XArtColors.Text, modifier = Modifier.size(20.dp))
                        }
                        Text(
                            "${selectedIds.size} گفتگو انتخاب شده",
                            fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = XArtColors.Text,
                            modifier = Modifier.weight(1f)
                        )
                        TextButton(onClick = {
                            selectedIds = if (selectedIds.size == chats.size) emptySet() else chats.map { it.id }.toSet()
                        }) {
                            Text(
                                if (selectedIds.size == chats.size && chats.isNotEmpty()) "هیچ‌کدام" else "انتخاب همه",
                                color = XArtColors.Accent, fontSize = 13.sp
                            )
                        }
                    } else {
                        IconButton(onClick = onBack, modifier = Modifier.size(38.dp)) {
                            TgIcon(R.drawable.ic_ab_back, "بازگشت", tint = XArtColors.Text, modifier = Modifier.size(22.dp))
                        }
                        Text(title, fontSize = 17.sp, fontWeight = FontWeight.SemiBold, color = XArtColors.Text, modifier = Modifier.weight(1f))
                        if (chats.isNotEmpty()) {
                            Text("${chats.size} گفتگو", color = XArtColors.Text2, fontSize = 12.sp, modifier = Modifier.padding(end = 8.dp))
                        }
                    }
                }
            }
        }
    ) { padding ->
        Column(modifier = Modifier.fillMaxSize().padding(padding)) {
            if (chats.isEmpty()) {
                EmptyState("خالی است", "گفتگوهای بایگانی‌شده اینجا نمایش داده می‌شوند.")
            } else {
                LazyColumn(
                    modifier = Modifier.weight(1f).fillMaxWidth(),
                    contentPadding = PaddingValues(bottom = 10.dp, top = 2.dp)
                ) {
                    items(chats, key = { it.id }) { chat ->
                        ArchiveRow(
                            chat = chat,
                            account = accountById[chat.accountId],
                            selected = chat.id in selectedIds,
                            selecting = selecting,
                            onClick = { if (selecting) toggle(chat.id) else onOpenChat(chat.id) },
                            onLongPress = {
                                if (!selecting) selectedIds = setOf(chat.id) else toggle(chat.id)
                            }
                        )
                    }
                }
            }

            if (selecting && chats.isNotEmpty()) {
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
                    ArchiveBatchAction("بازگشت به اصلی", Modifier.weight(1f),
                        onClick = { runBatch { ids -> app.container.messaging.moveChatsToArchive(ids, Archive.MAIN) } }) {
                        TgIcon(R.drawable.msg_archive, contentDescription = null, tint = XArtColors.Text, modifier = Modifier.size(22.dp))
                    }
                    ArchiveBatchAction("انتقال به $otherTitle", Modifier.weight(1f),
                        onClick = { runBatch { ids -> app.container.messaging.moveChatsToArchive(ids, other) } }) {
                        TgIcon(R.drawable.msg_archive, contentDescription = null, tint = XArtColors.Text, modifier = Modifier.size(22.dp))
                    }
                    ArchiveBatchAction("حذف از لیست", Modifier.weight(1f), tint = XArtColors.Danger,
                        onClick = { confirmDelete = true }) {
                        TgIcon(R.drawable.msg_delete, contentDescription = null, tint = XArtColors.Danger, modifier = Modifier.size(22.dp))
                    }
                }
            }
        }
    }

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
}

@Composable
private fun ArchiveBatchAction(
    label: String,
    modifier: Modifier = Modifier,
    tint: Color = XArtColors.Text,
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
private fun ArchiveRow(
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
                Avatar(name = chat.title, seed = chat.id, size = 48)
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
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Spacer(Modifier.height(3.dp))
                Text(
                    chat.lastMessage.ifBlank { "—" },
                    color = XArtColors.Text2,
                    fontSize = 14.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = "حساب: ${account?.displayName?.ifBlank { account.phone } ?: "؟"} • ${formatTime(chat.lastMessageAt)}",
                    color = XArtColors.Text2,
                    fontSize = 11.sp,
                    modifier = Modifier.padding(top = 2.dp)
                )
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
            }
        }
        Box(
            Modifier
                .fillMaxWidth()
                .padding(start = 74.dp)
                .height(1.dp)
                .background(XArtColors.Divider.copy(alpha = 0.55f))
        )
    }
}
