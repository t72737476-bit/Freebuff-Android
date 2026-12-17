package app.rofscit.freebuff.ui.screens

import android.os.Environment
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.rofscit.freebuff.R
import app.rofscit.freebuff.engine.ChatHistoryItem
import app.rofscit.freebuff.engine.LoginManager
import app.rofscit.freebuff.engine.SessionHistory
import app.rofscit.freebuff.ui.GuestPaths
import app.rofscit.freebuff.ui.LocalStrings
import app.rofscit.freebuff.ui.Prefs
import app.rofscit.freebuff.ui.components.FbButton
import app.rofscit.freebuff.ui.components.FbGhostButton
import app.rofscit.freebuff.ui.components.OnResumeEffect
import app.rofscit.freebuff.ui.components.formatDate
import app.rofscit.freebuff.ui.components.openUrl
import app.rofscit.freebuff.ui.components.toast
import app.rofscit.freebuff.ui.motion.pressScale
import app.rofscit.freebuff.ui.motion.staggerIn
import app.rofscit.freebuff.ui.theme.FbColors
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Home bersih: logo+nama, folder proyek, Run Engine, Login (bila belum),
 * riwayat chat. Tanpa judul "HOME", tanpa info engine.
 */
@Composable
fun HomeScreen(
    paths: app.rofscit.freebuff.engine.EnginePaths,
    loginManager: LoginManager,
    history: SessionHistory,
    onRunEngine: (File) -> Unit,
    onResumeChat: (File, String) -> Unit,
) {
    val context = LocalContext.current
    val s = LocalStrings.current
    val scope = rememberCoroutineScope()

    // Folder proyek selalu path guest "/sdcard/..." (Prefs menormalisasi
    // nilai lama berbentuk path host); default /sdcard/Projects.
    var projectGuest by remember {
        mutableStateOf(
            Prefs.projectPath(context) ?: GuestPaths.DEFAULT_PROJECT_GUEST,
        )
    }
    var showPicker by remember { mutableStateOf(false) }
    var loggedIn by remember { mutableStateOf(loginManager.isLoggedIn()) }
    var loginBusy by remember { mutableStateOf(false) }
    var refreshTick by remember { mutableIntStateOf(0) }
    var historyItems by remember { mutableStateOf<List<ChatHistoryItem>>(emptyList()) }

    OnResumeEffect {
        loggedIn = loginManager.isLoggedIn()
        refreshTick++
    }
    androidx.compose.runtime.LaunchedEffect(refreshTick) {
        historyItems = withContext(Dispatchers.IO) {
            runCatching { history.list() }.getOrDefault(emptyList())
        }
            // Dedupe tampilan: satu entri per id, lalu satu per
            // judul+folder proyek (yang terbaru, urutan engine desc).
            .distinctBy { it.id }
            .distinctBy {
                cleanHistoryTitle(it.title).lowercase() + "|" +
                    (GuestPaths.normalizeProjectGuest(it.projectGuestPath)
                        ?: GuestPaths.DEFAULT_PROJECT_GUEST)
            }
    }

    fun startLogin() {
        if (loginBusy) return
        loginBusy = true
        scope.launch {
            val ok = runCatching {
                loginManager.startLogin { url -> openUrl(context, url) }
            }.getOrDefault(false)
            loginBusy = false
            loggedIn = loginManager.isLoggedIn()
            if (ok || loggedIn) toast(context, "Login berhasil")
            else toast(context, "Login belum selesai")
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(FbColors.Bg)
            .statusBarsPadding()
            .padding(horizontal = 20.dp, vertical = 16.dp),
    ) {
        // Header: logo + nama saja.
        Row(verticalAlignment = Alignment.CenterVertically) {
            Image(
                painter = painterResource(R.drawable.logo),
                contentDescription = "Freebuff",
                modifier = Modifier.size(46.dp).clip(RoundedCornerShape(13.dp)),
            )
            Spacer(Modifier.width(12.dp))
            Text(
                "Freebuff",
                color = FbColors.Text,
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold,
            )
        }
        Spacer(Modifier.height(22.dp))

        // Folder proyek
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .staggerIn(0)
                .clip(RoundedCornerShape(18.dp))
                .background(FbColors.Surface)
                .border(1.dp, FbColors.Border.copy(alpha = 0.45f), RoundedCornerShape(18.dp))
                .padding(16.dp),
        ) {
            Text(s.projectFolder, color = FbColors.Muted,
                style = MaterialTheme.typography.bodySmall)
            Spacer(Modifier.height(6.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(painterResource(R.drawable.ic_folder), contentDescription = null,
                    tint = FbColors.Accent, modifier = Modifier.size(20.dp))
                Spacer(Modifier.width(8.dp))
                Text(
                    projectGuest,
                    color = FbColors.Text,
                    style = MaterialTheme.typography.bodyMedium.copy(
                        fontFamily = FontFamily.Monospace,
                    ),
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                Spacer(Modifier.width(10.dp))
                FbGhostButton(text = s.change, onClick = { showPicker = true })
            }
        }
        Spacer(Modifier.height(14.dp))

        FbButton(
            text = s.runEngine,
            iconRes = R.drawable.ic_send,
            onClick = {
                // Guest -> host hanya untuk menjalankan engine; yang
                // disimpan/ditampilkan tetap path guest.
                val dir = paths.hostPath(projectGuest)
                runCatching { dir.mkdirs() }
                Prefs.setProjectPath(context, projectGuest)
                onRunEngine(dir)
            },
            modifier = Modifier.fillMaxWidth().staggerIn(1),
        )

        if (!loggedIn) {
            Spacer(Modifier.height(12.dp))
            if (loginBusy) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.Center,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    CircularProgressIndicator(
                        color = FbColors.Accent, modifier = Modifier.size(20.dp),
                    )
                    Spacer(Modifier.width(10.dp))
                    Text("Menunggu login di browser…", color = FbColors.Muted,
                        style = MaterialTheme.typography.bodyMedium)
                }
            } else {
                FbGhostButton(
                    text = s.login,
                    iconRes = R.drawable.ic_profile,
                    onClick = ::startLogin,
                    modifier = Modifier.fillMaxWidth().staggerIn(2),
                )
            }
        }

        Spacer(Modifier.height(24.dp))
        Text(s.history, color = FbColors.Text, style = MaterialTheme.typography.titleMedium)
        Spacer(Modifier.height(10.dp))

        if (historyItems.isEmpty()) {
            Box(
                modifier = Modifier.fillMaxWidth().weight(1f),
                contentAlignment = Alignment.TopCenter,
            ) {
                Text(
                    s.noHistory,
                    color = FbColors.Muted,
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.padding(top = 24.dp),
                )
            }
        } else {
            LazyColumn(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                itemsIndexed(historyItems, key = { _, item -> item.id }) { index, item ->
                    HistoryCard(index, item) {
                        // Resume di folder proyek entri itu (guest);
                        // host hanya untuk menjalankan engine.
                        val guest = GuestPaths.normalizeProjectGuest(
                            item.projectGuestPath,
                        ) ?: GuestPaths.DEFAULT_PROJECT_GUEST
                        val dir = paths.hostPath(guest)
                        runCatching { dir.mkdirs() }
                        Prefs.setProjectPath(context, guest)
                        projectGuest = guest
                        onResumeChat(dir, item.id)
                    }
                }
            }
        }
    }

    if (showPicker) {
        FolderPickerDialog(
            initialGuest = projectGuest,
            onDismiss = { showPicker = false },
            onPick = { pickedGuest ->
                projectGuest = pickedGuest
                Prefs.setProjectPath(context, pickedGuest)
                showPicker = false
            },
        )
    }
}

/** Judul riwayat bersih dari engine, dirapikan seperlunya untuk tampilan. */
private fun cleanHistoryTitle(title: String): String =
    title.lineSequence().firstOrNull()
        ?.replace(Regex("""\s+"""), " ")
        ?.trim()
        .orEmpty()

@Composable
private fun HistoryCard(index: Int, item: ChatHistoryItem, onClick: () -> Unit) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .staggerIn(index.coerceAtMost(8))
            .clip(RoundedCornerShape(16.dp))
            .background(FbColors.Surface)
            .border(1.dp, FbColors.Border.copy(alpha = 0.4f), RoundedCornerShape(16.dp))
            .clickable(onClick = onClick)
            .padding(14.dp),
    ) {
        Text(
            cleanHistoryTitle(item.title).ifBlank { "Chat tanpa judul" },
            color = FbColors.Text,
            style = MaterialTheme.typography.titleMedium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Spacer(Modifier.height(4.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(painterResource(R.drawable.ic_folder), contentDescription = null,
                tint = FbColors.Muted, modifier = Modifier.size(14.dp))
            Spacer(Modifier.width(5.dp))
            Text(
                GuestPaths.normalizeProjectGuest(item.projectGuestPath)
                    ?: GuestPaths.DEFAULT_PROJECT_GUEST,
                color = FbColors.Muted,
                style = MaterialTheme.typography.bodySmall.copy(
                    fontFamily = FontFamily.Monospace,
                ),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            Spacer(Modifier.width(8.dp))
            Text(formatDate(item.updatedAt), color = FbColors.Muted,
                style = MaterialTheme.typography.bodySmall)
        }
    }
}

/**
 * Pemilih folder proyek. Selalu mulai dari storage bersama
 * (/storage/emulated/0 = guest /sdcard) atau folder proyek saat ini
 * bila masih di dalamnya; navigasi naik berhenti di root itu, tidak
 * pernah ke /data. Hasil pilihan dikembalikan sebagai path guest
 * "/sdcard/...". Ada breadcrumb dan tombol buat folder baru.
 */
@Composable
fun FolderPickerDialog(
    initialGuest: String,
    onDismiss: () -> Unit,
    onPick: (String) -> Unit,
) {
    val context = LocalContext.current
    val root = remember {
        val emulated = File(GuestPaths.SDCARD_HOST_ROOT)
        @Suppress("DEPRECATION")
        if (emulated.isDirectory) emulated
        else Environment.getExternalStorageDirectory() ?: emulated
    }
    var current by remember {
        mutableStateOf(startFolderFor(initialGuest, root))
    }
    var refreshTick by remember { mutableIntStateOf(0) }
    var showCreate by remember { mutableStateOf(false) }

    val subDirs = remember(current, refreshTick) {
        runCatching {
            current.listFiles()
                ?.filter { it.isDirectory }
                ?.sortedBy { it.name.lowercase() }
                ?: emptyList()
        }.getOrDefault(emptyList())
    }
    val currentGuest = run {
        val rel = current.absolutePath
            .removePrefix(root.absolutePath).trim('/')
        if (rel.isEmpty()) "/sdcard" else "/sdcard/$rel"
    }
    // Breadcrumb: sdcard > segmen > segmen (semua bisa diketuk).
    val crumbs = remember(current) {
        val rel = current.absolutePath
            .removePrefix(root.absolutePath).trim('/')
        val segments = if (rel.isEmpty()) emptyList() else rel.split('/')
        buildList {
            add("sdcard" to root)
            var acc = root
            for (segment in segments) {
                acc = File(acc, segment)
                add(segment to acc)
            }
        }
    }
    val canGoUp = current.absolutePath != root.absolutePath

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = FbColors.Surface,
        title = {
            Column {
                Text(
                    "Pilih folder proyek",
                    color = FbColors.Text,
                    style = MaterialTheme.typography.titleMedium,
                )
                Spacer(Modifier.height(8.dp))
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    crumbs.forEachIndexed { index, (label, dir) ->
                        if (index > 0) {
                            Text(
                                " › ",
                                color = FbColors.Muted,
                                style = MaterialTheme.typography.bodySmall,
                            )
                        }
                        val isLast = index == crumbs.lastIndex
                        Text(
                            label,
                            color = if (isLast) FbColors.Accent else FbColors.Text,
                            style = MaterialTheme.typography.bodySmall.copy(
                                fontFamily = FontFamily.Monospace,
                                fontWeight = if (isLast) {
                                    FontWeight.Bold
                                } else {
                                    FontWeight.Normal
                                },
                            ),
                            maxLines = 1,
                            modifier = Modifier
                                .clip(RoundedCornerShape(8.dp))
                                .clickable { current = dir }
                                .padding(horizontal = 6.dp, vertical = 4.dp),
                        )
                    }
                }
                Spacer(Modifier.height(4.dp))
                Text(
                    currentGuest,
                    color = FbColors.Muted,
                    style = MaterialTheme.typography.bodySmall.copy(
                        fontFamily = FontFamily.Monospace,
                    ),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        },
        text = {
            Column {
                if (canGoUp) {
                    FolderRow(
                        label = ".. (folder atas)",
                        iconRes = R.drawable.ic_back,
                        accentIcon = true,
                    ) {
                        // Naik, tapi tidak pernah melewati root sdcard.
                        val parent = current.parentFile
                        current = if (
                            parent != null &&
                            (parent.absolutePath == root.absolutePath ||
                                parent.absolutePath.startsWith(
                                    root.absolutePath + File.separator,
                                ))
                        ) {
                            parent
                        } else {
                            root
                        }
                    }
                }
                LazyColumn(modifier = Modifier.heightIn(max = 320.dp)) {
                    itemsIndexed(subDirs, key = { _, f -> f.absolutePath }) { _, dir ->
                        FolderRow(
                            label = dir.name,
                            iconRes = R.drawable.ic_folder,
                            accentIcon = true,
                        ) { current = dir }
                    }
                    if (subDirs.isEmpty()) {
                        item {
                            Text(
                                "Tidak ada subfolder di sini. " +
                                    "Buat folder baru atau pilih folder ini.",
                                color = FbColors.Muted,
                                style = MaterialTheme.typography.bodySmall,
                                modifier = Modifier.padding(8.dp),
                            )
                        }
                    }
                }
                Spacer(Modifier.height(10.dp))
                val createInteraction = remember { MutableInteractionSource() }
                Row(
                    modifier = Modifier
                        .pressScale(createInteraction)
                        .clip(RoundedCornerShape(12.dp))
                        .background(FbColors.SurfaceRaised)
                        .border(
                            1.dp,
                            FbColors.Border.copy(alpha = 0.5f),
                            RoundedCornerShape(12.dp),
                        )
                        .clickable(
                            interactionSource = createInteraction,
                            indication = null,
                        ) { showCreate = true }
                        .padding(horizontal = 14.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(
                        painterResource(R.drawable.ic_plus),
                        contentDescription = null,
                        tint = FbColors.Accent,
                        modifier = Modifier.size(18.dp),
                    )
                    Spacer(Modifier.width(8.dp))
                    Text(
                        "Folder baru",
                        color = FbColors.Text,
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
            }
        },
        confirmButton = {
            TextButton(onClick = { onPick(currentGuest) }) {
                Text("Pilih folder ini", color = FbColors.Accent)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(LocalStrings.current.cancel, color = FbColors.Muted)
            }
        },
    )

    if (showCreate) {
        CreateFolderDialog(
            parentGuest = currentGuest,
            onDismiss = { showCreate = false },
            onCreate = { name ->
                val dir = File(current, name)
                when {
                    dir.exists() -> "Folder \"$name\" sudah ada."
                    runCatching { dir.mkdir() }.getOrDefault(false) -> {
                        showCreate = false
                        refreshTick++
                        current = dir
                        toast(context, "Folder dibuat: ${currentGuest.trimEnd('/')}/$name")
                        null
                    }
                    else -> "Gagal membuat folder. Periksa izin storage."
                }
            },
        )
    }
}

/**
 * Folder awal picker: folder proyek saat ini bila di dalam /sdcard dan
 * ada; bila belum ada, leluhur terdekat yang ada; selain itu root
 * /storage/emulated/0. Tidak pernah mulai di /data.
 */
private fun startFolderFor(initialGuest: String, root: File): File {
    val guest = GuestPaths.normalizeProjectGuest(initialGuest)
        ?: return root
    if (guest != "/sdcard" && !guest.startsWith("/sdcard/")) return root
    var dir = GuestPaths.sdcardHostFile(guest)
    // Samakan root host bila fallback storage berbeda dari emulated/0.
    if (root.absolutePath != GuestPaths.SDCARD_HOST_ROOT) {
        val rel = guest.removePrefix("/sdcard").trimStart('/')
        dir = if (rel.isEmpty()) root else File(root, rel)
    }
    while (!dir.isDirectory && dir.absolutePath != root.absolutePath) {
        dir = dir.parentFile ?: return root
        if (!dir.absolutePath.startsWith(root.absolutePath)) return root
    }
    return if (dir.isDirectory) dir else root
}

@Composable
private fun FolderRow(
    label: String,
    iconRes: Int,
    accentIcon: Boolean,
    onClick: () -> Unit,
) {
    val interaction = remember { MutableInteractionSource() }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .pressScale(interaction, pressedScale = 0.985f)
            .clip(RoundedCornerShape(10.dp))
            .clickable(
                interactionSource = interaction,
                indication = null,
                onClick = onClick,
            )
            .padding(vertical = 10.dp, horizontal = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            painterResource(iconRes),
            contentDescription = null,
            tint = if (accentIcon) FbColors.Accent else FbColors.Muted,
            modifier = Modifier.size(20.dp),
        )
        Spacer(Modifier.width(10.dp))
        Text(
            label,
            color = FbColors.Text,
            style = MaterialTheme.typography.bodyMedium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/** Dialog nama folder baru; [onCreate] mengembalikan pesan error atau null. */
@Composable
private fun CreateFolderDialog(
    parentGuest: String,
    onDismiss: () -> Unit,
    onCreate: (String) -> String?,
) {
    var name by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = FbColors.Surface,
        title = {
            Text(
                "Folder baru",
                color = FbColors.Text,
                style = MaterialTheme.typography.titleMedium,
            )
        },
        text = {
            Column {
                Text(
                    "Di dalam $parentGuest",
                    color = FbColors.Muted,
                    style = MaterialTheme.typography.bodySmall.copy(
                        fontFamily = FontFamily.Monospace,
                    ),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(Modifier.height(12.dp))
                TextField(
                    value = name,
                    onValueChange = {
                        name = it
                        error = null
                    },
                    placeholder = { Text("Nama folder…", color = FbColors.Muted) },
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
                if (error != null) {
                    Spacer(Modifier.height(8.dp))
                    Text(
                        error!!,
                        color = FbColors.Danger,
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = {
                    val clean = name.trim()
                    error = when {
                        clean.isEmpty() -> "Nama folder tidak boleh kosong."
                        clean == "." || clean == ".." ||
                            clean.contains('/') || clean.contains('\\') ->
                            "Nama folder tidak boleh mengandung / atau \\."
                        else -> onCreate(clean)
                    }
                },
            ) {
                Text("Buat", color = FbColors.Accent)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(LocalStrings.current.cancel, color = FbColors.Muted)
            }
        },
    )
}
