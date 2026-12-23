package my.elyms.music.data.account

import java.io.File
import java.security.GeneralSecurityException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import my.elyms.music.data.catalog.musicCatalog
import my.elyms.music.data.lyrics.MusicuLyrics
import my.elyms.music.data.protocol.PlaybackApi
import my.elyms.music.data.protocol.Post
import my.elyms.music.domain.AccountPort
import my.elyms.music.domain.AccountScope
import my.elyms.music.domain.LyricsPort
import my.elyms.music.domain.MusicCatalog
import my.elyms.music.domain.QrLoginPort

/**
 * 账号与授权传输的公开装配出口。
 * 底层 [AccountVault]、[FileVaultStore]、凭据字节与授权 [Post] 均保持 `:data` 模块内可见，
 * 宿主仅消费受控端口与按 [AccountScope] 绑定的 [PlaybackApi]。
 */
class AccountRuntime internal constructor(
    val accounts: AccountPort,
    private val qrLoginFactory: () -> QrLoginPort,
    val catalog: MusicCatalog,
    val lyrics: LyricsPort,
    private val playbackApiFactory: (AccountScope) -> PlaybackApi
) {
    fun newQrLogin(): QrLoginPort = qrLoginFactory()

    fun playbackApi(scope: AccountScope): PlaybackApi = playbackApiFactory(scope)

    companion object {
        /**
         * 生产工厂：基于应用私有目录与 AndroidKeyStore 构造持久化凭据库及整组实名端口。
         * 若启动期遇到系统密钥丢失或封存损坏，自动清空坏镜像复归空态，避免冷启动崩溃循环。
         */
        fun create(
            vaultDirectory: File,
            workerScope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        ): AccountRuntime {
            val store = FileVaultStore(vaultDirectory)
            val keys = AndroidKeys()
            val vault = try {
                AccountVault(store, keys)
            } catch (_: GeneralSecurityException) {
                store.resetToEmpty()
                AccountVault(store, keys)
            } catch (_: IllegalStateException) {
                store.resetToEmpty()
                AccountVault(store, keys)
            }
            val client = defaultAccountHttpClient()
            val sender = OkHttpAccountSender(client)
            val socketFactory = OkHttpQrSocketFactory(client)
            return assemble(
                vault = vault,
                sender = sender,
                socketFactory = socketFactory,
                workerScope = workerScope
            )
        }

        internal fun assemble(
            vault: AccountVault,
            sender: AccountHttpSender,
            socketFactory: QrSocketFactory,
            workerScope: CoroutineScope,
            now: () -> Long = { android.os.SystemClock.elapsedRealtime() },
            spec: PollSpec = PollSpec(),
            ioDispatcher: CoroutineDispatcher = Dispatchers.IO
        ): AccountRuntime {
            val accountPort = VaultAccountPort(vault)
            val probe = MusicuCandidateProbe(sender, accountPort::rememberVerifiedNickname)
            val verifier = CandidateVerifier(probe)
            val authorized: (AccountScope) -> Post = { scope ->
                AuthorizedPost(vault, scope, sender, ioDispatcher)
            }
            val catalog = musicCatalog(accountPort::catalogOwner, authorized)
            val lyrics = MusicuLyrics(accountPort::currentScope, authorized)
            val playbackApi: (AccountScope) -> PlaybackApi = { scope ->
                PlaybackApi(authorized(scope), scope.accountKey)
            }
            val qrFactory: () -> QrLoginPort = {
                QrLoginMachine(
                    scope = workerScope,
                    vault = vault,
                    gateway = HttpQrGateway(sender, socketFactory, ioDispatcher = ioDispatcher),
                    verifier = verifier,
                    spec = spec,
                    now = now
                )
            }
            return AccountRuntime(
                accounts = accountPort,
                qrLoginFactory = qrFactory,
                catalog = catalog,
                lyrics = lyrics,
                playbackApiFactory = playbackApi
            )
        }
    }
}
