package com.xart.sh.manager.tgx

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.AssistChip
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.xart.sh.manager.data.QuickMessage
import com.xart.sh.manager.ui.components.LocalApp

/**
 * Telegram X chat composer's Emoji slot is replaced by this Quick Messages
 * panel. Selecting an item inserts the FULL variable-expanded text into the
 * composer — it is never sent automatically.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TgxQuickMessagesSheet(
    previewExpander: (String) -> String,
    onPick: (String) -> Unit,
    onDismiss: () -> Unit
) {
    val app = LocalApp()
    val items by app.container.db.templateDao().observeQuickMessages().collectAsState(initial = emptyList())
    var query by remember { mutableStateOf("") }
    var category by remember { mutableStateOf("") }
    val c = Tgx.colors
    val enabled = items.filter { it.enabled }
    val categories = listOf("") + enabled.map { it.category.trim() }.filter { it.isNotEmpty() }.distinct().sorted()
    val visible = enabled.filter { qm ->
        (category.isBlank() || qm.category.trim() == category) &&
            (query.isBlank() || qm.title.contains(query, true) || qm.body.contains(query, true) || qm.category.contains(query, true))
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(),
        containerColor = c.surface
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp).padding(bottom = 24.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("پیام‌های آماده", color = c.text, fontSize = 17.sp, fontWeight = FontWeight.Medium, modifier = Modifier.weight(1f))
                IconButton(onClick = onDismiss, modifier = Modifier.size(30.dp)) {
                    Icon(Icons.Filled.Close, contentDescription = "بستن", tint = c.muted, modifier = Modifier.size(18.dp))
                }
            }
            Text(
                "متن کامل با متغیرهای واقعی در کادر نوشتن قرار می‌گیرد؛ ارسال تنها با تأیید شما انجام می‌شود.",
                color = c.muted, fontSize = 11.sp
            )
            Spacer(Modifier.height(8.dp))
            OutlinedTextField(
                value = query, onValueChange = { query = it },
                placeholder = { Text("جستجو در پیام‌های آماده…", fontSize = 13.sp) },
                leadingIcon = { Icon(Icons.Filled.Search, null, modifier = Modifier.size(18.dp)) },
                singleLine = true, modifier = Modifier.fillMaxWidth()
            )
            if (categories.size > 1) {
                Spacer(Modifier.height(8.dp))
                Row(
                    modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    categories.forEach { cat ->
                        AssistChip(
                            onClick = { category = cat },
                            label = { Text(if (cat.isBlank()) "همه" else cat, fontSize = 12.sp) }
                        )
                    }
                }
            }
            Spacer(Modifier.height(8.dp))
            Column(modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState())) {
                if (visible.isEmpty()) {
                    Text("پیام آماده‌ای یافت نشد. از تنظیمات ← پیام‌های آماده اضافه کنید.",
                        color = c.muted, fontSize = 13.sp, modifier = Modifier.padding(vertical = 14.dp))
                }
                visible.forEach { qm: QuickMessage ->
                    val expanded = previewExpander(qm.body)
                    Column(
                        modifier = Modifier.fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .background(c.bg)
                            .border(1.dp, c.divider, RoundedCornerShape(12.dp))
                            .clickable { onPick(expanded); onDismiss() }
                            .padding(horizontal = 12.dp, vertical = 10.dp)
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(qm.title, color = c.text, fontSize = 14.sp, fontWeight = FontWeight.Medium, modifier = Modifier.weight(1f))
                            if (qm.category.isNotBlank()) Text(qm.category, color = c.accent, fontSize = 11.sp)
                        }
                        Spacer(Modifier.height(4.dp))
                        Text(qm.body, color = c.text, fontSize = 13.sp)
                        if (expanded != qm.body) {
                            Spacer(Modifier.height(4.dp))
                            Text("پیش‌نمایش: $expanded", color = c.accent, fontSize = 12.sp)
                        }
                    }
                    Spacer(Modifier.height(6.dp))
                }
            }
        }
    }
}
