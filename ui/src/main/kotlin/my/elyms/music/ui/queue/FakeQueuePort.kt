package my.elyms.music.ui.queue

import java.util.UUID
import my.elyms.music.domain.Availability
import my.elyms.music.domain.PlayerTrackInfo
import my.elyms.music.domain.Quality
import my.elyms.music.domain.QueueEntryView
import my.elyms.music.domain.QueuePort
import my.elyms.music.domain.Snapshot

/**
 * Recorded command invocation against [FakeQueuePort], exposed for unit test assertions.
 */
sealed interface QueuePortCommand {
    data class JumpTo(val entryId: UUID) : QueuePortCommand
    data class Move(val fromIndex: Int, val toIndex: Int) : QueuePortCommand
    data class Remove(val entryId: UUID) : QueuePortCommand
}

/**
 * In-memory fake [QueuePort] for UI previews and JVM unit tests.
 *
 * Contract semantics aligned with `docs/t17-queue-contract.md`:
 * - Stores an immutable [Snapshot] of [QueueEntryView].
 * - [observe] registers a listener and synchronously delivers the current frame; closing removes it.
 * - [jumpTo], [move], and [remove] record their arguments and return test-configured acceptance
 *   results without auto-mutating the snapshot; tests explicitly push subsequent frames via [emit],
 *   with value-equality deduplication.
 * - Playback mode (repeat/shuffle) is intentionally absent and driven by `FakePlayerPort`.
 */
class FakeQueuePort(
    initialSnapshot: Snapshot<QueueEntryView> = Snapshot(emptyList()),
    var jumpToHandler: (UUID) -> Boolean = { true },
    var moveHandler: (Int, Int) -> Boolean = { _, _ -> true },
    var removeHandler: (UUID) -> Boolean = { true },
) : QueuePort {

    private class Subscription(
        val listener: (Snapshot<QueueEntryView>) -> Unit,
        var active: Boolean = true,
    )

    private var currentSnapshot: Snapshot<QueueEntryView> = initialSnapshot
    private val subscriptions = mutableListOf<Subscription>()
    private val commands = mutableListOf<QueuePortCommand>()

    val recordedCommands: List<QueuePortCommand>
        get() = commands.toList()

    val activeObserverCount: Int
        get() = subscriptions.size

    fun clearRecordedCommands() {
        commands.clear()
    }

    override fun snapshot(): Snapshot<QueueEntryView> = currentSnapshot

    override fun observe(listener: (Snapshot<QueueEntryView>) -> Unit): AutoCloseable {
        val subscription = Subscription(listener)
        subscriptions += subscription
        listener(currentSnapshot)
        return AutoCloseable {
            if (subscription.active) {
                subscription.active = false
                subscriptions.remove(subscription)
            }
        }
    }

    override fun jumpTo(entryId: UUID): Boolean {
        commands += QueuePortCommand.JumpTo(entryId)
        return jumpToHandler(entryId)
    }

    override fun move(fromIndex: Int, toIndex: Int): Boolean {
        commands += QueuePortCommand.Move(fromIndex, toIndex)
        return moveHandler(fromIndex, toIndex)
    }

    override fun remove(entryId: UUID): Boolean {
        commands += QueuePortCommand.Remove(entryId)
        return removeHandler(entryId)
    }

    /**
     * Pushes a new [Snapshot]. Duplicate snapshots equal to the current value are suppressed
     * without notifying observers, matching [QueuePort.observe] contract semantics.
     */
    fun emit(snapshot: Snapshot<QueueEntryView>): Boolean {
        if (snapshot == currentSnapshot) return false
        currentSnapshot = snapshot
        val activeSubscriptions = subscriptions.toList()
        for (subscription in activeSubscriptions) {
            if (subscription.active) {
                subscription.listener(snapshot)
            }
        }
        return true
    }

    fun update(transform: (Snapshot<QueueEntryView>) -> Snapshot<QueueEntryView>): Boolean =
        emit(transform(currentSnapshot))

    companion object {
        val SAMPLE_ENTRY_ID_1: UUID = UUID.fromString("11111111-2222-3333-4444-555555555555")
        val SAMPLE_ENTRY_ID_2: UUID = UUID.fromString("22222222-3333-4444-5555-666666666666")
        val SAMPLE_ENTRY_ID_3: UUID = UUID.fromString("33333333-4444-5555-6666-777777777777")

        val SAMPLE_TRACK_1 = PlayerTrackInfo(
            trackId = 1001L,
            mediaId = "demo_media_1001",
            title = "星海航线",
            artist = "示例歌手甲",
            album = "夜航测试集",
            coverKey = "cover_demo_1001",
        )

        val SAMPLE_TRACK_2 = PlayerTrackInfo(
            trackId = 1002L,
            mediaId = "demo_media_1002",
            title = "月光码头",
            artist = "示例歌手乙",
            album = "夜航测试集",
            coverKey = "cover_demo_1002",
        )

        val SAMPLE_TRACK_3 = PlayerTrackInfo(
            trackId = 1003L,
            mediaId = "demo_media_1003",
            title = "风起云涌",
            artist = "示例歌手丙",
            album = "夜航测试集",
            coverKey = "cover_demo_1003",
        )

        fun sampleEmpty(): FakeQueuePort = FakeQueuePort(Snapshot(emptyList()))

        fun sampleSingle(): FakeQueuePort = FakeQueuePort(
            Snapshot(
                listOf(
                    QueueEntryView(
                        entryId = SAMPLE_ENTRY_ID_1,
                        trackInfo = SAMPLE_TRACK_1,
                        isCurrent = true,
                        availability = Availability.Full(Quality.SQ, reason = null),
                    ),
                ),
            ),
        )

        fun sampleMulti(): FakeQueuePort = FakeQueuePort(
            Snapshot(
                listOf(
                    QueueEntryView(
                        entryId = SAMPLE_ENTRY_ID_1,
                        trackInfo = SAMPLE_TRACK_1,
                        isCurrent = true,
                        availability = Availability.Full(Quality.SQ, reason = null),
                    ),
                    QueueEntryView(
                        entryId = SAMPLE_ENTRY_ID_2,
                        trackInfo = SAMPLE_TRACK_2,
                        isCurrent = false,
                    ),
                    QueueEntryView(
                        entryId = SAMPLE_ENTRY_ID_3,
                        trackInfo = SAMPLE_TRACK_3,
                        isCurrent = false,
                    ),
                ),
            ),
        )
    }
}
