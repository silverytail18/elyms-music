package my.elyms.music.playback

import androidx.media3.common.*
import androidx.media3.common.Metadata
import androidx.media3.common.text.Cue
import androidx.media3.common.text.CueGroup

/** 队列由引擎持有。单曲播放器保留窗口内的动态定位能力，不开放任意索引跳转。 */
internal object SessionCommands {
    private val hidden = setOf(
        Player.COMMAND_PREPARE, Player.COMMAND_SEEK_TO_MEDIA_ITEM,
        Player.COMMAND_CHANGE_MEDIA_ITEMS, Player.COMMAND_SET_MEDIA_ITEM,
        Player.COMMAND_SET_REPEAT_MODE, Player.COMMAND_SET_SHUFFLE_MODE
    )
    private val navigation = setOf(Player.COMMAND_SEEK_TO_NEXT, Player.COMMAND_SEEK_TO_PREVIOUS)

    fun adjust(remove: (Int) -> Unit, add: (Int) -> Unit) {
        hidden.forEach(remove)
        navigation.forEach(add)
    }

    fun available(command: Int, supported: (Int) -> Boolean): Boolean =
        command in navigation || (command !in hidden && supported(command))

    fun filter(commands: Player.Commands): Player.Commands {
        val builder = commands.buildUpon()
        adjust({ builder.remove(it) }, { builder.add(it) })
        return builder.build()
    }
}

// 显式转发 Media3 1.5.1 的全部回调，避免 Java 默认空实现吞掉事件。
@Suppress("DEPRECATION", "OVERRIDE_DEPRECATION")
private class SessionListener(private val listener: Player.Listener) : Player.Listener {
    override fun onEvents(player: Player, events: Player.Events) = listener.onEvents(player, events)
    override fun onTimelineChanged(timeline: Timeline, reason: Int) =
        listener.onTimelineChanged(timeline, reason)
    override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) =
        listener.onMediaItemTransition(mediaItem, reason)
    override fun onTracksChanged(tracks: Tracks) = listener.onTracksChanged(tracks)
    override fun onMediaMetadataChanged(mediaMetadata: MediaMetadata) =
        listener.onMediaMetadataChanged(mediaMetadata)
    override fun onPlaylistMetadataChanged(mediaMetadata: MediaMetadata) =
        listener.onPlaylistMetadataChanged(mediaMetadata)
    override fun onIsLoadingChanged(isLoading: Boolean) = listener.onIsLoadingChanged(isLoading)
    override fun onLoadingChanged(isLoading: Boolean) = listener.onLoadingChanged(isLoading)
    override fun onAvailableCommandsChanged(availableCommands: Player.Commands) =
        listener.onAvailableCommandsChanged(SessionCommands.filter(availableCommands))
    override fun onTrackSelectionParametersChanged(parameters: TrackSelectionParameters) =
        listener.onTrackSelectionParametersChanged(parameters)
    override fun onPlayerStateChanged(playWhenReady: Boolean, playbackState: Int) =
        listener.onPlayerStateChanged(playWhenReady, playbackState)
    override fun onPlaybackStateChanged(playbackState: Int) = listener.onPlaybackStateChanged(playbackState)
    override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) =
        listener.onPlayWhenReadyChanged(playWhenReady, reason)
    override fun onPlaybackSuppressionReasonChanged(playbackSuppressionReason: Int) =
        listener.onPlaybackSuppressionReasonChanged(playbackSuppressionReason)
    override fun onIsPlayingChanged(isPlaying: Boolean) = listener.onIsPlayingChanged(isPlaying)
    override fun onRepeatModeChanged(repeatMode: Int) = listener.onRepeatModeChanged(repeatMode)
    override fun onShuffleModeEnabledChanged(shuffleModeEnabled: Boolean) =
        listener.onShuffleModeEnabledChanged(shuffleModeEnabled)
    override fun onPlayerError(error: PlaybackException) = listener.onPlayerError(error)
    override fun onPlayerErrorChanged(error: PlaybackException?) = listener.onPlayerErrorChanged(error)
    override fun onPositionDiscontinuity(reason: Int) = listener.onPositionDiscontinuity(reason)
    override fun onPositionDiscontinuity(oldPosition: Player.PositionInfo, newPosition: Player.PositionInfo, reason: Int) =
        listener.onPositionDiscontinuity(oldPosition, newPosition, reason)
    override fun onPlaybackParametersChanged(playbackParameters: PlaybackParameters) =
        listener.onPlaybackParametersChanged(playbackParameters)
    override fun onSeekBackIncrementChanged(seekBackIncrementMs: Long) =
        listener.onSeekBackIncrementChanged(seekBackIncrementMs)
    override fun onSeekForwardIncrementChanged(seekForwardIncrementMs: Long) =
        listener.onSeekForwardIncrementChanged(seekForwardIncrementMs)
    override fun onMaxSeekToPreviousPositionChanged(maxSeekToPreviousPositionMs: Long) =
        listener.onMaxSeekToPreviousPositionChanged(maxSeekToPreviousPositionMs)
    override fun onVideoSizeChanged(videoSize: VideoSize) = listener.onVideoSizeChanged(videoSize)
    override fun onSurfaceSizeChanged(width: Int, height: Int) = listener.onSurfaceSizeChanged(width, height)
    override fun onRenderedFirstFrame() = listener.onRenderedFirstFrame()
    override fun onAudioSessionIdChanged(audioSessionId: Int) =
        listener.onAudioSessionIdChanged(audioSessionId)
    override fun onAudioAttributesChanged(audioAttributes: AudioAttributes) =
        listener.onAudioAttributesChanged(audioAttributes)
    override fun onVolumeChanged(volume: Float) = listener.onVolumeChanged(volume)
    override fun onSkipSilenceEnabledChanged(skipSilenceEnabled: Boolean) =
        listener.onSkipSilenceEnabledChanged(skipSilenceEnabled)
    override fun onCues(cues: List<Cue>) = listener.onCues(cues)
    override fun onCues(cueGroup: CueGroup) = listener.onCues(cueGroup)
    override fun onMetadata(metadata: Metadata) = listener.onMetadata(metadata)
    override fun onDeviceInfoChanged(deviceInfo: DeviceInfo) = listener.onDeviceInfoChanged(deviceInfo)
    override fun onDeviceVolumeChanged(volume: Int, muted: Boolean) =
        listener.onDeviceVolumeChanged(volume, muted)
}

internal class SessionPlayer(player: Player, private val engine: PlaybackEngine) : ForwardingPlayer(player) {
    private val listeners = mutableMapOf<Player.Listener, SessionListener>()

    @Synchronized
    override fun addListener(listener: Player.Listener) {
        if (listener in listeners) return
        val wrapper = SessionListener(listener)
        // 经父类注册，确保 onEvents 中的 player 仍为当前会话播放器。
        super.addListener(wrapper)
        listeners[listener] = wrapper
    }

    @Synchronized
    override fun removeListener(listener: Player.Listener) {
        val wrapper = listeners.remove(listener) ?: return
        super.removeListener(wrapper)
    }

    override fun getAvailableCommands() = SessionCommands.filter(super.getAvailableCommands())

    override fun isCommandAvailable(command: Int) =
        SessionCommands.available(command) { super.isCommandAvailable(it) }

    override fun prepare() = Unit // 仅引擎完成取源并装载后，才由 ExoOutput 调用底层 prepare。
    override fun play() = engine.play()
    override fun pause() = engine.pause()
    override fun stop() = engine.stop()
    override fun setPlayWhenReady(playWhenReady: Boolean) =
        if (playWhenReady) engine.play() else engine.pause()
    override fun seekToNext() = engine.next()
    override fun seekToPrevious() = engine.previous()
    override fun seekToNextMediaItem() = engine.next()
    override fun seekToPreviousMediaItem() = engine.previous()

    override fun seekBack() = engine.seekTo(currentPosition - seekBackIncrement)
    override fun seekForward() {
        val position = currentPosition
        val step = seekForwardIncrement
        engine.seekTo(if (position > Long.MAX_VALUE - step) Long.MAX_VALUE else position + step)
    }

    override fun seekToDefaultPosition() = engine.seekTo(0)
    override fun seekToDefaultPosition(mediaItemIndex: Int) {
        if (mediaItemIndex == currentMediaItemIndex) seekToDefaultPosition()
    }
    override fun seekTo(positionMs: Long) = engine.seekTo(positionMs)
    override fun seekTo(mediaItemIndex: Int, positionMs: Long) {
        if (mediaItemIndex == currentMediaItemIndex) engine.seekTo(positionMs)
    }
}
