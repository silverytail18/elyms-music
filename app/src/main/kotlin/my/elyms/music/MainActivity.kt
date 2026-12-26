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
import androidx.compose.ui.Modifier
import my.elyms.music.domain.AccountPort
import my.elyms.music.domain.AccountScope
import my.elyms.music.domain.SettingsPort
import my.elyms.music.ui.catalog.CatalogRowItem
import my.elyms.music.ui.catalog.CatalogShellScreen
import my.elyms.music.ui.history.HistoryReplayCommand
import my.elyms.music.ui.player.MiniPlayerBar
import my.elyms.music.ui.player.PlayerScreen
import my.elyms.music.ui.player.PlayerUiController
import my.elyms.music.ui.player.motion.AnimationLevel
import my.elyms.music.ui.player.motion.PlayerExpandableContainer
import my.elyms.music.ui.queue.QueueScreen
import my.elyms.music.ui.search.SearchScreen
import my.elyms.music.ui.settings.SettingsScreen
import my.elyms.music.ui.theme.ElymsInsets
import my.elyms.music.ui.theme.ElymsTheme
import my.elyms.music.ui.theme.LocalElymsColors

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
            ElymsTheme(theme.config) {
                Surface(Modifier.fillMaxSize()) {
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
        BackHandler(enabled = inSettings) { inSettings = false }
        // 设置页仍按原生命周期释放服务；保留目录组合，返回时恢复列表位置。
        if (!inSettings) {
            DisposableEffect(app) {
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
            settingsOpen = inSettings,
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
            player = { if (ports != null) key(ports) { PlayerHost(ports) } },
        )
    }
}

@Composable
private fun PlayerHost(ports: EnginePorts) {
    val mini = remember(ports) { PlayerUiController(ports.player) }
    DisposableEffect(mini) {
        mini.start()
        onDispose { mini.close() }
    }
    val state by mini.state.collectAsState()
    var expanded by remember { mutableStateOf(false) }
    var queueOpen by remember { mutableStateOf(false) }
    BackHandler(enabled = expanded) { expanded = false }
    BackHandler(enabled = queueOpen) { queueOpen = false }
    PlayerExpandableContainer(
        expanded = expanded,
        level = AnimationLevel.LEVEL_0,
        miniBar = {
            // 留白挂在实际迷你条上，空队列不创建占位节点。
            MiniPlayerBar(
                uiState = state,
                onTogglePlayPause = { mini.togglePlayPause() },
                onExpand = { expanded = true },
                onNext = { mini.next() },
                onOpenQueue = { queueOpen = true },
                modifier = Modifier.navigationBarsPadding().padding(
                    bottom = ElymsInsets.gestureGap + ElymsInsets.navigation + ElymsInsets.dockGap),
            )
        },
        playerPage = {
            Surface(Modifier.fillMaxSize(), color = LocalElymsColors.current.canvas) {
                PlayerScreen(
                    port = ports.player,
                    queuePort = ports.queue,
                    lyricsPort = ports.generation.lyrics,
                    lyricsScope = ports.generation.scope,
                    modifier = Modifier.safeDrawingPadding(),
                    onBack = { expanded = false },
                )
            }
        },
    )
    if (queueOpen) {
        Surface(Modifier.fillMaxSize(), color = LocalElymsColors.current.canvas) {
            QueueScreen(ports.queue, ports.player, modifier = Modifier.safeDrawingPadding(),
                onBack = { queueOpen = false })
        }
    }
}
