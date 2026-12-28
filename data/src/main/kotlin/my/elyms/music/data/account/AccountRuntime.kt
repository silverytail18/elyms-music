package my.elyms.music.data.account

import java.io.File
import java.security.GeneralSecurityException
import java.util.ServiceLoader
import javax.crypto.AEADBadTagException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.StateFlow
import my.elyms.music.data.catalog.musicCatalog
import my.elyms.music.data.lyrics.MusicuLyrics
import my.elyms.music.data.protocol.PlaybackApi
import my.elyms.music.data.protocol.PlaybackSourceProvider
import my.elyms.music.data.protocol.Post
import my.elyms.music.domain.AccountPort
import my.elyms.music.domain.AccountScope
import my.elyms.music.domain.LyricsPort
import my.elyms.music.domain.MusicCatalog
import my.elyms.music.domain.QrLoginPort
import my.elyms.music.domain.Refusal
import my.elyms.music.rustbridge.LoginBridge
import my.elyms.music.rustbridge.RustLoginBridge
import my.elyms.music.sourceapi.PlaybackSourcePort
import my.elyms.music.sourceapi.PreparedPlayback

internal typealias QrGatewayFactory = (AccountHttpSender, CoroutineDispatcher, () -> Long) -> QrGateway

/**
 * 凭据库冷启动持有器：区分「暂时不可读」与「确认损坏」。
 * - 暂时不可读（IO 故障、KeyStore 暂不可用等）：禁止清库与扫键，抛出脱敏 [AccountUnavailableException] 并允许后续重试。
 * - 确认损坏（主镜像魔数/CRC/格式损坏、活动行/密钥确实缺失、GCM 标签认证失败）：
 *   单调推进代次至超过历史高水位与已知密钥代次后重建空态，再执行残留分区隔离回调，禁止复用旧代次。
 */
internal class VaultHolder(
    private val store: VaultStore,
    private val keysFactory: () -> KeyProvider,
    private val onCorruptedRecovery: () -> Unit = {}
) {
    constructor(
        store: VaultStore,
        keys: KeyProvider,
        onCorruptedRecovery: () -> Unit = {}
    ) : this(store, { keys }, onCorruptedRecovery)

    private val lock = Any()
    @Volatile private var instance: AccountVault? = null
    private var cachedKeys: KeyProvider? = null

    fun getOrInit(): AccountVault {
        instance?.let { return it }
        return synchronized(lock) {
            instance?.let { return@synchronized it }
            val opened = openOrRecover()
            instance = opened
            opened
        }
    }

    private fun resolveKeys(): KeyProvider {
        cachedKeys?.let { return it }
        val created = try {
            keysFactory()
        } catch (_: Exception) {
            throw AccountUnavailableException()
        }
        cachedKeys = created
        return created
    }

    private fun openOrRecover(): AccountVault {
        val keys = resolveKeys()
        return try {
            AccountVault(store, keys)
        } catch (_: VaultCorruptedException) {
            recoverAndOpen(keys)
        } catch (_: AEADBadTagException) {
            recoverAndOpen(keys)
        } catch (_: VaultReadException) {
            throw AccountUnavailableException()
        } catch (_: GeneralSecurityException) {
            // 非认证标签失败的密钥库异常视为暂时不可读，禁止清库扫键，允许后续重试。
            throw AccountUnavailableException()
        } catch (_: Exception) {
            throw AccountUnavailableException()
        }
    }

    private fun recoverAndOpen(keys: KeyProvider): AccountVault {
        val maxKeyGen = try {
            keys.aliases()
                .asSequence()
                .filter { it.startsWith(KEY_PREFIX) }
                .mapNotNull { it.removePrefix(KEY_PREFIX).toLongOrNull() }
                .maxOrNull() ?: 0L
        } catch (_: Exception) {
            // 无法核对残留密钥代次时禁止按 0 代推进，保留损坏现场待重试。
            throw AccountUnavailableException()
        }
        val fileStore = store as? FileVaultStore
        val floorGen = try {
            fileStore?.readFloorGeneration() ?: 0L
        } catch (_: Exception) {
            throw AccountUnavailableException()
        }
        val memoryGen = if (fileStore == null) {
            try {
                store.read().counter
            } catch (_: Exception) {
                0L
            }
        } else {
            0L
        }
        val nextGeneration = Math.incrementExact(maxOf(maxKeyGen, floorGen, memoryGen, 0L))
        try {
            if (fileStore != null) {
                fileStore.recoverCorrupted(nextGeneration)
            } else {
                store.transaction {
                    VaultImage(Active(generation = nextGeneration, state = State.INACTIVE), nextGeneration)
                }
            }
        } catch (_: Exception) {
            throw AccountUnavailableException()
        }
        try {
            onCorruptedRecovery()
        } catch (_: Exception) {
            // 分区隔离清理尽力完成，不阻断单调新代次恢复。
        }
        return try {
            AccountVault(store, keys)
        } catch (_: Exception) {
            throw AccountUnavailableException()
        }
    }
}

/**
 * 账号与授权传输的公开装配出口。
 * 底层 [AccountVault]、[FileVaultStore]、凭据字节、授权 [Post] 与实名 [PlaybackApi] 均收口在受控模块内；
 * 宿主仅消费受控端口与按 [AccountScope] 绑定的不透明 [PlaybackSourcePort]，无法取得原始取址 JSON 或注入材料回调。
 */
class AccountRuntime internal constructor(
    val accounts: AccountPort,
    private val qrLoginFactory: () -> QrLoginMachine,
    private val oauthLoginFactory: () -> OAuthLogin,
    val catalog: MusicCatalog,
    val lyrics: LyricsPort,
    private val playbackSourcesFactory: (AccountScope) -> PlaybackSourcePort,
    internal val sessionCoordinator: SessionRefreshCoordinator
) {
    /** 可断言/可订阅的会话健康与降级状态（区分网络临时失败保留与凭据过期降级）。 */
    val sessionStatus: StateFlow<AccountSessionStatus>
        get() = sessionCoordinator.status
    /** 主壳首屏就绪后在 IO 线程读取消费，设置页仍读取独立的常驻提示。 */
    fun consumeStartupNotice(): String? = sessionCoordinator.consumeStartupNotice()

    private var currentQr: QrLoginMachine? = null

    /** 登录页可重建。串行检查和替换，避免并发入口各自启动一单。 */
    @Synchronized fun newQrLogin(): QrLoginPort {
        currentQr?.let { if (it.canReattach()) return it }
        return qrLoginFactory().also { currentQr = it }
    }

    /** 每个授权页独占一次尝试，复用扫码登录的凭据库、传输和身份探针。 */
    fun newOAuthLogin(): OAuthLogin = oauthLoginFactory()

    /** 返回按 [scope] 同代绑定的不透明取源端口，不向宿主暴露 [PlaybackApi] 或原始取址响应。 */
    fun sources(scope: AccountScope): PlaybackSourcePort = playbackSourcesFactory(scope)

    companion object {
        private const val TRUSTED_SOURCE_PROVIDER =
            "my.elyms.music.source.ControlledPlaybackSourceProvider"

        private val FAIL_CLOSED_SOURCE = PlaybackSourcePort { _, _ ->
            PreparedPlayback.Rejected(Refusal.UNCONFIRMED)
        }

        private fun loadTrustedSourceProvider(): PlaybackSourceProvider? {
            return try {
                val loader = PlaybackSourceProvider::class.java.classLoader
                ServiceLoader.load(PlaybackSourceProvider::class.java, loader)
                    .firstOrNull { it.javaClass.name == TRUSTED_SOURCE_PROVIDER }
            } catch (_: Throwable) {
                null
            }
        }

        /**
         * 生产工厂：基于应用私有目录与 AndroidKeyStore 构造持久化凭据库及整组实名端口。
         * - 暂时不可读时延后重试，不清库不扫键也不崩溃；
         * - 确认损坏时单调推进代次重建空态并触发 [onCorruptedRecovery] 隔离残留分区。
         */
        fun create(
            vaultDirectory: File,
            workerScope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO),
            onCorruptedRecovery: () -> Unit = {}
        ): AccountRuntime = createInternal(
            store = FileVaultStore(vaultDirectory),
            keysFactory = { AndroidKeys().apply { ensureLoaded() } },
            workerScope = workerScope,
            onCorruptedRecovery = onCorruptedRecovery,
            loginBridge = RustLoginBridge(),
            migrationMarker = FileMigrationMarkerStore(vaultDirectory)
        )

        internal fun createInternal(
            store: VaultStore,
            keysFactory: () -> KeyProvider,
            workerScope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO),
            onCorruptedRecovery: () -> Unit = {},
            loginBridge: LoginBridge = RustLoginBridge(),
            migrationMarker: MigrationMarkerStore = MemoryMigrationMarkerStore(),
            nowEpochMs: () -> Long = System::currentTimeMillis
        ): AccountRuntime {
            val holder = VaultHolder(
                store = store,
                keysFactory = keysFactory,
                onCorruptedRecovery = onCorruptedRecovery
            )
            // 尽力在启动期完成一次初始化；若密钥库加载或磁盘暂时不可读，保留重试能力不崩溃。
            try {
                holder.getOrInit()
            } catch (_: AccountUnavailableException) {
                // 延迟到后续 accounts.current() / 业务调用时重试。
            }
            val client = defaultAccountHttpClient()
            val sender = OkHttpAccountSender(client)
            return assemble(
                vaultHolder = holder,
                sender = sender,
                spec = PollSpec(intervalMs = 250),
                workerScope = workerScope,
                loginBridge = loginBridge,
                migrationMarker = migrationMarker,
                nowEpochMs = nowEpochMs
            )
        }

        internal fun assemble(
            vault: AccountVault,
            sender: AccountHttpSender,
            qrGatewayFactory: QrGatewayFactory? = null,
            workerScope: CoroutineScope,
            now: () -> Long = { android.os.SystemClock.elapsedRealtime() },
            spec: PollSpec = PollSpec(),
            ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
            sourceProvider: PlaybackSourceProvider? = loadTrustedSourceProvider(),
            loginBridge: LoginBridge = RustLoginBridge(),
            migrationMarker: MigrationMarkerStore = MemoryMigrationMarkerStore(),
            nowEpochMs: () -> Long = System::currentTimeMillis
        ): AccountRuntime = assemble(
            vaultProvider = { vault },
            sender = sender,
            qrGatewayFactory = qrGatewayFactory,
            workerScope = workerScope,
            now = now,
            spec = spec,
            ioDispatcher = ioDispatcher,
            sourceProvider = sourceProvider,
            loginBridge = loginBridge,
            migrationMarker = migrationMarker,
            nowEpochMs = nowEpochMs
        )

        internal fun assemble(
            vaultHolder: VaultHolder,
            sender: AccountHttpSender,
            qrGatewayFactory: QrGatewayFactory? = null,
            workerScope: CoroutineScope,
            now: () -> Long = { android.os.SystemClock.elapsedRealtime() },
            spec: PollSpec = PollSpec(),
            ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
            sourceProvider: PlaybackSourceProvider? = loadTrustedSourceProvider(),
            loginBridge: LoginBridge = RustLoginBridge(),
            migrationMarker: MigrationMarkerStore = MemoryMigrationMarkerStore(),
            nowEpochMs: () -> Long = System::currentTimeMillis
        ): AccountRuntime = assemble(
            vaultProvider = vaultHolder::getOrInit,
            sender = sender,
            qrGatewayFactory = qrGatewayFactory,
            workerScope = workerScope,
            now = now,
            spec = spec,
            ioDispatcher = ioDispatcher,
            sourceProvider = sourceProvider,
            loginBridge = loginBridge,
            migrationMarker = migrationMarker,
            nowEpochMs = nowEpochMs
        )

        private fun assemble(
            vaultProvider: () -> AccountVault,
            sender: AccountHttpSender,
            qrGatewayFactory: QrGatewayFactory? = null,
            workerScope: CoroutineScope,
            now: () -> Long,
            spec: PollSpec,
            ioDispatcher: CoroutineDispatcher,
            sourceProvider: PlaybackSourceProvider?,
            loginBridge: LoginBridge,
            migrationMarker: MigrationMarkerStore,
            nowEpochMs: () -> Long
        ): AccountRuntime {
            val sessionCoordinator = SessionRefreshCoordinator(
                vaultProvider = vaultProvider,
                loginBridge = loginBridge,
                migrationMarker = migrationMarker,
                nowEpochMs = nowEpochMs
            )
            val accountPort = VaultAccountPort(
                vaultProvider, sessionCoordinator, serverLogout(workerScope, ioDispatcher, loginBridge)
            )
            val probe = MusicuCandidateProbe(sender)
            val verifier = CandidateVerifier(probe)
            val authorized: (AccountScope) -> Post = { scope ->
                AuthorizedPost(vaultProvider, scope, sender, ioDispatcher, sessionCoordinator)
            }
            val catalog = musicCatalog(accountPort::catalogOwner, authorized)
            val lyrics = MusicuLyrics(accountPort::currentScope, authorized)
            val sourcesFactory: (AccountScope) -> PlaybackSourcePort = { scope ->
                val provider = sourceProvider ?: loadTrustedSourceProvider()
                if (provider == null) {
                    FAIL_CLOSED_SOURCE
                } else {
                    provider.create(PlaybackApi(authorized(scope), scope.accountKey), allowDisk = false)
                }
            }
            val qrFactory = {
                QrLoginMachine(
                    scope = workerScope,
                    vaultProvider = vaultProvider,
                    gateway = qrGatewayFactory?.invoke(sender, ioDispatcher, now)
                        ?: BridgeQrGateway(loginBridge, ioDispatcher, now, spec.limitMs),
                    desktopGateway = DesktopQrGateway(loginBridge, ioDispatcher, now, nowEpochMs),
                    verifier = verifier,
                    spec = spec,
                    now = now,
                    onCommittedNickname = accountPort::rememberVerifiedNickname
                )
            }
            return AccountRuntime(
                accounts = accountPort,
                qrLoginFactory = qrFactory,
                oauthLoginFactory = {
                    OAuthLogin(
                        vaultProvider(), loginBridge, nowEpochMs, verifier, now, ioDispatcher,
                        accountPort::rememberVerifiedNickname
                    )
                },
                catalog = catalog,
                lyrics = lyrics,
                playbackSourcesFactory = sourcesFactory,
                sessionCoordinator = sessionCoordinator
            )
        }
    }
}
