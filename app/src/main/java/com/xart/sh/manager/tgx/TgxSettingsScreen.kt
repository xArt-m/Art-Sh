package com.xart.sh.manager.tgx

import android.net.Uri
import android.provider.OpenableColumns
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.xart.sh.manager.core.DigitNormalizer
import com.xart.sh.manager.core.TelegramThemeParser
import com.xart.sh.manager.data.QuickMessage
import com.xart.sh.manager.tgx.ShadUiAdapter.UiAccount
import com.xart.sh.manager.ui.components.Avatar
import com.xart.sh.manager.ui.components.LocalApp
import com.xart.sh.manager.ui.components.accountStatusColor
import com.xart.sh.manager.ui.components.accountStatusLabel
import com.xart.sh.manager.ui.screens.LoginFlowDialog
import com.xart.sh.manager.ui.theme.AppTheme
import kotlinx.coroutines.launch
import java.util.UUID

/** Telegram X Settings adapted to real Shad engine features only. */
@Composable
fun TgxSettingsScreen(
    accounts: List<UiAccount>,
    onBack: () -> Unit,
    onOpenPhones: () -> Unit,
    onOpenLogin: () -> Unit
) {
    val app = LocalApp()
    val scope = rememberCoroutineScope()
    val ctx = LocalContext.current
    val c = Tgx.colors
    var page by remember { mutableStateOf("main") }
    var showLogin by remember { mutableStateOf(false) }

    val notifications by app.container.prefs.notifications.collectAsState(initial = true)
    val preview by app.container.prefs.notificationPreview.collectAsState(initial = true)
    val sound by app.container.prefs.notificationSound.collectAsState(initial = true)
    val vibration by app.container.prefs.notificationVibration.collectAsState(initial = true)
    val themeMode by app.container.prefs.themeMode.collectAsState(initial = "SYSTEM")
    val language by app.container.prefs.language.collectAsState(initial = "fa")
    val phoneSource by app.container.prefs.phoneSource.collectAsState(initial = "CONTACT")

    val themePicker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri: Uri? ->
        if (uri == null) return@rememberLauncherForActivityResult
        val name = ctx.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cur ->
            if (cur.moveToFirst()) cur.getString(0) ?: "theme.attheme" else "theme.attheme"
        } ?: "theme.attheme"
        val bytes = runCatching { ctx.contentResolver.openInputStream(uri)?.use { it.readBytes() } }.getOrNull()
        if (bytes == null || TelegramThemeParser.parse(bytes, name) == null) {
            Toast.makeText(ctx, "فایل تم معتبر نیست", Toast.LENGTH_SHORT).show()
            return@rememberLauncherForActivityResult
        }
        scope.launch {
            app.container.prefs.importCustomTheme(bytes, name)
            app.container.prefs.setTheme(AppTheme.CUSTOM)
            app.container.prefs.setThemeMode("DARK")
        }
    }

    Column(modifier = Modifier.fillMaxSize().background(c.bg).statusBarsPadding().navigationBarsPadding()) {
        Row(
            modifier = Modifier.fillMaxWidth().background(c.header).padding(horizontal = 4.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(onClick = { if (page == "main") onBack() else page = "main" }) {
                Icon(Icons.Filled.ArrowBack, "بازگشت", tint = c.accent)
            }
            Text(
                when (page) {
                    "quick" -> "پیام‌های آماده"
                    "variables" -> "مدیریت متغیرهای پیام"
                    "notifications" -> "اعلان‌ها و صدا"
                    "theme" -> "پوسته و تم"
                    "about" -> "درباره xArt Sh"
                    "help" -> "راهنما"
                    else -> "تنظیمات"
                },
                color = c.text, fontSize = 18.sp, fontWeight = FontWeight.Medium
            )
        }
        Box(Modifier.fillMaxWidth().height(1.dp).background(c.divider))

        Column(modifier = Modifier.weight(1f).verticalScroll(rememberScrollState())) {
            when (page) {
                "main" -> {
                    SettingsSection("حساب‌های شاد") {
                        accounts.forEach { acc ->
                            Row(
                                modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Avatar(name = acc.label, seed = acc.id, size = 40,
                                    online = acc.status.name == "CONNECTED")
                                Spacer(Modifier.width(10.dp))
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(acc.label, color = c.text, fontSize = 14.sp)
                                    Text(acc.phone, color = c.muted, fontSize = 12.sp)
                                    Text(accountStatusLabel(acc.status),
                                        color = accountStatusColor(acc.status), fontSize = 11.sp)
                                }
                                IconButton(onClick = {
                                    scope.launch {
                                        val domain = app.container.accountManager.accounts().firstOrNull { it.id == acc.id }
                                        if (domain != null) app.container.accountManager.reconnect(domain.id)
                                    }
                                }) { Icon(Icons.Filled.Refresh, "اتصال مجدد", tint = c.accent, modifier = Modifier.size(18.dp)) }
                                IconButton(onClick = {
                                    scope.launch {
                                        app.container.accountManager.removeAccount(acc.id)
                                    }
                                }) { Icon(Icons.Filled.Delete, "خروج از حساب", tint = c.danger, modifier = Modifier.size(18.dp)) }
                            }
                        }
                        SettingsRow("افزودن حساب شاد") { showLogin = true }
                    }
                    SettingsSection("پیام‌رسانی") {
                        SettingsRow("پیام‌های آماده") { page = "quick" }
                        SettingsRow("مدیریت متغیرهای پیام") { page = "variables" }
                        SettingsRow("شماره‌ها و مخاطبین") { onOpenPhones() }
                        SettingsRow("منبع {phone}: " + if (phoneSource == "ACCOUNT") "حساب ارسال‌کننده" else "شماره مخاطب") {
                            scope.launch { app.container.prefs.setPhoneSource(if (phoneSource == "ACCOUNT") "CONTACT" else "ACCOUNT") }
                        }
                    }
                    SettingsSection("اعلان‌ها") {
                        SettingsRow("اعلان‌ها و صدا") { page = "notifications" }
                    }
                    SettingsSection("ظاهر") {
                        SettingsRow("حالت نمایش: " + when (themeMode) {
                            "DARK" -> "شب"; "LIGHT" -> "روز"; else -> "سیستم"
                        }) { page = "theme" }
                        SettingsRow("زبان: " + when (language) {
                            "en" -> "English"; "ar" -> "العربية"; else -> "فارسی"
                        }) {
                            scope.launch {
                                app.container.prefs.setLanguage(when (language) {
                                    "fa" -> "en"; "en" -> "ar"; else -> "fa"
                                })
                            }
                        }
                    }
                    SettingsSection("درباره") {
                        SettingsRow("راهنما") { page = "help" }
                        SettingsRow("xArt Sh 1.10 (110) • GPLv3") { page = "about" }
                    }
                }
                "quick" -> QuickMessagesEditor()
                "variables" -> VariablesScreen(phoneSource)
                "notifications" -> {
                    SwitchSetting("اعلان پیام‌ها", notifications) { scope.launch { app.container.prefs.setNotifications(it) } }
                    SwitchSetting("نمایش پیش‌نمایش متن", preview) { scope.launch { app.container.prefs.setNotificationPreview(it) } }
                    SwitchSetting("صدای اعلان", sound) { scope.launch { app.container.prefs.setNotificationSound(it) } }
                    SwitchSetting("لرزش", vibration) { scope.launch { app.container.prefs.setNotificationVibration(it) } }
                    SettingsSection("اعلان هر حساب") {
                        accounts.forEach { acc ->
                            AccountNotifSwitch(acc.id, acc.label)
                        }
                    }
                }
                "theme" -> {
                    SettingsSection("حالت نمایش") {
                        listOf("SYSTEM" to "پیروی از سیستم", "DARK" to "حالت شب", "LIGHT" to "حالت روز").forEach { (mode, label) ->
                            SettingsRow(label + if (themeMode == mode) " ✓" else "") {
                                scope.launch {
                                    app.container.prefs.setThemeMode(mode)
                                    app.container.prefs.setTheme(if (mode == "LIGHT") AppTheme.DAY else AppTheme.TELEGRAM_DARK)
                                }
                            }
                        }
                        SettingsRow("وارد کردن فایل تم (.attheme)") { themePicker.launch("*/*") }
                    }
                }
                "about" -> {
                    Text(
                        "xArt Sh 1.10 (110)\nپیام‌رسان مستقل و چنداکانتی شاد با رابط کاربری مبتنی بر Telegram X.\n\n"
                            + "تمام ارتباطات مستقیماً با سرور واقعی شاد (IranLMS API v6) انجام می‌شود؛ هیچ اتصال، نشست یا درخواستی به تلگرام وجود ندارد.\n\n"
                            + "منتشرشده تحت مجوز GNU GPL v3.0 or later. متن کامل مجوز در LICENSE و فهرست دارایی‌های Third-party در THIRDPARTY.md قرار دارد.",
                        color = c.text, fontSize = 13.sp, modifier = Modifier.padding(16.dp)
                    )
                }
                "help" -> {
                    Text(
                        "• حساب‌ها را از منوی کناری (آیکون منو در گوشه بالا) اضافه، انتخاب یا حذف کنید.\n\n"
                            + "• همه گفتگوهای تمام حساب‌ها در یک لیست نمایش داده می‌شوند و هر گفتگو با حساب مالک خود ارسال می‌شود.\n\n"
                            + "• دکمه پیام‌های آماده جایگزین ایموجی در کادر نوشتن است؛ متن انتخابی پیش از ارسال قابل ویرایش است.\n\n"
                            + "• وضعیت تیک‌ها فقط بر اساس پاسخ واقعی سرور شاد است؛ تیک دوم بدون تأیید سرور نمایش داده نمی‌شود.\n\n"
                            + "• تماس و دعوت دوستان تا زمانی که شاد API عملیاتی متناظر ارائه ندهد، نمایش داده نمی‌شود.",
                        color = c.text, fontSize = 13.sp, modifier = Modifier.padding(16.dp)
                    )
                }
            }
            Spacer(Modifier.height(24.dp))
        }
    }
    if (showLogin) {
        LoginFlowDialog(onDismiss = { showLogin = false }, onDone = { showLogin = false }, onError = {})
    }
}

@Composable
private fun SettingsSection(title: String, content: @Composable () -> Unit) {
    val c = Tgx.colors
    Column(modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp)) {
        Text(title, color = c.accent, fontSize = 13.sp, fontWeight = FontWeight.Medium,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp))
        Column(
            modifier = Modifier.clip(RoundedCornerShape(12.dp)).background(c.surface)
                .border(1.dp, c.divider, RoundedCornerShape(12.dp))
        ) { content() }
    }
}

@Composable
private fun SettingsRow(label: String, onClick: () -> Unit) {
    val c = Tgx.colors
    Row(
        modifier = Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 14.dp, vertical = 13.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(label, color = c.text, fontSize = 14.sp, modifier = Modifier.weight(1f))
        Icon(Icons.Filled.KeyboardArrowRight, null, tint = c.muted, modifier = Modifier.size(18.dp))
    }
}

@Composable
private fun SwitchSetting(label: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    val c = Tgx.colors
    Row(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(label, color = c.text, fontSize = 14.sp, modifier = Modifier.weight(1f))
        Switch(checked = checked, onCheckedChange = onChange)
    }
}

@Composable
private fun AccountNotifSwitch(accountId: String, label: String) {
    val app = LocalApp()
    val scope = rememberCoroutineScope()
    val enabled by app.container.prefs.notificationsForAccount(accountId).collectAsState(initial = true)
    SwitchSetting("اعلان «$label»", enabled) {
        scope.launch { app.container.prefs.setNotificationsForAccount(accountId, it) }
    }
}

@Composable
private fun VariablesScreen(phoneSource: String) {
    val c = Tgx.colors
    SettingsSection("متغیرهای پیام آماده") {
        Column(modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp)) {
            Text(
                "هنگام انتخاب پیام آماده، هر متغیر با مقدار واقعی از موتور شاد جایگزین می‌شود و متن در کادر نوشتن قرار می‌گیرد. "
                    + "اگر مقداری موجود نباشد، متغیر خام باقی می‌ماند و عدد یا شماره ساختگی ساخته نمی‌شود.",
                color = c.muted, fontSize = 12.sp
            )
            Spacer(Modifier.height(10.dp))
            ShadUiAdapter.QUICK_VARIABLES.forEach { (variable, meaning) ->
                Column(Modifier.padding(vertical = 5.dp)) {
                    Text(variable, color = c.accent, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                    Text(
                        meaning + if (variable == "{phone}") " (منبع فعلی: " +
                            (if (phoneSource == "ACCOUNT") "شماره حساب ارسال‌کننده" else "شماره مخاطب") + ")" else "",
                        color = c.text, fontSize = 12.sp
                    )
                }
            }
            Spacer(Modifier.height(8.dp))
            Text("مثال: سلام، شماره تماس شما {phone} است.", color = c.muted, fontSize = 12.sp)
        }
    }
}

@Composable
private fun QuickMessagesEditor() {
    val app = LocalApp()
    val scope = rememberCoroutineScope()
    val c = Tgx.colors
    val items by app.container.db.templateDao().observeQuickMessages().collectAsState(initial = emptyList())
    var title by remember { mutableStateOf("") }
    var body by remember { mutableStateOf("") }
    var category by remember { mutableStateOf("") }
    var search by remember { mutableStateOf("") }
    var editingId by remember { mutableStateOf<String?>(null) }

    Column(modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)) {
        OutlinedTextField(value = search, onValueChange = { search = it },
            placeholder = { Text("جستجو…", fontSize = 13.sp) }, singleLine = true, modifier = Modifier.fillMaxWidth())
        val matched = items.filter { search.isBlank() || it.title.contains(search, true) || it.body.contains(search, true) || it.category.contains(search, true) }
        matched.forEach { qm ->
            Row(
                modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp)
                    .clip(RoundedCornerShape(12.dp)).background(c.surface)
                    .border(1.dp, c.divider, RoundedCornerShape(12.dp))
                    .padding(horizontal = 10.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(qm.title, color = c.text, fontSize = 14.sp, fontWeight = FontWeight.Medium)
                    Text(qm.body, color = c.muted, fontSize = 12.sp, maxLines = 3)
                    if (qm.category.isNotBlank()) Text(qm.category, color = c.accent, fontSize = 10.sp)
                }
                TextButton(onClick = {
                    editingId = qm.id; title = qm.title; body = qm.body; category = qm.category
                }) { Text("ویرایش", color = c.accent, fontSize = 12.sp) }
                IconButton(onClick = { scope.launch { app.container.db.templateDao().deleteQuick(qm) } }) {
                    Icon(Icons.Filled.Delete, "حذف", tint = c.danger, modifier = Modifier.size(18.dp))
                }
            }
        }
        Spacer(Modifier.height(10.dp))
        Text("افزودن متغیر به متن:", color = c.muted, fontSize = 12.sp)
        Row(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
            ShadUiAdapter.QUICK_VARIABLES.take(4).forEach { (v, _) ->
                AssistChip(onClick = { body += v }, label = { Text(v, fontSize = 11.sp) })
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
            ShadUiAdapter.QUICK_VARIABLES.drop(4).forEach { (v, _) ->
                AssistChip(onClick = { body += v }, label = { Text(v, fontSize = 11.sp) })
            }
        }
        Spacer(Modifier.height(8.dp))
        OutlinedTextField(value = title, onValueChange = { title = it }, label = { Text("عنوان") }, modifier = Modifier.fillMaxWidth())
        Spacer(Modifier.height(6.dp))
        OutlinedTextField(value = category, onValueChange = { category = it }, label = { Text("دسته (اختیاری)") }, modifier = Modifier.fillMaxWidth())
        Spacer(Modifier.height(6.dp))
        OutlinedTextField(value = body, onValueChange = { body = it }, label = { Text("متن پیام") }, modifier = Modifier.fillMaxWidth())
        Spacer(Modifier.height(8.dp))
        Button(onClick = {
            if (title.isBlank() || body.isBlank()) return@Button
            scope.launch {
                val existing = items.firstOrNull { it.id == editingId }
                app.container.db.templateDao().upsertQuick(
                    QuickMessage(
                        id = editingId ?: UUID.randomUUID().toString(),
                        title = title, body = body, category = category.trim(),
                        enabled = existing?.enabled ?: true,
                        sortOrder = existing?.sortOrder ?: items.size
                    )
                )
            }
            title = ""; body = ""; category = ""; editingId = null
        }, modifier = Modifier.fillMaxWidth()) {
            Text(if (editingId != null) "ذخیره تغییرات" else "افزودن پیام آماده")
        }
    }
}
