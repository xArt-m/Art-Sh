package com.xart.sh.manager.tgx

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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ChatBubble
import androidx.compose.material.icons.filled.Contacts
import androidx.compose.material.icons.filled.HelpOutline
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.Logout
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.WbSunny
import androidx.compose.material.icons.filled.DarkMode
import androidx.compose.material3.Divider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.xart.sh.manager.data.AccountStatus
import com.xart.sh.manager.tgx.ShadUiAdapter.UiAccount
import com.xart.sh.manager.ui.components.Avatar
import com.xart.sh.manager.ui.components.accountStatusColor
import com.xart.sh.manager.ui.components.accountStatusLabel

/**
 * Telegram X side menu (DrawerController equivalent).
 *
 * Only menu entries backed by real Shad operations appear:
 *  - Calls and Invite Friends are intentionally omitted because the current
 *    Shad engine has no verified call / invite API (no fake placeholders).
 *  - Saved Messages uses the real Shad own-user_guid conversation.
 */
@Composable
fun TgxDrawer(
    accounts: List<UiAccount>,
    activeAccount: UiAccount?,
    dark: Boolean,
    onSelectAccount: (String) -> Unit,
    onAddAccount: () -> Unit,
    onLogoutAccount: (String) -> Unit,
    onOpenContacts: () -> Unit,
    onOpenSavedMessages: () -> Unit,
    onOpenSettings: () -> Unit,
    onOpenHelp: () -> Unit,
    onToggleTheme: () -> Unit
) {
    var expanded by remember { mutableStateOf(false) }
    val c = Tgx.colors

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(c.sidebar)
            .verticalScroll(rememberScrollState())
            .padding(top = 8.dp, bottom = 20.dp)
    ) {
        // ---- Header: active account + phone + expand accounts ----
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clickable { expanded = !expanded }
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box {
                Avatar(
                    name = activeAccount?.label ?: "xArt Sh",
                    seed = activeAccount?.id ?: "xart",
                    size = 56,
                    online = activeAccount?.status == AccountStatus.CONNECTED
                )
            }
            Spacer(Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    activeAccount?.label ?: "xArt Sh",
                    color = c.text,
                    fontSize = 16.sp,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Spacer(Modifier.height(2.dp))
                Text(
                    activeAccount?.phone?.takeIf { it.isNotBlank() } ?: "حساب شاد انتخاب نشده",
                    color = c.muted,
                    fontSize = 13.sp
                )
                if (activeAccount != null && activeAccount.status != AccountStatus.CONNECTED) {
                    Text(
                        accountStatusLabel(activeAccount.status),
                        color = accountStatusColor(activeAccount.status),
                        fontSize = 11.sp
                    )
                }
            }
            Icon(
                if (expanded) Icons.Filled.KeyboardArrowUp else Icons.Filled.KeyboardArrowDown,
                contentDescription = if (expanded) "بستن فهرست حساب‌ها" else "نمایش حساب‌ها",
                tint = c.muted,
                modifier = Modifier.size(22.dp)
            )
        }

        // ---- Expandable account list (unlimited Shad accounts) ----
        if (expanded) {
            Column(modifier = Modifier.padding(horizontal = 8.dp)) {
                accounts.forEach { acc ->
                    val selected = acc.id == activeAccount?.id
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(androidx.compose.foundation.shape.RoundedCornerShape(12.dp))
                            .background(if (selected) c.sidebarSelected else Color.Transparent)
                            .clickable { onSelectAccount(acc.id); expanded = false }
                            .padding(horizontal = 8.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Avatar(name = acc.label, seed = acc.id, size = 38,
                            online = acc.status == AccountStatus.CONNECTED)
                        Spacer(Modifier.width(10.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(acc.label, color = c.text, fontSize = 14.sp, maxLines = 1,
                                overflow = TextOverflow.Ellipsis)
                            Text(
                                acc.phone + (if (acc.unreadCount > 0) " • ${acc.unreadCount} خوانده‌نشده" else ""),
                                color = c.muted, fontSize = 11.sp
                            )
                        }
                        IconButton(
                            onClick = { onLogoutAccount(acc.id) },
                            modifier = Modifier.size(30.dp)
                        ) {
                            Icon(Icons.Filled.Logout, contentDescription = "خروج از این حساب",
                                tint = c.muted, modifier = Modifier.size(17.dp))
                        }
                    }
                }
                DrawerAction(
                    icon = Icons.Filled.Add,
                    label = "افزودن حساب",
                    tint = c.accent,
                    onClick = { expanded = false; onAddAccount() }
                )
            }
        }

        Divider(color = c.divider, thickness = 1.dp)
        Spacer(Modifier.height(4.dp))

        DrawerAction(Icons.Filled.ChatBubble, "گفتگوها", onClick = { /* main screen */ })
        DrawerAction(Icons.Filled.Contacts, "مخاطبین", onClick = onOpenContacts)
        DrawerAction(Icons.Filled.ChatBubble, "پیام‌های ذخیره‌شده", onClick = onOpenSavedMessages)
        Spacer(Modifier.height(4.dp))
        Divider(color = c.divider, thickness = 1.dp)
        Spacer(Modifier.height(4.dp))
        DrawerAction(Icons.Filled.Settings, "تنظیمات", onClick = onOpenSettings)
        DrawerAction(
            icon = if (dark) Icons.Filled.WbSunny else Icons.Filled.DarkMode,
            label = if (dark) "حالت روز" else "حالت شب",
            onClick = onToggleTheme
        )
        DrawerAction(Icons.Filled.HelpOutline, "راهنما", onClick = onOpenHelp)
        Spacer(Modifier.height(14.dp))
        Text(
            "xArt Sh 1.10 — پیام‌رسان مستقل شاد\nرابط الهام‌گرفته از Telegram X (GPLv3)",
            color = c.muted,
            fontSize = 11.sp,
            modifier = Modifier.padding(horizontal = 20.dp)
        )
    }
}

@Composable
private fun DrawerAction(
    icon: ImageVector,
    label: String,
    tint: Color = Tgx.colors.text,
    onClick: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 20.dp, vertical = 11.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(18.dp)
    ) {
        Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.size(22.dp))
        Text(label, color = tint, fontSize = 15.sp)
    }
}
