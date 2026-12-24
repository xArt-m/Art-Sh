package com.xart.sh.manager.ui.components

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.xart.sh.manager.R
import com.xart.sh.manager.XArtApp
import com.xart.sh.manager.core.DigitNormalizer
import com.xart.sh.manager.core.PhoneDetector
import com.xart.sh.manager.ui.theme.XArtColors
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

/** Application container accessor used by every screen. */
@Composable
fun LocalApp(): XArtApp =
    LocalContext.current.applicationContext as XArtApp

@Composable
fun EmptyState(title: String, subtitle: String) {
    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text(title, color = XArtColors.Text, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.height(6.dp))
            Text(subtitle, color = XArtColors.Text2, fontSize = 13.sp)
        }
    }
}

/** Telegram's avatar background palette (deterministic per seed). */
private val AVATAR_COLORS = listOf(
    Color(0xFFF48FB1), Color(0xFFCE93D8), Color(0xFF9575CD), Color(0xFF4FC3F7),
    Color(0xFF4DB6AC), Color(0xFFAED581), Color(0xFFFFD54F), Color(0xFFFFB74D),
    Color(0xFFFF8A65), Color(0xFFE57373), Color(0xFFBA68C8), Color(0xFF81D4FA)
)

fun avatarColor(seed: String): Color {
    var h = 5381
    for (c in seed) h = ((h shl 5) + h) + c.code
    return AVATAR_COLORS[kotlin.math.abs(h) % AVATAR_COLORS.size]
}

@Composable
fun Avatar(
    name: String,
    seed: String,
    modifier: Modifier = Modifier,
    size: Int = 52,
    online: Boolean = false,
    ring: Boolean = false
) {
    val initial = name.trim().firstOrNull()?.uppercase() ?: "؟"
    Box(modifier = modifier.size(size.dp), contentAlignment = Alignment.Center) {
        Box(
            modifier = Modifier
                .size(size.dp)
                .clip(CircleShape)
                .background(avatarColor(seed))
                .then(if (ring) Modifier.border(2.dp, XArtColors.Accent, CircleShape) else Modifier),
            contentAlignment = Alignment.Center
        ) {
            Text(
                text = initial,
                color = Color.White,
                fontSize = (size * 0.42f).sp,
                fontWeight = FontWeight.Medium
            )
        }
        if (online) {
            Box(
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .size((size * 0.26f).dp)
                    .clip(CircleShape)
                    .background(Color(0xFF31C24B))
                    .border(2.dp, XArtColors.Bg, CircleShape)
            )
        }
    }
}

/** Official Telegram drawable (copied from the Telegram Android source tree). */
@Composable
fun TgIcon(
    resId: Int,
    contentDescription: String? = null,
    tint: Color = Color.Unspecified,
    modifier: Modifier = Modifier
) {
    Icon(
        painter = painterResource(resId),
        contentDescription = contentDescription,
        tint = tint,
        modifier = modifier
    )
}

fun formatClock(ts: Long): String {
    if (ts <= 0) return ""
    return SimpleDateFormat("HH:mm", Locale("fa")).format(Date(ts))
}

fun formatTime(ts: Long): String {
    if (ts <= 0) return ""
    val cal = Calendar.getInstance().apply { timeInMillis = ts }
    val now = Calendar.getInstance()
    val sdf = SimpleDateFormat("HH:mm", Locale("fa"))
    return when {
        cal.get(Calendar.DAY_OF_YEAR) == now.get(Calendar.DAY_OF_YEAR) &&
            cal.get(Calendar.YEAR) == now.get(Calendar.YEAR) -> sdf.format(Date(ts))
        now.timeInMillis - ts < 7 * 24 * 3600_000L ->
            SimpleDateFormat("EEE", Locale("fa")).format(Date(ts))
        else -> SimpleDateFormat("yyyy/MM/dd", Locale("fa")).format(Date(ts))
    }
}

fun copyToClipboard(context: Context, text: String) {
    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
    cm.setPrimaryClip(ClipData.newPlainText("xart", text))
}

/**
 * Message text with phone numbers rendered in English digits, highlighted,
 * with a copy icon. Tapping the copy icon also opens the phone-based
 * quick-reply menu (when provided).
 */
@Composable
fun PhoneAwareText(
    text: String,
    color: Color,
    onPhoneTap: ((String) -> Unit)? = null,
    fontSize: Int = 15
) {
    val context = LocalContext.current
    val found = PhoneDetector.findAll(text)
    if (found.isEmpty()) {
        Text(text = DigitNormalizer.normalize(text), color = color, fontSize = fontSize.sp)
        return
    }
    val annotated = buildAnnotatedString {
        var cursor = 0
        for (f in found) {
            if (f.start > cursor) {
                append(DigitNormalizer.normalize(text.substring(cursor, f.start)))
            }
            withStyle(SpanStyle(color = XArtColors.Accent, fontWeight = FontWeight.SemiBold)) {
                append(f.normalized)
            }
            append(" ⧉")
            cursor = f.end
        }
        if (cursor < text.length) append(DigitNormalizer.normalize(text.substring(cursor)))
    }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(
            text = annotated,
            color = color,
            fontSize = fontSize.sp,
            modifier = Modifier.weight(1f, fill = false)
        )
        IconButton(onClick = {
            val first = found.first().normalized
            copyToClipboard(context, first)
            onPhoneTap?.invoke(first)
        }) {
            TgIcon(R.drawable.msg_copy, "کپی شماره", tint = XArtColors.Text2, modifier = Modifier.size(20.dp))
        }
    }
}

/** Tiny status dot used in headers. */
@Composable
fun StatusDot(online: Boolean, modifier: Modifier = Modifier) {
    Canvas(modifier = modifier.size(8.dp)) {
        drawCircle(color = if (online) Color(0xFF31C24B) else XArtColors.Text2)
    }
}

@Composable
fun SectionTitle(text: String) {
    Text(
        text = text,
        color = XArtColors.Accent,
        fontSize = 13.sp,
        fontWeight = FontWeight.SemiBold,
        modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 14.dp, bottom = 6.dp)
    )
}

/** Small pill showing which account a chat belongs to. */
@Composable
fun AccountBadge(label: String) {
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(10.dp))
            .background(XArtColors.Accent.copy(alpha = 0.18f))
            .padding(horizontal = 8.dp, vertical = 3.dp)
    ) {
        Text(label, color = XArtColors.Accent, fontSize = 11.sp)
    }
}

/** Account initial badge overlaid on a chat avatar (bottom-start corner). */
@Composable
fun AccountAvatarBadge(accountName: String, accountId: String, modifier: Modifier = Modifier) {
    val initial = accountName.trim().firstOrNull()?.uppercase() ?: "؟"
    Box(
        modifier = modifier
            .size(20.dp)
            .clip(CircleShape)
            .background(avatarColor(accountId))
            .border(2.dp, XArtColors.Bg, CircleShape),
        contentAlignment = Alignment.Center
    ) {
        Text(initial, color = Color.White, fontSize = 10.sp, fontWeight = FontWeight.Bold)
    }
}
