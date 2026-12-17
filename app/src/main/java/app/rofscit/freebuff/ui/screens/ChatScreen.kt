package app.rofscit.freebuff.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.StartOffset
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsDraggedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import app.rofscit.freebuff.R
import app.rofscit.freebuff.engine.ChatEvent
import app.rofscit.freebuff.engine.EngineService
import app.rofscit.freebuff.engine.FreebuffSession
import app.rofscit.freebuff.ui.GuestPaths
import app.rofscit.freebuff.ui.LocalStrings
import app.rofscit.freebuff.ui.components.FbChip
import app.rofscit.freebuff.ui.components.toast
import app.rofscit.freebuff.ui.motion.chevronRotate
import app.rofscit.freebuff.ui.motion.popIn
import app.rofscit.freebuff.ui.motion.pressScale
import app.rofscit.freebuff.ui.motion.staggerIn
import app.rofscit.freebuff.ui.theme.FbColors
import java.io.File

/**
 * Chat native rapih (bukan terminal mentah): transcript dari event bersih
 * engine, command palette "/", pemilih berkas "@", mode bash "!".
 * Nav bawah sembunyi; Enter = baris baru, kirim lewat tombol lingkaran.
 */
@Composable
fun ChatScreen(
    session: FreebuffSession,
    cwd: File,
    resumeId: String?,
    onBack: () -> Unit,
) {
    val context = LocalContext.current
    val s = LocalStrings.current
    val events by session.events.collectAsState()
    val uiState by session.uiState.collectAsState()
    val isBusy by session.isBusy.collectAsState()
    val currentPath by session.currentPath.collectAsState()
    val detectedModel by session.detectedModel.collectAsState()

    var input by remember { mutableStateOf(TextFieldValue("")) }
    var bashMode by remember { mutableStateOf(false) }
    var showPalette by remember { mutableStateOf(false) }
    var showFilePicker by remember { mutableStateOf(false) }
    // Sheet model: tampil lokal segera saat /model dipilih (jangan diam
    // menunggu TUI), atau saat engine menyatakan modelPickerVisible.
    // Sesudah user memilih/batal, tampilan dari engine ditekan sampai
    // engine menutup picker-nya, supaya sheet tidak muncul lagi sendiri.
    var modelSheetLocal by remember { mutableStateOf(false) }
    var modelSheetSuppressed by remember { mutableStateOf(false) }
    val focusRequester = remember { FocusRequester() }
    val listState = rememberLazyListState()

    LaunchedEffect(cwd.absolutePath, resumeId) {
        EngineService.start(context)
        session.start(cwd, resumeId)
    }
    DisposableEffect(Unit) {
        onDispose {
            if (!session.isRunning.value) EngineService.stop(context)
        }
    }
    BackHandler { onBack() }

    val busy = uiState.busy || isBusy
    // Header selalu path guest ("/sdcard/..."), tidak pernah path host
    // rootfs/storage mentah dari engine/cwd.
    val path = GuestPaths.toGuestDisplay(uiState.path)
        ?: GuestPaths.toGuestDisplay(currentPath)
        ?: GuestPaths.toGuestDisplay(cwd.absolutePath)
        ?: GuestPaths.DEFAULT_PROJECT_GUEST
    // Chip model: model asli dari uiState engine (fallback deteksi lokal).
    val model = uiState.model?.takeIf { it.isNotBlank() } ?: detectedModel
    val showModelSheet = modelSheetLocal ||
        (uiState.modelPickerVisible && !modelSheetSuppressed)
    LaunchedEffect(uiState.modelPickerVisible) {
        if (!uiState.modelPickerVisible) modelSheetSuppressed = false
    }
    val sessionInfo = uiState.sessionInfo?.takeIf { it.isNotBlank() }
    val adLine = uiState.adLine?.takeIf { it.isNotBlank() }

    // AdLine tidak pernah masuk transcript; iklan hanya strip bawah composer.
    val visibleEvents = remember(events) { events.filter { it !is ChatEvent.AdLine } }
    val hasConversation = visibleEvents.any {
        it is ChatEvent.UserMessage || it is ChatEvent.AssistantText
    }
    // Indikator busy hanya bila belum ada Think/Tool live di akhir transcript.
    val lastEvent = visibleEvents.lastOrNull()
    val showBusyIndicator = busy &&
        lastEvent !is ChatEvent.ThinkLog && lastEvent !is ChatEvent.ToolLog
    val totalItems = visibleEvents.size + if (showBusyIndicator) 1 else 0

    // --- Auto-collapse Think/Tool -------------------------------------
    // followedByAssistant[i] = sudah ada bubble asisten SESUDAH event i.
    // Think/Tool terbuka/live selama belum diikuti jawaban, lalu
    // OTOMATIS tertutup sekali saat bubble asisten berikutnya muncul.
    // Toggle manual dicatat bersama fase saat ditekan: override dari
    // fase live diabaikan begitu jawaban tiba (auto-collapse tetap
    // terjadi), override sesudah auto-collapse dihormati seterusnya
    // (user bisa membuka manual lagi dan tidak ditutup paksa lagi).
    val followedByAssistant = remember(visibleEvents) {
        val followed = BooleanArray(visibleEvents.size)
        var seenAssistant = false
        for (i in visibleEvents.indices.reversed()) {
            followed[i] = seenAssistant
            if (visibleEvents[i] is ChatEvent.AssistantText) seenAssistant = true
        }
        followed
    }
    val manualLogExpanded = remember { mutableStateMapOf<Int, LogOverride>() }
    // Durasi Think terukur lokal untuk label "Think · Xs" saat tertutup
    // (hanya bila judul dari engine belum memuat durasi sendiri).
    val thinkFirstSeenAt = remember { mutableMapOf<Int, Long>() }
    val thinkDurationSec = remember { mutableStateMapOf<Int, Int>() }
    var prevEventCount by remember { mutableIntStateOf(0) }
    LaunchedEffect(visibleEvents) {
        if (visibleEvents.size < prevEventCount) {
            // Transcript direset (chat baru): state per-index lama dibuang
            // supaya tidak menempel ke event baru di index yang sama.
            manualLogExpanded.clear()
            thinkFirstSeenAt.clear()
            thinkDurationSec.clear()
        }
        prevEventCount = visibleEvents.size
        val now = System.currentTimeMillis()
        visibleEvents.forEachIndexed { index, event ->
            if (event is ChatEvent.ThinkLog) {
                val firstSeen = thinkFirstSeenAt.getOrPut(index) { now }
                if (followedByAssistant.getOrElse(index) { false } &&
                    index !in thinkDurationSec
                ) {
                    thinkDurationSec[index] =
                        ((now - firstSeen) / 1000L).toInt().coerceAtLeast(0)
                }
            }
        }
    }

    fun isLogExpanded(index: Int): Boolean {
        val followed = followedByAssistant.getOrElse(index) { false }
        val override = manualLogExpanded[index]
        return if (override != null && override.wasFollowed == followed) {
            override.expanded
        } else {
            // Default: terbuka selama live, tertutup sesudah jawaban tiba.
            !followed
        }
    }

    fun toggleLog(index: Int) {
        manualLogExpanded[index] = LogOverride(
            expanded = !isLogExpanded(index),
            wasFollowed = followedByAssistant.getOrElse(index) { false },
        )
    }

    // Auto-scroll halus hanya bila user sedang di dekat bawah; kalau user
    // scroll ke atas membaca, posisi tidak dipaksa turun.
    var stickToBottom by remember { mutableStateOf(true) }
    val nearBottom by remember { derivedStateOf { isNearBottom(listState) } }
    val isDragged by listState.interactionSource.collectIsDraggedAsState()
    LaunchedEffect(isDragged, nearBottom) {
        if (isDragged) stickToBottom = nearBottom
    }
    val isScrolling = listState.isScrollInProgress
    LaunchedEffect(isScrolling) {
        if (!isScrolling) stickToBottom = isNearBottom(listState)
    }
    LaunchedEffect(visibleEvents.size, showBusyIndicator) {
        if (stickToBottom && totalItems > 0) {
            listState.animateScrollToItem(index = totalItems - 1, scrollOffset = 100_000)
        }
    }
    // Event terakhir yang masih tumbuh (teks streaming) ikut digeser.
    val lastGrowth = when (val last = visibleEvents.lastOrNull()) {
        is ChatEvent.AssistantText -> last.text.length
        is ChatEvent.ThinkLog -> last.body.length
        is ChatEvent.ToolLog -> last.detail.length
        else -> 0
    }
    LaunchedEffect(lastGrowth) {
        if (stickToBottom && totalItems > 0 && !listState.isScrollInProgress) {
            listState.scrollToItem(index = totalItems - 1, scrollOffset = 100_000)
        }
    }

    fun openModelPicker() {
        // Sheet tampil segera secara lokal; daftar model menyusul dari
        // engine lewat uiState.modelOptions (fallback manual di sheet).
        modelSheetSuppressed = false
        modelSheetLocal = true
        session.requestModelPicker()
    }

    fun closeModelSheet() {
        modelSheetLocal = false
        modelSheetSuppressed = true
    }

    fun pickCommand(command: FbCommand) {
        showPalette = false
        if (command.name == "/model") {
            if (input.text.trimStart().startsWith("/")) input = TextFieldValue("")
            openModelPicker()
        } else if (command.needsArg) {
            val text = command.name + " "
            input = TextFieldValue(text, selection = TextRange(text.length))
            focusRequester.requestFocus()
        } else {
            // Bersihkan composer hanya bila isinya memang ketikan command.
            if (input.text.trimStart().startsWith("/")) input = TextFieldValue("")
            stickToBottom = true
            session.sendCommand(command.name)
        }
    }

    fun sendCurrent() {
        val text = input.text.trim()
        if (text.isEmpty()) return
        stickToBottom = true
        when {
            bashMode -> session.send(if (text.startsWith("!")) text else "!$text")
            // /model ketikan manual: buka sheet native, jangan kirim buta.
            text == "/model" -> openModelPicker()
            text.startsWith("/model ") -> {
                val arg = text.removePrefix("/model ").trim()
                if (arg.isEmpty()) openModelPicker()
                else session.sendManualModel(arg)
            }
            // Slash command satu baris dikirim sebagai command, bukan pesan.
            text.startsWith("/") && !text.contains('\n') -> session.sendCommand(text)
            else -> session.send(text)
        }
        // Mode bash satu kali pakai: reset sesudah kirim.
        bashMode = false
        input = TextFieldValue("")
    }

    // Panel inline: mengetik "/" di awal composer (belum ada spasi).
    val inlineQuery = input.text.takeIf { it.startsWith("/") && !it.contains(' ') && !it.contains('\n') }
    val inlineCommands = remember(inlineQuery) {
        if (inlineQuery == null) emptyList() else filterCommands(inlineQuery.drop(1))
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(FbColors.Bg)
            .statusBarsPadding()
            .navigationBarsPadding()
            .imePadding(),
    ) {
        // Header: back, chip path real-time, tombol Chat Baru.
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconCircleButton(R.drawable.ic_back, "Kembali") { onBack() }
            Spacer(Modifier.width(8.dp))
            PathChip(path = path, modifier = Modifier.weight(1f))
            Spacer(Modifier.width(8.dp))
            val newChatInteraction = remember { MutableInteractionSource() }
            Row(
                modifier = Modifier
                    .pressScale(newChatInteraction)
                    .clip(RoundedCornerShape(999.dp))
                    .background(FbColors.Surface)
                    .border(1.dp, FbColors.Border.copy(alpha = 0.55f), RoundedCornerShape(999.dp))
                    .clickable(
                        interactionSource = newChatInteraction, indication = null,
                    ) {
                        session.newChat()
                        input = TextFieldValue("")
                        bashMode = false
                        stickToBottom = true
                    }
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(painterResource(R.drawable.ic_plus), contentDescription = null,
                    tint = FbColors.Accent, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(5.dp))
                Text(s.newChat, color = FbColors.Text,
                    style = MaterialTheme.typography.labelLarge, fontSize = 13.sp)
            }
        }

        // Satu baris chip rapi: model terdeteksi + info sesi (bila ada).
        if (model != null || sessionInfo != null) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
                    .padding(horizontal = 14.dp, vertical = 2.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (model != null) {
                    // Ketuk chip model = buka pemilih model (sama seperti /model).
                    val chipInteraction = remember { MutableInteractionSource() }
                    Box(
                        modifier = Modifier
                            .pressScale(chipInteraction)
                            .clip(RoundedCornerShape(999.dp))
                            .clickable(
                                interactionSource = chipInteraction,
                                indication = null,
                            ) { openModelPicker() }
                            .semantics { contentDescription = "Ganti model" },
                    ) {
                        FbChip(
                            text = model,
                            textColor = FbColors.Accent,
                            borderColor = FbColors.Accent.copy(alpha = 0.5f),
                        )
                    }
                }
                if (sessionInfo != null) {
                    FbChip(text = sessionInfo, textColor = FbColors.Muted)
                }
            }
        }

        if (!hasConversation) {
            EmptyChatState(
                suggestions = uiState.suggestions.ifEmpty { DefaultSuggestions },
                lastSystemLine = visibleEvents
                    .filterIsInstance<ChatEvent.SystemLine>().lastOrNull()?.text,
                showBusyIndicator = showBusyIndicator,
                modifier = Modifier.weight(1f).fillMaxWidth(),
                onSuggestion = { suggestion ->
                    stickToBottom = true
                    session.send(suggestion)
                },
            )
        } else {
            // Transcript
            LazyColumn(
                state = listState,
                modifier = Modifier.weight(1f).fillMaxWidth(),
                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 10.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                itemsIndexed(visibleEvents, key = { index, _ -> index }) { index, event ->
                    ChatEventItem(
                        event = event,
                        logExpanded = isLogExpanded(index),
                        logLive = busy &&
                            !followedByAssistant.getOrElse(index) { false },
                        thinkDurationSec = thinkDurationSec[index],
                        onToggleLog = { toggleLog(index) },
                    )
                }
                if (showBusyIndicator) {
                    item(key = "busy-indicator") { BusyIndicator() }
                }
            }
        }

        // Panel command inline terfilter di atas composer.
        AnimatedVisibility(
            visible = inlineCommands.isNotEmpty(),
            enter = fadeIn(tween(160)) + expandVertically(spring(dampingRatio = 0.85f, stiffness = 380f)),
            exit = fadeOut(tween(120)) + shrinkVertically(spring(dampingRatio = 0.9f, stiffness = 420f)),
        ) {
            InlineCommandPanel(
                commands = inlineCommands,
                onPick = ::pickCommand,
                modifier = Modifier.padding(horizontal = 12.dp).padding(bottom = 8.dp),
            )
        }

        // Composer: kartu membulat, toolbar / @ ! di bawah teks.
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 8.dp)
                .clip(RoundedCornerShape(22.dp))
                .background(FbColors.Surface)
                .border(
                    1.dp,
                    if (bashMode) FbColors.Accent.copy(alpha = 0.65f)
                    else FbColors.Border.copy(alpha = 0.5f),
                    RoundedCornerShape(22.dp),
                ),
        ) {
            TextField(
                value = input,
                onValueChange = { input = it },
                placeholder = {
                    Text(
                        if (bashMode) "Perintah bash…" else s.messageHint,
                        color = FbColors.Muted,
                    )
                },
                modifier = Modifier.fillMaxWidth().focusRequester(focusRequester),
                maxLines = 6,
                colors = TextFieldDefaults.colors(
                    focusedContainerColor = Color.Transparent,
                    unfocusedContainerColor = Color.Transparent,
                    disabledContainerColor = Color.Transparent,
                    focusedIndicatorColor = Color.Transparent,
                    unfocusedIndicatorColor = Color.Transparent,
                    cursorColor = FbColors.Accent,
                    focusedTextColor = FbColors.Text,
                    unfocusedTextColor = FbColors.Text,
                ),
            )
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 8.dp, end = 8.dp, bottom = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                GlyphButton(label = "/", desc = "Command", accentText = true) {
                    showPalette = true
                }
                GlyphButton(label = "@", desc = "Sebut berkas") {
                    showFilePicker = true
                }
                GlyphButton(
                    label = "!",
                    desc = "Mode bash",
                    active = bashMode,
                ) { bashMode = !bashMode }
                Spacer(Modifier.weight(1f))
                if (busy) {
                    // Interrupt kecil hanya saat busy; kirim tetap tampil.
                    val stopInteraction = remember { MutableInteractionSource() }
                    Box(
                        modifier = Modifier
                            .size(38.dp)
                            .pressScale(stopInteraction)
                            .clip(CircleShape)
                            .background(FbColors.SurfaceRaised)
                            .border(
                                1.dp,
                                FbColors.Danger.copy(alpha = 0.6f),
                                CircleShape,
                            )
                            .clickable(
                                interactionSource = stopInteraction, indication = null,
                            ) { session.interrupt() }
                            .semantics { contentDescription = "Berhenti" },
                        contentAlignment = Alignment.Center,
                    ) {
                        Box(
                            Modifier.size(12.dp).clip(RoundedCornerShape(3.dp))
                                .background(FbColors.Danger),
                        )
                    }
                }
                val sendInteraction = remember { MutableInteractionSource() }
                val canSend = input.text.isNotBlank()
                Box(
                    modifier = Modifier
                        .size(42.dp)
                        .pressScale(sendInteraction)
                        .clip(CircleShape)
                        .background(
                            if (canSend) FbColors.Accent
                            else FbColors.Border.copy(alpha = 0.4f),
                        )
                        .clickable(
                            interactionSource = sendInteraction, indication = null,
                            enabled = canSend,
                        ) { sendCurrent() },
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        painterResource(R.drawable.ic_send),
                        contentDescription = "Kirim",
                        tint = if (canSend) FbColors.OnAccent else FbColors.Muted,
                        modifier = Modifier.size(20.dp),
                    )
                }
            }
        }

        // Strip AD ramping satu baris di bawah composer (hanya uiState.adLine).
        if (adLine != null) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(FbColors.Surface)
                    .padding(horizontal = 14.dp, vertical = 5.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.Center,
            ) {
                Text(
                    "AD",
                    color = FbColors.AccentDim,
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.Bold,
                )
                Spacer(Modifier.width(7.dp))
                Text(
                    adLine,
                    color = FbColors.Muted,
                    style = MaterialTheme.typography.labelSmall,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }

    if (showPalette) {
        CommandPaletteSheet(
            onDismiss = { showPalette = false },
            onPick = ::pickCommand,
        )
    }
    if (showFilePicker) {
        FilePickerSheet(
            cwd = cwd,
            onDismiss = { showFilePicker = false },
            onPick = { entry ->
                showFilePicker = false
                val insert = "@" + entry.relPath + (if (entry.isDir) "/" else "") + " "
                val start = minOf(input.selection.start, input.selection.end)
                val end = maxOf(input.selection.start, input.selection.end)
                input = TextFieldValue(
                    text = input.text.replaceRange(start, end, insert),
                    selection = TextRange(start + insert.length),
                )
                focusRequester.requestFocus()
            },
        )
    }
    if (showModelSheet) {
        ModelPickerSheet(
            options = uiState.modelOptions,
            currentModel = model,
            onSelect = { index, name ->
                closeModelSheet()
                session.selectModel(index, name)
            },
            onManual = { name ->
                closeModelSheet()
                session.sendManualModel(name)
            },
            onDismiss = {
                closeModelSheet()
                session.dismissModelPicker()
            },
        )
    }
    // Prompt izin: wajib tombol eksplisit, dengan jalan keluar
    // darurat "Tutup dialog" yang hanya menyembunyikan dialog
    // secara lokal (tanpa keystroke) sampai prompt berubah.
    var dismissedPermissionHash by remember { mutableStateOf<Int?>(null) }
    LaunchedEffect(uiState.permission) {
        if (uiState.permission == null) dismissedPermissionHash = null
    }
    uiState.permission?.let { permission ->
        val permissionHash =
            (permission.title + "\u0000" + permission.detail).hashCode()
        if (permissionHash != dismissedPermissionHash) {
            PermissionDialog(
                permission = permission,
                onApprove = { session.respondPermission(true) },
                onReject = { session.respondPermission(false) },
                onDismissLocal = { dismissedPermissionHash = permissionHash },
            )
        }
    }
}

private val DefaultSuggestions = listOf(
    "Explain this codebase",
    "Find opportunities to refactor",
    "Improve my test coverage",
)

/** Dekat bawah = item terakhir (atau sebelumnya) terlihat & dasarnya dekat. */
private fun isNearBottom(state: LazyListState): Boolean {
    val info = state.layoutInfo
    val total = info.totalItemsCount
    if (total == 0) return true
    val lastVisible = info.visibleItemsInfo.lastOrNull() ?: return true
    if (lastVisible.index < total - 2) return false
    if (lastVisible.index < total - 1) return true
    val bottomGap = (lastVisible.offset + lastVisible.size) - info.viewportEndOffset
    return bottomGap <= 320
}

/** Chip path header dengan ellipsis (path panjang tidak mendorong tombol). */
@Composable
private fun PathChip(path: String, modifier: Modifier = Modifier) {
    Row(
        modifier = modifier
            .clip(RoundedCornerShape(999.dp))
            .background(FbColors.Surface)
            .border(1.dp, FbColors.Border.copy(alpha = 0.55f), RoundedCornerShape(999.dp))
            .padding(horizontal = 10.dp, vertical = 5.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            painterResource(R.drawable.ic_folder),
            contentDescription = null,
            tint = FbColors.Text,
            modifier = Modifier.size(14.dp),
        )
        Spacer(Modifier.width(5.dp))
        Text(
            path,
            color = FbColors.Text,
            style = MaterialTheme.typography.labelSmall,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/** Empty state: logo, judul singkat, chip saran yang langsung terkirim. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun EmptyChatState(
    suggestions: List<String>,
    lastSystemLine: String?,
    showBusyIndicator: Boolean,
    modifier: Modifier = Modifier,
    onSuggestion: (String) -> Unit,
) {
    Box(modifier = modifier, contentAlignment = Alignment.Center) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 26.dp, vertical = 20.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Image(
                painter = painterResource(R.drawable.logo),
                contentDescription = "Freebuff",
                modifier = Modifier
                    .size(88.dp)
                    .popIn()
                    .clip(RoundedCornerShape(24.dp)),
            )
            Spacer(Modifier.height(18.dp))
            Text(
                "Mau bangun apa hari ini?",
                color = FbColors.Text,
                style = MaterialTheme.typography.titleLarge,
                textAlign = TextAlign.Center,
                modifier = Modifier.staggerIn(0),
            )
            Spacer(Modifier.height(7.dp))
            Text(
                "Tulis pesan, ketuk saran di bawah, atau tekan / untuk command.",
                color = FbColors.Muted,
                style = MaterialTheme.typography.bodyMedium,
                textAlign = TextAlign.Center,
                modifier = Modifier.staggerIn(1),
            )
            Spacer(Modifier.height(20.dp))
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(
                    8.dp, Alignment.CenterHorizontally,
                ),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                suggestions.forEachIndexed { index, suggestion ->
                    val interaction = remember { MutableInteractionSource() }
                    Text(
                        suggestion,
                        color = FbColors.Text,
                        style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier
                            .staggerIn(index + 2)
                            .pressScale(interaction)
                            .clip(RoundedCornerShape(999.dp))
                            .background(FbColors.Surface)
                            .border(
                                1.dp,
                                FbColors.Border.copy(alpha = 0.55f),
                                RoundedCornerShape(999.dp),
                            )
                            .clickable(
                                interactionSource = interaction, indication = null,
                            ) { onSuggestion(suggestion) }
                            .padding(horizontal = 14.dp, vertical = 9.dp),
                    )
                }
            }
            if (showBusyIndicator) {
                Spacer(Modifier.height(22.dp))
                BusyIndicator()
            }
            if (!lastSystemLine.isNullOrBlank()) {
                Spacer(Modifier.height(18.dp))
                Text(
                    lastSystemLine,
                    color = FbColors.Muted,
                    style = MaterialTheme.typography.bodySmall,
                    textAlign = TextAlign.Center,
                )
            }
        }
    }
}

/** Indikator busy: tiga titik berdenyut + label. */
@Composable
private fun BusyIndicator() {
    val transition = rememberInfiniteTransition(label = "busyDots")
    Row(
        modifier = Modifier.padding(start = 2.dp, top = 2.dp, bottom = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        repeat(3) { index ->
            val alpha by transition.animateFloat(
                initialValue = 0.25f,
                targetValue = 1f,
                animationSpec = infiniteRepeatable(
                    animation = tween(durationMillis = 420),
                    repeatMode = RepeatMode.Reverse,
                    initialStartOffset = StartOffset(index * 150),
                ),
                label = "busyDot$index",
            )
            Box(
                modifier = Modifier
                    .size(7.dp)
                    .graphicsLayer { this.alpha = alpha }
                    .clip(CircleShape)
                    .background(FbColors.Accent),
            )
            Spacer(Modifier.width(5.dp))
        }
        Spacer(Modifier.width(4.dp))
        Text(
            "Freebuff bekerja…",
            color = FbColors.Muted,
            style = MaterialTheme.typography.bodySmall,
        )
    }
}

/** Tombol glyph kotak membulat di toolbar composer: / @ ! */
@Composable
private fun GlyphButton(
    label: String,
    desc: String,
    active: Boolean = false,
    accentText: Boolean = false,
    onClick: () -> Unit,
) {
    val interaction = remember { MutableInteractionSource() }
    Box(
        modifier = Modifier
            .size(38.dp)
            .pressScale(interaction)
            .clip(RoundedCornerShape(11.dp))
            .background(if (active) FbColors.Accent else FbColors.SurfaceRaised)
            .border(
                1.dp,
                if (active) FbColors.Accent else FbColors.Border.copy(alpha = 0.45f),
                RoundedCornerShape(11.dp),
            )
            .clickable(
                interactionSource = interaction, indication = null, onClick = onClick,
            )
            .semantics { contentDescription = desc },
        contentAlignment = Alignment.Center,
    ) {
        Text(
            label,
            color = when {
                active -> FbColors.OnAccent
                accentText -> FbColors.Accent
                else -> FbColors.Text
            },
            fontFamily = FontFamily.Monospace,
            fontWeight = FontWeight.Bold,
            fontSize = 17.sp,
        )
    }
}

@Composable
private fun IconCircleButton(iconRes: Int, desc: String, onClick: () -> Unit) {
    val interaction = remember { MutableInteractionSource() }
    Box(
        modifier = Modifier
            .size(40.dp)
            .pressScale(interaction)
            .clip(CircleShape)
            .background(FbColors.Surface)
            .clickable(interactionSource = interaction, indication = null, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(painterResource(iconRes), contentDescription = desc,
            tint = FbColors.Text, modifier = Modifier.size(20.dp))
    }
}

/** Override toggle manual Think/Tool + fase saat toggle ditekan. */
private data class LogOverride(val expanded: Boolean, val wasFollowed: Boolean)

@Composable
private fun ChatEventItem(
    event: ChatEvent,
    logExpanded: Boolean = true,
    logLive: Boolean = false,
    thinkDurationSec: Int? = null,
    onToggleLog: () -> Unit = {},
) {
    when (event) {
        is ChatEvent.UserMessage -> {
            // Bubble user di KANAN.
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                Box(
                    modifier = Modifier
                        .widthIn(max = 300.dp)
                        .popIn()
                        .clip(
                            RoundedCornerShape(
                                topStart = 18.dp, topEnd = 18.dp,
                                bottomStart = 18.dp, bottomEnd = 4.dp,
                            ),
                        )
                        .background(FbColors.Accent)
                        .padding(horizontal = 14.dp, vertical = 10.dp),
                ) {
                    SelectionContainer {
                        Text(event.text, color = FbColors.OnAccent,
                            style = MaterialTheme.typography.bodyLarge)
                    }
                }
            }
        }
        is ChatEvent.AssistantText -> AssistantBubble(event.text)
        is ChatEvent.ThinkLog -> CollapsibleLog(
            title = event.title,
            body = event.body,
            exitCode = null,
            isThink = true,
            expanded = logExpanded,
            isLive = logLive,
            durationSec = thinkDurationSec,
            onToggle = onToggleLog,
        )
        is ChatEvent.ToolLog -> CollapsibleLog(
            title = event.name,
            body = event.detail,
            exitCode = event.exitCode,
            isThink = false,
            expanded = logExpanded,
            isLive = logLive,
            durationSec = null,
            onToggle = onToggleLog,
        )
        is ChatEvent.ReviewBlock -> ReviewBlockItem(event.title, event.code)
        // AdLine tidak dirender di transcript (hanya strip bawah composer).
        is ChatEvent.AdLine -> Unit
        is ChatEvent.SystemLine -> {
            Text(
                event.text,
                color = FbColors.Muted,
                style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.fillMaxWidth().padding(horizontal = 2.dp),
            )
        }
    }
}

/**
 * Bubble asisten di KIRI: surface dengan radius asimetris (sudut kiri
 * atas kecil, cermin bubble user), logo kecil di samping, dan ikon
 * copy kecil di bawah bubble.
 */
@Composable
private fun AssistantBubble(text: String) {
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.Start,
    ) {
        Image(
            painter = painterResource(R.drawable.logo),
            contentDescription = null,
            modifier = Modifier
                .padding(top = 2.dp)
                .size(26.dp)
                .clip(RoundedCornerShape(8.dp)),
        )
        Spacer(Modifier.width(8.dp))
        Column(modifier = Modifier.widthIn(max = 312.dp)) {
            Box(
                modifier = Modifier
                    .popIn()
                    .clip(
                        RoundedCornerShape(
                            topStart = 4.dp, topEnd = 18.dp,
                            bottomStart = 18.dp, bottomEnd = 18.dp,
                        ),
                    )
                    .background(FbColors.Surface)
                    .border(
                        1.dp,
                        FbColors.Border.copy(alpha = 0.4f),
                        RoundedCornerShape(
                            topStart = 4.dp, topEnd = 18.dp,
                            bottomStart = 18.dp, bottomEnd = 18.dp,
                        ),
                    )
                    .padding(horizontal = 14.dp, vertical = 10.dp),
            ) {
                SelectionContainer {
                    Text(
                        text,
                        color = FbColors.Text,
                        style = MaterialTheme.typography.bodyLarge,
                    )
                }
            }
            if (text.isNotBlank()) {
                val copyInteraction = remember { MutableInteractionSource() }
                Row(
                    modifier = Modifier
                        .padding(top = 3.dp)
                        .pressScale(copyInteraction)
                        .clip(RoundedCornerShape(8.dp))
                        .clickable(
                            interactionSource = copyInteraction,
                            indication = null,
                        ) {
                            clipboard.setText(AnnotatedString(text))
                            toast(context, "Disalin")
                        }
                        .semantics { contentDescription = "Salin jawaban" }
                        .padding(horizontal = 6.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(
                        painterResource(R.drawable.ic_copy),
                        contentDescription = null,
                        tint = FbColors.Muted,
                        modifier = Modifier.size(14.dp),
                    )
                    Spacer(Modifier.width(4.dp))
                    Text(
                        "Salin",
                        color = FbColors.Muted,
                        style = MaterialTheme.typography.labelSmall,
                    )
                }
            }
        }
    }
}

/**
 * Judul baris Think/Tool. Saat tertutup Think menjadi "Think · Xs"
 * (durasi dari judul engine bila ada, selain itu durasi terukur lokal);
 * saat live judul engine ditampilkan apa adanya.
 */
private fun logDisplayTitle(
    title: String,
    isThink: Boolean,
    expanded: Boolean,
    durationSec: Int?,
): String {
    val clean = title.trim()
    if (expanded) {
        return clean.ifBlank { if (isThink) "Thinking…" else "Tool" }
    }
    if (clean.isBlank()) {
        return if (isThink && durationSec != null && durationSec > 0) {
            "Think · ${durationSec}s"
        } else if (isThink) {
            "Think"
        } else {
            "Tool"
        }
    }
    val hasOwnDuration = clean.contains('·') ||
        Regex("""\d+\s*(s|detik|m)\b""").containsMatchIn(clean)
    if (hasOwnDuration || !isThink) {
        return clean.removeSuffix("…").removeSuffix("...").trim()
    }
    val base = if (
        clean.startsWith("Think", ignoreCase = true) ||
        clean.startsWith("Berpikir", ignoreCase = true)
    ) {
        "Think"
    } else {
        clean.removeSuffix("…").removeSuffix("...").trim()
    }
    return if (durationSec != null && durationSec > 0) {
        "$base · ${durationSec}s"
    } else {
        base
    }
}

/**
 * Baris log collapsible terkontrol: judul + chevron, isi monospace,
 * pill exit code. State expanded dimiliki pemanggil (auto-collapse
 * saat jawaban asisten berikutnya muncul; toggle manual dihormati).
 */
@Composable
private fun CollapsibleLog(
    title: String,
    body: String,
    exitCode: Int?,
    isThink: Boolean,
    expanded: Boolean,
    isLive: Boolean,
    durationSec: Int?,
    onToggle: () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(FbColors.Surface)
            .border(1.dp, FbColors.Border.copy(alpha = 0.35f), RoundedCornerShape(12.dp))
            .animateContentSize(spring(dampingRatio = 0.8f, stiffness = 340f)),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth()
                .clickable { onToggle() }
                .padding(horizontal = 12.dp, vertical = 9.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (isLive && expanded) {
                Box(
                    modifier = Modifier
                        .size(7.dp)
                        .clip(CircleShape)
                        .background(FbColors.Accent),
                )
                Spacer(Modifier.width(8.dp))
            }
            Text(
                logDisplayTitle(title, isThink, expanded, durationSec),
                color = if (isLive && expanded) FbColors.Accent else FbColors.Muted,
                style = MaterialTheme.typography.bodySmall.copy(
                    fontFamily = FontFamily.Monospace, fontWeight = FontWeight.SemiBold,
                ),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            if (exitCode != null) {
                val ok = exitCode == 0
                FbChip(
                    text = "exit $exitCode",
                    textColor = if (ok) FbColors.Accent else FbColors.Danger,
                    borderColor = (if (ok) FbColors.Accent else FbColors.Danger)
                        .copy(alpha = 0.55f),
                    padding = PaddingValues(horizontal = 8.dp, vertical = 3.dp),
                )
                Spacer(Modifier.width(8.dp))
            }
            Icon(
                painterResource(R.drawable.ic_chevron),
                contentDescription = if (expanded) "Tutup" else "Buka",
                tint = FbColors.Muted,
                modifier = Modifier.size(17.dp)
                    .chevronRotate(expanded),
            )
        }
        if (expanded) {
            SelectionContainer {
                Text(
                    body.ifBlank {
                        if (isThink) "Berpikir…" else "Menjalankan…"
                    },
                    color = FbColors.Muted,
                    style = MaterialTheme.typography.bodySmall.copy(
                        fontFamily = FontFamily.Monospace, fontSize = 11.sp, lineHeight = 15.sp,
                    ),
                    modifier = Modifier.fillMaxWidth()
                        .padding(start = 12.dp, end = 12.dp, bottom = 10.dp),
                )
            }
        }
    }
}

/** Blok review kode: collapsible + salin + expand fullscreen. */
@Composable
private fun ReviewBlockItem(title: String, code: String) {
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current
    var expanded by remember { mutableStateOf(true) }
    var fullscreen by remember { mutableStateOf(false) }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(FbColors.Surface)
            .border(1.dp, FbColors.Border.copy(alpha = 0.45f), RoundedCornerShape(14.dp))
            .animateContentSize(spring(dampingRatio = 0.8f, stiffness = 340f)),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(start = 12.dp, end = 6.dp, top = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Row(
                modifier = Modifier.weight(1f)
                    .clip(RoundedCornerShape(8.dp))
                    .clickable { expanded = !expanded }
                    .padding(vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(painterResource(R.drawable.ic_editor), contentDescription = null,
                    tint = FbColors.Accent, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(7.dp))
                Text(
                    title,
                    color = FbColors.Text,
                    style = MaterialTheme.typography.bodySmall.copy(
                        fontFamily = FontFamily.Monospace, fontWeight = FontWeight.SemiBold,
                    ),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                Icon(
                    painterResource(R.drawable.ic_chevron),
                    contentDescription = if (expanded) "Tutup" else "Buka",
                    tint = FbColors.Muted,
                    modifier = Modifier.size(17.dp)
                        .chevronRotate(expanded),
                )
            }
            IconCircleButton(R.drawable.ic_copy, "Salin kode") {
                clipboard.setText(AnnotatedString(code))
                toast(context, "Kode disalin")
            }
            IconCircleButton(R.drawable.ic_expand, "Layar penuh") { fullscreen = true }
        }
        if (expanded) {
            Box(
                modifier = Modifier.fillMaxWidth()
                    .padding(start = 12.dp, end = 12.dp, bottom = 12.dp)
                    .horizontalScroll(rememberScrollState()),
            ) {
                SelectionContainer {
                    Text(
                        code,
                        color = FbColors.Text,
                        style = MaterialTheme.typography.bodySmall.copy(
                            fontFamily = FontFamily.Monospace, fontSize = 12.sp,
                            lineHeight = 16.sp,
                        ),
                    )
                }
            }
        }
    }

    if (fullscreen) {
        Dialog(
            onDismissRequest = { fullscreen = false },
            properties = DialogProperties(usePlatformDefaultWidth = false),
        ) {
            Surface(
                modifier = Modifier.fillMaxSize().padding(12.dp),
                shape = RoundedCornerShape(18.dp),
                color = FbColors.Surface,
            ) {
                Column(modifier = Modifier.fillMaxSize().padding(14.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            title,
                            color = FbColors.Text,
                            style = MaterialTheme.typography.titleMedium.copy(
                                fontFamily = FontFamily.Monospace,
                            ),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                        IconCircleButton(R.drawable.ic_copy, "Salin kode") {
                            clipboard.setText(AnnotatedString(code))
                            toast(context, "Kode disalin")
                        }
                        IconCircleButton(R.drawable.ic_close, "Tutup") { fullscreen = false }
                    }
                    Spacer(Modifier.height(10.dp))
                    Box(
                        modifier = Modifier.weight(1f).fillMaxWidth()
                            .verticalScroll(rememberScrollState())
                            .horizontalScroll(rememberScrollState()),
                    ) {
                        SelectionContainer {
                            Text(
                                code,
                                color = FbColors.Text,
                                style = MaterialTheme.typography.bodySmall.copy(
                                    fontFamily = FontFamily.Monospace, fontSize = 13.sp,
                                    lineHeight = 18.sp,
                                ),
                            )
                        }
                    }
                }
            }
        }
    }
}
