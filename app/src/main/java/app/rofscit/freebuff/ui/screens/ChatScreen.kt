package app.rofscit.freebuff.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import app.rofscit.freebuff.R
import app.rofscit.freebuff.engine.ChatEvent
import app.rofscit.freebuff.engine.EngineService
import app.rofscit.freebuff.engine.FreebuffSession
import app.rofscit.freebuff.ui.LocalStrings
import app.rofscit.freebuff.ui.components.FbChip
import app.rofscit.freebuff.ui.components.toast
import app.rofscit.freebuff.ui.motion.chevronRotate
import app.rofscit.freebuff.ui.motion.popIn
import app.rofscit.freebuff.ui.motion.pressScale
import app.rofscit.freebuff.ui.theme.FbColors
import java.io.File

/**
 * Chat fullscreen (nav bawah sembunyi). Tanpa bar Ctrl/extra-keys,
 * Enter = baris baru, kirim lewat tombol lingkaran hijau.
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
    val isRunning by session.isRunning.collectAsState()
    val isBusy by session.isBusy.collectAsState()
    val currentPath by session.currentPath.collectAsState()
    val detectedModel by session.detectedModel.collectAsState()

    var input by remember { mutableStateOf("") }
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

    // Auto-scroll halus ke bawah saat event baru.
    LaunchedEffect(events.size) {
        if (events.isNotEmpty()) {
            listState.animateScrollToItem(
                index = events.lastIndex,
                scrollOffset = 100_000,
            )
        }
    }

    val lastAd = events.filterIsInstance<ChatEvent.AdLine>().lastOrNull()?.text

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(FbColors.Bg)
            .statusBarsPadding()
            .navigationBarsPadding()
            .imePadding(),
    ) {
        // Header: back, chip path real-time, chip model, New Chat.
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconCircleButton(R.drawable.ic_back, "Kembali") { onBack() }
            Spacer(Modifier.width(8.dp))
            Row(
                modifier = Modifier.weight(1f).horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                FbChip(
                    text = currentPath.ifBlank { cwd.absolutePath },
                    iconRes = R.drawable.ic_folder,
                    textColor = FbColors.Text,
                )
                // Chip model hanya bila model benar-benar terdeteksi.
                detectedModel?.let { model ->
                    FbChip(
                        text = model,
                        textColor = FbColors.Accent,
                        borderColor = FbColors.Accent.copy(alpha = 0.5f),
                    )
                }
            }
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
                        input = ""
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

        // Pesan
        LazyColumn(
            state = listState,
            modifier = Modifier.weight(1f).fillMaxWidth(),
            contentPadding = PaddingValues(horizontal = 14.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            itemsIndexed(events.filter { it !is ChatEvent.AdLine }, key = { index, _ -> index }) { _, event ->
                ChatEventItem(event)
            }
            if (isBusy) {
                item(key = "running-indicator") {
                    Text(
                        "Freebuff sedang bekerja…",
                        color = FbColors.Muted,
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.padding(start = 2.dp),
                    )
                }
            }
        }

        // Composer
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.Bottom,
        ) {
            TextField(
                value = input,
                onValueChange = { input = it },
                placeholder = {
                    Text(s.messageHint, color = FbColors.Muted)
                },
                modifier = Modifier
                    .weight(1f)
                    .clip(RoundedCornerShape(22.dp))
                    .border(1.dp, FbColors.Border.copy(alpha = 0.5f), RoundedCornerShape(22.dp)),
                maxLines = 6,
                colors = TextFieldDefaults.colors(
                    focusedContainerColor = FbColors.Surface,
                    unfocusedContainerColor = FbColors.Surface,
                    disabledContainerColor = FbColors.Surface,
                    focusedIndicatorColor = Color.Transparent,
                    unfocusedIndicatorColor = Color.Transparent,
                    cursorColor = FbColors.Accent,
                    focusedTextColor = FbColors.Text,
                    unfocusedTextColor = FbColors.Text,
                ),
            )
            Spacer(Modifier.width(10.dp))
            if (isBusy) {
                // Tombol interrupt kecil saat agent menjawab; kirim tetap tampil.
                val stopInteraction = remember { MutableInteractionSource() }
                Box(
                    modifier = Modifier
                        .size(42.dp)
                        .pressScale(stopInteraction)
                        .clip(CircleShape)
                        .background(FbColors.Danger)
                        .clickable(
                            interactionSource = stopInteraction, indication = null,
                        ) { session.interrupt() },
                    contentAlignment = Alignment.Center,
                ) {
                    Box(
                        Modifier.size(14.dp).clip(RoundedCornerShape(3.dp))
                            .background(FbColors.Bg),
                    )
                }
                Spacer(Modifier.width(8.dp))
            }
            run {
                val sendInteraction = remember { MutableInteractionSource() }
                val canSend = input.isNotBlank()
                Box(
                    modifier = Modifier
                        .size(50.dp)
                        .pressScale(sendInteraction)
                        .clip(CircleShape)
                        .background(
                            if (canSend) FbColors.Accent
                            else FbColors.Border.copy(alpha = 0.4f),
                        )
                        .clickable(
                            interactionSource = sendInteraction, indication = null,
                            enabled = canSend,
                        ) {
                            session.send(input.trim())
                            input = ""
                        },
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        painterResource(R.drawable.ic_send),
                        contentDescription = "Kirim",
                        tint = if (canSend) FbColors.OnAccent else FbColors.Muted,
                        modifier = Modifier.size(22.dp),
                    )
                }
            }
        }

        // Strip AD ramping di paling bawah (hanya bila Freebuff menampilkan iklan).
        if (lastAd != null) Box(
            modifier = Modifier
                .fillMaxWidth()
                .background(FbColors.Surface)
                .padding(horizontal = 14.dp, vertical = 5.dp),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                lastAd.orEmpty(),
                color = FbColors.Muted,
                style = MaterialTheme.typography.labelSmall,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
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

@Composable
private fun ChatEventItem(event: ChatEvent) {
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
        is ChatEvent.AssistantText -> {
            // Teks asisten kiri, polos tanpa bubble.
            SelectionContainer {
                Text(
                    event.text,
                    color = FbColors.Text,
                    style = MaterialTheme.typography.bodyLarge,
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 2.dp),
                )
            }
        }
        is ChatEvent.ThinkLog -> CollapsibleLog(
            title = event.title,
            body = event.body,
            exitCode = null,
        )
        is ChatEvent.ToolLog -> CollapsibleLog(
            title = event.name,
            body = event.detail,
            exitCode = event.exitCode,
        )
        is ChatEvent.ReviewBlock -> ReviewBlockItem(event.title, event.code)
        is ChatEvent.AdLine -> {
            Box(
                modifier = Modifier.fillMaxWidth()
                    .clip(RoundedCornerShape(8.dp))
                    .background(FbColors.Surface)
                    .padding(horizontal = 10.dp, vertical = 4.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(event.text, color = FbColors.Muted,
                    style = MaterialTheme.typography.labelSmall,
                    maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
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

/** Baris log collapsible: judul + chevron, isi monospace, pill exit code. */
@Composable
private fun CollapsibleLog(title: String, body: String, exitCode: Int?) {
    var expanded by remember { mutableStateOf(false) }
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
                .clickable { expanded = !expanded }
                .padding(horizontal = 12.dp, vertical = 9.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                title,
                color = FbColors.Muted,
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
        if (expanded && body.isNotBlank()) {
            SelectionContainer {
                Text(
                    body,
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
