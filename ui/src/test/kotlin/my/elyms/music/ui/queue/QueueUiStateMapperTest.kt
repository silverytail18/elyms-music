package my.elyms.music.ui.queue

import java.util.UUID
import my.elyms.music.domain.Availability
import my.elyms.music.domain.Downgrade
import my.elyms.music.domain.PlayerError
import my.elyms.music.domain.PlayerPhase
import my.elyms.music.domain.PlayerSnapshot
import my.elyms.music.domain.PlayerTrackInfo
import my.elyms.music.domain.Quality
import my.elyms.music.domain.QueueEntryView
import my.elyms.music.domain.Refusal
import my.elyms.music.domain.RepeatMode
import my.elyms.music.ui.player.UNKNOWN_ARTIST_NAME
import my.elyms.music.ui.player.UNKNOWN_TRACK_TITLE
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class QueueUiStateMapperTest {

    private val id1: UUID = UUID.fromString("11111111-1111-1111-1111-111111111111")
    private val id2: UUID = UUID.fromString("22222222-2222-2222-2222-222222222222")
    private val id3: UUID = UUID.fromString("33333333-3333-3333-3333-333333333333")

    private val track1 = PlayerTrackInfo(
        trackId = 101L,
        mediaId = "media_101",
        title = "第一首",
        artist = "歌手甲",
        album = "专辑甲",
        coverKey = "cover_101",
    )

    private val track2 = PlayerTrackInfo(
        trackId = 102L,
        mediaId = "media_102",
        title = "第二首",
        artist = "歌手乙",
        album = "专辑乙",
        coverKey = "cover_102",
    )

    @Test
    fun mapsLoadingEmptySingleAndMultiStates() {
        val loading = mapQueueUiState(
            queueEntries = emptyList(),
            playerSnapshot = PlayerSnapshot(),
            isStarted = false,
        )
        assertTrue(loading.contentState is QueueContentState.Loading)
        assertFalse(loading.canReorder)

        val empty = mapQueueUiState(
            queueEntries = emptyList(),
            playerSnapshot = PlayerSnapshot(),
            isStarted = true,
        )
        val emptyBody = empty.contentState as QueueContentState.Empty
        assertEquals(QUEUE_EMPTY_MESSAGE, emptyBody.message)
        assertFalse(emptyBody.hasPendingRemoval)
        assertEquals(0, empty.totalCount)

        val single = mapQueueUiState(
            queueEntries = listOf(QueueEntryView(id1, track1, isCurrent = true)),
            playerSnapshot = PlayerSnapshot(entryId = id1, phase = PlayerPhase.Playing),
            isStarted = true,
        )
        val singleBody = single.contentState as QueueContentState.Content
        assertTrue(singleBody.isSingleItem)
        assertFalse(singleBody.canReorder)
        assertFalse(single.canReorder)
        assertEquals(1, single.totalCount)
        assertTrue(singleBody.items.single().isCurrent)
        assertTrue(singleBody.items.single().isActivelyPlaying)

        val multi = mapQueueUiState(
            queueEntries = listOf(
                QueueEntryView(id1, track1, isCurrent = true),
                QueueEntryView(id2, track2, isCurrent = false),
            ),
            playerSnapshot = PlayerSnapshot(entryId = id1, phase = PlayerPhase.Paused),
            isStarted = true,
        )
        val multiBody = multi.contentState as QueueContentState.Content
        assertFalse(multiBody.isSingleItem)
        assertTrue(multiBody.canReorder)
        assertTrue(multi.canReorder)
        assertEquals(2, multi.totalCount)
        assertFalse(multiBody.items[0].isActivelyPlaying)
    }

    @Test
    fun mapsMetadataFallbackAndDuplicateTrackEntriesDistinctly() {
        val state = mapQueueUiState(
            queueEntries = listOf(
                QueueEntryView(id1, track1, isCurrent = false),
                QueueEntryView(id2, track1, isCurrent = true),
                QueueEntryView(id3, null, isCurrent = false),
            ),
            playerSnapshot = PlayerSnapshot(entryId = id2, phase = PlayerPhase.Buffering),
            isStarted = true,
        )
        val items = (state.contentState as QueueContentState.Content).items
        assertEquals(listOf(id1, id2, id3), items.map { it.entryId })
        assertFalse(items[0].isCurrent)
        assertTrue(items[1].isCurrent)
        assertTrue(items[1].isBusy)
        assertEquals("cover_101", items[1].coverKey)

        assertFalse(items[2].hasMetadata)
        assertEquals(UNKNOWN_TRACK_TITLE, items[2].title)
        assertEquals(UNKNOWN_ARTIST_NAME, items[2].artist)
        assertNull(items[2].coverKey)
    }

    @Test
    fun mapsAvailabilityAndDimmedUnavailableReasonsWithoutHidingEntries() {
        val unconfirmed = QueueEntryView(
            entryId = id1,
            trackInfo = track1,
            isCurrent = false,
            availability = Availability.Blocked(Refusal.UNCONFIRMED),
            error = null,
        )
        val regionRefused = QueueEntryView(
            entryId = id2,
            trackInfo = track2,
            isCurrent = true,
            availability = Availability.Blocked(Refusal.REGION),
            error = PlayerError.REFUSED,
        )
        val retryableNetwork = QueueEntryView(
            entryId = id3,
            trackInfo = track1,
            isCurrent = true,
            availability = Availability.Blocked(Refusal.NETWORK),
            error = PlayerError.NETWORK,
        )

        val unconfirmedMapped = mapQueueEntryUiState(unconfirmed, 0, 0, PlayerSnapshot(), false)
        assertEquals(QueueAvailabilityPresentation.Normal, unconfirmedMapped.availability)
        assertNull(availabilityBadgeText(unconfirmedMapped.availability))
        assertFalse(unconfirmedMapped.isDimmed)
        assertFalse(unconfirmedMapped.canRetry)
        assertTrue(unconfirmedMapped.isRowClickable)

        val refusedMapped = mapQueueEntryUiState(
            regionRefused,
            1,
            1,
            PlayerSnapshot(entryId = id2, phase = PlayerPhase.Error, error = PlayerError.REFUSED),
            false,
        )
        assertTrue(refusedMapped.isDimmed)
        assertFalse(refusedMapped.canRetry)
        assertFalse(refusedMapped.isRowClickable)
        val refusedAvail = refusedMapped.availability as QueueAvailabilityPresentation.Unavailable
        assertEquals("地区受限", refusedAvail.reasonLabel)
        assertEquals("地区受限", availabilityBadgeText(refusedAvail))

        val networkMapped = mapQueueEntryUiState(
            retryableNetwork,
            2,
            2,
            PlayerSnapshot(entryId = id3, phase = PlayerPhase.Error, error = PlayerError.NETWORK),
            false,
        )
        assertTrue(networkMapped.isDimmed)
        assertTrue(networkMapped.canRetry)
        assertTrue(networkMapped.isRowClickable)
        val networkAvail = networkMapped.availability as QueueAvailabilityPresentation.Unavailable
        assertEquals("网络异常", networkAvail.reasonLabel)
        assertEquals("网络异常", availabilityBadgeText(networkAvail))

        val fullNoDowngrade = mapQueueEntryUiState(
            QueueEntryView(
                entryId = id1,
                trackInfo = track1,
                isCurrent = true,
                availability = Availability.Full(Quality.SQ, reason = null),
            ),
            0,
            0,
            PlayerSnapshot(entryId = id1),
            false,
        )
        val fullNoDowngradeAvail = fullNoDowngrade.availability as QueueAvailabilityPresentation.Quality
        assertEquals("SQ", fullNoDowngradeAvail.requestedLabel)
        assertNull(fullNoDowngradeAvail.downgradeReason)
        assertNull(fullNoDowngradeAvail.downgradeReasonLabel)
        assertFalse(fullNoDowngradeAvail.isDowngraded)
        assertEquals("SQ", fullNoDowngradeAvail.displayText)
        assertEquals("SQ", availabilityBadgeText(fullNoDowngradeAvail))

        val fullTierDowngraded = mapQueueEntryUiState(
            QueueEntryView(
                entryId = id1,
                trackInfo = track1,
                isCurrent = true,
                availability = Availability.Full(Quality.SQ, Downgrade.TIER_UNAVAILABLE),
            ),
            0,
            0,
            PlayerSnapshot(entryId = id1),
            false,
        )
        val tierAvail = fullTierDowngraded.availability as QueueAvailabilityPresentation.Quality
        assertEquals("SQ", tierAvail.requestedLabel)
        assertEquals(Downgrade.TIER_UNAVAILABLE, tierAvail.downgradeReason)
        assertEquals("档位不可用已降档", tierAvail.downgradeReasonLabel)
        assertTrue(tierAvail.isDowngraded)
        assertEquals("请求SQ · 实际可用（档位不可用已降档）", tierAvail.displayText)
        assertEquals("请求SQ · 实际可用（档位不可用已降档）", availabilityBadgeText(tierAvail))
        assertFalse(fullTierDowngraded.isDimmed)

        val fullAccountDowngraded = mapQueueEntryUiState(
            QueueEntryView(
                entryId = id1,
                trackInfo = track1,
                isCurrent = true,
                availability = Availability.Full(Quality.HQ, Downgrade.ACCOUNT_LIMIT),
            ),
            0,
            0,
            PlayerSnapshot(entryId = id1),
            false,
        )
        val accountAvail = fullAccountDowngraded.availability as QueueAvailabilityPresentation.Quality
        assertEquals("HQ", accountAvail.requestedLabel)
        assertEquals(Downgrade.ACCOUNT_LIMIT, accountAvail.downgradeReason)
        assertEquals("账号权益受限已降档", accountAvail.downgradeReasonLabel)
        assertTrue(accountAvail.isDowngraded)
        assertEquals("请求HQ · 实际可用（账号权益受限已降档）", accountAvail.displayText)
        assertEquals("请求HQ · 实际可用（账号权益受限已降档）", availabilityBadgeText(accountAvail))
        assertFalse(fullAccountDowngraded.isDimmed)

        val previewMapped = mapQueueEntryUiState(
            QueueEntryView(
                entryId = id1,
                trackInfo = track1,
                isCurrent = true,
                availability = Availability.Preview(startMs = 20_000L, endMs = 50_000L),
            ),
            0,
            0,
            PlayerSnapshot(entryId = id1),
            false,
        )
        val previewAvail = previewMapped.availability as QueueAvailabilityPresentation.Preview
        assertEquals("试听", previewAvail.label)
        assertEquals("00:20 - 00:50", previewAvail.rangeLabel)
        assertEquals("试听 00:20 - 00:50", previewAvail.displayText)
        assertEquals("试听 00:20 - 00:50", availabilityBadgeText(previewAvail))
        assertFalse(previewMapped.isDimmed)
    }

    @Test
    fun mapsShuffleModeReorderHintAndRepeatLabelsFromPlayerSnapshot() {
        val shuffleOn = mapQueueUiState(
            queueEntries = listOf(
                QueueEntryView(id1, track1, isCurrent = true),
                QueueEntryView(id2, track2, isCurrent = false),
            ),
            playerSnapshot = PlayerSnapshot(repeatMode = RepeatMode.ALL, shuffle = true),
            isStarted = true,
        )
        assertEquals("列表循环", shuffleOn.mode.repeatLabel)
        assertEquals("随机已开", shuffleOn.mode.shuffleLabel)
        assertNotNull(shuffleOn.mode.reorderHint)
        assertTrue(shuffleOn.canReorder)

        val shuffleOff = mapQueueUiState(
            queueEntries = listOf(
                QueueEntryView(id1, track1, isCurrent = true),
                QueueEntryView(id2, track2, isCurrent = false),
            ),
            playerSnapshot = PlayerSnapshot(repeatMode = RepeatMode.ONE, shuffle = false),
            isStarted = true,
        )
        assertEquals("单曲循环", shuffleOff.mode.repeatLabel)
        assertEquals("随机已关", shuffleOff.mode.shuffleLabel)
        assertNull(shuffleOff.mode.reorderHint)
    }

    @Test
    fun mapsPendingRemovalOnLastItemToPendingEmptyState() {
        val pending = PendingRemovalUiState(
            entryId = id1,
            title = "第一首",
            artist = "歌手甲",
            originalIndex = 0,
            deadlineMs = 5_000L,
        )
        val state = mapQueueUiState(
            queueEntries = listOf(QueueEntryView(id1, track1, isCurrent = true)),
            playerSnapshot = PlayerSnapshot(entryId = id1),
            isStarted = true,
            pendingRemoval = pending,
        )
        val empty = state.contentState as QueueContentState.Empty
        assertTrue(empty.hasPendingRemoval)
        assertEquals(QUEUE_EMPTY_PENDING_UNDO_MESSAGE, empty.message)
        assertEquals(pending, state.pendingRemoval)
    }

    @Test
    fun resolveNextScrollTargetOnlyTriggersOnNewRequestToken() {
        val noRequest = QueueScrollFollowUiState(
            currentEntryId = id1,
            currentVisibleIndex = 2,
            scrollRequestToken = 0L,
            scrollRequest = null,
        )
        assertNull(resolveNextScrollTarget(noRequest, lastHandledToken = 0L))

        val firstRequest = QueueScrollFollowUiState(
            currentEntryId = id1,
            currentVisibleIndex = 0,
            scrollRequestToken = 1L,
            scrollRequest = QueueScrollRequest(token = 1L, targetIndex = 0),
        )
        assertEquals(
            QueueScrollRequest(token = 1L, targetIndex = 0),
            resolveNextScrollTarget(firstRequest, lastHandledToken = 0L),
        )

        // Same token after currentVisibleIndex shifts (e.g., cooldown track switch or drag preview)
        // must NOT trigger another scroll.
        val shiftedIndexSameToken = firstRequest.copy(
            currentEntryId = id2,
            currentVisibleIndex = 2,
        )
        assertNull(resolveNextScrollTarget(shiftedIndexSameToken, lastHandledToken = 1L))

        // New token triggers exactly once with the request's own targetIndex.
        val secondRequest = shiftedIndexSameToken.copy(
            scrollRequestToken = 2L,
            scrollRequest = QueueScrollRequest(token = 2L, targetIndex = 2),
        )
        assertEquals(
            QueueScrollRequest(token = 2L, targetIndex = 2),
            resolveNextScrollTarget(secondRequest, lastHandledToken = 1L),
        )
        assertNull(resolveNextScrollTarget(secondRequest, lastHandledToken = 2L))

        // Negative targetIndex is rejected defensively.
        val invalidTarget = secondRequest.copy(
            scrollRequestToken = 3L,
            scrollRequest = QueueScrollRequest(token = 3L, targetIndex = -1),
        )
        assertNull(resolveNextScrollTarget(invalidTarget, lastHandledToken = 2L))
    }

    @Test
    fun nonRetryableTerminalErrorOverridesStaleRetryableNetworkErrorForSameEntry() {
        val staleQueueNetwork = QueueEntryView(
            entryId = id1,
            trackInfo = track1,
            isCurrent = true,
            availability = Availability.Blocked(Refusal.NETWORK),
            error = PlayerError.NETWORK,
        )

        // Consistent NETWORK on both ports remains retryable and clickable.
        val consistentNetwork = mapQueueEntryUiState(
            entry = staleQueueNetwork,
            originalIndex = 0,
            displayIndex = 0,
            playerSnapshot = PlayerSnapshot(
                entryId = id1,
                phase = PlayerPhase.Error,
                error = PlayerError.NETWORK,
            ),
            isBeingDragged = false,
        )
        assertTrue(consistentNetwork.isUnavailable)
        assertTrue(consistentNetwork.canRetry)
        assertTrue(consistentNetwork.isRowClickable)
        assertEquals("网络异常", availabilityBadgeText(consistentNetwork.availability))

        // Player side reports REFUSED for same ID while queue frame is still NETWORK ->
        // non-retryable terminal error wins and stale Refusal.NETWORK must not leak into the label.
        val playerRefusedDefault = mapQueueEntryUiState(
            entry = staleQueueNetwork,
            originalIndex = 0,
            displayIndex = 0,
            playerSnapshot = PlayerSnapshot(
                entryId = id1,
                phase = PlayerPhase.Error,
                error = PlayerError.REFUSED,
            ),
            isBeingDragged = false,
        )
        assertTrue(playerRefusedDefault.isUnavailable)
        assertTrue(playerRefusedDefault.isDimmed)
        assertFalse(playerRefusedDefault.canRetry)
        assertFalse(playerRefusedDefault.isRowClickable)
        assertEquals("暂无播放权益", availabilityBadgeText(playerRefusedDefault.availability))

        // Player side reports REFUSED with explicit REGION refusal -> uses REGION label.
        val playerRefusedRegion = mapQueueEntryUiState(
            entry = staleQueueNetwork,
            originalIndex = 0,
            displayIndex = 0,
            playerSnapshot = PlayerSnapshot(
                entryId = id1,
                phase = PlayerPhase.Error,
                availability = Availability.Blocked(Refusal.REGION),
                error = PlayerError.REFUSED,
            ),
            isBeingDragged = false,
        )
        assertFalse(playerRefusedRegion.canRetry)
        assertFalse(playerRefusedRegion.isRowClickable)
        assertEquals("地区受限", availabilityBadgeText(playerRefusedRegion.availability))

        // Reverse conflict: queue reports REFUSED while player still holds stale NETWORK ->
        // non-retryable terminal error still wins.
        val queueRefusedPlayerNetwork = mapQueueEntryUiState(
            entry = QueueEntryView(
                entryId = id1,
                trackInfo = track1,
                isCurrent = true,
                availability = Availability.Blocked(Refusal.REGION),
                error = PlayerError.REFUSED,
            ),
            originalIndex = 0,
            displayIndex = 0,
            playerSnapshot = PlayerSnapshot(
                entryId = id1,
                phase = PlayerPhase.Error,
                error = PlayerError.NETWORK,
            ),
            isBeingDragged = false,
        )
        assertFalse(queueRefusedPlayerNetwork.canRetry)
        assertFalse(queueRefusedPlayerNetwork.isRowClickable)
        assertEquals("地区受限", availabilityBadgeText(queueRefusedPlayerNetwork.availability))

        // Mismatched player entryId must never allow retrying id1 via PlayerPort.play().
        val mismatchedPlayerId = mapQueueEntryUiState(
            entry = staleQueueNetwork,
            originalIndex = 0,
            displayIndex = 0,
            playerSnapshot = PlayerSnapshot(
                entryId = id2,
                phase = PlayerPhase.Error,
                error = PlayerError.REFUSED,
            ),
            isBeingDragged = false,
        )
        assertFalse(mismatchedPlayerId.canRetry)
        assertFalse(mismatchedPlayerId.isRowClickable)
    }
}
