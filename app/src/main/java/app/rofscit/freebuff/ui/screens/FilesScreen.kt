package app.rofscit.freebuff.ui.screens

import android.content.Intent
import android.os.Environment
import android.webkit.MimeTypeMap
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import app.rofscit.freebuff.R
import app.rofscit.freebuff.files.FileItem
import app.rofscit.freebuff.files.FileOps
import app.rofscit.freebuff.files.ZipOps
import app.rofscit.freebuff.ui.LocalStrings
import app.rofscit.freebuff.ui.components.FbButton
import app.rofscit.freebuff.ui.components.formatBytes
import app.rofscit.freebuff.ui.components.formatDate
import app.rofscit.freebuff.ui.components.toast
import app.rofscit.freebuff.ui.motion.pressScale
import app.rofscit.freebuff.ui.motion.staggerIn
import app.rofscit.freebuff.ui.theme.FbColors
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private enum class SortMode { NAME, SIZE, DATE }
private enum class CreateKind { FOLDER, FILE }

private val TEXT_EXTENSIONS = setOf(
    "txt", "md", "kt", "kts", "java", "xml", "json", "js", "ts", "tsx", "jsx",
    "py", "sh", "bash", "gradle", "properties", "toml", "yaml", "yml", "html",
    "css", "c", "cpp", "h", "hpp", "rs", "go", "php", "rb", "log", "csv",
    "ini", "cfg", "conf", "gitignore", "pro", "smali",
)

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun FilesScreen(onOpenEditor: (File) -> Unit) {
    val context = LocalContext.current
    val s = LocalStrings.current
    val scope = rememberCoroutineScope()
    val clipboardManager = LocalClipboardManager.current
    val root = remember { Environment.getExternalStorageDirectory() }

    var currentDir by remember { mutableStateOf(root) }
    var items by remember { mutableStateOf<List<FileItem>>(emptyList()) }
    var loading by remember { mutableStateOf(true) }
    var reloadTick by remember { mutableIntStateOf(0) }
    var sortMode by remember { mutableStateOf(SortMode.NAME) }
    var searchOpen by remember { mutableStateOf(false) }
    var query by remember { mutableStateOf("") }
    var sortMenuOpen by remember { mutableStateOf(false) }
    var createMenuOpen by remember { mutableStateOf(false) }

    // Clipboard internal: berkas + mode potong/salin.
    var clipFile by remember { mutableStateOf<File?>(null) }
    var clipIsCut by remember { mutableStateOf(false) }

    var menuTarget by remember { mutableStateOf<FileItem?>(null) }
    var renameTarget by remember { mutableStateOf<FileItem?>(null) }
    var deleteTarget by remember { mutableStateOf<FileItem?>(null) }
    var createKind by remember { mutableStateOf<CreateKind?>(null) }
    var progressTitle by remember { mutableStateOf<String?>(null) }
    var progressFraction by remember { mutableStateOf<Float?>(null) }

    LaunchedEffect(currentDir, reloadTick, sortMode) {
        loading = true
        items = withContext(Dispatchers.IO) {
            val raw = runCatching { FileOps.list(currentDir) }.getOrDefault(emptyList())
            val sorted = when (sortMode) {
                SortMode.NAME -> raw.sortedWith(
                    compareByDescending<FileItem> { it.isDirectory }
                        .thenBy { it.name.lowercase() },
                )
                SortMode.SIZE -> raw.sortedWith(
                    compareByDescending<FileItem> { it.isDirectory }
                        .thenByDescending { it.size },
                )
                SortMode.DATE -> raw.sortedWith(
                    compareByDescending<FileItem> { it.isDirectory }
                        .thenByDescending { it.modified },
                )
            }
            sorted
        }
        loading = false
    }

    val visibleItems = if (query.isBlank()) items
    else items.filter { it.name.contains(query, ignoreCase = true) }

    BackHandler(enabled = currentDir.absolutePath != root.absolutePath) {
        currentDir.parentFile?.let { currentDir = it }
        query = ""
    }

    fun reload() { reloadTick++ }

    fun runHeavy(title: String, block: suspend ((Float) -> Unit) -> Unit, doneMsg: String) {
        progressTitle = title
        progressFraction = null
        scope.launch {
            val result = runCatching {
                withContext(Dispatchers.IO) {
                    block { fraction -> progressFraction = fraction }
                }
            }
            progressTitle = null
            progressFraction = null
            if (result.isSuccess) toast(context, doneMsg)
            else toast(context, "Gagal: ${result.exceptionOrNull()?.message ?: "kesalahan"}")
            reload()
        }
    }

    fun openFile(item: FileItem) {
        val ext = item.file.extension.lowercase()
        if (ext in TEXT_EXTENSIONS || ext.isEmpty() && item.file.length() <= 2 * 1024 * 1024) {
            onOpenEditor(item.file)
            return
        }
        val mime = MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext) ?: "*/*"
        runCatching {
            val uri = FileProvider.getUriForFile(
                context, "${context.packageName}.fileprovider", item.file,
            )
            val intent = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(uri, mime)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
        }.onFailure {
            if (ext == "zip") toast(context, "Tekan lama berkas zip untuk Ekstrak")
            else toast(context, "Tidak ada aplikasi untuk membuka berkas ini")
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(FbColors.Bg)
            .statusBarsPadding()
            .padding(horizontal = 16.dp, vertical = 12.dp),
    ) {
        // Breadcrumb + aksi
        Row(verticalAlignment = Alignment.CenterVertically) {
            Breadcrumb(root, currentDir, modifier = Modifier.weight(1f)) { dir ->
                currentDir = dir
                query = ""
            }
            HeaderIcon(R.drawable.ic_search, "Cari") {
                searchOpen = !searchOpen
                if (!searchOpen) query = ""
            }
            Box {
                HeaderIcon(R.drawable.ic_sort, "Urutkan") { sortMenuOpen = true }
                DropdownMenu(
                    expanded = sortMenuOpen,
                    onDismissRequest = { sortMenuOpen = false },
                    containerColor = FbColors.Surface,
                ) {
                    SortMenuItem("Nama", sortMode == SortMode.NAME) {
                        sortMode = SortMode.NAME; sortMenuOpen = false
                    }
                    SortMenuItem("Ukuran", sortMode == SortMode.SIZE) {
                        sortMode = SortMode.SIZE; sortMenuOpen = false
                    }
                    SortMenuItem("Tanggal", sortMode == SortMode.DATE) {
                        sortMode = SortMode.DATE; sortMenuOpen = false
                    }
                }
            }
            Box {
                HeaderIcon(R.drawable.ic_plus, "Buat baru") { createMenuOpen = true }
                DropdownMenu(
                    expanded = createMenuOpen,
                    onDismissRequest = { createMenuOpen = false },
                    containerColor = FbColors.Surface,
                ) {
                    DropdownMenuItem(
                        text = { Text("Folder baru", color = FbColors.Text) },
                        leadingIcon = {
                            Icon(painterResource(R.drawable.ic_folder), null,
                                tint = FbColors.Accent)
                        },
                        onClick = { createMenuOpen = false; createKind = CreateKind.FOLDER },
                    )
                    DropdownMenuItem(
                        text = { Text("Berkas baru", color = FbColors.Text) },
                        leadingIcon = {
                            Icon(painterResource(R.drawable.ic_editor), null,
                                tint = FbColors.Accent)
                        },
                        onClick = { createMenuOpen = false; createKind = CreateKind.FILE },
                    )
                }
            }
        }

        if (searchOpen) {
            Spacer(Modifier.height(10.dp))
            OutlinedTextField(
                value = query,
                onValueChange = { query = it },
                placeholder = { Text(s.search, color = FbColors.Muted) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(14.dp),
                colors = fbTextFieldColors(),
            )
        }

        // Bar Tempel muncul setelah Salin/Potong.
        val pendingClip = clipFile
        if (pendingClip != null) {
            Spacer(Modifier.height(10.dp))
            Row(
                modifier = Modifier.fillMaxWidth()
                    .clip(RoundedCornerShape(14.dp))
                    .background(FbColors.Surface)
                    .border(1.dp, FbColors.Accent.copy(alpha = 0.55f), RoundedCornerShape(14.dp))
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(painterResource(R.drawable.ic_paste), contentDescription = null,
                    tint = FbColors.Accent, modifier = Modifier.size(19.dp))
                Spacer(Modifier.width(8.dp))
                Text(
                    "${if (clipIsCut) "Potong" else "Salin"}: ${pendingClip.name}",
                    color = FbColors.Text,
                    style = MaterialTheme.typography.bodySmall,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                Spacer(Modifier.width(8.dp))
                FbButton(
                    text = s.paste,
                    onClick = {
                        val src = pendingClip
                        val dst = currentDir
                        val cut = clipIsCut
                        clipFile = null
                        if (cut) {
                            runHeavy("Memindahkan ${src.name}…", { onP ->
                                FileOps.move(src, dst, onP)
                            }, "Dipindahkan ke ${dst.name}")
                        } else {
                            runHeavy("Menyalin ${src.name}…", { onP ->
                                FileOps.copy(src, dst, onP)
                            }, "Disalin ke ${dst.name}")
                        }
                    },
                )
                Spacer(Modifier.width(6.dp))
                HeaderIcon(R.drawable.ic_close, "Batal tempel") { clipFile = null }
            }
        }

        Spacer(Modifier.height(10.dp))

        when {
            loading -> Box(Modifier.weight(1f).fillMaxWidth(), Alignment.Center) {
                CircularProgressIndicator(color = FbColors.Accent)
            }
            visibleItems.isEmpty() -> Box(Modifier.weight(1f).fillMaxWidth(), Alignment.Center) {
                Text(
                    if (query.isBlank()) "Folder kosong" else "Tidak ada hasil untuk \"$query\"",
                    color = FbColors.Muted, style = MaterialTheme.typography.bodyMedium,
                )
            }
            else -> LazyColumn(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                itemsIndexed(visibleItems, key = { _, item -> item.file.absolutePath }) { index, item ->
                    FileRow(
                        index = index,
                        item = item,
                        onClick = {
                            if (item.isDirectory) {
                                currentDir = item.file
                                query = ""
                            } else {
                                openFile(item)
                            }
                        },
                        onLongClick = { menuTarget = item },
                    )
                }
            }
        }
    }

    // ---- Menu tekan-lama (persis spek) ----
    menuTarget?.let { item ->
        val isZip = !item.isDirectory && item.file.extension.equals("zip", ignoreCase = true)
        AlertDialog(
            onDismissRequest = { menuTarget = null },
            containerColor = FbColors.Surface,
            title = {
                Text(item.name, color = FbColors.Text,
                    style = MaterialTheme.typography.titleMedium,
                    maxLines = 2, overflow = TextOverflow.Ellipsis)
            },
            text = {
                Column {
                    if (!item.isDirectory) {
                        MenuRow(R.drawable.ic_editor, "Buka dengan editor") {
                            menuTarget = null; onOpenEditor(item.file)
                        }
                        if (isZip) {
                            MenuRow(R.drawable.ic_zip, "Ekstrak") {
                                menuTarget = null
                                val dst = uniqueDir(
                                    File(item.file.parentFile, item.file.nameWithoutExtension),
                                )
                                runHeavy("Mengekstrak ${item.name}…", { onP ->
                                    dst.mkdirs()
                                    ZipOps.extract(item.file, dst, onP)
                                }, "Diekstrak ke ${dst.name}")
                            }
                        }
                    }
                    MenuRow(
                        R.drawable.ic_zip,
                        if (item.isDirectory) "Kompres ke zip" else "Kompres",
                    ) {
                        menuTarget = null
                        val parent = item.file.parentFile ?: currentDir
                        val zipFile = uniqueFile(File(parent, "${item.file.name}.zip"))
                        runHeavy("Mengompres ${item.name}…", { onP ->
                            ZipOps.compress(listOf(item.file), zipFile, onP)
                        }, "Dibuat ${zipFile.name}")
                    }
                    MenuRow(R.drawable.ic_copy, "Salin") {
                        menuTarget = null
                        clipFile = item.file; clipIsCut = false
                        toast(context, "Disalin — buka folder tujuan lalu Tempel")
                    }
                    MenuRow(R.drawable.ic_cut, "Potong") {
                        menuTarget = null
                        clipFile = item.file; clipIsCut = true
                        toast(context, "Dipotong — buka folder tujuan lalu Tempel")
                    }
                    MenuRow(R.drawable.ic_delete, "Hapus", danger = true) {
                        menuTarget = null; deleteTarget = item
                    }
                    MenuRow(R.drawable.ic_rename, "Ubah nama") {
                        menuTarget = null; renameTarget = item
                    }
                    MenuRow(R.drawable.ic_path, "Salin path") {
                        menuTarget = null
                        clipboardManager.setText(AnnotatedString(item.file.absolutePath))
                        toast(context, "Path disalin")
                    }
                }
            },
            confirmButton = {},
            dismissButton = {
                TextButton(onClick = { menuTarget = null }) {
                    Text(s.cancel, color = FbColors.Muted)
                }
            },
        )
    }

    // ---- Konfirmasi hapus ----
    deleteTarget?.let { item ->
        AlertDialog(
            onDismissRequest = { deleteTarget = null },
            containerColor = FbColors.Surface,
            title = { Text("Hapus ${item.name}?", color = FbColors.Text) },
            text = {
                Text(
                    if (item.isDirectory) "Folder beserta isinya akan dihapus permanen."
                    else "Berkas akan dihapus permanen.",
                    color = FbColors.Muted,
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    deleteTarget = null
                    runHeavy("Menghapus ${item.name}…", {
                        check(FileOps.delete(item.file)) { "Gagal menghapus" }
                    }, "Dihapus: ${item.name}")
                }) { Text(s.delete, color = FbColors.Danger) }
            },
            dismissButton = {
                TextButton(onClick = { deleteTarget = null }) {
                    Text(s.cancel, color = FbColors.Muted)
                }
            },
        )
    }

    // ---- Rename ----
    renameTarget?.let { item ->
        NameDialog(
            title = "Ubah nama",
            initial = item.name,
            confirmLabel = "Simpan",
            onDismiss = { renameTarget = null },
            onConfirm = { newName ->
                renameTarget = null
                scope.launch {
                    val ok = withContext(Dispatchers.IO) {
                        runCatching { FileOps.rename(item.file, newName) }
                            .getOrNull() != null
                    }
                    toast(context, if (ok) "Nama diubah" else "Gagal mengubah nama")
                    reload()
                }
            },
        )
    }

    // ---- Buat folder/berkas ----
    createKind?.let { kind ->
        NameDialog(
            title = if (kind == CreateKind.FOLDER) "Folder baru" else "Berkas baru",
            initial = "",
            confirmLabel = "Buat",
            onDismiss = { createKind = null },
            onConfirm = { name ->
                createKind = null
                scope.launch {
                    val ok = withContext(Dispatchers.IO) {
                        runCatching {
                            if (kind == CreateKind.FOLDER) FileOps.createFolder(currentDir, name)
                            else FileOps.createFile(currentDir, name)
                        }.getOrNull() != null
                    }
                    toast(
                        context,
                        if (ok) "Dibuat: $name" else "Gagal membuat $name",
                    )
                    reload()
                }
            },
        )
    }

    // ---- Progress operasi berat ----
    progressTitle?.let { title ->
        AlertDialog(
            onDismissRequest = { /* operasi berjalan, tidak bisa ditutup */ },
            containerColor = FbColors.Surface,
            title = { Text(title, color = FbColors.Text) },
            text = {
                Column {
                    val fraction = progressFraction
                    if (fraction != null) {
                        LinearProgressIndicator(
                            progress = { fraction.coerceIn(0f, 1f) },
                            modifier = Modifier.fillMaxWidth().height(8.dp)
                                .clip(RoundedCornerShape(999.dp)),
                            color = FbColors.Accent,
                            trackColor = FbColors.SurfaceRaised,
                        )
                        Spacer(Modifier.height(8.dp))
                        Text("${(fraction * 100).toInt()}%", color = FbColors.Accent)
                    } else {
                        LinearProgressIndicator(
                            modifier = Modifier.fillMaxWidth().height(8.dp)
                                .clip(RoundedCornerShape(999.dp)),
                            color = FbColors.Accent,
                            trackColor = FbColors.SurfaceRaised,
                        )
                    }
                }
            },
            confirmButton = {},
        )
    }
}

@Composable
private fun fbTextFieldColors() = OutlinedTextFieldDefaults.colors(
    focusedBorderColor = FbColors.Accent,
    unfocusedBorderColor = FbColors.Border.copy(alpha = 0.6f),
    focusedContainerColor = FbColors.Surface,
    unfocusedContainerColor = FbColors.Surface,
    cursorColor = FbColors.Accent,
    focusedTextColor = FbColors.Text,
    unfocusedTextColor = FbColors.Text,
)

private fun uniqueFile(candidate: File): File {
    if (!candidate.exists()) return candidate
    val parent = candidate.parentFile
    val base = candidate.nameWithoutExtension
    val ext = candidate.extension
    var i = 1
    while (true) {
        val next = File(parent, if (ext.isEmpty()) "$base ($i)" else "$base ($i).$ext")
        if (!next.exists()) return next
        i++
    }
}

private fun uniqueDir(candidate: File): File = uniqueFile(candidate)

@Composable
private fun HeaderIcon(iconRes: Int, desc: String, onClick: () -> Unit) {
    val interaction = remember { MutableInteractionSource() }
    Box(
        modifier = Modifier.size(40.dp)
            .pressScale(interaction)
            .clip(CircleShape)
            .clickable(interactionSource = interaction, indication = null, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(painterResource(iconRes), contentDescription = desc,
            tint = FbColors.Muted, modifier = Modifier.size(21.dp))
    }
}

@Composable
private fun SortMenuItem(label: String, selected: Boolean, onClick: () -> Unit) {
    DropdownMenuItem(
        text = {
            Text(label, color = if (selected) FbColors.Accent else FbColors.Text)
        },
        trailingIcon = if (selected) {
            {
                Icon(painterResource(R.drawable.ic_check), null,
                    tint = FbColors.Accent, modifier = Modifier.size(17.dp))
            }
        } else {
            null
        },
        onClick = onClick,
    )
}

@Composable
private fun Breadcrumb(
    root: File,
    current: File,
    modifier: Modifier = Modifier,
    onNavigate: (File) -> Unit,
) {
    val segments = remember(current) {
        val list = mutableListOf<File>()
        var f: File? = current
        while (f != null && f.absolutePath.length >= root.absolutePath.length) {
            list.add(0, f)
            if (f.absolutePath == root.absolutePath) break
            f = f.parentFile
        }
        if (list.isEmpty()) list.add(root)
        list
    }
    Row(
        modifier = modifier.horizontalScroll(rememberScrollState()),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        segments.forEachIndexed { index, dir ->
            val label = if (index == 0) "Penyimpanan" else dir.name
            val isLast = index == segments.lastIndex
            Text(
                label,
                color = if (isLast) FbColors.Text else FbColors.Muted,
                style = MaterialTheme.typography.titleMedium,
                maxLines = 1,
                modifier = Modifier
                    .clip(RoundedCornerShape(8.dp))
                    .clickable(enabled = !isLast) { onNavigate(dir) }
                    .padding(horizontal = 6.dp, vertical = 6.dp),
            )
            if (!isLast) {
                Icon(painterResource(R.drawable.ic_chevron), contentDescription = null,
                    tint = FbColors.Border, modifier = Modifier.size(15.dp))
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun FileRow(
    index: Int,
    item: FileItem,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
) {
    val isZip = !item.isDirectory && item.file.extension.equals("zip", ignoreCase = true)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .staggerIn(index.coerceAtMost(10), stepMs = 25L)
            .clip(RoundedCornerShape(14.dp))
            .combinedClickable(onClick = onClick, onLongClick = onLongClick)
            .padding(horizontal = 10.dp, vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier.size(42.dp).clip(RoundedCornerShape(12.dp))
                .background(FbColors.Surface),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                painterResource(
                    when {
                        item.isDirectory -> R.drawable.ic_folder
                        isZip -> R.drawable.ic_zip
                        else -> R.drawable.ic_editor
                    },
                ),
                contentDescription = null,
                tint = if (item.isDirectory) FbColors.Accent else FbColors.Muted,
                modifier = Modifier.size(22.dp),
            )
        }
        Spacer(Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(item.name, color = FbColors.Text,
                style = MaterialTheme.typography.bodyLarge,
                maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(
                if (item.isDirectory) formatDate(item.modified)
                else "${formatBytes(item.size)} · ${formatDate(item.modified)}",
                color = FbColors.Muted,
                style = MaterialTheme.typography.bodySmall,
            )
        }
        if (item.isDirectory) {
            Icon(painterResource(R.drawable.ic_chevron), contentDescription = null,
                tint = FbColors.Border, modifier = Modifier.size(18.dp))
        }
    }
}

@Composable
private fun MenuRow(
    iconRes: Int,
    label: String,
    danger: Boolean = false,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 8.dp, vertical = 11.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(painterResource(iconRes), contentDescription = null,
            tint = if (danger) FbColors.Danger else FbColors.Muted,
            modifier = Modifier.size(20.dp))
        Spacer(Modifier.width(14.dp))
        Text(label, color = if (danger) FbColors.Danger else FbColors.Text,
            style = MaterialTheme.typography.bodyLarge)
    }
}

@Composable
private fun NameDialog(
    title: String,
    initial: String,
    confirmLabel: String,
    onDismiss: () -> Unit,
    onConfirm: (String) -> Unit,
) {
    var name by remember { mutableStateOf(initial) }
    val s = LocalStrings.current
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = FbColors.Surface,
        title = { Text(title, color = FbColors.Text) },
        text = {
            OutlinedTextField(
                value = name,
                onValueChange = { name = it },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(12.dp),
                colors = fbTextFieldColors(),
            )
        },
        confirmButton = {
            TextButton(
                enabled = name.isNotBlank() && !name.contains('/'),
                onClick = { onConfirm(name.trim()) },
            ) { Text(confirmLabel, color = FbColors.Accent) }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(s.cancel, color = FbColors.Muted) }
        },
    )
}
