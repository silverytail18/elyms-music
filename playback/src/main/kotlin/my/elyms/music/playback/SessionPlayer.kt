package my.elyms.music.playback

import androidx.media3.common.ForwardingPlayer
import androidx.media3.common.Player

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
}

internal class SessionPlayer(player: Player, private val engine: PlaybackEngine) : ForwardingPlayer(player) {
    override fun getAvailableCommands(): Player.Commands {
        val builder = super.getAvailableCommands().buildUpon()
        SessionCommands.adjust({ builder.remove(it) }, { builder.add(it) })
        return builder.build()
    }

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
