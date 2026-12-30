package com.xart.sh.manager.tgx

import androidx.compose.foundation.background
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
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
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
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.xart.sh.manager.core.DigitNormalizer
import com.xart.sh.manager.data.Archive
import com.xart.sh.manager.ui.components.Avatar
import com.xart.sh.manager.ui.components.LocalApp
import com.xart.sh.manager.ui.components.copyToClipboard

/**
 * Telegram X Contacts page. Every row comes from a genuine Shad conversation
 * with a server-provided `contactPhone`; no invented contacts or numbers.
 */
@Composable
fun TgxContactsScreen(
    onBack: () -> Unit,
    onOpenChat: (String) -> Unit
) {
    val app = LocalApp()
    val ctx = LocalContext.current
    val c = Tgx.colors
    var searchOpen by remember { mutableStateOf(false) }
    var query by remember { mutableStateOf("") }
    val chats by app.container.messaging.observeChats(Archive.MAIN).collectAsState(initial = emptyList())
    val contacts = remember(chats) {
        chats.filter { it.contactPhone.isNotBlank() }
            .map { ShadUiAdapter.chat(it, null) }
            .distinctBy { it.contactPhone + it.ownerPhone }
            .sortedBy { it.title }
    }
    val q = DigitNormalizer.normalize(query.trim())
    val visible = if (q.isBlank()) contacts else contacts.filter {
        DigitNormalizer.normalize(it.title).contains(q, true) ||
            DigitNormalizer.normalize(it.contactPhone).contains(q, true)
    }

    Column(modifier = Modifier.fillMaxSize().background(c.bg).navigationBarsPadding()) {
        Row(
            modifier = Modifier.fillMaxWidth().background(c.header).padding(horizontal = 4.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(onClick = onBack) {
                Icon(Icons.Filled.ArrowBack, "بازگشت", tint = c.accent)
            }
            Text(
                if (!searchOpen) "مخاطبین" else "جستجو",
                color = c.text, fontSize = 18.sp, fontWeight = FontWeight.Medium,
                modifier = Modifier.weight(1f)
            )
            if (!searchOpen) {
                IconButton(onClick = { searchOpen = true }) {
                    Icon(Icons.Filled.Search, "جستجو", tint = c.accent)
                }
            } else {
                BasicTextField(
                    value = query.trimStart(), onValueChange = { query = it },
                    textStyle = TextStyle(color = c.text, fontSize = 16.sp),
                    cursorBrush = SolidColor(c.accent), singleLine = true,
                    modifier = Modifier.weight(1f).padding(horizontal = 6.dp)
                )
                IconButton(onClick = { query = ""; searchOpen = false }) {
                    Icon(Icons.Filled.Close, "بستن", tint = c.muted)
                }
            }
        }
        Box(Modifier.fillMaxWidth().height(1.dp).background(c.divider))
        Text(
            "${visible.size} مخاطب با شماره واقعی از شاد",
            color = c.muted, fontSize = 11.sp, modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp)
        )
        if (visible.isEmpty()) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text("مخاطبی با شماره یافت نشد", color = c.muted, fontSize = 14.sp)
            }
        } else {
            LazyColumn(contentPadding = PaddingValues(bottom = 20.dp)) {
                items(visible, key = { it.id }) { contact ->
                    Row(
                        modifier = Modifier.fillMaxWidth().clickable { onOpenChat(contact.id) }
                            .padding(horizontal = 12.dp, vertical = 7.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Avatar(name = contact.title, seed = contact.id, size = 46, online = contact.isOnline)
                        Spacer(Modifier.width(11.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(contact.title, color = c.text, fontSize = 15.sp, fontWeight = FontWeight.Medium)
                            Text(contact.contactPhone, color = c.muted, fontSize = 13.sp)
                            if (contact.ownerPhone.isNotBlank()) {
                                Text("حساب مالک: ${contact.ownerPhone}", color = c.muted, fontSize = 10.sp)
                            }
                        }
                        IconButton(onClick = { copyToClipboard(ctx, contact.contactPhone) }) {
                            Icon(Icons.Filled.ContentCopy, "کپی شماره", tint = c.accent, modifier = Modifier.size(19.dp))
                        }
                    }
                    Box(Modifier.fillMaxWidth().padding(start = 69.dp).height(0.6.dp).background(c.divider))
                }
            }
        }
    }
}
