package app.rofscit.freebuff.ui.screens

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.PowerManager
import android.os.StatFs
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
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
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import app.rofscit.freebuff.R
import app.rofscit.freebuff.engine.EnginePaths
import app.rofscit.freebuff.engine.InstallProgress
import app.rofscit.freebuff.engine.LoginManager
import app.rofscit.freebuff.engine.PackageTier
import app.rofscit.freebuff.engine.RootfsInstaller
import app.rofscit.freebuff.ui.LocalStrings
import app.rofscit.freebuff.ui.components.FbButton
import app.rofscit.freebuff.ui.components.FbChip
import app.rofscit.freebuff.ui.components.FbGhostButton
import app.rofscit.freebuff.ui.components.OnResumeEffect
import app.rofscit.freebuff.ui.components.formatBytes
import app.rofscit.freebuff.ui.components.openUrl
import app.rofscit.freebuff.ui.components.toast
import app.rofscit.freebuff.ui.motion.chevronRotate
import app.rofscit.freebuff.ui.motion.popIn
import app.rofscit.freebuff.ui.motion.pressScale
import app.rofscit.freebuff.ui.motion.staggerIn
import app.rofscit.freebuff.ui.theme.FbColors
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

// ---------------------------------------------------------------- Splash

@Composable
fun SplashScreen(onFinished: () -> Unit) {
    LaunchedEffect(Unit) {
        delay(1200)
        onFinished()
    }
    Box(
        modifier = Modifier.fillMaxSize().background(FbColors.Bg),
        contentAlignment = Alignment.Center,
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Image(
                painter = painterResource(R.drawable.logo),
                contentDescription = "Freebuff",
                modifier = Modifier.size(148.dp).clip(RoundedCornerShape(32.dp)).popIn(),
            )
            Spacer(Modifier.height(20.dp))
            Text(
                "Freebuff",
                color = FbColors.Text,
                style = MaterialTheme.typography.headlineMedium,
                modifier = Modifier.staggerIn(2),
            )
            Spacer(Modifier.height(6.dp))
            Text(
                "AI coding agent di HP kamu",
                color = FbColors.Muted,
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.staggerIn(3),
            )
        }
    }
}

// ---------------------------------------------------------------- Izin

private data class PermState(
    val storage: Boolean,
    val notification: Boolean,
    val background: Boolean,
    val install: Boolean,
)

private fun checkPermissions(context: Context): PermState {
    val storage = if (Build.VERSION.SDK_INT >= 30) {
        Environment.isExternalStorageManager()
    } else {
        ContextCompat.checkSelfPermission(
            context, Manifest.permission.WRITE_EXTERNAL_STORAGE,
        ) == PackageManager.PERMISSION_GRANTED
    }
    val notification = if (Build.VERSION.SDK_INT >= 33) {
        ContextCompat.checkSelfPermission(
            context, Manifest.permission.POST_NOTIFICATIONS,
        ) == PackageManager.PERMISSION_GRANTED
    } else {
        true
    }
    val pm = context.getSystemService(Context.POWER_SERVICE) as PowerManager
    val background = pm.isIgnoringBatteryOptimizations(context.packageName)
    val install = if (Build.VERSION.SDK_INT >= 26) {
        context.packageManager.canRequestPackageInstalls()
    } else {
        true
    }
    return PermState(storage, notification, background, install)
}

@Composable
fun PermissionScreen(onNext: () -> Unit) {
    val context = LocalContext.current
    val s = LocalStrings.current
    var state by remember { mutableStateOf(checkPermissions(context)) }
    fun refresh() { state = checkPermissions(context) }
    OnResumeEffect { refresh() }

    val storageLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { refresh() }
    val notifLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { refresh() }

    fun requestStorage() {
        if (Build.VERSION.SDK_INT >= 30) {
            val uri = Uri.parse("package:${context.packageName}")
            val intent = Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION, uri)
            runCatching { context.startActivity(intent) }.onFailure {
                runCatching {
                    context.startActivity(Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION))
                }
            }
        } else {
            storageLauncher.launch(Manifest.permission.WRITE_EXTERNAL_STORAGE)
        }
    }

    fun requestNotification() {
        if (Build.VERSION.SDK_INT >= 33) {
            notifLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }

    fun requestBackground() {
        val uri = Uri.parse("package:${context.packageName}")
        runCatching {
            context.startActivity(
                Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, uri),
            )
        }.onFailure {
            runCatching {
                context.startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
            }
        }
    }

    fun requestInstall() {
        val uri = Uri.parse("package:${context.packageName}")
        runCatching {
            context.startActivity(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, uri))
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(FbColors.Bg)
            .statusBarsPadding()
            .padding(horizontal = 20.dp, vertical = 16.dp),
    ) {
        Text(s.permissionsTitle, color = FbColors.Text,
            style = MaterialTheme.typography.titleLarge)
        Spacer(Modifier.height(6.dp))
        Text(
            "Freebuff butuh akses berikut agar engine dan File Manager bekerja penuh.",
            color = FbColors.Muted, style = MaterialTheme.typography.bodyMedium,
        )
        Spacer(Modifier.height(20.dp))

        Column(
            modifier = Modifier.weight(1f).verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            PermissionRow(
                index = 0,
                iconRes = R.drawable.ic_storage,
                title = "Penyimpanan (semua berkas)",
                desc = "Wajib. Untuk folder proyek dan File Manager seluruh penyimpanan internal.",
                granted = state.storage,
                onRequest = ::requestStorage,
            )
            PermissionRow(
                index = 1,
                iconRes = R.drawable.ic_notification,
                title = "Notifikasi",
                desc = "Info saat engine berjalan di latar belakang.",
                granted = state.notification,
                onRequest = ::requestNotification,
            )
            PermissionRow(
                index = 2,
                iconRes = R.drawable.ic_background,
                title = "Jalan di latar belakang",
                desc = "Agar proses Freebuff tidak dimatikan sistem saat aplikasi ditinggal.",
                granted = state.background,
                onRequest = ::requestBackground,
            )
            PermissionRow(
                index = 3,
                iconRes = R.drawable.ic_install,
                title = "Install APK",
                desc = "Untuk memasang APK hasil build dari dalam aplikasi.",
                granted = state.install,
                onRequest = ::requestInstall,
            )
        }

        Spacer(Modifier.height(16.dp))
        if (!state.storage) {
            Text(
                "Izin penyimpanan wajib diberikan untuk melanjutkan.",
                color = FbColors.Muted, style = MaterialTheme.typography.bodySmall,
            )
            Spacer(Modifier.height(8.dp))
        }
        FbButton(
            text = s.next,
            onClick = onNext,
            enabled = state.storage,
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

@Composable
private fun PermissionRow(
    index: Int,
    iconRes: Int,
    title: String,
    desc: String,
    granted: Boolean,
    onRequest: () -> Unit,
) {
    val s = LocalStrings.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .staggerIn(index)
            .clip(RoundedCornerShape(18.dp))
            .background(FbColors.Surface)
            .border(1.dp, FbColors.Border.copy(alpha = 0.45f), RoundedCornerShape(18.dp))
            .padding(16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier.size(44.dp).clip(CircleShape)
                .background(FbColors.SurfaceRaised),
            contentAlignment = Alignment.Center,
        ) {
            Icon(painterResource(iconRes), contentDescription = null,
                tint = if (granted) FbColors.Accent else FbColors.Muted,
                modifier = Modifier.size(22.dp))
        }
        Spacer(Modifier.width(14.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(title, color = FbColors.Text, style = MaterialTheme.typography.titleMedium)
            Spacer(Modifier.height(2.dp))
            Text(desc, color = FbColors.Muted, style = MaterialTheme.typography.bodySmall)
        }
        Spacer(Modifier.width(12.dp))
        if (granted) {
            // Sudah diberikan: tombol "✓" (bukan toggle).
            Box(
                modifier = Modifier.size(44.dp).clip(CircleShape)
                    .background(FbColors.Accent),
                contentAlignment = Alignment.Center,
            ) {
                Icon(painterResource(R.drawable.ic_check), contentDescription = "Sudah diizinkan",
                    tint = FbColors.OnAccent, modifier = Modifier.size(22.dp))
            }
        } else {
            FbButton(text = s.allow, onClick = onRequest)
        }
    }
}

// ---------------------------------------------------------------- Paket

@Composable
fun PackageScreen(onPick: (PackageTier) -> Unit) {
    val s = LocalStrings.current
    val freeBytes = remember {
        runCatching { StatFs(Environment.getDataDirectory().path).availableBytes }
            .getOrDefault(-1L)
    }
    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(FbColors.Bg)
            .statusBarsPadding()
            .padding(horizontal = 20.dp, vertical = 16.dp),
    ) {
        Text(s.choosePackage, color = FbColors.Text,
            style = MaterialTheme.typography.titleLarge)
        Spacer(Modifier.height(6.dp))
        Text(
            "Semua paket berisi Ubuntu + Node.js + Freebuff. " +
                "Ruang kosong saat ini: ${formatBytes(freeBytes)}.",
            color = FbColors.Muted, style = MaterialTheme.typography.bodyMedium,
        )
        Spacer(Modifier.height(18.dp))
        Column(
            modifier = Modifier.weight(1f).verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            PackageTier.values().forEachIndexed { index, tier ->
                TierCard(index, tier, freeBytes) { onPick(tier) }
            }
        }
    }
}

@Composable
private fun TierCard(
    index: Int,
    tier: PackageTier,
    freeBytes: Long,
    onPick: () -> Unit,
) {
    var expanded by remember { mutableStateOf(false) }
    val neededBytes = (tier.estimatedSizeGb * 1_000_000_000.0).toLong()
    val notEnough = freeBytes in 0 until neededBytes
    val interaction = remember { MutableInteractionSource() }
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .staggerIn(index)
            .clip(RoundedCornerShape(20.dp))
            .background(FbColors.Surface)
            .border(
                1.dp,
                if (tier == PackageTier.RECOMMENDED) FbColors.Accent.copy(alpha = 0.7f)
                else FbColors.Border.copy(alpha = 0.45f),
                RoundedCornerShape(20.dp),
            )
            .animateContentSize(spring(dampingRatio = 0.8f, stiffness = 320f))
            .padding(18.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(tier.label, color = FbColors.Text,
                style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            Spacer(Modifier.width(10.dp))
            FbChip("± ${tier.estimatedSizeGb} GB")
            if (tier == PackageTier.RECOMMENDED) {
                Spacer(Modifier.width(8.dp))
                FbChip(
                    "Disarankan",
                    textColor = FbColors.OnAccent,
                    bgColor = FbColors.Accent,
                    borderColor = FbColors.Accent,
                )
            }
        }
        Spacer(Modifier.height(8.dp))
        Text(tier.description, color = FbColors.Muted,
            style = MaterialTheme.typography.bodyMedium)
        if (notEnough) {
            Spacer(Modifier.height(8.dp))
            Text(
                "⚠ Ruang kosong tidak cukup untuk paket ini " +
                    "(butuh ±${formatBytes(neededBytes)}, tersedia ${formatBytes(freeBytes)}).",
                color = FbColors.Danger, style = MaterialTheme.typography.bodySmall,
            )
        }
        Spacer(Modifier.height(12.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Row(
                modifier = Modifier
                    .clip(RoundedCornerShape(10.dp))
                    .clickable { expanded = !expanded }
                    .padding(horizontal = 8.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    if (expanded) "Sembunyikan paket" else "Lihat isi paket",
                    color = FbColors.Muted, style = MaterialTheme.typography.labelLarge,
                )
                Icon(
                    painterResource(R.drawable.ic_chevron),
                    contentDescription = null,
                    tint = FbColors.Muted,
                    modifier = Modifier.size(18.dp)
                        .chevronRotate(expanded),
                )
            }
            Spacer(Modifier.weight(1f))
            Box(
                modifier = Modifier
                    .pressScale(interaction)
                    .clip(RoundedCornerShape(14.dp))
                    .background(if (notEnough) FbColors.Border.copy(alpha = 0.4f) else FbColors.Accent)
                    .clickable(
                        interactionSource = interaction, indication = null,
                        enabled = !notEnough, onClick = onPick,
                    )
                    .padding(horizontal = 18.dp, vertical = 11.dp),
            ) {
                Text(
                    "Pilih ${tier.label}",
                    color = if (notEnough) FbColors.Muted else FbColors.OnAccent,
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.Bold,
                )
            }
        }
        if (expanded) {
            Spacer(Modifier.height(10.dp))
            Text(
                tier.aptPackages.joinToString("  ·  "),
                color = FbColors.Muted,
                style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
            )
        }
    }
}

// ---------------------------------------------------------------- Install

@Composable
fun InstallScreen(
    tier: PackageTier,
    paths: EnginePaths,
    onDone: () -> Unit,
) {
    val context = LocalContext.current
    val s = LocalStrings.current
    var progress by remember { mutableStateOf<InstallProgress?>(null) }
    var logs by remember { mutableStateOf<List<String>>(emptyList()) }
    var error by remember { mutableStateOf<String?>(null) }
    var attempt by remember { mutableIntStateOf(0) }
    val listState = rememberLazyListState()

    LaunchedEffect(attempt) {
        error = null
        logs = emptyList()
        progress = null
        val installer = RootfsInstaller(context.applicationContext, paths)
        try {
            installer.install(tier) { p ->
                progress = p
                p.logLine?.let { line ->
                    synchronized(logs) { logs = (logs + line).takeLast(300) }
                }
            }
            delay(500)
            onDone()
        } catch (e: Exception) {
            error = e.message ?: e.javaClass.simpleName
        }
    }
    LaunchedEffect(logs.size) {
        if (logs.isNotEmpty()) listState.animateScrollToItem(logs.lastIndex)
    }

    val fraction = progress?.fraction
    val animatedFraction by animateFloatAsState(
        targetValue = (fraction ?: 0f).coerceIn(0f, 1f),
        animationSpec = spring(dampingRatio = 0.8f, stiffness = 200f),
        label = "installProgress",
    )

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(FbColors.Bg)
            .statusBarsPadding()
            .padding(horizontal = 20.dp, vertical = 16.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Image(
                painter = painterResource(R.drawable.logo),
                contentDescription = null,
                modifier = Modifier.size(44.dp).clip(RoundedCornerShape(12.dp)),
            )
            Spacer(Modifier.width(12.dp))
            Column {
                Text("${s.installing} paket ${tier.label}", color = FbColors.Text,
                    style = MaterialTheme.typography.titleMedium)
                Text(
                    progress?.stage ?: "Menyiapkan…",
                    color = FbColors.Muted, style = MaterialTheme.typography.bodySmall,
                )
            }
        }
        Spacer(Modifier.height(20.dp))
        if (fraction != null) {
            LinearProgressIndicator(
                progress = { animatedFraction },
                modifier = Modifier.fillMaxWidth().height(8.dp).clip(RoundedCornerShape(999.dp)),
                color = FbColors.Accent,
                trackColor = FbColors.Surface,
            )
            Spacer(Modifier.height(8.dp))
            Text(
                "${(animatedFraction * 100).toInt()}%",
                color = FbColors.Accent, style = MaterialTheme.typography.labelLarge,
            )
        } else {
            LinearProgressIndicator(
                modifier = Modifier.fillMaxWidth().height(8.dp).clip(RoundedCornerShape(999.dp)),
                color = FbColors.Accent,
                trackColor = FbColors.Surface,
            )
        }
        Spacer(Modifier.height(16.dp))

        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .clip(RoundedCornerShape(16.dp))
                .background(FbColors.Surface)
                .border(1.dp, FbColors.Border.copy(alpha = 0.4f), RoundedCornerShape(16.dp))
                .padding(12.dp),
        ) {
            LazyColumn(state = listState, modifier = Modifier.fillMaxSize()) {
                items(logs) { line ->
                    Text(
                        line,
                        color = FbColors.Muted,
                        style = MaterialTheme.typography.bodySmall
                            .copy(fontFamily = FontFamily.Monospace, fontSize = 11.sp),
                    )
                }
            }
        }

        if (error != null) {
            Spacer(Modifier.height(14.dp))
            Text("Instalasi gagal: $error", color = FbColors.Danger,
                style = MaterialTheme.typography.bodyMedium)
            Spacer(Modifier.height(10.dp))
            FbButton(
                text = "Coba lagi",
                onClick = { attempt++ },
                modifier = Modifier.fillMaxWidth(),
            )
        } else {
            Spacer(Modifier.height(14.dp))
            Text(
                "Jangan tutup aplikasi selama instalasi. Butuh koneksi internet.",
                color = FbColors.Muted, style = MaterialTheme.typography.bodySmall,
            )
        }
    }
}

// ---------------------------------------------------------------- Splash login

@Composable
fun LoginSplashScreen(
    loginManager: LoginManager,
    onDone: () -> Unit,
) {
    val context = LocalContext.current
    val s = LocalStrings.current
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    var loginJob by remember { mutableStateOf<kotlinx.coroutines.Job?>(null) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(FbColors.Bg)
            .statusBarsPadding()
            .padding(horizontal = 24.dp, vertical = 20.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Spacer(Modifier.weight(1f))
        Image(
            painter = painterResource(R.drawable.logo),
            contentDescription = "Freebuff",
            modifier = Modifier.size(120.dp).clip(RoundedCornerShape(28.dp)).popIn(),
        )
        Spacer(Modifier.height(22.dp))
        Text("Masuk ke Freebuff", color = FbColors.Text,
            style = MaterialTheme.typography.titleLarge)
        Spacer(Modifier.height(8.dp))
        Text(
            "Login membuka browser untuk verifikasi akun Freebuff kamu, " +
                "lalu kembali ke aplikasi ini.",
            color = FbColors.Muted, style = MaterialTheme.typography.bodyMedium,
        )
        Spacer(Modifier.weight(1f))
        if (busy) {
            CircularProgressIndicator(color = FbColors.Accent)
            Spacer(Modifier.height(12.dp))
            Text("Menunggu login selesai di browser…", color = FbColors.Muted,
                style = MaterialTheme.typography.bodySmall)
            Spacer(Modifier.height(16.dp))
        }
        FbButton(
            text = if (busy) "Menunggu…" else s.login,
            enabled = !busy,
            onClick = {
                busy = true
                loginJob = scope.launch {
                    val ok = runCatching {
                        loginManager.startLogin { url -> openUrl(context, url) }
                    }.getOrDefault(false)
                    busy = false
                    if (ok || loginManager.isLoggedIn()) {
                        onDone()
                    } else {
                        toast(context, "Login belum selesai. Coba lagi atau lewati.")
                    }
                }
            },
            modifier = Modifier.fillMaxWidth(),
        )
        Spacer(Modifier.height(12.dp))
        FbGhostButton(
            text = s.skip,
            // Skip selalu bisa, termasuk saat login berjalan (dibatalkan).
            enabled = true,
            onClick = {
                loginJob?.cancel()
                onDone()
            },
            modifier = Modifier.fillMaxWidth(),
        )
        Spacer(Modifier.height(8.dp))
    }
}
