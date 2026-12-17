package app.rofscit.freebuff.ui

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import app.rofscit.freebuff.R
import app.rofscit.freebuff.engine.EnginePaths
import app.rofscit.freebuff.engine.FreebuffSession
import app.rofscit.freebuff.engine.LoginManager
import app.rofscit.freebuff.engine.PackageTier
import app.rofscit.freebuff.engine.SessionHistory
import app.rofscit.freebuff.ui.motion.PillSpring
import app.rofscit.freebuff.ui.motion.pressScale
import app.rofscit.freebuff.ui.motion.screenTransition
import app.rofscit.freebuff.ui.screens.ChatScreen
import app.rofscit.freebuff.ui.screens.EditorScreen
import app.rofscit.freebuff.ui.screens.FilesScreen
import app.rofscit.freebuff.ui.screens.HomeScreen
import app.rofscit.freebuff.ui.screens.InstallScreen
import app.rofscit.freebuff.ui.screens.LoginSplashScreen
import app.rofscit.freebuff.ui.screens.PackageScreen
import app.rofscit.freebuff.ui.screens.PermissionScreen
import app.rofscit.freebuff.ui.screens.ProfileScreen
import app.rofscit.freebuff.ui.screens.SplashScreen
import app.rofscit.freebuff.ui.theme.FbColors
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob

private enum class Screen {
    SPLASH, PERMISSIONS, PACKAGE, INSTALL, LOGIN_SPLASH, MAIN, CHAT, EDITOR,
}

@Composable
fun App() {
    val context = LocalContext.current
    val appContext = context.applicationContext

    // Objek engine dibuat sekali, dipakai semua layar.
    val paths = remember { EnginePaths(appContext) }
    val engineScope = remember { CoroutineScope(SupervisorJob() + Dispatchers.Main) }
    val session = remember { FreebuffSession(appContext, paths, engineScope) }
    val loginManager = remember { LoginManager(appContext, paths, engineScope) }
    val history = remember { SessionHistory(paths) }

    var screen by remember { mutableStateOf(Screen.SPLASH) }
    var tab by remember { mutableIntStateOf(0) }
    var tier by remember { mutableStateOf(PackageTier.RECOMMENDED) }
    var chatCwd by remember { mutableStateOf<File?>(null) }
    var chatResumeId by remember { mutableStateOf<String?>(null) }
    var editorFile by remember { mutableStateOf<File?>(null) }
    var lang by remember { mutableStateOf(Prefs.lang(context)) }

    CompositionLocalProvider(LocalStrings provides stringsFor(lang)) {
        Box(
            modifier = Modifier.fillMaxSize().background(FbColors.Bg),
        ) {
            AnimatedContent(
                targetState = screen,
                transitionSpec = {
                    screenTransition(
                        if (targetState.ordinal >= initialState.ordinal) 1 else -1,
                    )
                },
                label = "screen",
            ) { current ->
                when (current) {
                    Screen.SPLASH -> SplashScreen(
                        onFinished = {
                            screen = if (Prefs.onboardingDone(context) && paths.isInstalled()) {
                                Screen.MAIN
                            } else {
                                Screen.PERMISSIONS
                            }
                        },
                    )
                    Screen.PERMISSIONS -> PermissionScreen(
                        onNext = { screen = Screen.PACKAGE },
                    )
                    Screen.PACKAGE -> PackageScreen(
                        onPick = { picked ->
                            tier = picked
                            screen = Screen.INSTALL
                        },
                    )
                    Screen.INSTALL -> InstallScreen(
                        tier = tier,
                        paths = paths,
                        onDone = {
                            Prefs.setOnboardingDone(context, tier.name)
                            screen = Screen.LOGIN_SPLASH
                        },
                    )
                    Screen.LOGIN_SPLASH -> LoginSplashScreen(
                        loginManager = loginManager,
                        onDone = { screen = Screen.MAIN },
                    )
                    Screen.MAIN -> MainScaffold(
                        tab = tab,
                        onTabChange = { tab = it },
                    ) {
                        when (tab) {
                            0 -> HomeScreen(
                                paths = paths,
                                loginManager = loginManager,
                                history = history,
                                onRunEngine = { dir ->
                                    chatCwd = dir
                                    chatResumeId = null
                                    screen = Screen.CHAT
                                },
                                onResumeChat = { dir, id ->
                                    chatCwd = dir
                                    chatResumeId = id
                                    screen = Screen.CHAT
                                },
                            )
                            1 -> FilesScreen(
                                onOpenEditor = { file ->
                                    editorFile = file
                                    screen = Screen.EDITOR
                                },
                            )
                            else -> ProfileScreen(
                                loginManager = loginManager,
                                history = history,
                                lang = lang,
                                onLangChange = { lang = it },
                            )
                        }
                    }
                    Screen.CHAT -> {
                        val cwd = chatCwd
                        if (cwd != null) {
                            ChatScreen(
                                session = session,
                                cwd = cwd,
                                resumeId = chatResumeId,
                                onBack = { screen = Screen.MAIN },
                            )
                        }
                    }
                    Screen.EDITOR -> {
                        val file = editorFile
                        if (file != null) {
                            EditorScreen(
                                file = file,
                                onBack = { screen = Screen.MAIN },
                            )
                        }
                    }
                }
            }
        }
    }
}

/** Kerangka 3 tab bawah dengan pill indikator yang meluncur (spring). */
@Composable
private fun MainScaffold(
    tab: Int,
    onTabChange: (Int) -> Unit,
    content: @Composable () -> Unit,
) {
    val s = LocalStrings.current
    val tabs = listOf(
        R.drawable.ic_home to s.home,
        R.drawable.ic_folder to s.files,
        R.drawable.ic_profile to s.profile,
    )
    Column(modifier = Modifier.fillMaxSize().background(FbColors.Bg)) {
        Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
            content()
        }
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .background(FbColors.Surface)
                .navigationBarsPadding()
                .padding(horizontal = 14.dp, vertical = 10.dp),
        ) {
            BoxWithConstraints(modifier = Modifier.fillMaxWidth().height(58.dp)) {
                val tabWidth = maxWidth / 3
                val pillOffset by animateDpAsState(
                    targetValue = tabWidth * tab,
                    animationSpec = PillSpring,
                    label = "tabPill",
                )
                // Pill meluncur di belakang tab aktif.
                Box(
                    modifier = Modifier
                        .offset(x = pillOffset)
                        .width(tabWidth)
                        .height(58.dp)
                        .padding(horizontal = 4.dp)
                        .clip(RoundedCornerShape(999.dp))
                        .background(FbColors.Accent),
                )
                Row(modifier = Modifier.fillMaxSize()) {
                    tabs.forEachIndexed { index, (iconRes, label) ->
                        val selected = index == tab
                        val interaction = remember { MutableInteractionSource() }
                        Column(
                            modifier = Modifier
                                .width(tabWidth)
                                .height(58.dp)
                                .pressScale(interaction, pressedScale = 0.94f)
                                .clip(RoundedCornerShape(999.dp))
                                .clickable(
                                    interactionSource = interaction,
                                    indication = null,
                                ) { onTabChange(index) },
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = androidx.compose.foundation.layout.Arrangement.Center,
                        ) {
                            Icon(
                                painterResource(iconRes),
                                contentDescription = label,
                                tint = if (selected) FbColors.OnAccent else FbColors.Muted,
                                modifier = Modifier.size(23.dp),
                            )
                            Spacer(Modifier.height(3.dp))
                            Text(
                                label,
                                color = if (selected) FbColors.OnAccent else FbColors.Muted,
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
                            )
                        }
                    }
                }
            }
        }
    }
}
