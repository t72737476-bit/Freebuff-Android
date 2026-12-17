package app.rofscit.freebuff.ui.components

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import app.rofscit.freebuff.ui.motion.pressScale
import app.rofscit.freebuff.ui.theme.FbColors
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Buka URL di browser (login Freebuff). */
fun openUrl(context: Context, url: String) {
    // Hanya URL login Freebuff resmi yang boleh dibuka dari engine.
    val uri = Uri.parse(url)
    if (uri.scheme != "https" ||
        (uri.host != "freebuff.com" && uri.host != "www.freebuff.com")
    ) {
        Toast.makeText(context, "URL login tidak valid", Toast.LENGTH_LONG).show()
        return
    }
    runCatching {
        context.startActivity(
            Intent(Intent.ACTION_VIEW, Uri.parse(url))
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        )
    }.onFailure {
        Toast.makeText(context, "Tidak ada browser untuk membuka halaman login", Toast.LENGTH_LONG).show()
    }
}

fun toast(context: Context, message: String) {
    Toast.makeText(context, message, Toast.LENGTH_SHORT).show()
}

/** Jalankan [block] setiap layar kembali ke foreground (ON_RESUME). */
@Composable
fun OnResumeEffect(block: () -> Unit) {
    val context = LocalContext.current
    val activity = context as? ComponentActivity ?: return
    DisposableEffect(activity) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) block()
        }
        activity.lifecycle.addObserver(observer)
        onDispose { activity.lifecycle.removeObserver(observer) }
    }
}

/** Tombol utama hijau dengan spring press. */
@Composable
fun FbButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    iconRes: Int? = null,
    enabled: Boolean = true,
) {
    val interaction = remember { MutableInteractionSource() }
    val bg = if (enabled) FbColors.Accent else FbColors.Border.copy(alpha = 0.4f)
    val fg = if (enabled) FbColors.OnAccent else FbColors.Muted
    Box(
        modifier = modifier
            .pressScale(interaction)
            .clip(RoundedCornerShape(16.dp))
            .background(bg)
            .clickable(
                interactionSource = interaction,
                indication = null,
                enabled = enabled,
                onClick = onClick,
            )
            .padding(horizontal = 20.dp, vertical = 14.dp),
        contentAlignment = Alignment.Center,
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (iconRes != null) {
                Icon(painterResource(iconRes), contentDescription = null, tint = fg,
                    modifier = Modifier.size(20.dp))
                Spacer(Modifier.width(8.dp))
            }
            Text(text, color = fg, style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.Bold)
        }
    }
}

/** Tombol sekunder: surface + border. */
@Composable
fun FbGhostButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    iconRes: Int? = null,
    enabled: Boolean = true,
    textColor: Color = FbColors.Text,
) {
    val interaction = remember { MutableInteractionSource() }
    val fg = if (enabled) textColor else FbColors.Muted
    Box(
        modifier = modifier
            .pressScale(interaction)
            .clip(RoundedCornerShape(16.dp))
            .background(FbColors.Surface)
            .border(1.dp, FbColors.Border.copy(alpha = 0.6f), RoundedCornerShape(16.dp))
            .clickable(
                interactionSource = interaction,
                indication = null,
                enabled = enabled,
                onClick = onClick,
            )
            .padding(horizontal = 18.dp, vertical = 13.dp),
        contentAlignment = Alignment.Center,
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (iconRes != null) {
                Icon(painterResource(iconRes), contentDescription = null, tint = fg,
                    modifier = Modifier.size(19.dp))
                Spacer(Modifier.width(8.dp))
            }
            Text(text, color = fg, style = MaterialTheme.typography.labelLarge)
        }
    }
}

/** Chip kecil (path, model, exit code). */
@Composable
fun FbChip(
    text: String,
    modifier: Modifier = Modifier,
    iconRes: Int? = null,
    textColor: Color = FbColors.Muted,
    bgColor: Color = FbColors.Surface,
    borderColor: Color = FbColors.Border.copy(alpha = 0.55f),
    padding: PaddingValues = PaddingValues(horizontal = 10.dp, vertical = 5.dp),
) {
    Row(
        modifier = modifier
            .clip(RoundedCornerShape(999.dp))
            .background(bgColor)
            .border(1.dp, borderColor, RoundedCornerShape(999.dp))
            .padding(padding),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (iconRes != null) {
            Icon(painterResource(iconRes), contentDescription = null, tint = textColor,
                modifier = Modifier.size(14.dp))
            Spacer(Modifier.width(5.dp))
        }
        Text(text, color = textColor, style = MaterialTheme.typography.labelSmall,
            maxLines = 1)
    }
}

fun formatBytes(bytes: Long): String {
    if (bytes < 0) return "-"
    if (bytes < 1024) return "$bytes B"
    val kb = bytes / 1024.0
    if (kb < 1024) return String.format(Locale.US, "%.1f KB", kb)
    val mb = kb / 1024.0
    if (mb < 1024) return String.format(Locale.US, "%.1f MB", mb)
    val gb = mb / 1024.0
    return String.format(Locale.US, "%.2f GB", gb)
}

fun formatDate(millis: Long): String {
    if (millis <= 0) return "-"
    return SimpleDateFormat("d MMM yyyy, HH:mm", Locale("id", "ID")).format(Date(millis))
}
