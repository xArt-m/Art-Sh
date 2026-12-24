package com.xart.sh.manager.ui.components

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.xart.sh.manager.core.DigitNormalizer
import com.xart.sh.manager.core.PhoneDetector
import com.xart.sh.manager.ui.theme.XArtColors
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

/** Deterministic avatar color from a seed string (no network needed). */
fun avatarColor(seed: String): Color {
    val palette = listOf(
        Color(0xFF2AABEE), Color(0xFF7B61FF), Color(0xFF00BFA6), Color(0xFFFF8A65),
        Color(0xFFEC407A), Color(0xFF26A69A), Color(0xFF5C6BC0), Color(0xFFAB47BC)
    )
    return palette[(seed.hashCode() and Int.MAX_VALUE) % palette.size]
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
    val initial = name.trim().firstOrNull()?.uppercase() ?: "?"
    Box(modifier = modifier.size(size.dp)) {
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
                fontSize = (size * 0.42).sp,
                fontWeight = FontWeight.SemiBold
            )
        }
        if (online) {
            Box(
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .size(14.dp)
                    .clip(CircleShape)
                    .background(XArtColors.Online)
            )
        }
    }
}

/** Small account badge shown on every conversation row. */
@Composable
fun AccountBadge(label: String, modifier: Modifier = Modifier) {
    Row(
        modifier = modifier
            .clip(CircleShape)
            .background(XArtColors.Surface2)
            .clickable { },
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            modifier = Modifier
                .size(16.dp)
                .clip(CircleShape)
                .background(avatarColor(label)),
            contentAlignment = Alignment.Center
        ) {
            Text(
                text = (label.firstOrNull()?.uppercase() ?: "?"),
                color = Color.White,
                fontSize = 9.sp,
                fontWeight = FontWeight.Bold
            )
        }
        Spacer(Modifier.width(4.dp))
        Text(
            text = label,
            fontSize = 10.sp,
            color = XArtColors.Text2,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

fun formatTime(ts: Long): String {
    if (ts <= 0) return ""
    val cal = Calendar.getInstance()
    val now = Calendar.getInstance()
    val sdf = SimpleDateFormat("HH:mm", Locale("fa"))
    return when {
        cal.get(Calendar.DAY_OF_YEAR) == now.get(Calendar.DAY_OF_YEAR) &&
            cal.get(Calendar.YEAR) == now.get(Calendar.YEAR) -> sdf.format(Date(ts))
        now.timeInMillis - ts < 7 * 24 * 3600_000L -> SimpleDateFormat("EEE", Locale("fa")).format(Date(ts))
        else -> SimpleDateFormat("yyyy/MM/dd", Locale("fa")).format(Date(ts))
    }
}

fun copyToClipboard(context: Context, text: String) {
    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
    cm.setPrimaryClip(ClipData.newPlainText("xart", text))
}

/**
 * Message text with phone numbers rendered in English digits, visually
 * highlighted, with a copy icon beside each number. Tapping a number
 * opens the phone-based quick-reply menu (when provided).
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
        // One-tap copy for the first detected number + quick-reply trigger.
        IconButton(onClick = {
            val first = found.first().normalized
            copyToClipboard(context, first)
            onPhoneTap?.invoke(first)
        }) {
            Icon(Icons.Filled.ContentCopy, contentDescription = "کپی شماره", tint = XArtColors.Text2)
        }
    }
}

/** Tiny status dot used in headers. */
@Composable
fun StatusDot(online: Boolean, modifier: Modifier = Modifier) {
    Canvas(modifier = modifier.size(8.dp)) {
        drawCircle(color = if (online) XArtColors.Online else XArtColors.Text2)
    }
}

@Composable
fun SectionTitle(text: String) {
    Text(
        text = text,
        color = XArtColors.Accent,
        fontSize = 13.sp,
        fontWeight = FontWeight.SemiBold
    )
}
