package app.rofscit.freebuff.ui.screens

import android.os.Environment
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.rofscit.freebuff.R
import app.rofscit.freebuff.engine.ChatHistoryItem
import app.rofscit.freebuff.engine.LoginManager
import app.rofscit.freebuff.engine.SessionHistory
import app.rofscit.freebuff.ui.LocalStrings
import app.rofscit.freebuff.ui.Prefs
import app.rofscit.freebuff.ui.components.FbButton
import app.rofscit.freebuff.ui.components.FbGhostButton
import app.rofscit.freebuff.ui.components.OnResumeEffect
import app.rofscit.freebuff.ui.components.formatDate
import app.rofscit.freebuff.ui.components.openUrl
import app.rofscit.freebuff.ui.components.toast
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

    var projectPath by remember {
        mutableStateOf(
            Prefs.projectPath(context)
                ?: File(Environment.getExternalStorageDirectory(), "Projects").absolutePath,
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
                    projectPath,
                    color = FbColors.Text,
                    style = MaterialTheme.typography.bodyMedium,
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
                val dir = File(projectPath)
                runCatching { dir.mkdirs() }
                Prefs.setProjectPath(context, projectPath)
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
                        // projectPath riwayat adalah path guest; petakan ke host.
                        val dir = paths.hostPath(item.projectPath)
                        runCatching { dir.mkdirs() }
                        Prefs.setProjectPath(context, dir.absolutePath)
                        projectPath = dir.absolutePath
                        onResumeChat(dir, item.id)
                    }
                }
            }
        }
    }

    if (showPicker) {
        FolderPickerDialog(
            initial = File(projectPath),
            onDismiss = { showPicker = false },
            onPick = { picked ->
                projectPath = picked.absolutePath
                Prefs.setProjectPath(context, picked.absolutePath)
                showPicker = false
            },
        )
    }
}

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
            item.title.ifBlank { "Chat tanpa judul" },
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
                item.projectPath,
                color = FbColors.Muted,
                style = MaterialTheme.typography.bodySmall,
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

/** Pemilih folder sederhana: daftar folder, naik/turun, pilih folder ini. */
@Composable
fun FolderPickerDialog(
    initial: File,
    onDismiss: () -> Unit,
    onPick: (File) -> Unit,
) {
    val root = remember { Environment.getExternalStorageDirectory() }
    var current by remember {
        mutableStateOf(if (initial.isDirectory) initial else root)
    }
    val subDirs = remember(current) {
        runCatching {
            current.listFiles()
                ?.filter { it.isDirectory && !it.name.startsWith(".") }
                ?.sortedBy { it.name.lowercase() }
                ?: emptyList()
        }.getOrDefault(emptyList())
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = FbColors.Surface,
        title = {
            Column {
                Text("Pilih folder proyek", color = FbColors.Text,
                    style = MaterialTheme.typography.titleMedium)
                Spacer(Modifier.height(4.dp))
                Text(current.absolutePath, color = FbColors.Muted,
                    style = MaterialTheme.typography.bodySmall,
                    maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
        },
        text = {
            Column {
                if (current.absolutePath != root.absolutePath) {
                    Row(
                        modifier = Modifier.fillMaxWidth()
                            .clip(RoundedCornerShape(10.dp))
                            .clickable { current.parentFile?.let { current = it } }
                            .padding(vertical = 10.dp, horizontal = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(painterResource(R.drawable.ic_back), contentDescription = null,
                            tint = FbColors.Accent, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp))
                        Text(".. (folder atas)", color = FbColors.Text,
                            style = MaterialTheme.typography.bodyMedium)
                    }
                }
                LazyColumn(modifier = Modifier.heightIn(max = 340.dp)) {
                    itemsIndexed(subDirs, key = { _, f -> f.absolutePath }) { _, dir ->
                        Row(
                            modifier = Modifier.fillMaxWidth()
                                .clip(RoundedCornerShape(10.dp))
                                .clickable { current = dir }
                                .padding(vertical = 10.dp, horizontal = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Icon(painterResource(R.drawable.ic_folder),
                                contentDescription = null, tint = FbColors.Accent,
                                modifier = Modifier.size(20.dp))
                            Spacer(Modifier.width(10.dp))
                            Text(dir.name, color = FbColors.Text,
                                style = MaterialTheme.typography.bodyMedium,
                                maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                    if (subDirs.isEmpty()) {
                        item {
                            Text("Tidak ada subfolder.", color = FbColors.Muted,
                                style = MaterialTheme.typography.bodySmall,
                                modifier = Modifier.padding(8.dp))
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = { onPick(current) }) {
                Text("Pilih folder ini", color = FbColors.Accent)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(LocalStrings.current.cancel, color = FbColors.Muted)
            }
        },
    )
}
