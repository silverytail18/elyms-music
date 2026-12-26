package my.elyms.music.ui.queue

import java.util.UUID
import my.elyms.music.ui.theme.FilmAura
import my.elyms.music.domain.Availability
import my.elyms.music.domain.Downgrade
import my.elyms.music.domain.PlayerError
import my.elyms.music.domain.PlayerPhase
import my.elyms.music.domain.PlayerSnapshot
import my.elyms.music.domain.QueueEntryView
import my.elyms.music.domain.Refusal
import my.elyms.music.domain.RepeatMode
import my.elyms.music.ui.player.PREVIEW_BADGE_LABEL
import my.elyms.music.ui.player.UNKNOWN_ARTIST_NAME
import my.elyms.music.ui.player.UNKNOWN_TRACK_TITLE
import my.elyms.music.ui.player.formatDurationMs
import my.elyms.music.ui.player.qualityBadgeLabel

/**
 * Availability and error presentation for a single queue entry.
 *
 * Contract rules (`docs/t17-queue-contract.md` & SYNTHESIS §5):
 * - Unverified entries default to `Blocked(Refusal.UNCONFIRMED)` with `error == null`; they map
 *   to [Normal], stay clickable, and must never be dimmed or labeled as refused.
 * - Confirmed blocked entries or entries carrying a terminal [PlayerError] map to [Unavailable],
 *   are rendered dimmed with an explicit reason badge, and remain visible in the list.
 * - Only when `error.retryable` is true on the current entry does [Unavailable.canRetry] become
 *   true, exposing a manual retry action backed by `PlayerPort.play()`.
 */
sealed interface QueueAvailabilityPresentation {
    data object Normal : QueueAvailabilityPresentation

    data class Quality(
        val requestedLabel: String,
        val downgradeReason: Downgrade? = null,
        val downgradeReasonLabel: String? = null,
        val displayText: String = buildQualityDisplayText(requestedLabel, downgradeReasonLabel),
    ) : QueueAvailabilityPresentation {
        val label: String
            get() = requestedLabel

        val isDowngraded: Boolean
            get() = downgradeReason != null
    }

    data class Preview(
        val label: String = PREVIEW_BADGE_LABEL,
        val rangeLabel: String,
        val displayText: String = "$label $rangeLabel",
    ) : QueueAvailabilityPresentation

    data class Unavailable(
        val reasonLabel: String,
        val canRetry: Boolean,
    ) : QueueAvailabilityPresentation
}

/**
 * Returns the final user-visible badge text for [presentation], or null when no badge is shown.
 * Shared by Compose rendering and JVM unit tests so rendered text stays in lockstep with tests.
 */
fun availabilityBadgeText(presentation: QueueAvailabilityPresentation): String? = when (presentation) {
    QueueAvailabilityPresentation.Normal -> null
    is QueueAvailabilityPresentation.Quality -> presentation.displayText
    is QueueAvailabilityPresentation.Preview -> presentation.displayText
    is QueueAvailabilityPresentation.Unavailable -> presentation.reasonLabel
}

internal fun buildQualityDisplayText(
    requestedLabel: String,
    downgradeReasonLabel: String?,
): String = if (downgradeReasonLabel != null) {
    "请求$requestedLabel · 实际可用（$downgradeReasonLabel）"
} else {
    requestedLabel
}

/**
 * Single rendered row in the queue list.
 */
data class QueueEntryUiState(
    val entryId: UUID,
    val originalIndex: Int,
    val displayIndex: Int,
    val title: String,
    val artist: String,
    val coverKey: String?,
    val hasMetadata: Boolean,
    val isCurrent: Boolean,
    val isActivelyPlaying: Boolean,
    val isBusy: Boolean,
    val availability: QueueAvailabilityPresentation,
    val isBeingDragged: Boolean = false,
    val aura: FilmAura = FilmAura.forSong(entryId.toString()),
) {
    val isUnavailable: Boolean
        get() = availability is QueueAvailabilityPresentation.Unavailable

    val isDimmed: Boolean
        get() = isUnavailable

    val canRetry: Boolean
        get() = (availability as? QueueAvailabilityPresentation.Unavailable)?.canRetry == true

    /**
     * Current unavailable entries that are not retryable must not trigger playback when tapped.
     * Non-current entries (including unconfirmed ones) remain clickable to support jumpTo.
     */
    val isRowClickable: Boolean
        get() = !isCurrent || !isUnavailable || canRetry
}

/**
 * Playback mode presentation read exclusively from [PlayerSnapshot].
 *
 * Per `docs/t17-queue-contract.md`, `QueuePort.move` remains enabled in shuffle mode because it
 * reorders the edit order while preserving the shuffle playback order without reloading.
 */
data class QueueModeUiState(
    val repeatMode: RepeatMode = RepeatMode.OFF,
    val shuffle: Boolean = false,
) {
    val repeatLabel: String
        get() = when (repeatMode) {
            RepeatMode.OFF -> "顺序播放"
            RepeatMode.ALL -> "列表循环"
            RepeatMode.ONE -> "单曲循环"
        }

    val shuffleLabel: String
        get() = if (shuffle) "随机已开" else "随机已关"

    val reorderHint: String?
        get() = if (shuffle) {
            "随机播放已开：拖动仅调整列表顺序，不改变当前随机播放顺序"
        } else {
            null
        }
}

/**
 * UI-side delayed-commit removal pending undo.
 *
 * While active, the entry is hidden from the visible list without calling `QueuePort.remove`.
 * If the user taps undo before [deadlineMs], the entry is restored with zero side effects.
 * If the window expires, the user dismisses the banner, leaves the page, or starts another
 * structural edit, `QueuePort.remove(entryId)` is committed.
 * If the process is killed before commit, the entry remains unremoved (accepted per coordinator ruling).
 */
data class PendingRemovalUiState(
    val entryId: UUID,
    val title: String,
    val artist: String,
    val originalIndex: Int,
    val deadlineMs: Long,
)

/**
 * Local drag preview metadata while the user is reordering an item.
 * Actual order changes are only committed on release via `QueuePort.move(fromIndex, toIndex)`.
 */
data class QueueDragUiState(
    val entryId: UUID,
    val fromIndex: Int,
    val toIndex: Int,
)

/**
 * One-shot auto-scroll request emitted strictly when entering the queue, on track switches
 * outside user-scroll cooldown, or on explicit "locate current" taps.
 */
data class QueueScrollRequest(
    val token: Long,
    val targetIndex: Int,
)

/**
 * Auto-scroll follow state adhering to the user-scroll-first principle (consistent with lyrics page).
 */
data class QueueScrollFollowUiState(
    val currentEntryId: UUID? = null,
    val currentVisibleIndex: Int? = null,
    val userScrolling: Boolean = false,
    val autoFollowSuspendedUntilMs: Long? = null,
    val scrollRequestToken: Long = 0L,
    val scrollRequest: QueueScrollRequest? = null,
    val showLocateCurrentButton: Boolean = false,
)

/**
 * Pure scroll consumption decision shared by Compose and JVM unit tests.
 * Returns the [QueueScrollRequest] to execute ONLY when [scrollFollow.scrollRequest] carries a
 * token strictly newer than [lastHandledToken]; otherwise returns null so cooldown track switches
 * or drag previews crossing the current row never trigger a scroll.
 */
fun resolveNextScrollTarget(
    scrollFollow: QueueScrollFollowUiState,
    lastHandledToken: Long,
): QueueScrollRequest? {
    val request = scrollFollow.scrollRequest ?: return null
    if (request.token <= lastHandledToken) return null
    if (request.targetIndex < 0) return null
    return request
}

/**
 * Queue list body states.
 *
 * Note on Error state: `QueuePort.observe` has no stream-level error channel; per-track terminal
 * playback errors are surfaced on the active [QueueEntryUiState]. Empty queues render [Empty]
 * with descriptive copy, while [Error] is reserved for explicit upstream failure injection.
 */
sealed interface QueueContentState {
    data class Loading(
        val message: String = QUEUE_LOADING_MESSAGE,
    ) : QueueContentState

    data class Empty(
        val message: String = QUEUE_EMPTY_MESSAGE,
        val hasPendingRemoval: Boolean = false,
    ) : QueueContentState

    data class Error(
        val message: String,
    ) : QueueContentState

    data class Content(
        val items: List<QueueEntryUiState>,
        val isSingleItem: Boolean,
    ) : QueueContentState {
        val canReorder: Boolean
            get() = items.size > 1
    }
}

data class QueueUiState(
    val contentState: QueueContentState = QueueContentState.Loading(),
    val totalCount: Int = 0,
    val mode: QueueModeUiState = QueueModeUiState(),
    val pendingRemoval: PendingRemovalUiState? = null,
    val activeDrag: QueueDragUiState? = null,
    val scrollFollow: QueueScrollFollowUiState = QueueScrollFollowUiState(),
) {
    val canReorder: Boolean
        get() = (contentState as? QueueContentState.Content)?.canReorder == true
}

/**
 * 队列抽屉空态与按钮可用性映射（§3.7 / §4.2）：
 * - 空队列时「清空」与循环/随机模式快切芯片进入规范禁用态（opacity 0.38 + saturate 0.4 + 阻断点击）；
 * - 纯空态（无待撤销末曲）下按宿主能力呈现「载入精选队列」引导按钮。
 */
data class QueueDrawerActionsState(
    val canClear: Boolean,
    val canToggleRepeat: Boolean,
    val canToggleShuffle: Boolean,
    val showLoadFeaturedAction: Boolean,
)

fun QueueUiState.toDrawerActionsState(hasFeaturedAction: Boolean = true): QueueDrawerActionsState {
    val hasContent = contentState is QueueContentState.Content
    val emptyWithoutPendingUndo = contentState is QueueContentState.Empty && !contentState.hasPendingRemoval
    return QueueDrawerActionsState(
        canClear = hasContent,
        canToggleRepeat = hasContent,
        canToggleShuffle = hasContent,
        showLoadFeaturedAction = emptyWithoutPendingUndo && hasFeaturedAction,
    )
}

const val QUEUE_LOADING_MESSAGE = "正在载入播放队列…"
const val QUEUE_EMPTY_MESSAGE = "当前播放队列为空"
const val QUEUE_EMPTY_PENDING_UNDO_MESSAGE = "已从队列移出最后一首，可点击下方撤销恢复"

/**
 * Pure presentation mapper combining [queueEntries], [playerSnapshot], and optional UI-local
 * [pendingRemoval] / [activeDrag] states into [QueueUiState].
 */
fun mapQueueUiState(
    queueEntries: List<QueueEntryView>,
    playerSnapshot: PlayerSnapshot,
    isStarted: Boolean,
    pendingRemoval: PendingRemovalUiState? = null,
    activeDrag: QueueDragUiState? = null,
    scrollFollow: QueueScrollFollowUiState = QueueScrollFollowUiState(),
    errorMessage: String? = null,
): QueueUiState {
    val mode = QueueModeUiState(
        repeatMode = playerSnapshot.repeatMode,
        shuffle = playerSnapshot.shuffle,
    )

    if (errorMessage != null) {
        return QueueUiState(
            contentState = QueueContentState.Error(errorMessage),
            totalCount = 0,
            mode = mode,
            pendingRemoval = pendingRemoval,
            activeDrag = null,
            scrollFollow = scrollFollow.copy(
                currentEntryId = null,
                currentVisibleIndex = null,
                scrollRequest = null,
                showLocateCurrentButton = false,
            ),
        )
    }

    if (!isStarted) {
        return QueueUiState(
            contentState = QueueContentState.Loading(),
            totalCount = 0,
            mode = mode,
            pendingRemoval = null,
            activeDrag = null,
            scrollFollow = scrollFollow,
        )
    }

    // Apply local drag preview order without mutating contract snapshot.
    val previewEntries = applyDragPreview(queueEntries, activeDrag)

    // Filter out pending delayed-commit removal for visual hiding during undo window.
    val visibleEntries = if (pendingRemoval != null) {
        previewEntries.filterNot { it.entryId == pendingRemoval.entryId }
    } else {
        previewEntries
    }

    val originalIndexById = queueEntries.withIndex().associate { (index, entry) -> entry.entryId to index }

    val mappedItems = visibleEntries.mapIndexed { displayIndex, entry ->
        mapQueueEntryUiState(
            entry = entry,
            originalIndex = originalIndexById[entry.entryId] ?: displayIndex,
            displayIndex = displayIndex,
            playerSnapshot = playerSnapshot,
            isBeingDragged = activeDrag?.entryId == entry.entryId,
        )
    }

    val currentVisibleIndex = mappedItems.indexOfFirst { it.isCurrent }.takeIf { it >= 0 }
    val currentEntryId = currentVisibleIndex?.let { mappedItems[it].entryId }
    val updatedScrollFollow = scrollFollow.copy(
        currentEntryId = currentEntryId,
        currentVisibleIndex = currentVisibleIndex,
        showLocateCurrentButton = currentVisibleIndex != null && scrollFollow.showLocateCurrentButton,
    )

    val contentState = if (mappedItems.isEmpty()) {
        val hasPending = pendingRemoval != null
        QueueContentState.Empty(
            message = if (hasPending) QUEUE_EMPTY_PENDING_UNDO_MESSAGE else QUEUE_EMPTY_MESSAGE,
            hasPendingRemoval = hasPending,
        )
    } else {
        QueueContentState.Content(
            items = mappedItems,
            isSingleItem = mappedItems.size == 1,
        )
    }

    return QueueUiState(
        contentState = contentState,
        totalCount = mappedItems.size,
        mode = mode,
        pendingRemoval = pendingRemoval,
        activeDrag = activeDrag,
        scrollFollow = updatedScrollFollow,
    )
}

internal fun mapQueueEntryUiState(
    entry: QueueEntryView,
    originalIndex: Int,
    displayIndex: Int,
    playerSnapshot: PlayerSnapshot,
    isBeingDragged: Boolean,
): QueueEntryUiState {
    val info = entry.trackInfo
    val title = info?.title?.takeIf { it.isNotBlank() } ?: UNKNOWN_TRACK_TITLE
    val artist = info?.artist?.takeIf { it.isNotBlank() } ?: UNKNOWN_ARTIST_NAME
    val matchesPlayer = entry.isCurrent && playerSnapshot.entryId == entry.entryId
    val isActivelyPlaying = matchesPlayer && playerSnapshot.isPlaying
    val isBusy = matchesPlayer && (
        playerSnapshot.phase == PlayerPhase.Preparing ||
            playerSnapshot.phase == PlayerPhase.Buffering
        )

    val availabilityPresentation = mapQueueAvailabilityPresentation(
        entry = entry,
        playerSnapshot = playerSnapshot,
    )

    return QueueEntryUiState(
        entryId = entry.entryId,
        originalIndex = originalIndex,
        displayIndex = displayIndex,
        title = title,
        artist = artist,
        coverKey = info?.coverKey,
        hasMetadata = info != null,
        isCurrent = entry.isCurrent,
        isActivelyPlaying = isActivelyPlaying,
        isBusy = isBusy,
        availability = availabilityPresentation,
        isBeingDragged = isBeingDragged,
        aura = FilmAura.forSong(info?.trackId?.toString() ?: entry.entryId.toString()),
    )
}

/**
 * Resolves the effective terminal [PlayerError] for [entry] against [playerSnapshot].
 *
 * Because `QueuePort` and `PlayerPort` sample independently every 200 ms without atomic delivery,
 * the two snapshots for the same current [QueueEntryView.entryId] can temporarily disagree:
 * - A non-retryable terminal error (`!retryable`, e.g. `REFUSED`, `DECRYPTION`, `DECODE`, `UNKNOWN`)
 *   always takes precedence over a retryable error (`NETWORK`), so a stale `NETWORK` frame on one
 *   side can never overwrite a non-retryable terminal error on the other.
 * - When both sides report distinct non-retryable errors, the player-side error takes precedence.
 * - When only one side reports an error (or both agree), that error is returned.
 */
internal fun resolveEffectiveError(
    entry: QueueEntryView,
    playerSnapshot: PlayerSnapshot,
): PlayerError? {
    val queueError = entry.error
    val playerError = if (
        entry.isCurrent &&
        playerSnapshot.entryId == entry.entryId &&
        playerSnapshot.phase == PlayerPhase.Error
    ) {
        playerSnapshot.error
    } else {
        null
    }

    return when {
        queueError == null -> playerError
        playerError == null -> queueError
        queueError == playerError -> queueError
        !playerError.retryable && queueError.retryable -> playerError
        !queueError.retryable && playerError.retryable -> queueError
        else -> playerError
    }
}

/**
 * Single shared retry eligibility predicate used by both presentation mapping and command dispatch.
 * An entry is retryable only when it is current, matches the player's current entry ID (when set),
 * and its conflict-resolved effective error is retryable.
 */
internal fun isEntryRetryable(
    entry: QueueEntryView,
    playerSnapshot: PlayerSnapshot,
): Boolean {
    if (!entry.isCurrent) return false
    if (playerSnapshot.entryId != null && playerSnapshot.entryId != entry.entryId) return false
    return resolveEffectiveError(entry = entry, playerSnapshot = playerSnapshot)?.retryable == true
}

internal fun mapQueueAvailabilityPresentation(
    entry: QueueEntryView,
    playerSnapshot: PlayerSnapshot = PlayerSnapshot(),
): QueueAvailabilityPresentation {
    val effectiveError = resolveEffectiveError(entry = entry, playerSnapshot = playerSnapshot)
    val availability = entry.availability

    if (effectiveError != null) {
        val matchesPlayerError = entry.isCurrent &&
            playerSnapshot.entryId == entry.entryId &&
            playerSnapshot.phase == PlayerPhase.Error
        val playerRefusal = if (matchesPlayerError) {
            (playerSnapshot.availability as? Availability.Blocked)?.reason
        } else {
            null
        }
        val queueRefusal = (availability as? Availability.Blocked)?.reason
        // When effectiveError came from playerSnapshot overriding a stale/absent queue error,
        // do not reuse the stale queue-side refusal (e.g. Refusal.NETWORK) to label REFUSED.
        val refusal = if (entry.error == effectiveError) {
            queueRefusal?.takeIf { it != Refusal.UNCONFIRMED } ?: playerRefusal
        } else {
            playerRefusal
        }
        return QueueAvailabilityPresentation.Unavailable(
            reasonLabel = mapUnavailableReasonLabel(error = effectiveError, refusal = refusal),
            canRetry = isEntryRetryable(entry = entry, playerSnapshot = playerSnapshot),
        )
    }

    return when (availability) {
        is Availability.Full -> {
            val requestedLabel = qualityBadgeLabel(availability.requested)
            val downgradeReasonLabel = availability.reason?.let(::mapDowngradeReasonLabel)
            QueueAvailabilityPresentation.Quality(
                requestedLabel = requestedLabel,
                downgradeReason = availability.reason,
                downgradeReasonLabel = downgradeReasonLabel,
            )
        }

        is Availability.Preview -> QueueAvailabilityPresentation.Preview(
            label = PREVIEW_BADGE_LABEL,
            rangeLabel = "${formatDurationMs(availability.startMs)} - ${formatDurationMs(availability.endMs)}",
        )

        is Availability.Blocked -> {
            if (availability.reason == Refusal.UNCONFIRMED) {
                QueueAvailabilityPresentation.Normal
            } else {
                QueueAvailabilityPresentation.Unavailable(
                    reasonLabel = mapRefusalReasonLabel(availability.reason),
                    canRetry = false,
                )
            }
        }
    }
}

internal fun mapDowngradeReasonLabel(reason: Downgrade): String = when (reason) {
    Downgrade.TIER_UNAVAILABLE -> "档位不可用已降档"
    Downgrade.ACCOUNT_LIMIT -> "账号权益受限已降档"
}

private fun mapUnavailableReasonLabel(
    error: PlayerError,
    refusal: Refusal?,
): String = when (error) {
    PlayerError.NETWORK -> "网络异常"
    PlayerError.REFUSED -> refusal?.takeIf { it != Refusal.UNCONFIRMED }?.let(::mapRefusalReasonLabel)
        ?: "暂无播放权益"
    PlayerError.DECRYPTION -> "解密失败"
    PlayerError.DECODE -> "格式不支持"
    PlayerError.UNKNOWN -> "播放异常"
}

private fun mapRefusalReasonLabel(refusal: Refusal): String = when (refusal) {
    Refusal.REGION -> "地区受限"
    Refusal.REMOVED -> "已下架"
    Refusal.PAYMENT -> "需会员权益"
    Refusal.NETWORK -> "网络异常"
    Refusal.CHALLENGE -> "需安全验证"
    Refusal.MISSING -> "资源缺失"
    Refusal.UNKNOWN -> "暂不可播"
    Refusal.UNCONFIRMED -> "待确认"
}

internal fun applyDragPreview(
    entries: List<QueueEntryView>,
    activeDrag: QueueDragUiState?,
): List<QueueEntryView> {
    if (activeDrag == null || entries.size <= 1) return entries
    val from = activeDrag.fromIndex
    val to = activeDrag.toIndex
    if (from !in entries.indices || to !in entries.indices || from == to) return entries
    if (entries[from].entryId != activeDrag.entryId) return entries
    val mutable = entries.toMutableList()
    val moved = mutable.removeAt(from)
    mutable.add(to, moved)
    return mutable
}
