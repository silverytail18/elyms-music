package my.elyms.music.playback

import android.content.Context
import androidx.media3.common.AudioAttributes
import androidx.media3.common.ForwardingPlayer
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.datasource.DataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.ClippingMediaSource
import androidx.media3.exoplayer.source.ProgressiveMediaSource
import androidx.media3.exoplayer.upstream.DefaultLoadErrorHandlingPolicy
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import my.elyms.music.domain.PlaybackQueue
import my.elyms.music.domain.PositionPort
import my.elyms.music.domain.QueueItem
import my.elyms.music.sourceapi.FailureKind
import my.elyms.music.sourceapi.PlaybackSourcePort
import my.elyms.music.sourceapi.PreparedPlayback
import my.elyms.music.sourceapi.StreamFailure

/** 装配层按代次提供独占目录和端口，换代前先结束旧服务。 */
interface PlaybackOwner {
    val playbackQueue: PlaybackQueue
    val playbackSources: PlaybackSourcePort
    val positions: PositionPort
    val cipherDirectory: File
    val cachePolicy: CachePolicy get() = CachePolicy()
    val previewAction: PreviewAction get() = PreviewAction.STOP
    fun onEngineChanged(engine: PlaybackEngine?)
}

class PlaybackService : MediaSessionService() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private lateinit var session: MediaSession
    private lateinit var engine: PlaybackEngine

    override fun onCreate() {
        super.onCreate()
        val owner = application as PlaybackOwner
        val output = ExoOutput(this, MediaCache(this, owner.cipherDirectory, owner.cachePolicy))
        engine = PlaybackEngine(owner.playbackQueue, owner.playbackSources, owner.positions, output,
            scope, Dispatchers.IO, Dispatchers.IO.limitedParallelism(1), owner.previewAction)
        output.engine = engine
        session = MediaSession.Builder(this, output.controls()).build()
        owner.onEngineChanged(engine)
        scope.launch {
            while (true) {
                delay(5_000)
                if (engine.phase == Phase.Playing) engine.checkpoint()
            }
        }
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaSession? =
        session.takeIf { controllerInfo.uid == applicationInfo.uid || controllerInfo.isTrusted }

    override fun onDestroy() {
        (application as PlaybackOwner).onEngineChanged(null)
        session.release()
        scope.cancel()
        engine.close()
        super.onDestroy()
    }
}

private class ExoOutput(context: Context, private val cache: MediaCache) : Output {
    private val player = ExoPlayer.Builder(context).build().apply {
        setAudioAttributes(AudioAttributes.DEFAULT, true)
        setHandleAudioBecomingNoisy(true)
    }
    lateinit var engine: PlaybackEngine
    private var listener: Player.Listener? = null
    override val positionMs get() = player.currentPosition
    override val durationMs get() = player.duration.takeIf { it >= 0 }

    fun controls(): Player = object : ForwardingPlayer(player) {
        override fun getAvailableCommands(): Player.Commands = super.getAvailableCommands().buildUpon()
            .remove(Player.COMMAND_CHANGE_MEDIA_ITEMS).remove(Player.COMMAND_SET_MEDIA_ITEM)
            .remove(Player.COMMAND_SET_REPEAT_MODE).remove(Player.COMMAND_SET_SHUFFLE_MODE)
            .add(Player.COMMAND_SEEK_TO_NEXT).add(Player.COMMAND_SEEK_TO_PREVIOUS).build()

        override fun isCommandAvailable(command: Int) = availableCommands.contains(command)
        override fun play() = engine.play()
        override fun pause() = engine.pause()
        override fun stop() = engine.stop()
        override fun setPlayWhenReady(playWhenReady: Boolean) =
            if (playWhenReady) engine.play() else engine.pause()
        override fun seekToNext() = engine.next()
        override fun seekToPrevious() = engine.previous()
        override fun seekToNextMediaItem() = engine.next()
        override fun seekToPreviousMediaItem() = engine.previous()
        override fun seekTo(positionMs: Long) = engine.seekTo(positionMs)
        override fun seekTo(mediaItemIndex: Int, positionMs: Long) {
            if (mediaItemIndex == currentMediaItemIndex) engine.seekTo(positionMs)
        }
    }

    override fun load(generation: ReadGeneration, item: QueueItem, prepared: PreparedPlayback, startMs: Long, play: Boolean) {
        val token = generation.token
        val bytes = when (prepared) {
            is PreparedPlayback.Plain -> prepared.bytes
            is PreparedPlayback.Preview -> prepared.bytes
            is PreparedPlayback.Encrypted -> DecryptingDataSource(item.trackId, prepared, cache, generation)
            is PreparedPlayback.Rejected -> throw StreamFailure(FailureKind.REFUSED)
        }
        val media = MediaItem.Builder().setMediaId(item.entryId.toString())
            .setUri("elyms://play/${item.trackId}").build()
        val progressive = ProgressiveMediaSource.Factory(DataSource.Factory { StreamAdapter(bytes) })
            .setLoadErrorHandlingPolicy(DefaultLoadErrorHandlingPolicy(0))
            .createMediaSource(media)
        val source = if (prepared is PreparedPlayback.Preview) {
            val start = prepared.clipStartMs
            ClippingMediaSource(progressive, start * 1000, (start + prepared.durationMs) * 1000)
        } else progressive

        listener?.let(player::removeListener)
        player.setMediaSource(source, startMs)
        player.playWhenReady = play
        listener = object : Player.Listener {
            override fun onPlaybackStateChanged(playbackState: Int) {
                when (playbackState) {
                    Player.STATE_BUFFERING -> engine.buffering(token)
                    Player.STATE_READY -> engine.ready(token)
                    Player.STATE_ENDED -> engine.ended(token)
                }
            }

            override fun onIsPlayingChanged(isPlaying: Boolean) = engine.playing(token, isPlaying)

            override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
                if (!playWhenReady && reason != Player.PLAY_WHEN_READY_CHANGE_REASON_USER_REQUEST) {
                    engine.interrupted(token)
                }
            }

            override fun onPlayerError(error: PlaybackException) {
                val failure = generateSequence<Throwable>(error) { it.cause }
                    .filterIsInstance<StreamFailure>().firstOrNull()
                engine.failed(token, failure?.kind ?: when (error.errorCode) {
                    in 2000..2999 -> FailureKind.NETWORK
                    in 3000..4999 -> FailureKind.DECODE
                    else -> FailureKind.UNKNOWN
                })
            }
        }.also(player::addListener)
        player.prepare()
    }

    override fun playWhenReady(play: Boolean) { player.playWhenReady = play }
    override fun seekTo(positionMs: Long) = player.seekTo(positionMs)

    override fun clear() {
        listener?.let(player::removeListener)
        listener = null
        player.stop()
        player.clearMediaItems()
    }

    override fun close() {
        player.release()
        cache.close()
    }
}
