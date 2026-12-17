package app.rofscit.freebuff.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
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
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.rofscit.freebuff.R
import app.rofscit.freebuff.ui.LocalStrings
import app.rofscit.freebuff.ui.components.FbButton
import app.rofscit.freebuff.ui.components.toast
import app.rofscit.freebuff.ui.motion.pressScale
import app.rofscit.freebuff.ui.theme.FbColors
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Editor teks fullscreen: monospace, simpan, indikator belum tersimpan. */
@Composable
fun EditorScreen(file: File, onBack: () -> Unit) {
    val context = LocalContext.current
    val s = LocalStrings.current
    val scope = rememberCoroutineScope()

    var loaded by remember { mutableStateOf(false) }
    var original by remember { mutableStateOf("") }
    var text by remember { mutableStateOf("") }
    var saving by remember { mutableStateOf(false) }
    var confirmDiscard by remember { mutableStateOf(false) }
    var loadError by remember { mutableStateOf<String?>(null) }
    var loadedMtime by remember { mutableStateOf(0L) }
    val dirty = loaded && text != original

    LaunchedEffect(file.absolutePath) {
        val result = withContext(Dispatchers.IO) {
            runCatching {
                require(file.length() <= 2 * 1024 * 1024) {
                    "Berkas terlalu besar untuk editor (>2 MB)"
                }
                val bytes = file.readBytes()
                require(!bytes.contains(0)) { "Berkas biner, tidak bisa diedit" }
                // UTF-8 ketat: byte rusak ditolak, bukan diganti diam-diam.
                val decoder = Charsets.UTF_8.newDecoder()
                    .onMalformedInput(java.nio.charset.CodingErrorAction.REPORT)
                decoder.decode(java.nio.ByteBuffer.wrap(bytes)).toString()
            }
        }
        result.onSuccess { content ->
            original = content
            text = content
            loadedMtime = file.lastModified()
            loaded = true
        }.onFailure { e ->
            loadError = e.message ?: "Gagal membuka berkas"
            loaded = true
        }
    }

    fun tryBack() {
        if (dirty) confirmDiscard = true else onBack()
    }
    BackHandler { tryBack() }

    fun save() {
        if (saving) return
        saving = true
        scope.launch {
            val ok = withContext(Dispatchers.IO) {
                runCatching {
                    check(file.lastModified() == loadedMtime) {
                        "Berkas berubah di luar editor"
                    }
                    // Simpan atomik: tulis temp lalu rename.
                    val tmp = File(file.parentFile, ".${file.name}.tmp")
                    tmp.writeText(text, Charsets.UTF_8)
                    check(tmp.renameTo(file)) { "Rename gagal" }
                    loadedMtime = file.lastModified()
                }.isSuccess
            }
            saving = false
            if (ok) {
                original = text
                toast(context, "Tersimpan: ${file.name}")
            } else {
                toast(context, "Gagal menyimpan berkas")
            }
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(FbColors.Bg)
            .statusBarsPadding()
            .navigationBarsPadding()
            .imePadding(),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            val backInteraction = remember { MutableInteractionSource() }
            Box(
                modifier = Modifier.size(40.dp)
                    .pressScale(backInteraction)
                    .clip(CircleShape)
                    .background(FbColors.Surface)
                    .clickable(
                        interactionSource = backInteraction, indication = null,
                    ) { tryBack() },
                contentAlignment = Alignment.Center,
            ) {
                Icon(painterResource(R.drawable.ic_back), contentDescription = "Kembali",
                    tint = FbColors.Text, modifier = Modifier.size(20.dp))
            }
            Spacer(Modifier.width(10.dp))
            Column(modifier = Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        file.name,
                        color = FbColors.Text,
                        style = MaterialTheme.typography.titleMedium.copy(
                            fontFamily = FontFamily.Monospace,
                        ),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (dirty) {
                        Spacer(Modifier.width(8.dp))
                        Box(
                            Modifier.size(9.dp).clip(CircleShape)
                                .background(FbColors.Accent),
                        )
                        Spacer(Modifier.width(6.dp))
                        Text("Belum tersimpan", color = FbColors.Accent,
                            style = MaterialTheme.typography.bodySmall)
                    }
                }
                Text(
                    file.absolutePath,
                    color = FbColors.Muted,
                    style = MaterialTheme.typography.bodySmall,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Spacer(Modifier.width(10.dp))
            FbButton(
                text = if (saving) "Menyimpan…" else s.save,
                onClick = ::save,
                enabled = loaded && loadError == null && !saving,
            )
        }

        if (!loaded) {
            Box(Modifier.weight(1f).fillMaxWidth(), Alignment.Center) {
                CircularProgressIndicator(color = FbColors.Accent)
            }
        } else if (loadError != null) {
            Box(Modifier.weight(1f).fillMaxWidth().padding(24.dp), Alignment.Center) {
                Text(loadError ?: "", color = FbColors.Danger,
                    style = MaterialTheme.typography.bodyMedium)
            }
        } else {
            TextField(
                value = text,
                onValueChange = { text = it },
                modifier = Modifier.weight(1f).fillMaxWidth()
                    .padding(horizontal = 10.dp, vertical = 6.dp)
                    .clip(RoundedCornerShape(16.dp)),
                textStyle = MaterialTheme.typography.bodyMedium.copy(
                    fontFamily = FontFamily.Monospace, fontSize = 13.sp, lineHeight = 18.sp,
                ),
                colors = TextFieldDefaults.colors(
                    focusedContainerColor = FbColors.Surface,
                    unfocusedContainerColor = FbColors.Surface,
                    focusedIndicatorColor = Color.Transparent,
                    unfocusedIndicatorColor = Color.Transparent,
                    cursorColor = FbColors.Accent,
                    focusedTextColor = FbColors.Text,
                    unfocusedTextColor = FbColors.Text,
                ),
            )
        }
    }

    if (confirmDiscard) {
        AlertDialog(
            onDismissRequest = { confirmDiscard = false },
            containerColor = FbColors.Surface,
            title = { Text("Perubahan belum tersimpan", color = FbColors.Text) },
            text = {
                Text("Keluar tanpa menyimpan perubahan pada ${file.name}?",
                    color = FbColors.Muted)
            },
            confirmButton = {
                TextButton(onClick = {
                    confirmDiscard = false
                    save()
                }) { Text(s.save, color = FbColors.Accent) }
            },
            dismissButton = {
                TextButton(onClick = {
                    confirmDiscard = false
                    onBack()
                }) { Text("Buang", color = FbColors.Danger) }
            },
        )
    }
}
