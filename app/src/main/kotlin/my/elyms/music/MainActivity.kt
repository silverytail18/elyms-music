package my.elyms.music

import android.content.Intent
import android.graphics.Color
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.enableEdgeToEdge
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import kotlinx.coroutines.flow.MutableStateFlow
import my.elyms.music.domain.AccountPort
import my.elyms.music.domain.AccountScope
import my.elyms.music.domain.AstralVariant
import my.elyms.music.domain.SettingsPort
import my.elyms.music.domain.ThemeId
import my.elyms.music.ui.catalog.AppTab
import my.elyms.music.ui.catalog.CatalogRowItem
import my.elyms.music.ui.catalog.CatalogShellScreen
import my.elyms.music.ui.history.HistoryReplayCommand
import my.elyms.music.ui.player.MiniPlayerBar
import my.elyms.music.ui.player.PlayerStageOverlay
import my.elyms.music.ui.player.PlayerUiController
import my.elyms.music.ui.player.PlayerUiState
import my.elyms.music.ui.queue.QueueDrawerOverlay
import my.elyms.music.ui.search.SearchScreen
import my.elyms.music.ui.settings.SettingsScreen
import my.elyms.music.ui.theme.ElymsInsets
import my.elyms.music.ui.theme.ElymsTheme
import my.elyms.music.ui.theme.astral.AstralSplashOverlay
import my.elyms.music.ui.theme.background.CustomBackgroundFallbackBanner
import my.elyms.music.ui.theme.background.LocalCustomBackgroundGateway

class MainActivity : ComponentActivity() {
    private val app get() = application as ElymsApplication
    private var started by mutableStateOf(false)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.light(Color.TRANSPARENT, Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.light(Color.TRANSPARENT, Color.TRANSPARENT),
        )
        setContent {
            val theme by app.themes.state.collectAsState()
            val visible by app.visible.collectAsState()
            val ports by app.ports.collectAsState()
            val isDataReady = started && visible != null && ports != null
            var allowColdStartSplash by remember { mutableStateOf(true) }
            LaunchedEffect(isDataReady) {
                if (isDataReady && theme.config.currentThemeId != ThemeId.ASTRAL) {
                    allowColdStartSplash = false
                }
            }
            val shellReady = started && visible != null &&
                (theme.config.currentThemeId != ThemeId.ASTRAL || !allowColdStartSplash)
            LaunchedEffect(shellReady) {
                if (shellReady) app.showStartupNotice()
            }
            val isDarkSystemBars = theme.config.currentThemeId == ThemeId.ASTRAL &&
                theme.config.astral.variant == AstralVariant.NOCTURNE
            LaunchedEffect(isDarkSystemBars) {
                val style = if (isDarkSystemBars) {
                    SystemBarStyle.dark(Color.TRANSPARENT)
                } else {
                    SystemBarStyle.light(Color.TRANSPARENT, Color.TRANSPARENT)
                }
                enableEdgeToEdge(statusBarStyle = style, navigationBarStyle = style)
            }
            ElymsTheme(theme.config) {
                CompositionLocalProvider(LocalCustomBackgroundGateway provides app.backgroundGateway) {
                    Surface(Modifier.fillMaxSize()) {
                        Box(Modifier.fillMaxSize()) {
                            if (started) MusicHost(
                                app = app,
                                onLogin = {
                                    startActivity(Intent(this@MainActivity, LoginActivity::class.java))
                                },
                                settings = { settingsPort, accountPort, scope, versionName, versionCode, onBack ->
                                    ThemeSettingsHost(app.themes) {
                                        SettingsScreen(settingsPort, accountPort, scope, versionName, versionCode, onBack)
                                    }
                                }
                            )
                            // §5.3 / §4.2 冷启动迎人层（仅溯星澜冷启呈现，不阻塞数据加载，会话内切主题不误弹；Folio 保持现状）
                            if (allowColdStartSplash && theme.config.currentThemeId == ThemeId.ASTRAL) {
                                AstralSplashOverlay(
                                    isDataReady = isDataReady,
                                    onFinished = { allowColdStartSplash = false },
                                    modifier = Modifier.fillMaxSize(),
                                )
                            }
                            // §7.5 私有背景丢失或损坏静默回退时的顶层轻量提示条（不阻塞交互）
                            CustomBackgroundFallbackBanner(
                                modifier = Modifier.align(Alignment.TopCenter),
                            )
                        }
                    }
                }
            }
        }
    }

    override fun onStart() {
        super.onStart()
        app.attach()
        started = true
    }

    override fun onStop() {
        started = false
        app.detach()
        super.onStop()
    }
}

// T19F 合入后由组合根传入 SettingsScreen。未安装时不显示无效入口。
internal typealias SettingsDestination = @Composable (
    settingsPort: SettingsPort,
    accountPort: AccountPort,
    scope: AccountScope,
    versionName: String,
    versionCode: Int,
    onBack: () -> Unit
) -> Unit

@Composable
internal fun MusicHost(
    app: ElymsApplication,
    onLogin: () -> Unit,
    settings: SettingsDestination? = null
) {
    val visible by app.visible.collectAsState()
    val bound by app.ports.collectAsState()
    val generation = visible ?: return
    val ports = bound?.takeIf { it.generation === generation }
    key(generation) {
        var inSettings by remember { mutableStateOf(false) }
        var requestedTab by remember { mutableStateOf<AppTab?>(null) }
        var requestedTabToken by remember { mutableIntStateOf(0) }

        // 宿主解耦（R-U2A 建议 4）：PlayerUiController 与播放/队列覆层提升至主壳之外，
        // 推入次级页时绝不销毁播放控制器与共享转场上下文。
        val playerController = remember(ports) {
            ports?.let { PlayerUiController(it.player) }
        }
        DisposableEffect(playerController) {
            playerController?.start()
            onDispose { playerController?.close() }
        }
        val emptyPlayerFlow = remember { MutableStateFlow(PlayerUiState()) }
        val playerState by (playerController?.state ?: emptyPlayerFlow).collectAsState()

        var playerExpanded by remember(ports) { mutableStateOf(false) }
        var inLyrics by remember(ports) { mutableStateOf(false) }
        var queueOpen by remember(ports) { mutableStateOf(false) }
        var dragDismissed by remember(ports) { mutableStateOf(false) }

        BackHandler(enabled = inSettings) { inSettings = false }

        // 保持副作用调用位置固定，避免切换设置时后续壳层 lambda 读到错位的记忆槽。
        val settingsOpen = inSettings
        DisposableEffect(app, settingsOpen) {
            if (settingsOpen) {
                onDispose {}
            } else {
                app.acquirePlayback()
                onDispose { app.releasePlayback() }
            }
        }
        val replay = remember(ports) {
            ports?.let { current ->
                HistoryReplayCommand { id, mediaId ->
                    app.visible.value === generation && app.ports.value === current &&
                        current.replay.replay(id, mediaId)
                }
            }
        }
        val select: ((CatalogRowItem) -> Unit)? = remember(ports) {
            ports?.let { current ->
                { row: CatalogRowItem ->
                    if (app.visible.value === generation && app.ports.value === current) current.select(row)
                }
            }
        }
        CatalogShellScreen(
            scope = generation.scope,
            catalogPort = generation.catalog,
            historyPort = generation.history,
            historyReplayCommand = replay,
            onTrackClick = select,
            headerActions = {
                if (generation.scope == GUEST) TextButton(onClick = onLogin) { Text("登录") }
            },
            onOpenSettings = settings?.let { { inSettings = true } },
            settingsOpen = settingsOpen,
            secondaryBackHandler = { back -> BackHandler(onBack = back) },
            settingsContent = {
                if (settings != null) {
                    settings(generation.settings, app.accounts, generation.scope,
                        BuildConfig.VERSION_NAME, BuildConfig.VERSION_CODE) { inSettings = false }
                }
            },
            recommendations = { PublicCatalogHost(generation.catalog, generation.scope, select) },
            search = {
                SearchScreen(
                    browsePort = generation.catalog,
                    scope = generation.scope,
                    onTrackClick = select,
                )
            },
            requestedTab = requestedTab,
            requestedTabToken = requestedTabToken,
            playerExpanded = playerExpanded && ports != null,
            queueOpen = queueOpen && ports != null,
            player = {
                val controller = playerController
                if (ports != null && controller != null) {
                    // 双岛外层已留系统净空，迷你条只需让出胶囊和岛间距，空队列不占位。
                    MiniPlayerBar(
                        uiState = playerState,
                        onTogglePlayPause = { controller.togglePlayPause() },
                        onExpand = {
                            dragDismissed = false
                            inLyrics = false
                            playerExpanded = true
                        },
                        onNext = { controller.next() },
                        onOpenQueue = { queueOpen = true },
                        modifier = Modifier.padding(bottom = ElymsInsets.navigation + ElymsInsets.dockGap),
                    )
                }
            },
            playerOverlay = {
                val controller = playerController
                if (ports != null && controller != null) {
                    BackHandler(enabled = playerExpanded) {
                        if (inLyrics) {
                            inLyrics = false
                        } else {
                            dragDismissed = false
                            playerExpanded = false
                        }
                    }
                    PlayerStageOverlay(
                        expanded = playerExpanded,
                        inLyrics = inLyrics,
                        queueOpen = queueOpen,
                        dragDismissed = dragDismissed,
                        port = ports.player,
                        queuePort = ports.queue,
                        lyricsPort = ports.generation.lyrics,
                        lyricsScope = ports.generation.scope,
                        controller = controller,
                        onInLyricsChange = { inLyrics = it },
                        onOpenQueue = { queueOpen = true },
                        onCollapseByButton = {
                            dragDismissed = false
                            playerExpanded = false
                        },
                        onCollapseByDrag = {
                            dragDismissed = true
                            playerExpanded = false
                            inLyrics = false
                        },
                    )
                }
            },
            queueOverlay = {
                if (ports != null) {
                    BackHandler(enabled = queueOpen) { queueOpen = false }
                    QueueDrawerOverlay(
                        visible = queueOpen,
                        queuePort = ports.queue,
                        playerPort = ports.player,
                        onDismiss = { queueOpen = false },
                        onLoadFeaturedQueue = {
                            queueOpen = false
                            playerExpanded = false
                            inLyrics = false
                            inSettings = false
                            requestedTab = AppTab.Recommend
                            requestedTabToken += 1
                        },
                    )
                }
            },
        )
    }
}
