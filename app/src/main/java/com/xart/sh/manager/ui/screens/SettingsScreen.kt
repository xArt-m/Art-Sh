package com.xart.sh.manager.ui.screens

import com.xart.sh.manager.ui.components.LocalApp

import android.content.Intent
import android.net.Uri
import android.provider.OpenableColumns
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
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
import androidx.compose.ui.platform.LocalContext
import com.xart.sh.manager.XArtApp
import com.xart.sh.manager.ui.components.copyToClipboard
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.xart.sh.manager.R
import com.xart.sh.manager.core.DigitNormalizer
import com.xart.sh.manager.core.TelegramThemeParser
import com.xart.sh.manager.data.PhoneReply
import com.xart.sh.manager.data.QuickMessage
import com.xart.sh.manager.ui.components.Avatar
import com.xart.sh.manager.ui.components.TgIcon
import com.xart.sh.manager.ui.theme.AppTheme
import com.xart.sh.manager.ui.theme.XArtColors
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.UUID
import androidx.compose.material3.AssistChip

/**
 * Application Settings: separate from My Profile and Account Management.
 * Sections: account shortcuts, messaging templates (quick messages +
 * phone quick replies), notifications, security (encrypted 2FA vault),
 * app (language, Telegram theme import incl. bundled official themes,
 * cache), support (@idofss) and about.
 */
@Composable
fun SettingsScreen(
    theme: AppTheme,
    onThemeChange: (AppTheme) -> Unit,
    onOpenMyProfile: () -> Unit,
    onOpenAccounts: () -> Unit,
    onOpenPhones: () -> Unit
) {
    val app = LocalApp()
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    var page by remember { mutableStateOf("main") }
    val notificationsOn by app.container.prefs.notifications.collectAsState(initial = true)
    val previewOn by app.container.prefs.notificationPreview.collectAsState(initial = true)
    val vibrationOn by app.container.prefs.notificationVibration.collectAsState(initial = true)
    val soundOn by app.container.prefs.notificationSound.collectAsState(initial = true)
    val language by app.container.prefs.language.collectAsState(initial = "fa")
    val customThemeName by app.container.prefs.customThemeName.collectAsState(initial = null)
    val accounts by app.container.accountManager.observeAccounts().collectAsState(initial = emptyList())
    val activeAcc = accounts.firstOrNull { it.isActive } ?: accounts.firstOrNull()
    var themeMsg by remember { mutableStateOf<String?>(null) }
    var diag by remember { mutableStateOf<String?>(null) }
    var diagRunning by remember { mutableStateOf(false) }

    fun queryDisplayName(uri: Uri): String {
        var name = "theme.attheme"
        runCatching {
            context.contentResolver.query(
                uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null
            )?.use { c ->
                if (c.moveToFirst()) c.getString(0)?.let { name = it }
            }
        }
        return name
    }

    // Telegram theme import (.attheme / .tdesktop-theme): read bytes, parse,
    // store in internal storage, then activate as AppTheme.CUSTOM.
    val themeLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            scope.launch {
                val displayName = queryDisplayName(uri)
                val bytes = withContext(Dispatchers.IO) {
                    runCatching {
                        context.contentResolver.openInputStream(uri)?.readBytes()
                    }.getOrNull()
                }
                if (bytes == null) {
                    themeMsg = "خواندن فایل تم تلگرام ناموفق بود."
                } else {
                    val parsed = TelegramThemeParser.parse(bytes, displayName)
                    if (parsed == null || parsed.colors.isEmpty()) {
                        themeMsg = "این فایل یک تم معتبر تلگرام نیست."
                    } else {
                        app.container.prefs.importCustomTheme(bytes, displayName)
                        app.container.prefs.setTheme(AppTheme.CUSTOM)
                        themeMsg = "تم «${parsed.name}» با ${parsed.colors.size} رنگ اعمال شد."
                    }
                }
            }
        }
    }

    Scaffold(containerColor = XArtColors.Bg) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(rememberScrollState())
                .padding(16.dp)
        ) {
            when (page) {
                "main" -> {
                    Text("تنظیمات", fontSize = 22.sp, fontWeight = FontWeight.Bold, color = XArtColors.Text)
                    Spacer(Modifier.height(14.dp))
                    if (activeAcc != null) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(18.dp))
                                .background(XArtColors.Surface)
                                .clickable { onOpenMyProfile() }
                                .padding(horizontal = 14.dp, vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Avatar(name = activeAcc.displayName.ifBlank { activeAcc.phone }, seed = activeAcc.id, size = 54)
                            Spacer(Modifier.width(12.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = activeAcc.displayName.ifBlank { activeAcc.phone },
                                    color = XArtColors.Text,
                                    fontSize = 17.sp,
                                    fontWeight = FontWeight.Medium
                                )
                                Text(
                                    text = DigitNormalizer.normalizePhone(activeAcc.phone),
                                    color = XArtColors.Text2,
                                    fontSize = 13.sp
                                )
                            }
                            Icon(Icons.Filled.KeyboardArrowRight, contentDescription = null, tint = XArtColors.Text2)
                        }
                        Spacer(Modifier.height(16.dp))
                    }
                    SettingsHeader("حساب")
                    SettingsRow("پروفایل من") { onOpenMyProfile() }
                    SettingsRow("مدیریت حساب‌ها") { onOpenAccounts() }
                    Spacer(Modifier.height(12.dp))
                    SettingsHeader("پیام‌رسانی")
                    SettingsRow("مدیریت پیام‌های آماده") { page = "quick" }
                    SettingsRow("مدیریت متغیرهای پیام") { page = "variables" }
                    SettingsRow("پاسخ‌های آماده شماره") { page = "phone" }
                    SettingsRow("شماره‌ها و مخاطبین") { onOpenPhones() }
                    Spacer(Modifier.height(12.dp))
                    SettingsHeader("اعلان‌ها و صدا")
                    SwitchRow("اعلان پیام‌ها", notificationsOn) {
                        scope.launch { app.container.prefs.setNotifications(it) }
                    }
                    SwitchRow("نمایش پیش‌نمایش پیام", previewOn) {
                        scope.launch { app.container.prefs.setNotificationPreview(it) }
                    }
                    SwitchRow("صدای اعلان", soundOn) {
                        scope.launch { app.container.prefs.setNotificationSound(it) }
                    }
                    SwitchRow("لرزش", vibrationOn) {
                        scope.launch { app.container.prefs.setNotificationVibration(it) }
                    }
                    accounts.forEach { acc ->
                        AccountNotificationSwitch(
                            accountId = acc.id,
                            label = "اعلان حساب " + (acc.displayName.ifBlank { DigitNormalizer.normalizePhone(acc.phone) })
                        )
                    }
                    Spacer(Modifier.height(12.dp))
                    SettingsHeader("امنیت و حریم خصوصی")
                    SettingsRow("رمزهای تأیید دومرحله‌ای ذخیره‌شده") { page = "vault" }
                    Spacer(Modifier.height(12.dp))
                    SettingsHeader("برنامه")
                    SettingsRow(
                        "پوسته: " + if (theme == AppTheme.CUSTOM) {
                            customThemeName ?: AppTheme.CUSTOM.labelFa
                        } else {
                            theme.labelFa
                        }
                    ) { page = "theme" }
                    SettingsRow("زبان: ${languageLabel(language)}") {
                        val next = when (language) {
                            "fa" -> "en"; "en" -> "ar"; else -> "fa"
                        }
                        scope.launch { app.container.prefs.setLanguage(next) }
                    }
                    SettingsRow("مدیریت حافظه پنهان") {
                        scope.launch { app.container.db.clearAllTables() }
                    }
                    Spacer(Modifier.height(12.dp))
                    SettingsHeader("اتصال و وضعیت سرورها")
                    SettingsRow(if (diagRunning) "در حال تست اتصال…" else "تست اتصال به سرورهای شاد") {
                        if (!diagRunning) {
                            diagRunning = true
                            scope.launch {
                                diag = runCatching { buildDiagReport(app) }
                                    .getOrDefault("تست اتصال ناموفق بود.")
                                diagRunning = false
                            }
                        }
                    }
                    diag?.let { report ->
                        Spacer(Modifier.height(6.dp))
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(16.dp))
                                .background(XArtColors.Surface)
                                .border(1.dp, XArtColors.Divider.copy(alpha = 0.45f), RoundedCornerShape(16.dp))
                                .padding(horizontal = 14.dp, vertical = 10.dp)
                        ) {
                            Text(report, color = XArtColors.Text, fontSize = 13.sp)
                            Spacer(Modifier.height(4.dp))
                            TextButton(onClick = { copyToClipboard(context, report) }) {
                                Text("کپی گزارش", color = XArtColors.Accent)
                            }
                        }
                    }
                    Spacer(Modifier.height(12.dp))
                    SettingsHeader("درباره")
                    SettingsRow("xArt Sh — نسخه ۱.۰۹") { page = "about" }
                }
                "quick" -> {
                    BackRow("مدیریت پیام‌های آماده") { page = "main" }
                    QuickMessagesEditor(onOpenVariables = { page = "variables" })
                }
                "variables" -> {
                    BackRow("مدیریت متغیرهای پیام") { page = "main" }
                    VariablesScreen()
                }
                "phone" -> {
                    BackRow("پاسخ‌های آماده شماره") { page = "main" }
                    PhoneRepliesEditor()
                }
                "vault" -> {
                    BackRow("رمزهای تأیید دومرحله‌ای") { page = "main" }
                    TwoStepVaultEditor()
                }
                "theme" -> {
                    BackRow("پوسته و تم") { page = "main" }
                    val themeMode by app.container.prefs.themeMode.collectAsState(initial = "SYSTEM")
                    SettingsHeader("حالت نمایش")
                    listOf("SYSTEM" to "سیستم", "LIGHT" to "روشن", "DARK" to "تیره").forEach { (mode, label) ->
                        ThemePresetRow(
                            label = label,
                            selected = themeMode == mode,
                            onClick = {
                                scope.launch {
                                    app.container.prefs.setThemeMode(mode)
                                    if (theme != AppTheme.CUSTOM) {
                                        when (mode) {
                                            "LIGHT" -> app.container.prefs.setTheme(AppTheme.DAY)
                                            "DARK" -> app.container.prefs.setTheme(AppTheme.GLASS)
                                        }
                                    }
                                }
                            }
                        )
                    }
                    Spacer(Modifier.height(12.dp))
                    SettingsHeader("تم‌های رسمی تلگرام (داخل برنامه)")
                    AppTheme.entries.filter { it != AppTheme.CUSTOM }.forEach { preset ->
                        ThemePresetRow(
                            label = preset.labelFa,
                            selected = theme == preset,
                            onClick = {
                                onThemeChange(preset)
                                scope.launch {
                                    app.container.prefs.setThemeMode(if (preset.dark) "DARK" else "LIGHT")
                                }
                            }
                        )
                    }
                    Spacer(Modifier.height(12.dp))
                    SettingsHeader("تم تلگرام سفارشی")
                    if (customThemeName != null) {
                        ThemePresetRow(
                            label = customThemeName ?: "تم سفارشی",
                            selected = theme == AppTheme.CUSTOM,
                            onClick = { onThemeChange(AppTheme.CUSTOM) }
                        )
                        SettingsRow("حذف تم سفارشی واردشده") {
                            scope.launch {
                                app.container.prefs.clearCustomTheme()
                                themeMsg = "تم سفارشی حذف شد."
                            }
                        }
                    }
                    SettingsRow("وارد کردن فایل تم تلگرام (.attheme)") {
                        themeLauncher.launch(arrayOf("*/*"))
                    }
                    if (themeMsg != null) {
                        Spacer(Modifier.height(6.dp))
                        Text(themeMsg ?: "", color = XArtColors.Accent, fontSize = 12.sp)
                    }
                    Spacer(Modifier.height(8.dp))
                    Text(
                        "تم‌های داخلی دقیقاً از فایل‌های رسمی تلگرام (night/day/arctic/darkblue/bluebubbles) خوانده می‌شوند و روی همه بخش‌های برنامه اعمال می‌شوند. همچنین در گفتگوی «پیام‌های ذخیره‌شده» روی پیام حاوی فایل .attheme بزنید تا تم با یک لمس روی کل برنامه اعمال شود.",
                        color = XArtColors.Text2,
                        fontSize = 12.sp
                    )
                }
                "about" -> {
                    BackRow("درباره xArt Sh") { page = "main" }
                    Text(
                        "xArt Sh 1.09 (109)\nپیام‌رسان مستقل و چنداکانتی شاد با تجربه کاربری الهام‌گرفته از Telegram X\n\nالگوهای بصری، تم‌های .attheme، فونت Roboto و آیکون‌ها از Telegram X (GPL-3.0-or-later) الهام/استخراج شده‌اند. این برنامه کلاینت تلگرام نیست و هیچ اتصال، نشست، احراز هویت یا درخواستی به سرورهای تلگرام ندارد.\nتمام عملیات از طریق موتور واقعی شاد (IranLMS API v6) انجام می‌شود. تحت مجوز GPL-3.0-or-later منتشر می‌شود.",
                        color = XArtColors.Text2,
                        fontSize = 14.sp
                    )
                }
            }
        }
    }
}

private suspend fun buildDiagReport(app: XArtApp): String {
    val accounts = app.container.accountManager.accounts()
    if (accounts.isEmpty()) return "هنوز حسابی اضافه نشده است."
    val lines = mutableListOf<String>()
    lines += "حساب‌های متصل: ${accounts.size}"
    for (acc in accounts.take(3)) {
        val name = acc.displayName.ifBlank { acc.phone }
        lines += runCatching { app.container.accountManager.clientFor(acc).pingServer() }
            .fold(
                onSuccess = { "«$name»: متصل — ${it} میلی‌ثانیه" },
                onFailure = { "«$name»: خطا — ${it.message?.take(80) ?: "ناموفق"}" }
            )
    }
    val last = accounts.maxByOrNull { it.lastSyncAt }?.lastSyncAt ?: 0L
    if (last > 0) {
        val minutes = (System.currentTimeMillis() - last) / 60000
        lines += "آخرین همگام‌سازی: " + if (minutes < 1) "همین الان" else "$minutes دقیقه پیش"
    }
    return lines.joinToString("\n")
}

private fun languageLabel(code: String): String = when (code) {
    "fa" -> "فارسی"
    "en" -> "English"
    "ar" -> "العربية"
    else -> code
}

@Composable
private fun ThemePresetRow(label: String, selected: Boolean, onClick: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(bottom = 2.dp)
            .clip(RoundedCornerShape(20.dp))
            .background(XArtColors.Surface)
            .border(1.dp, XArtColors.Divider.copy(alpha = 0.45f), RoundedCornerShape(20.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 13.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(label, color = XArtColors.Text, fontSize = 15.sp, modifier = Modifier.weight(1f))
        if (selected) {
            Icon(Icons.Filled.Check, contentDescription = "انتخاب‌شده", tint = XArtColors.Accent)
        }
    }
}

@Composable
private fun SettingsHeader(text: String) {
    Text(text, color = XArtColors.Text2, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
    Spacer(Modifier.height(6.dp))
}

@Composable
private fun SettingsRow(label: String, onClick: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(bottom = 2.dp)
            .clip(RoundedCornerShape(20.dp))
            .background(XArtColors.Surface)
            .border(1.dp, XArtColors.Divider.copy(alpha = 0.45f), RoundedCornerShape(20.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 13.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(label, color = XArtColors.Text, fontSize = 15.sp)
    }
}

@Composable
private fun SwitchRow(label: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(bottom = 2.dp)
            .clip(RoundedCornerShape(20.dp))
            .background(XArtColors.Surface)
            .border(1.dp, XArtColors.Divider.copy(alpha = 0.45f), RoundedCornerShape(20.dp))
            .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(label, color = XArtColors.Text, fontSize = 15.sp, modifier = Modifier.weight(1f))
        Switch(checked = checked, onCheckedChange = onChange)
    }
}

@Composable
private fun AccountNotificationSwitch(accountId: String, label: String) {
    val app = LocalApp()
    val scope = rememberCoroutineScope()
    val enabled by app.container.prefs.notificationsForAccount(accountId).collectAsState(initial = true)
    SwitchRow(label, enabled) { scope.launch { app.container.prefs.setNotificationsForAccount(accountId, it) } }
}

@Composable
private fun BackRow(title: String, onBack: () -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        IconButton(onClick = onBack) {
            TgIcon(R.drawable.ic_ab_back, "بازگشت", tint = XArtColors.Text, modifier = Modifier.size(24.dp))
        }
        Text(title, fontSize = 18.sp, fontWeight = FontWeight.Medium, color = XArtColors.Text)
    }
    Spacer(Modifier.height(10.dp))
}

@Composable
private fun QuickMessagesEditor(onOpenVariables: () -> Unit) {
    val app = LocalApp()
    val scope = rememberCoroutineScope()
    val items by app.container.db.templateDao().observeQuickMessages().collectAsState(initial = emptyList())
    var title by remember { mutableStateOf("") }
    var body by remember { mutableStateOf("") }
    var category by remember { mutableStateOf("") }
    var search by remember { mutableStateOf("") }
    var editingId by remember { mutableStateOf<String?>(null) }

    OutlinedTextField(
        value = search,
        onValueChange = { search = it },
        placeholder = { Text("جستجوی پیام آماده…", fontSize = 13.sp) },
        leadingIcon = { Icon(Icons.Filled.Search, contentDescription = null, modifier = Modifier.size(18.dp)) },
        singleLine = true,
        modifier = Modifier.fillMaxWidth()
    )
    Spacer(Modifier.height(6.dp))
    TextButton(onClick = onOpenVariables, modifier = Modifier.fillMaxWidth()) {
        Text("مدیریت متغیرهای پیام و توضیح کامل آن‌ها", color = XArtColors.Accent)
    }

    // Grouped by category; uncategorised templates stay at the bottom.
    val q = search.trim()
    val matched = items.filter { q.isEmpty() || it.title.contains(q, true) || it.body.contains(q, true) || it.category.contains(q, true) }
    val grouped = matched.groupBy { it.category }
    grouped.keys.sortedWith(compareBy({ it.isBlank() }, { it })).forEach { cat ->
        if (cat.isNotBlank()) {
            Text(
                cat, color = XArtColors.Accent, fontWeight = FontWeight.SemiBold,
                fontSize = 13.sp, modifier = Modifier.padding(top = 10.dp, bottom = 4.dp)
            )
        }
        grouped[cat].orEmpty().forEach { qm ->
            TemplateRow(
                title = qm.title,
                body = qm.body,
                enabled = qm.enabled,
                onToggle = {
                    scope.launch {
                        app.container.db.templateDao().upsertQuick(qm.copy(enabled = !qm.enabled))
                    }
                },
                onDelete = { scope.launch { app.container.db.templateDao().deleteQuick(qm) } },
                onEdit = {
                    editingId = qm.id
                    title = qm.title
                    body = qm.body
                    category = qm.category
                },
                extraActions = {
                    val siblings = items.sortedWith(compareBy<QuickMessage> { it.category }.thenBy { it.sortOrder })
                    val idx = siblings.indexOfFirst { it.id == qm.id }
                    if (idx > 0) {
                        IconButton(onClick = {
                            scope.launch {
                                val prev = siblings[idx - 1]
                                app.container.db.templateDao().upsertQuick(qm.copy(sortOrder = prev.sortOrder - 1))
                            }
                        }, modifier = Modifier.size(28.dp)) {
                            Icon(Icons.Filled.KeyboardArrowUp, contentDescription = "بالا بردن", tint = XArtColors.Text2, modifier = Modifier.size(18.dp))
                        }
                    }
                    if (idx >= 0 && idx < siblings.size - 1) {
                        IconButton(onClick = {
                            scope.launch {
                                val next = siblings[idx + 1]
                                app.container.db.templateDao().upsertQuick(qm.copy(sortOrder = next.sortOrder + 1))
                            }
                        }, modifier = Modifier.size(28.dp)) {
                            Icon(Icons.Filled.KeyboardArrowDown, contentDescription = "پایین آوردن", tint = XArtColors.Text2, modifier = Modifier.size(18.dp))
                        }
                    }
                }
            )
        }
    }
    Spacer(Modifier.height(10.dp))
    Text(
        "متغیرها هنگام انتخاب با مقدار واقعی جایگزین می‌شوند؛ اگر مقداری موجود نباشد متغیر خام می‌ماند و عدد یا شماره ساختگی ساخته نمی‌شود.",
        color = XArtColors.Text2, fontSize = 12.sp
    )
    Spacer(Modifier.height(6.dp))
    listOf("{phone}", "{contact_phone}", "{account_phone}", "{name}", "{username}", "{date}", "{time}")
        .chunked(4).forEach { rowVars ->
            Row(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                modifier = Modifier.padding(bottom = 6.dp)
            ) {
                rowVars.forEach { v ->
                    AssistChip(onClick = { body += v }, label = { Text(v, fontSize = 12.sp) })
                }
            }
        }
    OutlinedTextField(value = title, onValueChange = { title = it }, label = { Text("عنوان") }, modifier = Modifier.fillMaxWidth())
    Spacer(Modifier.height(8.dp))
    OutlinedTextField(value = category, onValueChange = { category = it }, label = { Text("دسته (اختیاری)") }, modifier = Modifier.fillMaxWidth())
    Spacer(Modifier.height(8.dp))
    OutlinedTextField(value = body, onValueChange = { body = it }, label = { Text("متن پیام") }, modifier = Modifier.fillMaxWidth())
    Spacer(Modifier.height(8.dp))
    Button(
        onClick = {
            if (title.isBlank() || body.isBlank()) return@Button
            scope.launch {
                val existing = items.firstOrNull { it.id == editingId }
                app.container.db.templateDao().upsertQuick(
                    QuickMessage(
                        id = editingId ?: UUID.randomUUID().toString(),
                        title = title,
                        body = body,
                        enabled = existing?.enabled ?: true,
                        sortOrder = existing?.sortOrder ?: items.size,
                        category = category.trim()
                    )
                )
            }
            title = ""; body = ""; category = ""; editingId = null
        },
        modifier = Modifier.fillMaxWidth()
    ) { Text(if (editingId != null) "ذخیره تغییرات" else "افزودن پیام آماده") }
    if (editingId != null) {
        TextButton(
            onClick = { editingId = null; title = ""; body = ""; category = "" },
            modifier = Modifier.fillMaxWidth()
        ) { Text("لغو ویرایش") }
    }
}

/** All smart variables with their exact, honest meaning (Settings requirement). */
@Composable
private fun VariablesScreen() {
    val phoneSource by LocalApp().container.prefs.phoneSource.collectAsState(initial = "CONTACT")
    val rows = listOf(
        "{phone}" to ("شماره انتخاب‌شده (طبق منبع فعلی: " +
            (if (phoneSource == "ACCOUNT") "شماره حساب ارسال‌کننده" else "شماره مخاطب") + ")"),
        "{contact_phone}" to "شماره مخاطب از اطلاعات واقعی شاد",
        "{account_phone}" to "شماره اکانت ارسال‌کننده",
        "{name}" to "نام مخاطب",
        "{username}" to "نام کاربری مخاطب",
        "{date}" to "تاریخ امروز",
        "{time}" to "ساعت فعلی"
    )
    SettingsHeader("متغیرهای پیام آماده")
    Text(
        "این متغیرها در پیام‌های آماده کار می‌کنند. هنگام انتخاب یک پیام، مقدار واقعی جایگزین می‌شود و متن کامل در کادر نوشتن قرار می‌گیرد تا قبل از ارسال بررسی و ویرایش شود. اگر اطلاعاتی در دسترس نباشد، مقدار ساختگی تولید نمی‌شود و متغیر به‌صورت خام می‌ماند.",
        color = XArtColors.Text2, fontSize = 12.sp
    )
    Spacer(Modifier.height(10.dp))
    rows.forEach { (variable, meaning) ->
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = 5.dp)
                .clip(RoundedCornerShape(14.dp))
                .background(XArtColors.Surface)
                .padding(horizontal = 12.dp, vertical = 9.dp)
        ) {
            Text(variable, color = XArtColors.Accent, fontSize = 14.sp, fontWeight = FontWeight.Bold)
            Text(meaning, color = XArtColors.Text, fontSize = 12.sp)
        }
    }
    Spacer(Modifier.height(10.dp))
    Text(
        "مثال: سلام، شماره تماس شما {phone} است.",
        color = XArtColors.Text2, fontSize = 12.sp
    )
}

@Composable
private fun PhoneRepliesEditor() {
    val app = LocalApp()
    val scope = rememberCoroutineScope()
    val items by app.container.db.templateDao().observePhoneReplies().collectAsState(initial = emptyList())
    var title by remember { mutableStateOf("") }
    var body by remember { mutableStateOf("") }

    items.forEach { pr ->
        TemplateRow(
            title = pr.title,
            body = pr.body,
            enabled = pr.enabled,
            onToggle = {
                scope.launch {
                    app.container.db.templateDao().upsertPhoneReply(pr.copy(enabled = !pr.enabled))
                }
            },
            onDelete = { scope.launch { app.container.db.templateDao().deletePhoneReply(pr) } }
        )
    }
    Spacer(Modifier.height(10.dp))
    OutlinedTextField(value = title, onValueChange = { title = it }, label = { Text("عنوان") }, modifier = Modifier.fillMaxWidth())
    Spacer(Modifier.height(8.dp))
    OutlinedTextField(value = body, onValueChange = { body = it }, label = { Text("متن پاسخ") }, modifier = Modifier.fillMaxWidth())
    Spacer(Modifier.height(8.dp))
    Button(
        onClick = {
            if (title.isBlank() || body.isBlank()) return@Button
            scope.launch {
                app.container.db.templateDao().upsertPhoneReply(
                    PhoneReply(id = UUID.randomUUID().toString(), title = title, body = body)
                )
            }
            title = ""; body = ""
        },
        modifier = Modifier.fillMaxWidth()
    ) { Text("افزودن پاسخ شماره") }
}

@Composable
private fun TemplateRow(
    title: String,
    body: String,
    enabled: Boolean,
    onToggle: () -> Unit,
    onDelete: () -> Unit,
    onEdit: (() -> Unit)? = null,
    extraActions: @Composable () -> Unit = {}
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(bottom = 4.dp)
            .clip(RoundedCornerShape(14.dp))
            .background(XArtColors.Surface)
            .padding(horizontal = 12.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(title, color = XArtColors.Text, fontWeight = FontWeight.SemiBold)
            Text(body, color = XArtColors.Text2, fontSize = 13.sp)
        }
        extraActions()
        Switch(checked = enabled, onCheckedChange = { onToggle() })
        if (onEdit != null) {
            // TextButton instead of an icon: Icons.Filled.Edit is not in
            // the material-icons-core version this app depends on.
            TextButton(onClick = onEdit) {
                Text("ویرایش", color = XArtColors.Accent, fontSize = 12.sp)
            }
        }
        IconButton(onClick = onDelete) {
            Icon(Icons.Filled.Delete, contentDescription = "حذف", tint = XArtColors.Danger)
        }
    }
}

@Composable
private fun TwoStepVaultEditor() {
    val app = LocalApp()
    val scope = rememberCoroutineScope()
    val items by app.container.vault.observe().collectAsState(initial = emptyList())
    var label by remember { mutableStateOf("") }
    var phone by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var showAdd by remember { mutableStateOf(false) }

    Text(
        "رمزها فقط در حافظه رمزنگاری‌شده دستگاه ذخیره می‌شوند و هنگام ورود، فقط برای همان حساب و با تأیید صریح شما استفاده می‌شوند.",
        color = XArtColors.Text2,
        fontSize = 13.sp
    )
    Spacer(Modifier.height(10.dp))
    items.forEach { cred ->
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(bottom = 4.dp)
                .clip(RoundedCornerShape(14.dp))
                .background(XArtColors.Surface)
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(cred.label, color = XArtColors.Text, fontWeight = FontWeight.SemiBold)
                Text(
                    cred.accountPhone?.let { DigitNormalizer.normalizePhone(it) } ?: "بدون وابستگی به حساب",
                    color = XArtColors.Text2,
                    fontSize = 12.sp
                )
            }
            IconButton(onClick = { scope.launch { app.container.vault.remove(cred) } }) {
                Icon(Icons.Filled.Delete, contentDescription = "حذف", tint = XArtColors.Danger)
            }
        }
    }
    if (showAdd) {
        OutlinedTextField(value = label, onValueChange = { label = it }, label = { Text("برچسب") }, modifier = Modifier.fillMaxWidth())
        Spacer(Modifier.height(8.dp))
        OutlinedTextField(
            value = phone,
            onValueChange = { phone = DigitNormalizer.normalize(it) },
            label = { Text("شماره حساب (اختیاری)") },
            modifier = Modifier.fillMaxWidth()
        )
        Spacer(Modifier.height(8.dp))
        OutlinedTextField(value = password, onValueChange = { password = it }, label = { Text("رمز تأیید دومرحله‌ای") }, modifier = Modifier.fillMaxWidth())
        Spacer(Modifier.height(8.dp))
        Button(
            onClick = {
                if (label.isBlank() || password.isBlank()) return@Button
                scope.launch { app.container.vault.add(label, phone.ifBlank { null }, password) }
                label = ""; phone = ""; password = ""; showAdd = false
            },
            modifier = Modifier.fillMaxWidth()
        ) { Text("ذخیره رمزنگاری‌شده") }
    } else {
        Button(onClick = { showAdd = true }, modifier = Modifier.fillMaxWidth()) {
            Icon(Icons.Filled.Add, contentDescription = null)
            Text("افزودن رمز")
        }
    }
}
