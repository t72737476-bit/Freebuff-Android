package app.rofscit.freebuff.ui.screens

import android.graphics.BitmapFactory
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.rofscit.freebuff.R
import app.rofscit.freebuff.engine.EngineBackup
import app.rofscit.freebuff.engine.LoginManager
import app.rofscit.freebuff.engine.ProfileInfo
import app.rofscit.freebuff.engine.SessionHistory
import app.rofscit.freebuff.ui.GuestPaths
import app.rofscit.freebuff.ui.Lang
import app.rofscit.freebuff.ui.LocalStrings
import app.rofscit.freebuff.ui.Prefs
import app.rofscit.freebuff.ui.components.FbButton
import app.rofscit.freebuff.ui.components.FbGhostButton
import app.rofscit.freebuff.ui.components.OnResumeEffect
import app.rofscit.freebuff.ui.components.formatBytes
import app.rofscit.freebuff.ui.components.formatDate
import app.rofscit.freebuff.ui.components.openUrl
import app.rofscit.freebuff.ui.components.toast
import app.rofscit.freebuff.ui.motion.animatedBarFraction
import app.rofscit.freebuff.ui.motion.pressScale
import app.rofscit.freebuff.ui.motion.staggerIn
import app.rofscit.freebuff.ui.theme.FbColors
import java.io.File
import java.util.Calendar
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
fun ProfileScreen(
    loginManager: LoginManager,
    history: SessionHistory,
    lang: Lang,
    onLangChange: (Lang) -> Unit,
) {
    val context = LocalContext.current
    val s = LocalStrings.current
    val scope = rememberCoroutineScope()

    var loggedIn by remember { mutableStateOf(loginManager.isLoggedIn()) }
    var profile by remember { mutableStateOf<ProfileInfo?>(loginManager.profile()) }
    var loginBusy by remember { mutableStateOf(false) }
    var usage by remember { mutableStateOf<List<Int>>(List(7) { 0 }) }
    var photoTick by remember { mutableIntStateOf(0) }
    var photoPath by remember { mutableStateOf(Prefs.photoPath(context)) }
    // Backup data engine.
    var backupBusy by remember { mutableStateOf<String?>(null) }
    var backupStatus by remember { mutableStateOf<String?>(null) }
    var backupIsError by remember { mutableStateOf(false) }
    var showImportPicker by remember { mutableStateOf(false) }
    var pendingImport by remember { mutableStateOf<File?>(null) }

    fun refresh() {
        loggedIn = loginManager.isLoggedIn()
        profile = loginManager.profile()
    }
    OnResumeEffect { refresh() }

    LaunchedEffect(Unit) {
        usage = withContext(Dispatchers.IO) {
            runCatching { history.usageLastWeek() }.getOrDefault(List(7) { 0 })
        }
    }

    val photoPicker = rememberLauncherForActivityResult(
        ActivityResultContracts.GetContent(),
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            val saved = withContext(Dispatchers.IO) {
                runCatching {
                    val dst = File(context.filesDir, "profile_photo.img")
                    context.contentResolver.openInputStream(uri)?.use { input ->
                        dst.outputStream().use { output -> input.copyTo(output) }
                    } ?: error("Tidak bisa membaca foto")
                    dst.absolutePath
                }.getOrNull()
            }
            if (saved != null) {
                Prefs.setPhotoPath(context, saved)
                photoPath = saved
                photoTick++
                toast(context, "Foto profil diperbarui")
            } else {
                toast(context, "Gagal memuat foto")
            }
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
            refresh()
            if (ok || loggedIn) toast(context, "Login berhasil")
            else toast(context, "Login belum selesai")
        }
    }

    fun exportBackup() {
        if (backupBusy != null) return
        backupBusy = "Mengekspor backup…"
        backupStatus = null
        scope.launch {
            val result = runCatching { EngineBackup.exportBackup(context) }
                .getOrElse { Result.failure(it) }
            backupBusy = null
            result.fold(
                onSuccess = { file ->
                    val guest = GuestPaths.toGuestDisplay(file.absolutePath)
                        ?: "/sdcard/FreebuffBackup/${file.name}"
                    backupIsError = false
                    backupStatus = "Backup tersimpan: $guest " +
                        "(${formatBytes(file.length())})"
                    toast(context, "Backup berhasil diekspor")
                },
                onFailure = { error ->
                    backupIsError = true
                    backupStatus = "Ekspor gagal: " +
                        (error.message ?: "kesalahan tidak diketahui")
                    toast(context, "Ekspor backup gagal")
                },
            )
        }
    }

    fun importBackup(file: File) {
        if (backupBusy != null) return
        backupBusy = "Mengimpor backup…"
        backupStatus = null
        scope.launch {
            val result = runCatching { EngineBackup.importBackup(context, file) }
                .getOrElse { Result.failure(it) }
            backupBusy = null
            result.fold(
                onSuccess = {
                    backupIsError = false
                    backupStatus = "Impor selesai dari ${file.name}. " +
                        "Tutup dan buka lagi aplikasi agar data baru terbaca."
                    refresh()
                    toast(context, "Backup berhasil diimpor")
                },
                onFailure = { error ->
                    backupIsError = true
                    backupStatus = "Impor gagal: " +
                        (error.message ?: "kesalahan tidak diketahui")
                    toast(context, "Impor backup gagal")
                },
            )
        }
    }

    val displayName = profile?.name?.takeIf { it.isNotBlank() }
    val displayEmail = profile?.email?.takeIf { it.isNotBlank() }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(FbColors.Bg)
            .statusBarsPadding()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp, vertical = 18.dp),
    ) {
        // Foto + nama/email. Ketuk bila belum login = langsung login.
        val headerInteraction = remember { MutableInteractionSource() }
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .staggerIn(0)
                .clip(RoundedCornerShape(20.dp))
                .background(FbColors.Surface)
                .border(1.dp, FbColors.Border.copy(alpha = 0.45f), RoundedCornerShape(20.dp))
                .clickable(
                    interactionSource = headerInteraction,
                    indication = null,
                    enabled = !loggedIn && !loginBusy,
                ) { startLogin() }
                .padding(18.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            ProfilePhoto(
                photoPath = photoPath,
                photoTick = photoTick,
                initial = displayName?.firstOrNull()?.uppercase() ?: "?",
                onClick = { if (loggedIn) photoPicker.launch("image/*") else startLogin() },
            )
            Spacer(Modifier.width(16.dp))
            Column(modifier = Modifier.weight(1f)) {
                if (loggedIn) {
                    Text(
                        displayName ?: "Pengguna Freebuff",
                        color = FbColors.Text,
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Bold,
                    )
                    if (displayEmail != null) {
                        Spacer(Modifier.height(3.dp))
                        Text(displayEmail, color = FbColors.Muted,
                            style = MaterialTheme.typography.bodyMedium)
                    }
                } else {
                    Text(s.notLoggedIn, color = FbColors.Text,
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Bold)
                    Spacer(Modifier.height(3.dp))
                    Text(
                        if (loginBusy) "Menunggu login di browser…" else s.tapToLogin,
                        color = FbColors.Accent,
                        style = MaterialTheme.typography.bodyMedium,
                    )
                }
            }
            if (loginBusy) {
                CircularProgressIndicator(
                    color = FbColors.Accent, modifier = Modifier.size(22.dp),
                )
            }
        }

        Spacer(Modifier.height(16.dp))

        // Staircase aktivitas 7 hari.
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .staggerIn(1)
                .clip(RoundedCornerShape(20.dp))
                .background(FbColors.Surface)
                .border(1.dp, FbColors.Border.copy(alpha = 0.45f), RoundedCornerShape(20.dp))
                .padding(18.dp),
        ) {
            Text(s.activityWeek, color = FbColors.Text,
                style = MaterialTheme.typography.titleMedium)
            Spacer(Modifier.height(16.dp))
            Staircase(usage = usage, lang = lang)
        }

        Spacer(Modifier.height(16.dp))

        // Bahasa
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .staggerIn(2)
                .clip(RoundedCornerShape(20.dp))
                .background(FbColors.Surface)
                .border(1.dp, FbColors.Border.copy(alpha = 0.45f), RoundedCornerShape(20.dp))
                .padding(18.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(painterResource(R.drawable.ic_language), contentDescription = null,
                    tint = FbColors.Accent, modifier = Modifier.size(21.dp))
                Spacer(Modifier.width(10.dp))
                Text(s.language, color = FbColors.Text,
                    style = MaterialTheme.typography.titleMedium)
            }
            Spacer(Modifier.height(14.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                LangOption("Bahasa Indonesia", lang == Lang.ID, Modifier.weight(1f)) {
                    Prefs.setLang(context, Lang.ID)
                    onLangChange(Lang.ID)
                }
                LangOption("English", lang == Lang.EN, Modifier.weight(1f)) {
                    Prefs.setLang(context, Lang.EN)
                    onLangChange(Lang.EN)
                }
            }
        }

        Spacer(Modifier.height(16.dp))

        // Backup data engine: untuk pindah/update aplikasi.
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .staggerIn(3)
                .clip(RoundedCornerShape(20.dp))
                .background(FbColors.Surface)
                .border(1.dp, FbColors.Border.copy(alpha = 0.45f), RoundedCornerShape(20.dp))
                .padding(18.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(painterResource(R.drawable.ic_zip), contentDescription = null,
                    tint = FbColors.Accent, modifier = Modifier.size(21.dp))
                Spacer(Modifier.width(10.dp))
                Text("Backup data engine", color = FbColors.Text,
                    style = MaterialTheme.typography.titleMedium)
            }
            Spacer(Modifier.height(8.dp))
            Text(
                "Simpan data engine ke berkas zip di /sdcard/FreebuffBackup, " +
                    "lalu impor lagi setelah update atau pindah HP agar " +
                    "tidak perlu menyiapkan ulang dari awal. Berkas backup " +
                    "bersifat pribadi — jangan dibagikan.",
                color = FbColors.Muted,
                style = MaterialTheme.typography.bodyMedium,
            )
            Spacer(Modifier.height(14.dp))
            FbButton(
                text = "Ekspor backup",
                iconRes = R.drawable.ic_zip,
                onClick = ::exportBackup,
                enabled = backupBusy == null,
                modifier = Modifier.fillMaxWidth(),
            )
            Spacer(Modifier.height(10.dp))
            FbGhostButton(
                text = "Impor backup",
                iconRes = R.drawable.ic_folder,
                onClick = { showImportPicker = true },
                enabled = backupBusy == null,
                modifier = Modifier.fillMaxWidth(),
            )
            if (backupBusy != null) {
                Spacer(Modifier.height(14.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    CircularProgressIndicator(
                        color = FbColors.Accent, modifier = Modifier.size(18.dp),
                    )
                    Spacer(Modifier.width(10.dp))
                    Text(backupBusy!!, color = FbColors.Muted,
                        style = MaterialTheme.typography.bodyMedium)
                }
            } else if (backupStatus != null) {
                Spacer(Modifier.height(14.dp))
                Text(
                    backupStatus!!,
                    color = if (backupIsError) FbColors.Danger else FbColors.Accent,
                    style = MaterialTheme.typography.bodyMedium,
                )
            }
        }

        if (loggedIn) {
            Spacer(Modifier.height(16.dp))
            FbGhostButton(
                text = s.logout,
                iconRes = R.drawable.ic_logout,
                textColor = FbColors.Danger,
                onClick = {
                    scope.launch {
                        withContext(Dispatchers.IO) {
                            runCatching { loginManager.logout() }
                        }
                        refresh()
                        toast(context, "Sudah logout")
                    }
                },
                modifier = Modifier.fillMaxWidth().staggerIn(4),
            )
        }
        Spacer(Modifier.height(12.dp))
    }

    if (showImportPicker) {
        ImportBackupDialog(
            onDismiss = { showImportPicker = false },
            onPick = { file ->
                showImportPicker = false
                pendingImport = file
            },
        )
    }
    pendingImport?.let { file ->
        AlertDialog(
            onDismissRequest = { pendingImport = null },
            containerColor = FbColors.Surface,
            title = {
                Text("Impor backup ini?", color = FbColors.Text,
                    style = MaterialTheme.typography.titleMedium)
            },
            text = {
                Text(
                    "${file.name} (${formatBytes(file.length())})\n\n" +
                        "Data engine saat ini akan diganti dengan isi " +
                        "backup. Pastikan aplikasi tidak sedang menjalankan " +
                        "chat.",
                    color = FbColors.Muted,
                    style = MaterialTheme.typography.bodyMedium,
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    pendingImport = null
                    importBackup(file)
                }) {
                    Text("Impor", color = FbColors.Accent)
                }
            },
            dismissButton = {
                TextButton(onClick = { pendingImport = null }) {
                    Text(LocalStrings.current.cancel, color = FbColors.Muted)
                }
            },
        )
    }
}

/**
 * Pemilih berkas backup sederhana: daftar .zip di
 * /sdcard/FreebuffBackup (terbaru dulu) dengan ukuran dan tanggal.
 */
@Composable
private fun ImportBackupDialog(
    onDismiss: () -> Unit,
    onPick: (File) -> Unit,
) {
    var files by remember { mutableStateOf<List<File>?>(null) }
    LaunchedEffect(Unit) {
        files = withContext(Dispatchers.IO) {
            val dir = GuestPaths.sdcardHostFile("/sdcard/FreebuffBackup")
            runCatching {
                dir.listFiles()
                    ?.filter { it.isFile && it.name.lowercase().endsWith(".zip") }
                    ?.sortedByDescending { it.lastModified() }
                    ?: emptyList()
            }.getOrDefault(emptyList())
        }
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = FbColors.Surface,
        title = {
            Column {
                Text("Pilih berkas backup", color = FbColors.Text,
                    style = MaterialTheme.typography.titleMedium)
                Spacer(Modifier.height(4.dp))
                Text(
                    "/sdcard/FreebuffBackup",
                    color = FbColors.Muted,
                    style = MaterialTheme.typography.bodySmall.copy(
                        fontFamily = FontFamily.Monospace,
                    ),
                )
            }
        },
        text = {
            when {
                files == null -> Row(verticalAlignment = Alignment.CenterVertically) {
                    CircularProgressIndicator(
                        color = FbColors.Accent, modifier = Modifier.size(18.dp),
                    )
                    Spacer(Modifier.width(10.dp))
                    Text("Membaca folder backup…", color = FbColors.Muted,
                        style = MaterialTheme.typography.bodyMedium)
                }
                files!!.isEmpty() -> Text(
                    "Belum ada berkas backup (.zip) di folder ini. " +
                        "Ekspor backup dulu, atau salin berkas backup ke " +
                        "/sdcard/FreebuffBackup.",
                    color = FbColors.Muted,
                    style = MaterialTheme.typography.bodyMedium,
                )
                else -> Column(
                    modifier = Modifier
                        .heightIn(max = 340.dp)
                        .verticalScroll(rememberScrollState()),
                ) {
                    files!!.forEach { file ->
                        val interaction = remember { MutableInteractionSource() }
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .pressScale(interaction, pressedScale = 0.985f)
                                .clip(RoundedCornerShape(12.dp))
                                .clickable(
                                    interactionSource = interaction,
                                    indication = null,
                                ) { onPick(file) }
                                .padding(horizontal = 8.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Icon(
                                painterResource(R.drawable.ic_zip),
                                contentDescription = null,
                                tint = FbColors.Accent,
                                modifier = Modifier.size(20.dp),
                            )
                            Spacer(Modifier.width(10.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    file.name,
                                    color = FbColors.Text,
                                    style = MaterialTheme.typography.bodyMedium,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Text(
                                    "${formatBytes(file.length())} · " +
                                        formatDate(file.lastModified()),
                                    color = FbColors.Muted,
                                    style = MaterialTheme.typography.bodySmall,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {},
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(LocalStrings.current.cancel, color = FbColors.Muted)
            }
        },
    )
}

@Composable
private fun ProfilePhoto(
    photoPath: String?,
    photoTick: Int,
    initial: String,
    onClick: () -> Unit,
) {
    val interaction = remember { MutableInteractionSource() }
    val bitmap = remember(photoPath, photoTick) {
        photoPath?.let { path ->
            runCatching { BitmapFactory.decodeFile(path) }.getOrNull()
        }
    }
    Box(
        modifier = Modifier
            .size(72.dp)
            .pressScale(interaction)
            .clip(CircleShape)
            .background(FbColors.Accent)
            .border(2.dp, FbColors.Border.copy(alpha = 0.6f), CircleShape)
            .clickable(interactionSource = interaction, indication = null, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        if (bitmap != null) {
            Image(
                bitmap = bitmap.asImageBitmap(),
                contentDescription = "Foto profil",
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
            )
        } else {
            Text(
                initial,
                color = FbColors.OnAccent,
                style = MaterialTheme.typography.headlineMedium,
                fontWeight = FontWeight.Bold,
            )
        }
    }
}

@Composable
private fun LangOption(
    label: String,
    selected: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    val interaction = remember { MutableInteractionSource() }
    Box(
        modifier = modifier
            .pressScale(interaction)
            .clip(RoundedCornerShape(14.dp))
            .background(if (selected) FbColors.Accent else FbColors.SurfaceRaised)
            .border(
                1.dp,
                if (selected) FbColors.Accent else FbColors.Border.copy(alpha = 0.5f),
                RoundedCornerShape(14.dp),
            )
            .clickable(interactionSource = interaction, indication = null, onClick = onClick)
            .padding(vertical = 12.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            label,
            color = if (selected) FbColors.OnAccent else FbColors.Text,
            style = MaterialTheme.typography.labelLarge,
            fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
        )
    }
}

/** Blok tangga naik: batang per hari Sen..Min, hari ini accent. */
@Composable
private fun Staircase(usage: List<Int>, lang: Lang) {
    val days = if (lang == Lang.EN) {
        listOf("Mon", "Tue", "Wed", "Thu", "Fri", "Sat", "Sun")
    } else {
        listOf("Sen", "Sel", "Rab", "Kam", "Jum", "Sab", "Min")
    }
    val values = List(7) { i -> usage.getOrElse(i) { 0 }.coerceAtLeast(0) }
    val maxValue = (values.maxOrNull() ?: 0).coerceAtLeast(1)
    val todayIndex = (Calendar.getInstance().get(Calendar.DAY_OF_WEEK) + 5) % 7
    val maxBarHeight = 104.dp

    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.Bottom,
    ) {
        values.forEachIndexed { index, value ->
            val fraction = animatedBarFraction(
                target = value.toFloat() / maxValue.toFloat(),
                index = index,
            )
            val isToday = index == todayIndex
            Column(
                modifier = Modifier.weight(1f),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Text(
                    value.toString(),
                    color = if (isToday) FbColors.Accent else FbColors.Muted,
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = if (isToday) FontWeight.Bold else FontWeight.Normal,
                )
                Spacer(Modifier.height(6.dp))
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(maxBarHeight * fraction.coerceIn(0.04f, 1f))
                        .clip(RoundedCornerShape(topStart = 7.dp, topEnd = 7.dp))
                        .background(
                            if (isToday) FbColors.Accent
                            else FbColors.Border.copy(alpha = 0.65f),
                        ),
                )
                Spacer(Modifier.height(7.dp))
                Text(
                    days[index],
                    color = if (isToday) FbColors.Accent else FbColors.Muted,
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = if (isToday) FontWeight.Bold else FontWeight.Normal,
                )
            }
        }
    }
}
