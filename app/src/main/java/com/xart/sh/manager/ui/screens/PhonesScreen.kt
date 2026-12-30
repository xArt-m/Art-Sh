package com.xart.sh.manager.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.xart.sh.manager.core.DigitNormalizer
import com.xart.sh.manager.data.Archive
import com.xart.sh.manager.data.Chat
import com.xart.sh.manager.ui.components.Avatar
import com.xart.sh.manager.ui.components.LocalApp
import com.xart.sh.manager.ui.components.TgIcon
import com.xart.sh.manager.ui.components.copyToClipboard
import com.xart.sh.manager.ui.theme.XArtColors
import kotlinx.coroutines.launch

private data class PhoneEntry(
    val id: String,
    val title: String,
    val phone: String,
    val chatId: String?,
    val isOwnAccount: Boolean,
    val seed: String
)

/**
 * Real phone numbers & contacts from the Shad API only.
 *
 * - No number is ever generated or guessed; chats without a server-provided
 *   `contactPhone` simply do not appear here.
 * - Search by name or number (Persian/Arabic digits normalized).
 * - One-tap copy and one-tap insert of the real number into a chat composer
 *   (never auto-sent).
 * - Chooses the real source used to expand `{phone}` in quick messages:
 *   the selected contact's number or the sending account's own number.
 */
@Composable
fun PhonesScreen(
    onBack: () -> Unit,
    onOpenChat: (String) -> Unit
) {
    val app = LocalApp()
    val scope = rememberCoroutineScope()
    var query by remember { mutableStateOf("") }
    val phoneSource by app.container.prefs.phoneSource.collectAsState(initial = "CONTACT")
    val chats by app.container.messaging.observeChats(Archive.MAIN)
        .collectAsState(initial = emptyList())
    val accounts by app.container.accountManager.observeAccounts()
        .collectAsState(initial = emptyList())
    val templates by app.container.db.templateDao().observeQuickMessages()
        .collectAsState(initial = emptyList())

    val entries = remember(chats, accounts) {
        val contactEntries = chats
            .filter { it.contactPhone.isNotBlank() }
            .map { c: Chat ->
                PhoneEntry(
                    id = c.id,
                    title = c.title,
                    phone = DigitNormalizer.normalizePhone(c.contactPhone),
                    chatId = c.id,
                    isOwnAccount = false,
                    seed = c.id
                )
            }
        val ownEntries = accounts
            .filter { it.phone.isNotBlank() }
            .map { a ->
                PhoneEntry(
                    id = "acc:" + a.id,
                    title = (a.displayName.ifBlank { "حساب من" }) + " (حساب شاد)",
                    phone = DigitNormalizer.normalizePhone(a.phone),
                    chatId = null,
                    isOwnAccount = true,
                    seed = a.id
                )
            }
        (contactEntries + ownEntries).sortedBy { it.title }
    }
    val q = DigitNormalizer.normalize(query.trim())
    val visible = if (q.isBlank()) entries else entries.filter {
        DigitNormalizer.normalize(it.title).contains(q, ignoreCase = true) ||
            it.phone.contains(q, ignoreCase = true)
    }

    Column(modifier = Modifier.fillMaxSize().background(XArtColors.Bg)) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(XArtColors.Header)
                .padding(horizontal = 6.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(onClick = onBack) {
                Icon(Icons.Filled.ArrowBack, contentDescription = "بازگشت", tint = XArtColors.Text)
            }
            Text(
                "شماره‌ها و مخاطبین",
                color = XArtColors.Text,
                fontSize = 18.sp,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.weight(1f)
            )
        }

        // Real source for the {phone} variable.
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 6.dp)
                .clip(RoundedCornerShape(16.dp))
                .background(XArtColors.Surface)
                .border(1.dp, XArtColors.Divider.copy(alpha = 0.5f), RoundedCornerShape(16.dp))
                .padding(horizontal = 12.dp, vertical = 10.dp)
        ) {
            Text("منبع متغیر {phone} در پیام‌های آماده", color = XArtColors.Text, fontSize = 13.sp, fontWeight = FontWeight.Medium)
            Spacer(Modifier.height(6.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                SourceChip(
                    label = "شماره مخاطب",
                    selected = phoneSource == "CONTACT",
                    onClick = { scope.launch { app.container.prefs.setPhoneSource("CONTACT") } },
                    modifier = Modifier.weight(1f)
                )
                SourceChip(
                    label = "شماره حساب ارسال‌کننده",
                    selected = phoneSource == "ACCOUNT",
                    onClick = { scope.launch { app.container.prefs.setPhoneSource("ACCOUNT") } },
                    modifier = Modifier.weight(1f)
                )
            }
        }

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 4.dp)
                .clip(RoundedCornerShape(22.dp))
                .background(XArtColors.Surface2.copy(alpha = 0.6f))
                .border(1.dp, XArtColors.Divider.copy(alpha = 0.45f), RoundedCornerShape(22.dp))
                .padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(Icons.Filled.Search, contentDescription = null, tint = XArtColors.Text2, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(8.dp))
            Box(modifier = Modifier.weight(1f)) {
                if (query.isEmpty()) Text("جستجو بر اساس نام یا شماره…", color = XArtColors.Text2, fontSize = 14.sp)
                BasicTextField(
                    value = query,
                    onValueChange = { query = it },
                    textStyle = TextStyle(color = XArtColors.Text, fontSize = 14.sp),
                    cursorBrush = SolidColor(XArtColors.Accent),
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
            }
            if (query.isNotEmpty()) {
                IconButton(onClick = { query = "" }, modifier = Modifier.size(24.dp)) {
                    Icon(Icons.Filled.Close, contentDescription = "پاک کردن", tint = XArtColors.Text2, modifier = Modifier.size(16.dp))
                }
            }
        }

        Text(
            "${visible.size} شماره واقعی از شاد",
            color = XArtColors.Text2,
            fontSize = 11.sp,
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp)
        )

        if (visible.isEmpty()) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.padding(24.dp)) {
                    Text("شماره‌ای یافت نشد", color = XArtColors.Text, fontSize = 15.sp, fontWeight = FontWeight.Medium)
                    Spacer(Modifier.height(6.dp))
                    Text(
                        "فقط شماره‌هایی که شاد واقعاً ارائه داده است نمایش داده می‌شوند؛ مقدار ساختگی ساخته نمی‌شود.",
                        color = XArtColors.Text2,
                        fontSize = 12.sp
                    )
                }
            }
        } else {
            LazyColumn(
                modifier = Modifier.weight(1f).fillMaxWidth(),
                contentPadding = PaddingValues(bottom = 16.dp)
            ) {
                items(visible, key = { it.id }) { entry ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 4.dp)
                            .clip(RoundedCornerShape(16.dp))
                            .background(XArtColors.Surface)
                            .padding(horizontal = 10.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Avatar(name = entry.title, seed = entry.seed, size = 42)
                        Spacer(Modifier.width(10.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                entry.title,
                                color = XArtColors.Text,
                                fontSize = 14.sp,
                                fontWeight = FontWeight.Medium,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(entry.phone, color = XArtColors.Accent, fontSize = 13.sp)
                            if (entry.isOwnAccount) {
                                Text("شماره حساب فرستنده", color = XArtColors.Text2, fontSize = 10.sp)
                            }
                        }
                        IconButton(
                            onClick = { copyToClipboard(app.applicationContext, entry.phone) },
                            modifier = Modifier.size(36.dp)
                        ) {
                            Icon(Icons.Filled.ContentCopy, contentDescription = "کپی شماره", tint = XArtColors.Text2, modifier = Modifier.size(19.dp))
                        }
                        if (entry.chatId != null) {
                            val chatId = entry.chatId
                            Box(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(14.dp))
                                    .background(XArtColors.Accent.copy(alpha = 0.16f))
                                    .clickable {
                                        // Pick a real quick template with {phone} when available,
                                        // otherwise insert the number itself. Always into composer.
                                        val template = templates.firstOrNull { it.enabled && it.body.contains("{phone}") }
                                        val draft = template?.body?.replace("{phone}", entry.phone) ?: entry.phone
                                        app.container.pendingDraft[chatId] = draft
                                        onOpenChat(chatId)
                                    }
                                    .padding(horizontal = 10.dp, vertical = 7.dp)
                            ) {
                                Text("درج در پیام", color = XArtColors.Accent, fontSize = 11.sp, fontWeight = FontWeight.Medium)
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SourceChip(label: String, selected: Boolean, onClick: () -> Unit, modifier: Modifier = Modifier) {
    Box(
        modifier = modifier
            .clip(RoundedCornerShape(12.dp))
            .background(if (selected) XArtColors.Accent else XArtColors.Surface2.copy(alpha = 0.5f))
            .border(1.dp, XArtColors.Divider.copy(alpha = 0.5f), RoundedCornerShape(12.dp))
            .clickable(onClick = onClick)
            .padding(vertical = 7.dp, horizontal = 8.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(label, color = if (selected) Color.White else XArtColors.Text, fontSize = 11.sp, maxLines = 2)
    }
}
