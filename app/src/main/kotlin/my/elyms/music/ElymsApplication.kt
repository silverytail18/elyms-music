package my.elyms.music

import android.app.Application
import android.content.ComponentName
import android.content.ServiceConnection
import android.os.IBinder
import android.widget.Toast
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import my.elyms.music.data.account.AccountRuntime
import my.elyms.music.data.account.AccountSessionStatus
import my.elyms.music.data.account.OAuthLogin
import my.elyms.music.data.catalog.musicCatalog
import my.elyms.music.data.lyrics.publicLyrics
import my.elyms.music.data.settings.ThemeConfigStore
import my.elyms.music.domain.*
import my.elyms.music.playback.*
import my.elyms.music.source.PlaybackSources
import my.elyms.music.sourceapi.PlaybackSourcePort
import my.elyms.music.ui.theming.ThemeUiController

/** 实登层在恢复会话或登录提交时一次提供整组能力。宿主不保存身份材料。 */
internal interface AccountServices {
    val accounts: AccountPort
    fun newQrLogin(): QrLoginPort
    fun newOAuthLogin(): OAuthLogin
    val catalog: MusicCatalog
    val lyrics: LyricsPort
    fun sources(scope: AccountScope): PlaybackSourcePort
}

class ElymsApplication : Application(), PlaybackOwner {
    private val main = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    internal val themes by lazy { ThemeUiController(ThemeConfigStore(filesDir.resolve("theme")), main) }
    internal val backgroundGateway by lazy { AppBackgroundGateway(this) }
    private val changes = Mutex()
    private lateinit var runtime: AccountRuntime

    // 由应用作用域完成展示，Activity 重建不会取消已消费的提示。
    internal fun showStartupNotice() {
        main.launch {
            val message = withContext(Dispatchers.IO) { runtime.consumeStartupNotice() } ?: return@launch
            Toast.makeText(this@ElymsApplication, message, Toast.LENGTH_SHORT).show()
        }
    }

    private var hosts = 0
    private var playbackHosts = 0
    private var bound = false
    private lateinit var active: PlaybackGeneration
    private val guest by lazy {
        PlaybackGeneration(this, GUEST, musicCatalog(GuestLibrary),
            publicLyrics { visible.value?.scope?.takeIf { it == GUEST } }, PlaybackSources())
    }

    // 未安装实名服务时只允许访客，绝不拿匿名请求代发私库调用。
    @Volatile private var accountServices: AccountServices? = null
    internal fun newQrLogin() = accountServices?.newQrLogin()
    internal fun newOAuthLogin() = accountServices?.newOAuthLogin()

    internal fun installAccountServices(services: AccountServices) {
        check(accountServices == null)
        accountServices = services
        refresh()
    }

    internal val visible = MutableStateFlow<PlaybackGeneration?>(null)
    internal val ports = MutableStateFlow<EnginePorts?>(null)
    internal val accounts = object : AccountPort {
        override suspend fun current() = accountServices?.accounts?.current()
        override fun sessionExpiredNotice() = accountServices?.accounts?.sessionExpiredNotice()

        override suspend fun logout(expected: AccountScope) {
            withContext(Dispatchers.Main.immediate) {
                changes.withLock {
                    val backend = checkNotNull(accountServices).accounts
                    check(active.scope == expected && withContext(Dispatchers.IO) {
                        backend.current()?.scope == expected
                    })
                    // 撤下设置页会取消页面协程。已确认的退出必须完成并按实际提交结果复装。
                    withContext(NonCancellable) {
                        disconnect()
                        try {
                            withContext(Dispatchers.IO) { backend.logout(expected) }
                        } finally {
                            try {
                                synchronizeAccount()
                            } catch (cancel: CancellationException) {
                                throw cancel
                            } catch (_: Exception) {
                                // 无法确认退出后状态时保持断开，不误删既有实名数据。
                                disconnect()
                            }
                        }
                    }
                }
            }
        }
    }

    override val playbackQueue get() = active.queue
    override val playbackSources get() = active.sources
    override val positions get() = active.positions
    override val playbackHistory get() = active.history
    override val playbackCache get() = active.cache
    override val settings get() = active.settings

    var playback: PlaybackEngine? = null
        private set

    override fun onCreate() {
        super.onCreate()
        ensurePlaybackNotificationChannel(this)
        active = guest
        runtime = AccountRuntime.create(
            vaultDirectory = filesDir.resolve("account"),
            onCorruptedRecovery = { isolateResidualAccountPartitions(filesDir, cacheDir) }
        )
        installAccountServices(object : AccountServices {
            override val accounts = runtime.accounts
            override fun newQrLogin() = runtime.newQrLogin()
            override fun newOAuthLogin() = runtime.newOAuthLogin()
            override val catalog = runtime.catalog
            override val lyrics = runtime.lyrics
            override fun sources(scope: AccountScope): PlaybackSourcePort = runtime.sources(scope)
        })
        main.launch {
            runtime.sessionStatus.collect { status ->
                if (status is AccountSessionStatus.Expired) {
                    refresh()
                }
            }
        }
    }

    override fun onEngineChanged(engine: PlaybackEngine?) {
        playback = engine
        ports.value = engine?.let { EnginePorts(active, it) }
    }

    private val connection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName, service: IBinder) = Unit
        override fun onServiceDisconnected(name: ComponentName) = Unit
        override fun onBindingDied(name: ComponentName) {
            unbind()
            refresh()
        }
    }

    internal fun attach() {
        hosts++
        refresh()
    }

    internal fun detach() {
        if (--hosts == 0) {
            visible.value = null
            unbind()
        }
    }

    // 设置页不占用空闲服务。正在播放时的前台生命周期仍由 Media3 维护。
    internal fun acquirePlayback() {
        playbackHosts++
        bindIfNeeded()
    }

    internal fun releasePlayback() {
        if (--playbackHosts == 0) unbind()
    }

    private fun bindIfNeeded() {
        if (!bound && hosts > 0 && playbackHosts > 0 && visible.value === active) {
            bound = bindService(playbackServiceIntent(this), connection, BIND_AUTO_CREATE)
        }
    }

    private fun unbind() {
        if (bound) unbindService(connection)
        bound = false
    }

    private suspend fun disconnect() {
        visible.value = null
        playback?.stop()
        unbind()
        stopService(playbackServiceIntent(this))
        ports.first { it == null }
        // onEngineChanged(null) 在服务释放资源之前触发，等主线程走完 onDestroy。
        yield()
    }

    private fun refresh() {
        main.launch {
            changes.withLock {
                try {
                    synchronizeAccount()
                } catch (cancel: CancellationException) {
                    throw cancel
                } catch (_: Exception) {
                    // 无法确认身份时禁止展示旧代，也不把读取失败解释为退出。
                    disconnect()
                }
            }
        }
    }

    private suspend fun synchronizeAccount() {
        val target = withContext(Dispatchers.IO) { accounts.current()?.scope } ?: GUEST
        if (active.scope != target) {
            disconnect()
            val previous = active
            active = if (target == GUEST) guest else {
                val signedIn = checkNotNull(accountServices)
                PlaybackGeneration(this, target, signedIn.catalog, signedIn.lyrics, signedIn.sources(target))
            }
            if (previous.scope != GUEST) main.launch(Dispatchers.IO) { previous.destroy() }
        }
        active.restoreTitles()
        if (hosts == 0) return
        visible.value = active
        bindIfNeeded()
    }
}
