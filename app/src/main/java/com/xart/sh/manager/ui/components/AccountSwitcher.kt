package com.xart.sh.manager.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.xart.sh.manager.core.DigitNormalizer
import com.xart.sh.manager.data.AccountStatus
import com.xart.sh.manager.data.ShadAccount
import com.xart.sh.manager.ui.theme.XArtColors

@Composable
fun accountStatusLabel(status: AccountStatus): String = when (status) {
    AccountStatus.CONNECTED -> "متصل"
    AccountStatus.CONNECTING -> "در حال اتصال…"
    AccountStatus.DISCONNECTED -> "قطع"
    AccountStatus.ERROR -> "خطا در اتصال"
    AccountStatus.LOGGING_IN -> "در حال ورود…"
}

@Composable
fun accountStatusColor(status: AccountStatus): Color =
    if (status == AccountStatus.CONNECTED) Color(0xFF31C24B) else XArtColors.Text2

/**
 * Telegram X style account switcher anchor in the TOP corner of the screen.
 * Shows the active Shad account avatar with a real connection indicator.
 * Switching accounts is performed ONLY from here (never a bottom floating menu).
 */
@Composable
fun ActiveAccountAvatar(
    account: ShadAccount?,
    onClick: () -> Unit
) {
    val label = account?.displayName?.ifBlank { account.phone } ?: "xArt Sh"
    Box(
        modifier = Modifier
            .size(42.dp)
            .clip(CircleShape)
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        Avatar(name = label, seed = account?.id ?: "xart", size = 36, online = account?.status == AccountStatus.CONNECTED)
    }
}

/**
 * Quick account switch sheet opened from the top-corner avatar.
 * Every account has its own independent Shad session; selecting one marks
 * it active without disconnecting or removing the others, and the unified
 * chat list remains the single home for ALL accounts.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AccountSwitcherSheet(
    accounts: List<ShadAccount>,
    onDismiss: () -> Unit,
    onSelect: (String) -> Unit,
    onAddAccount: () -> Unit,
    onOpenAccounts: () -> Unit
) {
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(),
        containerColor = XArtColors.Surface
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp)
                .padding(bottom = 24.dp)
        ) {
            Text(
                "جابه‌جایی حساب‌ها",
                color = XArtColors.Text,
                fontSize = 17.sp,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.padding(horizontal = 6.dp, vertical = 6.dp)
            )
            Text(
                "همه گفتگوهای تمام حساب‌ها در یک لیست مشترک نمایش داده می‌شوند.",
                color = XArtColors.Text2,
                fontSize = 12.sp,
                modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
            )
            Spacer(Modifier.height(10.dp))
            accounts.forEach { acc ->
                val label = acc.displayName.ifBlank { DigitNormalizer.normalizePhone(acc.phone) }
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(16.dp))
                        .background(if (acc.isActive) XArtColors.Accent.copy(alpha = 0.12f) else Color.Transparent)
                        .clickable {
                            onDismiss()
                            if (!acc.isActive) onSelect(acc.id)
                        }
                        .padding(horizontal = 10.dp, vertical = 9.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Avatar(name = label, seed = acc.id, size = 44, online = acc.status == AccountStatus.CONNECTED)
                    Spacer(Modifier.width(12.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(label, color = XArtColors.Text, fontSize = 15.sp, fontWeight = FontWeight.Medium)
                        Text(
                            DigitNormalizer.normalizePhone(acc.phone),
                            color = XArtColors.Text2,
                            fontSize = 12.sp
                        )
                        Text(
                            accountStatusLabel(acc.status),
                            color = accountStatusColor(acc.status),
                            fontSize = 11.sp
                        )
                    }
                    if (acc.isActive) {
                        Box(
                            modifier = Modifier.size(24.dp).clip(CircleShape).background(XArtColors.Accent),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(Icons.Filled.Check, contentDescription = "حساب فعال", tint = Color.White, modifier = Modifier.size(15.dp))
                        }
                    }
                }
            }
            Spacer(Modifier.height(8.dp))
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(16.dp))
                    .background(XArtColors.Surface2.copy(alpha = 0.6f))
                    .border(1.dp, XArtColors.Divider.copy(alpha = 0.5f), RoundedCornerShape(16.dp))
                    .clickable { onDismiss(); onAddAccount() }
                    .padding(horizontal = 12.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Icon(Icons.Filled.Add, contentDescription = null, tint = XArtColors.Accent)
                Text("افزودن حساب شاد", color = XArtColors.Accent, fontSize = 14.sp, fontWeight = FontWeight.Medium)
            }
            Spacer(Modifier.height(6.dp))
            TextButton(onClick = { onDismiss(); onOpenAccounts() }, modifier = Modifier.fillMaxWidth()) {
                Icon(Icons.Filled.Settings, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(8.dp))
                Text("مدیریت حساب‌ها", color = XArtColors.Text)
            }
        }
    }
}
