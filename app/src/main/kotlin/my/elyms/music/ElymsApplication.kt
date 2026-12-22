package my.elyms.music

import android.app.Application
import my.elyms.music.data.history.HistoryStore
import my.elyms.music.data.queue.PositionStore
import my.elyms.music.domain.AccountScope
import my.elyms.music.playback.PlaybackEngine
import my.elyms.music.playback.PlaybackHistory
import my.elyms.music.playback.PlaybackOwner
import my.elyms.music.playback.queue.QueueEngine
import my.elyms.music.source.PlaybackSources

/** 与现有匿名取源使用同一访客空间。实名代次切换由账号装配接管。 */
class ElymsApplication : Application(), PlaybackOwner {
    override val playbackQueue = QueueEngine()
    override val playbackSources by lazy { PlaybackSources() }
    override val positions by lazy { PositionStore(filesDir.resolve("guest/positions")) }
    override val playbackHistory by lazy {
        val guest = AccountScope("guest", 0)
        PlaybackHistory(guest, HistoryStore(filesDir.resolve("guest/history"), guest))
    }
    override val cipherDirectory get() = cacheDir.resolve("guest/cipher")

    var playback: PlaybackEngine? = null
        private set

    override fun onCreate() {
        super.onCreate()
        ensurePlaybackNotificationChannel(this)
    }

    override fun onEngineChanged(engine: PlaybackEngine?) {
        playback = engine
    }
}
