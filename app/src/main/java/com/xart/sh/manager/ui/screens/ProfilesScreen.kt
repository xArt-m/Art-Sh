package com.xart.sh.manager.ui.screens

import androidx.compose.foundation.background
import androidx.compose.ui.draw.clip
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Add
import androidx.compose.foundation.shape.RoundedCornerShape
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Scaffold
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.xart.sh.manager.core.DigitNormalizer
import com.xart.sh.manager.data.Archive
import com.xart.sh.manager.ui.components.Avatar
import com.xart.sh.manager.ui.components.copyToClipboard
import com.xart.sh.manager.ui.theme.XArtColors
import kotlinx.coroutines.launch

/**
 * Contact profile (NOT the operator's profile): photo, Shad name,
 * Shad ID, phone (English digits + copy), the connected account through
 * which this contact is viewed, online/last-seen, and actions.
 */
@Composable
fun ContactProfileScreen(chatId: String, onBack: () -> Unit, onOpenChat: (String) -> Unit) {
    val app = LocalApp()
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var chat by remember { mutableStateOf<com.xart.sh.manager.data.Chat?>(null) }
    var account by remember { mutableStateOf<com.xart.sh.manager.data.ShadAccount?>(null) }
    androidx.compose.runtime.LaunchedEffect(chatId) {
        chat = app.container.messaging.chatById(chatId)
        account = chat?.let { app.container.messaging.accountById(it.accountId) }
    }

    Scaffold(
        containerColor = XArtColors.Bg,
        topBar = {
            Row(
                modifier = Modifier.fillMaxWidth().padding(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconButton(onClick = onBack) {
                    Icon(Icons.Filled.ArrowBack, contentDescription = "بازگشت", tint = XArtColors.Text)
                }
                Text("پروفایل مخاطب", fontSize = 18.sp, fontWeight = FontWeight.SemiBold, color = XArtColors.Text)
            }
        }
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(rememberScrollState())
                .padding(20.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Avatar(name = chat?.title ?: "؟", seed = chatId, online = chat?.isOnline == true, size = 110, ring = true)
            Spacer(Modifier.height(14.dp))
            Text(chat?.title ?: "…", fontSize = 24.sp, fontWeight = FontWeight.Bold, color = XArtColors.Text)
            Text(
                text = when {
                    chat?.isOnline == true -> "آنلاین"
                    chat?.isTyping == true -> "در حال نوشتن…"
                    else -> "آخرین بازدید: ${com.xart.sh.manager.ui.components.formatTime(chat?.lastSeenAt ?: 0L)}"
                },
                color = XArtColors.Text2,
                fontSize = 13.sp
            )
            Spacer(Modifier.height(22.dp))

            ProfileRow("نام شاد", chat?.title ?: "—")
            ProfileRow("شناسه شاد", chat?.shadGuid ?: "—", copyable = chat?.shadGuid)
            ProfileRow(
                "شماره تلفن",
                DigitNormalizer.normalizePhone(chat?.contactPhone ?: "").ifBlank { "—" },
                copyable = chat?.contactPhone?.ifBlank { null }
            )
            ProfileRow("نام کاربری", chat?.contactUsername?.ifBlank { "—" } ?: "—")
            ProfileRow(
                "حساب متصل",
                account?.displayName?.ifBlank { account?.phone ?: "" } ?: "—"
            )
            account?.let { acc ->
                ProfileRow("شماره حساب متصل", DigitNormalizer.normalizePhone(acc.phone))
            }

            Spacer(Modifier.height(24.dp))
            Button(onClick = { onOpenChat(chatId) }, modifier = Modifier.fillMaxWidth()) {
                Text("باز کردن گفتگو")
            }
            Spacer(Modifier.height(10.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Button(onClick = {
                    scope.launch { app.container.messaging.moveToArchive(chatId, Archive.ONE) }
                    onBack()
                }) { Text("بایگانی ۱") }
                Button(onClick = {
                    scope.launch { app.container.messaging.moveToArchive(chatId, Archive.TWO) }
                    onBack()
                }) { Text("بایگانی ۲") }
            }
        }
    }
}

@Composable
private fun ProfileRow(label: String, value: String, copyable: String? = null) {
    val context = LocalContext.current
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .padding(bottom = 2.dp)
            .clip(RoundedCornerShape(14.dp))
            .background(XArtColors.Surface)
            .padding(horizontal = 16.dp, vertical = 12.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(modifier = Modifier.weight(1f)) {
                Text(label, color = XArtColors.Text2, fontSize = 12.sp)
                Text(value, color = XArtColors.Text, fontSize = 15.sp)
            }
            if (copyable != null) {
                IconButton(onClick = { copyToClipboard(context, DigitNormalizer.normalize(copyable)) }) {
                    Icon(Icons.Filled.ContentCopy, contentDescription = "کپی", tint = XArtColors.Text2)
                }
            }
        }
    }
}

/**
 * My Profile: the operator's personal profile for the currently selected
 * Shad account, with quick account switching (Telegram-style switcher)
 * and shortcuts to app Settings / add-account. Completely separate from
 * Contact Profile and Application Settings.
 */
@Composable
fun MyProfileScreen(
    onBack: () -> Unit,
    onOpenSettings: () -> Unit = {},
    onAddAccount: () -> Unit = {}
) {
    val app = LocalApp()
    val scope = rememberCoroutineScope()
    val accounts by app.container.accountManager.observeAccounts().collectAsState(initial = emptyList())
    val active = accounts.firstOrNull { it.isActive } ?: accounts.firstOrNull()

    fun statusFa(s: com.xart.sh.manager.data.AccountStatus): String = when (s) {
        com.xart.sh.manager.data.AccountStatus.CONNECTED -> "متصل"
        com.xart.sh.manager.data.AccountStatus.CONNECTING -> "در حال اتصال…"
        com.xart.sh.manager.data.AccountStatus.DISCONNECTED -> "قطع"
        com.xart.sh.manager.data.AccountStatus.ERROR -> "خطا در اتصال"
        com.xart.sh.manager.data.AccountStatus.LOGGING_IN -> "در حال ورود…"
    }

    Scaffold(
        containerColor = XArtColors.Bg,
        topBar = {
            Row(
                modifier = Modifier.fillMaxWidth().padding(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconButton(onClick = onBack) {
                    Icon(Icons.Filled.ArrowBack, contentDescription = "بازگشت", tint = XArtColors.Text)
                }
                Text("پروفایل من", fontSize = 18.sp, fontWeight = FontWeight.SemiBold, color = XArtColors.Text)
            }
        }
    ) { padding ->
        if (active == null) {
            EmptyState("حسابی انتخاب نشده است", "از بخش حساب‌ها یک حساب اضافه کنید.")
            return@Scaffold
        }
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(rememberScrollState())
                .padding(20.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Avatar(name = active.displayName.ifBlank { active.phone }, seed = active.id, size = 110, ring = true)
            Spacer(Modifier.height(14.dp))
            Text(active.displayName.ifBlank { active.phone }, fontSize = 24.sp, fontWeight = FontWeight.Bold, color = XArtColors.Text)
            Text(
                text = statusFa(active.status),
                color = if (active.status == com.xart.sh.manager.data.AccountStatus.CONNECTED) XArtColors.Online else XArtColors.Text2,
                fontSize = 13.sp
            )
            Spacer(Modifier.height(22.dp))
            ProfileRow("نام نمایشی", active.displayName.ifBlank { "—" })
            ProfileRow("نام کاربری", active.username.ifBlank { "—" })
            ProfileRow("شناسه شاد", active.userGuid.ifBlank { "—" }, copyable = active.userGuid.ifBlank { null })
            ProfileRow("شماره تلفن", DigitNormalizer.normalizePhone(active.phone), copyable = active.phone)
            ProfileRow("وضعیت حساب", statusFa(active.status))
            Spacer(Modifier.height(18.dp))
            Text(
                "حساب‌های من",
                fontSize = 16.sp,
                fontWeight = FontWeight.Bold,
                color = XArtColors.Text,
                modifier = Modifier.fillMaxWidth()
            )
            Spacer(Modifier.height(8.dp))
            accounts.forEach { acc ->
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(bottom = 6.dp)
                        .clip(RoundedCornerShape(16.dp))
                        .background(XArtColors.Surface)
                        .clickable {
                            scope.launch { app.container.accountManager.setActive(acc.id) }
                        }
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Avatar(name = acc.displayName.ifBlank { acc.phone }, seed = acc.id, size = 48)
                    Column(modifier = Modifier.weight(1f).padding(start = 12.dp)) {
                        Text(
                            text = acc.displayName.ifBlank { acc.phone },
                            color = XArtColors.Text,
                            fontSize = 15.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                        Text(
                            text = DigitNormalizer.normalizePhone(acc.phone),
                            color = XArtColors.Text2,
                            fontSize = 12.sp
                        )
                    }
                    if (acc.isActive) {
                        Icon(Icons.Filled.CheckCircle, contentDescription = "حساب فعال", tint = XArtColors.Accent, modifier = Modifier.size(20.dp))
                    }
                }
            }
            Spacer(Modifier.height(10.dp))
            Button(onClick = onAddAccount, modifier = Modifier.fillMaxWidth()) {
                Icon(Icons.Filled.Add, contentDescription = null)
                Spacer(Modifier.width(8.dp))
                Text("افزودن حساب")
            }
            Spacer(Modifier.height(10.dp))
            Button(
                onClick = onOpenSettings,
                modifier = Modifier.fillMaxWidth(),
                colors = ButtonDefaults.buttonColors(
                    containerColor = XArtColors.Surface2,
                    contentColor = XArtColors.Text
                )
            ) {
                Icon(Icons.Filled.Settings, contentDescription = null)
                Spacer(Modifier.width(8.dp))
                Text("تنظیمات برنامه")
            }
        }
    }
}
