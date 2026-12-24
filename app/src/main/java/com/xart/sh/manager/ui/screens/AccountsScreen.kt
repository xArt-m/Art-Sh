package com.xart.sh.manager.ui.screens

import com.xart.sh.manager.ui.components.EmptyState

import com.xart.sh.manager.ui.components.LocalApp

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FloatingActionButton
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
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.xart.sh.manager.R
import com.xart.sh.manager.accounts.AccountManager
import com.xart.sh.manager.core.AppResult
import com.xart.sh.manager.core.DigitNormalizer
import com.xart.sh.manager.data.AccountStatus
import com.xart.sh.manager.data.ShadAccount
import com.xart.sh.manager.ui.components.Avatar
import com.xart.sh.manager.ui.components.TgIcon
import com.xart.sh.manager.ui.theme.XArtColors
import kotlinx.coroutines.launch

/**
 * Unlimited multi-account management: add, login, switch, reconnect,
 * remove, view status. No account cap anywhere. The header switcher
 * opens a Telegram-style quick-switch sheet.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AccountsScreen(onOpenMyProfile: () -> Unit) {
    val app = LocalApp()
    val scope = rememberCoroutineScope()
    val snackbar = remember { SnackbarHostState() }
    val accounts by app.container.accountManager.observeAccounts().collectAsState(initial = emptyList())
    var showLogin by remember { mutableStateOf(false) }
    var showSwitcher by remember { mutableStateOf(false) }
    var toRemove by remember { mutableStateOf<ShadAccount?>(null) }

    Scaffold(
        snackbarHost = { SnackbarHost(snackbar) },
        containerColor = XArtColors.Bg,
        floatingActionButton = {
            FloatingActionButton(onClick = { showLogin = true }, containerColor = XArtColors.Accent) {
                Icon(Icons.Filled.Add, contentDescription = "افزودن حساب", tint = Color.White)
            }
        }
    ) { padding ->
        Column(modifier = Modifier.fillMaxSize().padding(padding)) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(16.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("حساب‌ها", fontSize = 22.sp, fontWeight = FontWeight.Medium, color = XArtColors.Text)
                Spacer(Modifier.weight(1f))
                TextButton(onClick = { showSwitcher = true }) { Text("سوئیچ حساب") }
                TextButton(onClick = onOpenMyProfile) { Text("پروفایل من") }
            }
            if (accounts.isEmpty()) {
                EmptyState("هنوز حسابی اضافه نشده است", "با دکمه + یک حساب شاد اضافه کنید. محدودیتی در تعداد حساب‌ها نیست.")
            } else {
                LazyColumn(modifier = Modifier.fillMaxSize()) {
                    items(accounts, key = { it.id }) { acc ->
                        AccountRow(
                            account = acc,
                            onSwitch = {
                                scope.launch {
                                    app.container.accountManager.setActive(acc.id)
                                    snackbar.showSnackbar("حساب فعال تغییر کرد")
                                }
                            },
                            onReconnect = {
                                scope.launch {
                                    val res = app.container.accountManager.reconnect(acc.id)
                                    if (res is AppResult.Err) snackbar.showSnackbar(res.message)
                                }
                            },
                            onRemove = { toRemove = acc }
                        )
                    }
                }
            }
        }
    }

    if (showSwitcher) {
        ModalBottomSheet(onDismissRequest = { showSwitcher = false }, sheetState = rememberModalBottomSheetState()) {
            Text("تغییر حساب", fontWeight = FontWeight.Bold, fontSize = 17.sp, modifier = Modifier.padding(16.dp))
            accounts.forEach { acc ->
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable {
                            showSwitcher = false
                            scope.launch {
                                app.container.accountManager.setActive(acc.id)
                                snackbar.showSnackbar("حساب فعال تغییر کرد")
                            }
                        }
                        .padding(horizontal = 16.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Avatar(name = acc.displayName.ifBlank { acc.phone }, seed = acc.id, size = 48)
                    Spacer(Modifier.width(12.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = acc.displayName.ifBlank { acc.phone },
                            color = XArtColors.Text,
                            fontSize = 15.sp,
                            fontWeight = FontWeight.Medium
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
            TextButton(onClick = { showSwitcher = false; showLogin = true }, modifier = Modifier.fillMaxWidth()) {
                Icon(Icons.Filled.Add, contentDescription = null, tint = XArtColors.Accent)
                Spacer(Modifier.width(8.dp))
                Text("افزودن حساب جدید", color = XArtColors.Accent)
            }
            Spacer(Modifier.height(24.dp))
        }
    }

    if (showLogin) {
        LoginFlowDialog(
            onDismiss = { showLogin = false },
            onDone = {
                showLogin = false
                scope.launch { snackbar.showSnackbar("حساب با موفقیت اضافه شد") }
            },
            onError = { msg -> scope.launch { snackbar.showSnackbar(msg) } }
        )
    }

    if (toRemove != null) {
        AlertDialog(
            onDismissRequest = { toRemove = null },
            title = { Text("حذف حساب؟") },
            text = { Text("نشست این حساب از دستگاه حذف می‌شود. گفتگوهای شاد روی سرور دست‌نخورده می‌مانند.") },
            confirmButton = {
                Button(onClick = {
                    val acc = toRemove!!
                    toRemove = null
                    scope.launch { app.container.accountManager.removeAccount(acc.id) }
                }) { Text("حذف") }
            },
            dismissButton = { TextButton(onClick = { toRemove = null }) { Text("لغو") } }
        )
    }
}

@Composable
private fun AccountRow(
    account: ShadAccount,
    onSwitch: () -> Unit,
    onReconnect: () -> Unit,
    onRemove: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onSwitch)
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Avatar(name = account.displayName.ifBlank { account.phone }, seed = account.id, size = 52)
        Spacer(Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = account.displayName.ifBlank { account.phone },
                    color = XArtColors.Text,
                    fontSize = 16.sp,
                    fontWeight = FontWeight.Medium
                )
                if (account.isActive) {
                    Spacer(Modifier.width(6.dp))
                    Icon(Icons.Filled.CheckCircle, contentDescription = "فعال", tint = XArtColors.Accent, modifier = Modifier.size(16.dp))
                }
            }
            Text(
                text = DigitNormalizer.normalizePhone(account.phone),
                color = XArtColors.Text2,
                fontSize = 13.sp
            )
            Text(
                text = when (account.status) {
                    AccountStatus.CONNECTED -> "متصل" + if (account.unreadCount > 0) " • ${account.unreadCount} خوانده‌نشده" else ""
                    AccountStatus.CONNECTING -> "در حال اتصال…"
                    AccountStatus.DISCONNECTED -> "قطع"
                    AccountStatus.ERROR -> "خطا در اتصال"
                    AccountStatus.LOGGING_IN -> "در حال ورود…"
                },
                color = if (account.status == AccountStatus.CONNECTED) Color(0xFF31C24B) else XArtColors.Text2,
                fontSize = 12.sp
            )
        }
        IconButton(onClick = onReconnect) {
            Icon(Icons.Filled.Refresh, contentDescription = "اتصال مجدد", tint = XArtColors.Text2)
        }
        IconButton(onClick = onRemove) {
            TgIcon(R.drawable.msg_delete, "حذف حساب", tint = XArtColors.Danger, modifier = Modifier.size(22.dp))
        }
    }
}

/**
 * Add-account flow: phone -> (passkey if the account demands it) -> SMS code
 * -> session. 2FA passkey is sent inside sendCode (server status
 * SendPassKey), exactly like the web client; a saved vault credential is
 * only filled in after an explicit tap by the operator.
 */
@Composable
fun LoginFlowDialog(onDismiss: () -> Unit, onDone: () -> Unit, onError: (String) -> Unit) {
    val app = LocalApp()
    val scope = rememberCoroutineScope()
    var phone by remember { mutableStateOf("") }
    var code by remember { mutableStateOf("") }
    var twoStep by remember { mutableStateOf("") }
    var pending by remember { mutableStateOf<AccountManager.PendingLogin?>(null) }
    var busy by remember { mutableStateOf(false) }
    var needPassKey by remember { mutableStateOf(false) }
    var passKeyHint by remember { mutableStateOf("") }
    var savedCred by remember { mutableStateOf<com.xart.sh.manager.data.TwoStepCredential?>(null) }

    fun refreshSavedCred() {
        scope.launch {
            savedCred = app.container.accountManager.savedTwoStepFor(
                DigitNormalizer.normalizePhone(phone)
            )
        }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("افزودن حساب شاد") },
        text = {
            Column {
                OutlinedTextField(
                    value = phone,
                    onValueChange = { phone = DigitNormalizer.normalize(it) },
                    label = { Text("شماره تلفن (مثلاً 09123456789)") },
                    enabled = pending == null && !busy,
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                if (needPassKey && pending == null) {
                    Spacer(Modifier.height(10.dp))
                    OutlinedTextField(
                        value = twoStep,
                        onValueChange = { twoStep = it },
                        label = { Text("رمز تأیید دومرحله‌ای") },
                        enabled = !busy,
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    if (passKeyHint.isNotBlank()) {
                        Spacer(Modifier.height(4.dp))
                        Text(
                            "راهنما: $passKeyHint",
                            color = XArtColors.Text2,
                            fontSize = 12.sp
                        )
                    }
                    if (savedCred != null) {
                        TextButton(
                            onClick = {
                                scope.launch {
                                    val cred = savedCred ?: return@launch
                                    app.container.accountManager.readTwoStep(cred)?.let { twoStep = it }
                                }
                            },
                            enabled = !busy
                        ) { Text("استفاده از رمز ذخیره‌شده «${savedCred?.label}»") }
                    }
                }
                if (pending != null) {
                    Spacer(Modifier.height(10.dp))
                    OutlinedTextField(
                        value = code,
                        onValueChange = { code = DigitNormalizer.normalize(it) },
                        label = { Text("کد تأیید ارسال‌شده") },
                        enabled = !busy,
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
                if (busy) {
                    Spacer(Modifier.height(10.dp))
                    Box(modifier = Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                        CircularProgressIndicator()
                    }
                }
            }
        },
        confirmButton = {
            if (pending == null) {
                Button(
                    onClick = {
                        busy = true
                        scope.launch {
                            val pass = if (needPassKey) twoStep.ifBlank { null } else null
                            when (val res = app.container.accountManager.requestCode(phone, pass)) {
                                is AppResult.Ok -> {
                                    pending = res.value
                                    needPassKey = false
                                    passKeyHint = ""
                                }
                                is AppResult.Err -> {
                                    if (res.message.startsWith("TWO_STEP_REQUIRED")) {
                                        needPassKey = true
                                        passKeyHint = res.message.substringAfter("|", "")
                                        refreshSavedCred()
                                        onError("این حساب رمز تأیید دومرحله‌ای می‌خواهد؛ رمز را وارد کنید و دوباره «دریافت کد تأیید» را بزنید.")
                                    } else {
                                        onError(res.message)
                                    }
                                }
                            }
                            busy = false
                        }
                    },
                    enabled = !busy
                ) { Text("دریافت کد تأیید") }
            } else {
                Button(
                    onClick = {
                        busy = true
                        scope.launch {
                            val p = pending!!
                            when (val res = app.container.accountManager.verifyCode(p, code)) {
                                is AppResult.Ok -> onDone()
                                is AppResult.Err -> {
                                    if (res.message.startsWith("TWO_STEP_REQUIRED")) {
                                        pending = null
                                        needPassKey = true
                                        passKeyHint = res.message.substringAfter("|", "")
                                        refreshSavedCred()
                                        onError("این حساب رمز تأیید دومرحله‌ای می‌خواهد؛ از ابتدا رمز را وارد کنید و کد را دوباره بگیرید.")
                                    } else {
                                        onError(res.message)
                                    }
                                }
                            }
                            busy = false
                        }
                    },
                    enabled = !busy
                ) { Text("ورود") }
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("لغو") } }
    )
}
