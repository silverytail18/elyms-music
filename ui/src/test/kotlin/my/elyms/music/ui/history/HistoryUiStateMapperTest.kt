package my.elyms.music.ui.history

import java.time.ZoneId
import java.time.ZonedDateTime
import my.elyms.music.domain.AccountScope
import my.elyms.music.domain.HistoryEntry
import my.elyms.music.domain.HistorySnapshot
import my.elyms.music.domain.Snapshot
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class HistoryUiStateMapperTest {

    private val zone = ZoneId.of("Asia/Shanghai")
    private val scopeA1 = AccountScope("demo", 1L)
    private val scopeA2 = AccountScope("demo", 2L)
    private val nowMs = ZonedDateTime.of(2026, 12, 22, 15, 0, 0, 0, zone).toInstant().toEpochMilli()

    @Test
    fun mapsAggregatedTracksInDescendingLastPlayedOrderWithAccurateCounts() {
        val t1Latest = nowMs - 10 * 60_000L // 今天 14:50
        val t2Latest = nowMs - 30 * 60_000L // 今天 14:30
        val t1Older = nowMs - 60 * 60_000L // 今天 14:00
        val t3Older = ZonedDateTime.of(2025, 12, 20, 9, 15, 0, 0, zone).toInstant().toEpochMilli()

        val snapshot = HistorySnapshot(
            scope = scopeA1,
            entries = Snapshot(
                listOf(
                    HistoryEntry(
                        trackId = 7L,
                        mediaId = "song_7_hq",
                        title = "新标题",
                        playedAtMs = t1Latest,
                        artist = "歌手甲",
                        album = "新专辑",
                        coverKey = "cover_7_new",
                    ),
                    HistoryEntry(
                        trackId = 8L,
                        mediaId = "song_8",
                        title = "第二近曲目",
                        playedAtMs = t2Latest,
                        artist = "歌手乙",
                    ),
                    HistoryEntry(
                        trackId = 7L,
                        mediaId = "song_7_std",
                        title = "旧标题",
                        playedAtMs = t1Older,
                        artist = "歌手甲",
                        album = "旧专辑",
                        coverKey = "cover_7_old",
                    ),
                    HistoryEntry(
                        trackId = 9L,
                        mediaId = "song_9",
                        title = "去年曲目",
                        playedAtMs = t3Older,
                    ),
                ),
            ),
        )

        val mapped = mapHistorySnapshot(
            expectedScope = scopeA1,
            snapshot = snapshot,
            nowMs = nowMs,
            zoneId = zone,
        ) as HistoryContentState.Content

        assertEquals(scopeA1, mapped.scope)
        assertEquals(4, mapped.totalPlayRecords)
        assertEquals(listOf(7L, 8L, 9L), mapped.items.map { it.trackId })

        val track7 = mapped.items[0]
        assertEquals("新标题", track7.title)
        assertEquals("song_7_hq", track7.mediaId)
        assertEquals("cover_7_new", track7.coverKey)
        assertEquals(2, track7.playCount)
        assertEquals("播放 2 次", track7.playCountLabel)
        assertEquals("今天 14:50", track7.lastPlayedLabel)

        val track8 = mapped.items[1]
        assertEquals(1, track8.playCount)
        assertEquals("播放 1 次", track8.playCountLabel)
        assertEquals("今天 14:30", track8.lastPlayedLabel)

        val track9 = mapped.items[2]
        assertEquals(1, track9.playCount)
        assertEquals("2025-12-20", track9.lastPlayedLabel)
        assertNull(track9.coverKey)
    }

    @Test
    fun mapsEmptySnapshotToDedicatedEmptyState() {
        val mapped = mapHistorySnapshot(
            expectedScope = scopeA1,
            snapshot = HistorySnapshot(scopeA1),
            nowMs = nowMs,
            zoneId = zone,
        ) as HistoryContentState.Empty

        assertEquals(scopeA1, mapped.scope)
        assertEquals(HistoryContentState.DEFAULT_EMPTY_TITLE, mapped.title)
        assertEquals(HistoryContentState.DEFAULT_EMPTY_SUBTITLE, mapped.subtitle)
    }

    @Test
    fun rejectsMismatchedAccountScopeSnapshot() {
        val foreignSnapshot = HistorySnapshot(
            scope = scopeA1,
            entries = Snapshot(
                listOf(
                    HistoryEntry(
                        trackId = 1L,
                        mediaId = "media_1",
                        title = "旧代次曲目",
                        playedAtMs = nowMs,
                    ),
                ),
            ),
        )

        assertNull(
            mapHistorySnapshot(
                expectedScope = scopeA2,
                snapshot = foreignSnapshot,
                nowMs = nowMs,
                zoneId = zone,
            ),
        )
    }

    @Test
    fun resolveScopedHistoryUiStateResetsStaleScopeImmediately() {
        val oldState = HistoryUiState(
            activeScope = scopeA1,
            content = HistoryContentState.Content(
                scope = scopeA1,
                items = listOf(
                    HistoryTrackRowItem(
                        trackId = 1L,
                        mediaId = "m1",
                        title = "旧歌",
                        artist = null,
                        album = null,
                        coverKey = null,
                        lastPlayedAtMs = nowMs,
                        lastPlayedLabel = "今天 15:00",
                        playCount = 3,
                        playCountLabel = "播放 3 次",
                    ),
                ),
                totalPlayRecords = 3,
            ),
            clearConfirmState = ClearHistoryConfirmState.AwaitingConfirmation,
            feedbackMessage = "旧提示",
        )

        val shielded = resolveScopedHistoryUiState(expectedScope = scopeA2, state = oldState)
        assertEquals(scopeA2, shielded.activeScope)
        assertTrue(shielded.content is HistoryContentState.Loading)
        assertEquals(scopeA2, shielded.content.scope)
        assertFalse(shielded.isClearDialogVisible)
        assertNull(shielded.feedbackMessage)
    }

    @Test
    fun subtitleFormatterHandlesAllMetadataCombinations() {
        assertEquals("歌手 · 专辑", buildHistorySubtitle("歌手", "专辑"))
        assertEquals("歌手", buildHistorySubtitle("歌手", null))
        assertEquals("专辑", buildHistorySubtitle("  ", "专辑"))
        assertEquals("未知歌手", buildHistorySubtitle(null, ""))
    }
}
