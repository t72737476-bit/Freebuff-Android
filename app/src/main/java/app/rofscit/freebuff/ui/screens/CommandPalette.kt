package app.rofscit.freebuff.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import app.rofscit.freebuff.R
import app.rofscit.freebuff.engine.ModelOption
import app.rofscit.freebuff.engine.PermissionPrompt
import app.rofscit.freebuff.ui.GuestPaths
import app.rofscit.freebuff.ui.components.FbButton
import app.rofscit.freebuff.ui.components.FbGhostButton
import app.rofscit.freebuff.ui.motion.pressScale
import app.rofscit.freebuff.ui.theme.FbColors
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

/**
 * Command resmi Freebuff yang ditampilkan di palette.
 * [needsArg] = command butuh argumen: dipilih -> masuk composer sebagai
 * "/nama " untuk dilengkapi user, bukan langsung dikirim.
 */
data class FbCommand(
    val name: String,
    val description: String,
    val needsArg: Boolean = false,
)

val FreebuffCommands: List<FbCommand> = listOf(
    // /model membuka sheet pemilih model native (bukan argumen composer).
    FbCommand("/model", "Pilih model AI"),
    FbCommand("/plan", "Buat rencana sebelum mengerjakan"),
    FbCommand("/review", "Review perubahan kode"),
    FbCommand("/new", "Mulai chat baru"),
    FbCommand("/history", "Lihat riwayat chat"),
    FbCommand("/compact", "Ringkas konteks percakapan"),
    FbCommand("/queue", "Antrekan pesan berikutnya", needsArg = true),
    FbCommand("/todo", "Kelola daftar tugas", needsArg = true),
    FbCommand("/bash", "Jalankan perintah bash", needsArg = true),
    FbCommand("/help", "Bantuan & daftar command"),
    FbCommand("/copy", "Salin respons terakhir"),
    FbCommand("/export", "Ekspor percakapan", needsArg = true),
    FbCommand("/interview", "Wawancara kebutuhan sebelum mulai"),
    FbCommand("/reasoning", "Atur tingkat penalaran"),
    FbCommand("/theme:toggle", "Ganti tema terang/gelap"),
    FbCommand("/dashboard", "Buka dashboard Freebuff"),
    FbCommand("/logout", "Keluar dari akun"),
    FbCommand("/exit", "Keluar dari Freebuff"),
)

/** Filter command untuk query tanpa "/" (mis. "mo" -> /model). */
fun filterCommands(query: String): List<FbCommand> {
    val q = query.trim().lowercase()
    if (q.isEmpty()) return FreebuffCommands
    return FreebuffCommands.filter { it.name.drop(1).lowercase().contains(q) }
}

/**
 * Panel command inline di atas composer, muncul saat user mengetik "/..."
 * di awal composer. Ketuk baris untuk memilih.
 */
@Composable
fun InlineCommandPanel(
    commands: List<FbCommand>,
    onPick: (FbCommand) -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(FbColors.Surface)
            .border(1.dp, FbColors.Border.copy(alpha = 0.45f), RoundedCornerShape(16.dp))
            .heightIn(max = 264.dp)
            .verticalScroll(rememberScrollState())
            .padding(vertical = 6.dp),
    ) {
        commands.forEach { command ->
            CommandRow(command = command, compact = true) { onPick(command) }
        }
    }
}

/** Sheet command penuh (tombol "/" di composer): kolom cari + daftar. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CommandPaletteSheet(
    onDismiss: () -> Unit,
    onPick: (FbCommand) -> Unit,
) {
    var query by remember { mutableStateOf("") }
    val filtered = remember(query) { filterCommands(query.removePrefix("/")) }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = FbColors.Surface,
        contentColor = FbColors.Text,
    ) {
        Column(modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp)) {
            Text(
                "Command",
                color = FbColors.Text,
                style = MaterialTheme.typography.titleMedium,
            )
            Spacer(Modifier.height(4.dp))
            Text(
                "Ketuk untuk menjalankan. Command berlabel \"argumen\" masuk ke composer dulu.",
                color = FbColors.Muted,
                style = MaterialTheme.typography.bodySmall,
            )
            Spacer(Modifier.height(12.dp))
            SheetSearchField(
                value = query,
                onValueChange = { query = it },
                placeholder = "Cari command…",
            )
            Spacer(Modifier.height(8.dp))
            if (filtered.isEmpty()) {
                Text(
                    "Tidak ada command yang cocok.",
                    color = FbColors.Muted,
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.padding(vertical = 18.dp),
                )
            } else {
                LazyColumn(
                    modifier = Modifier.fillMaxWidth().heightIn(max = 430.dp),
                    contentPadding = PaddingValues(bottom = 20.dp),
                ) {
                    items(filtered, key = { it.name }) { command ->
                        CommandRow(command = command, compact = false) { onPick(command) }
                    }
                }
            }
            Spacer(Modifier.height(12.dp))
        }
    }
}

@Composable
private fun CommandRow(command: FbCommand, compact: Boolean, onClick: () -> Unit) {
    val interaction = remember { MutableInteractionSource() }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .pressScale(interaction, pressedScale = 0.985f)
            .clip(RoundedCornerShape(12.dp))
            .clickable(interactionSource = interaction, indication = null, onClick = onClick)
            .padding(horizontal = 12.dp, vertical = if (compact) 8.dp else 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier
                .size(if (compact) 30.dp else 34.dp)
                .clip(RoundedCornerShape(9.dp))
                .background(FbColors.SurfaceRaised)
                .border(1.dp, FbColors.Border.copy(alpha = 0.4f), RoundedCornerShape(9.dp)),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                "/",
                color = FbColors.Accent,
                fontFamily = FontFamily.Monospace,
                fontWeight = FontWeight.Bold,
                fontSize = 16.sp,
            )
        }
        Spacer(Modifier.width(11.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                command.name,
                color = FbColors.Text,
                style = MaterialTheme.typography.bodyMedium.copy(
                    fontFamily = FontFamily.Monospace,
                    fontWeight = FontWeight.SemiBold,
                ),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                command.description,
                color = FbColors.Muted,
                style = MaterialTheme.typography.bodySmall,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        if (command.needsArg) {
            Spacer(Modifier.width(8.dp))
            Text(
                "argumen",
                color = FbColors.Accent,
                style = MaterialTheme.typography.labelSmall,
                modifier = Modifier
                    .clip(RoundedCornerShape(999.dp))
                    .border(
                        1.dp,
                        FbColors.Accent.copy(alpha = 0.5f),
                        RoundedCornerShape(999.dp),
                    )
                    .padding(horizontal = 8.dp, vertical = 3.dp),
            )
        }
    }
}

/** Satu entri pemilih file "@": path relatif terhadap folder proyek. */
data class FilePickEntry(
    val relPath: String,
    val name: String,
    val isDir: Boolean,
)

/**
 * Sheet pemilih file "@": isi folder proyek (satu level + anak subfolder,
 * maks ~200 entri, folder dulu), dengan kolom cari. Ketuk -> insert
 * "@pathrelatif " ke composer (dilakukan pemanggil).
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun FilePickerSheet(
    cwd: File,
    onDismiss: () -> Unit,
    onPick: (FilePickEntry) -> Unit,
) {
    var query by remember { mutableStateOf("") }
    var entries by remember(cwd.absolutePath) {
        mutableStateOf<List<FilePickEntry>>(emptyList())
    }
    LaunchedEffect(cwd.absolutePath) {
        entries = withContext(Dispatchers.IO) { loadFilePickEntries(cwd) }
    }
    val filtered = remember(entries, query) {
        val q = query.trim().lowercase()
        if (q.isEmpty()) entries
        else entries.filter { it.relPath.lowercase().contains(q) }
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = FbColors.Surface,
        contentColor = FbColors.Text,
    ) {
        Column(modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp)) {
            Text(
                "Sebut berkas",
                color = FbColors.Text,
                style = MaterialTheme.typography.titleMedium,
            )
            Spacer(Modifier.height(4.dp))
            Text(
                // Selalu path guest, bukan path host rootfs/storage.
                GuestPaths.toGuestDisplay(cwd.absolutePath)
                    ?: GuestPaths.DEFAULT_PROJECT_GUEST,
                color = FbColors.Muted,
                style = MaterialTheme.typography.bodySmall.copy(
                    fontFamily = FontFamily.Monospace,
                ),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(Modifier.height(12.dp))
            SheetSearchField(
                value = query,
                onValueChange = { query = it },
                placeholder = "Cari berkas…",
            )
            Spacer(Modifier.height(8.dp))
            if (filtered.isEmpty()) {
                Text(
                    if (entries.isEmpty()) "Folder proyek kosong / tidak bisa dibaca."
                    else "Tidak ada berkas yang cocok.",
                    color = FbColors.Muted,
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.padding(vertical = 18.dp),
                )
            } else {
                LazyColumn(
                    modifier = Modifier.fillMaxWidth().heightIn(max = 430.dp),
                    contentPadding = PaddingValues(bottom = 20.dp),
                ) {
                    items(filtered, key = { it.relPath }) { entry ->
                        FilePickRow(entry) { onPick(entry) }
                    }
                }
            }
            Spacer(Modifier.height(12.dp))
        }
    }
}

@Composable
private fun FilePickRow(entry: FilePickEntry, onClick: () -> Unit) {
    val interaction = remember { MutableInteractionSource() }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .pressScale(interaction, pressedScale = 0.985f)
            .clip(RoundedCornerShape(12.dp))
            .clickable(interactionSource = interaction, indication = null, onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            painterResource(if (entry.isDir) R.drawable.ic_folder else R.drawable.ic_editor),
            contentDescription = null,
            tint = if (entry.isDir) FbColors.Accent else FbColors.Muted,
            modifier = Modifier.size(20.dp),
        )
        Spacer(Modifier.width(11.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                entry.name,
                color = FbColors.Text,
                style = MaterialTheme.typography.bodyMedium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                "@" + entry.relPath + if (entry.isDir) "/" else "",
                color = FbColors.Muted,
                style = MaterialTheme.typography.bodySmall.copy(
                    fontFamily = FontFamily.Monospace,
                ),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

/**
 * Baca isi [cwd]: level atas + anak tiap subfolder (satu level lagi),
 * folder dulu lalu nama, maks 200 entri. Folder berat/tersembunyi
 * (.git, node_modules, build, .gradle, ...) tidak dibuka anaknya.
 */
private fun loadFilePickEntries(cwd: File): List<FilePickEntry> {
    val skipExpand = setOf(".git", "node_modules", "build", ".gradle", ".idea", ".kotlin")
    val out = mutableListOf<FilePickEntry>()

    fun childrenOf(dir: File): List<File> =
        runCatching { dir.listFiles()?.toList() }.getOrNull().orEmpty()
            .sortedWith(compareBy({ !it.isDirectory }, { it.name.lowercase() }))

    for (child in childrenOf(cwd)) {
        if (out.size >= 600) break
        out += FilePickEntry(child.name, child.name, child.isDirectory)
        if (child.isDirectory && child.name !in skipExpand && !child.name.startsWith(".")) {
            for (grandChild in childrenOf(child)) {
                if (out.size >= 600) break
                out += FilePickEntry(
                    relPath = child.name + "/" + grandChild.name,
                    name = grandChild.name,
                    isDir = grandChild.isDirectory,
                )
            }
        }
    }
    return out
        .sortedWith(compareBy({ !it.isDir }, { it.relPath.lowercase() }))
        .take(200)
}

/**
 * Prompt izin native. Pilihan perilaku: dialog TIDAK bisa di-dismiss
 * lewat tap luar / tombol back — user harus menekan "Izinkan" atau
 * "Tolak" secara eksplisit, jadi tidak ada izin yang
 * terkirim/tertolak tanpa sengaja. Satu-satunya jalan keluar lain
 * adalah teks kecil "Tutup dialog" ([onDismissLocal]): hanya
 * menyembunyikan dialog secara lokal tanpa mengirim keystroke,
 * untuk keadaan darurat bila prompt ternyata basi.
 */
@Composable
fun PermissionDialog(
    permission: PermissionPrompt,
    onApprove: () -> Unit,
    onReject: () -> Unit,
    onDismissLocal: (() -> Unit)? = null,
) {
    Dialog(
        onDismissRequest = { /* sengaja kosong: wajib pilih tombol eksplisit */ },
        properties = DialogProperties(
            dismissOnBackPress = false,
            dismissOnClickOutside = false,
        ),
    ) {
        Surface(
            shape = RoundedCornerShape(20.dp),
            color = FbColors.Surface,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(modifier = Modifier.fillMaxWidth().padding(20.dp)) {
                Text(
                    permission.title.ifBlank { "Freebuff meminta izin" },
                    color = FbColors.Text,
                    style = MaterialTheme.typography.titleMedium,
                )
                if (permission.detail.isNotBlank()) {
                    Spacer(Modifier.height(12.dp))
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .background(FbColors.Bg)
                            .border(
                                1.dp,
                                FbColors.Border.copy(alpha = 0.4f),
                                RoundedCornerShape(12.dp),
                            )
                            .heightIn(max = 220.dp)
                            .verticalScroll(rememberScrollState())
                            .padding(horizontal = 12.dp, vertical = 10.dp),
                    ) {
                        Text(
                            permission.detail,
                            color = FbColors.Text,
                            style = MaterialTheme.typography.bodySmall.copy(
                                fontFamily = FontFamily.Monospace,
                                fontSize = 12.sp,
                                lineHeight = 17.sp,
                            ),
                        )
                    }
                }
                // Opsi ekstra dari engine (bila lebih dari sekadar izinkan/tolak)
                // ditampilkan sebagai info; keputusan tetap lewat dua tombol.
                if (permission.options.size > 2) {
                    Spacer(Modifier.height(12.dp))
                    permission.options.forEach { option ->
                        Text(
                            "• $option",
                            color = FbColors.Muted,
                            style = MaterialTheme.typography.bodySmall,
                            modifier = Modifier.padding(vertical = 1.dp),
                        )
                    }
                }
                Spacer(Modifier.height(18.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    FbGhostButton(
                        text = "Tolak",
                        onClick = onReject,
                        modifier = Modifier.weight(1f),
                        textColor = FbColors.Danger,
                    )
                    FbButton(
                        text = "Izinkan",
                        onClick = onApprove,
                        modifier = Modifier.weight(1f),
                    )
                }
                if (onDismissLocal != null) {
                    Spacer(Modifier.height(10.dp))
                    Text(
                        "Tutup dialog",
                        color = FbColors.Muted,
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier
                            .align(Alignment.CenterHorizontally)
                            .clip(RoundedCornerShape(8.dp))
                            .clickable { onDismissLocal?.invoke() }
                            .padding(horizontal = 10.dp, vertical = 6.dp),
                    )
                }
            }
        }
    }
}

/**
 * Sheet native "Pilih model" untuk command /model.
 *
 * Alur: pemanggil memanggil session.requestModelPicker() lalu sheet ini
 * langsung tampil (tidak pernah diam tanpa UI). Bila [options] dari
 * engine terisi, daftar model ditampilkan (yang aktif ditandai) dan
 * ketuk baris -> [onSelect]. Bila dalam ~4 detik [options] masih
 * kosong, sheet menampilkan model terdeteksi saat ini + input manual
 * nama model -> [onManual]. Batal / geser turun / ketuk luar ->
 * [onDismiss] (pemanggil meneruskannya ke session.dismissModelPicker()).
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ModelPickerSheet(
    options: List<ModelOption>,
    currentModel: String?,
    onSelect: (index: Int, name: String) -> Unit,
    onManual: (name: String) -> Unit,
    onDismiss: () -> Unit,
) {
    var manualName by remember { mutableStateOf("") }
    var showManual by remember { mutableStateOf(false) }
    var timedOut by remember { mutableStateOf(false) }
    val latestOptions by rememberUpdatedState(options)

    // Daftar model dari TUI bisa butuh waktu; jangan biarkan user
    // menatap spinner selamanya — sesudah ~4 detik tawarkan manual.
    LaunchedEffect(Unit) {
        delay(4_000)
        if (latestOptions.isEmpty()) timedOut = true
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = FbColors.Surface,
        contentColor = FbColors.Text,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp)
                .padding(bottom = 20.dp),
        ) {
            Text(
                "Pilih model",
                color = FbColors.Text,
                style = MaterialTheme.typography.titleMedium,
            )
            Spacer(Modifier.height(4.dp))
            Text(
                if (!currentModel.isNullOrBlank()) {
                    "Model saat ini: $currentModel"
                } else {
                    "Model saat ini belum terdeteksi."
                },
                color = FbColors.Muted,
                style = MaterialTheme.typography.bodySmall,
            )
            Spacer(Modifier.height(14.dp))

            when {
                options.isNotEmpty() -> {
                    LazyColumn(
                        modifier = Modifier.fillMaxWidth().heightIn(max = 380.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        items(options.size) { index ->
                            ModelOptionRow(
                                option = options[index],
                                onClick = { onSelect(index, options[index].name) },
                            )
                        }
                    }
                    if (!showManual) {
                        Spacer(Modifier.height(10.dp))
                        Text(
                            "Ketik nama model manual",
                            color = FbColors.Accent,
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier
                                .clip(RoundedCornerShape(8.dp))
                                .clickable { showManual = true }
                                .padding(horizontal = 8.dp, vertical = 6.dp),
                        )
                    }
                }
                !timedOut -> {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(vertical = 14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        CircularProgressIndicator(
                            color = FbColors.Accent,
                            modifier = Modifier.size(20.dp),
                        )
                        Spacer(Modifier.width(12.dp))
                        Text(
                            "Memuat daftar model dari Freebuff…",
                            color = FbColors.Muted,
                            style = MaterialTheme.typography.bodyMedium,
                        )
                    }
                }
                else -> {
                    Text(
                        "Daftar model belum terbaca dari Freebuff. " +
                            "Ketik nama modelnya langsung:",
                        color = FbColors.Muted,
                        style = MaterialTheme.typography.bodyMedium,
                    )
                }
            }

            if (showManual || (options.isEmpty() && timedOut)) {
                Spacer(Modifier.height(12.dp))
                TextField(
                    value = manualName,
                    onValueChange = { manualName = it },
                    placeholder = {
                        Text("Nama model…", color = FbColors.Muted)
                    },
                    singleLine = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(14.dp))
                        .border(
                            1.dp,
                            FbColors.Border.copy(alpha = 0.5f),
                            RoundedCornerShape(14.dp),
                        ),
                    colors = TextFieldDefaults.colors(
                        focusedContainerColor = FbColors.Bg,
                        unfocusedContainerColor = FbColors.Bg,
                        disabledContainerColor = FbColors.Bg,
                        focusedIndicatorColor = Color.Transparent,
                        unfocusedIndicatorColor = Color.Transparent,
                        cursorColor = FbColors.Accent,
                        focusedTextColor = FbColors.Text,
                        unfocusedTextColor = FbColors.Text,
                    ),
                )
                Spacer(Modifier.height(12.dp))
                FbButton(
                    text = "Kirim",
                    onClick = { onManual(manualName.trim()) },
                    enabled = manualName.isNotBlank(),
                    modifier = Modifier.fillMaxWidth(),
                )
            }

            Spacer(Modifier.height(12.dp))
            FbGhostButton(
                text = "Batal",
                onClick = onDismiss,
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}

@Composable
private fun ModelOptionRow(option: ModelOption, onClick: () -> Unit) {
    val interaction = remember { MutableInteractionSource() }
    val detail = option.detail?.takeIf { it.isNotBlank() }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .pressScale(interaction, pressedScale = 0.985f)
            .clip(RoundedCornerShape(14.dp))
            .background(
                if (option.selected) FbColors.SurfaceRaised else FbColors.Bg,
            )
            .border(
                1.dp,
                if (option.selected) FbColors.Accent.copy(alpha = 0.7f)
                else FbColors.Border.copy(alpha = 0.4f),
                RoundedCornerShape(14.dp),
            )
            .clickable(interactionSource = interaction, indication = null, onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                option.name,
                color = FbColors.Text,
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = if (option.selected) {
                    FontWeight.Bold
                } else {
                    FontWeight.Normal
                },
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (detail != null) {
                Spacer(Modifier.height(2.dp))
                Text(
                    detail,
                    color = FbColors.Muted,
                    style = MaterialTheme.typography.bodySmall,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        if (option.selected) {
            Spacer(Modifier.width(10.dp))
            Icon(
                painterResource(R.drawable.ic_check),
                contentDescription = "Model aktif",
                tint = FbColors.Accent,
                modifier = Modifier.size(20.dp),
            )
        }
    }
}

@Composable
private fun SheetSearchField(
    value: String,
    onValueChange: (String) -> Unit,
    placeholder: String,
) {
    TextField(
        value = value,
        onValueChange = onValueChange,
        placeholder = { Text(placeholder, color = FbColors.Muted) },
        leadingIcon = {
            Icon(
                painterResource(R.drawable.ic_search),
                contentDescription = null,
                tint = FbColors.Muted,
                modifier = Modifier.size(20.dp),
            )
        },
        singleLine = true,
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .border(1.dp, FbColors.Border.copy(alpha = 0.5f), RoundedCornerShape(14.dp)),
        colors = TextFieldDefaults.colors(
            focusedContainerColor = FbColors.Bg,
            unfocusedContainerColor = FbColors.Bg,
            disabledContainerColor = FbColors.Bg,
            focusedIndicatorColor = Color.Transparent,
            unfocusedIndicatorColor = Color.Transparent,
            cursorColor = FbColors.Accent,
            focusedTextColor = FbColors.Text,
            unfocusedTextColor = FbColors.Text,
        ),
    )
}
