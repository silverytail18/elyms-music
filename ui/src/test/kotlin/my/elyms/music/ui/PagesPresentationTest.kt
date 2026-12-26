package my.elyms.music.ui

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZoneOffset
import java.util.UUID
import my.elyms.music.domain.AccountScope
import my.elyms.music.domain.Category
import my.elyms.music.domain.PlayerSnapshot
import my.elyms.music.domain.PlayerTrackInfo
import my.elyms.music.domain.QueueEntryView
import my.elyms.music.ui.catalog.CatalogListUiState
import my.elyms.music.ui.catalog.CatalogRowItem
import my.elyms.music.ui.catalog.pillInk
import my.elyms.music.ui.catalog.recommendationTracks
import my.elyms.music.ui.history.HistoryTrackRowItem
import my.elyms.music.ui.history.groupHistoryByDate
import my.elyms.music.ui.queue.mapQueueEntryUiState
import my.elyms.music.ui.search.SearchUiState
import my.elyms.music.ui.search.emptyResultTitle
import my.elyms.music.ui.settings.CacheClearNotice
import my.elyms.music.ui.settings.CacheUiState
import my.elyms.music.ui.settings.canClearMedia
import my.elyms.music.ui.settings.clearActionLabel
import my.elyms.music.ui.theme.ElymsColors
import my.elyms.music.ui.theme.FilmAura
import org.junit.Assert.*
import org.junit.Test

class PagesPresentationTest {
    private val scope = AccountScope("demo", 1L)

    @Test
    fun recommendationsOnlyPlayRealTracksFromCurrentScope() {
        val playlists = CatalogListUiState.Content(scope, 0L, listOf(CatalogRowItem(12, "歌单", "歌单")))
        val rows = (1L..8L).map { CatalogRowItem(it, "曲目 $it", "歌单") }
        val songs = CatalogListUiState.Content(scope, 0L, rows)
        assertEquals(rows.take(6), recommendationTracks(playlists, songs))
        assertEquals(rows.take(1), recommendationTracks(playlists, songs.copy(items = rows.take(1))))
        assertTrue(recommendationTracks(CatalogListUiState.Empty(scope, ""), songs).isEmpty())
        assertTrue(recommendationTracks(playlists, CatalogListUiState.Loading(scope)).isEmpty())
        assertTrue(recommendationTracks(playlists, CatalogListUiState.Error(scope, "加载失败")).isEmpty())
        assertTrue(recommendationTracks(playlists, songs.copy(scope = AccountScope("demo", 2L))).isEmpty())
    }

    @Test
    fun searchEmptyTitleRespectsCategory() {
        val state = SearchUiState(scope, submittedQuery = "关键词")
        assertEquals("未寻得相关曲目", state.emptyResultTitle())
        assertEquals("未找到相关歌手", state.copy(selectedCategory = Category.SINGER).emptyResultTitle())
        assertEquals("未找到相关专辑", state.copy(selectedCategory = Category.ALBUM).emptyResultTitle())
        assertEquals("未找到相关歌单", state.copy(selectedCategory = Category.PLAYLIST).emptyResultTitle())
    }

    @Test
    fun historyGroupsByLocalDayKeepingReplayOrderAndCounts() {
        val midnight = Instant.parse("2026-12-31T16:00:00Z").toEpochMilli()
        val newest = HistoryTrackRowItem(3L, "m3", "曲目", null, null, null, midnight + 1, "今天 00:00", 3, "播放 3 次")
        val rows = listOf(newest, newest.copy(trackId = 2L, lastPlayedAtMs = midnight),
            newest.copy(trackId = 1L, lastPlayedAtMs = midnight - 1))
        val grouped = groupHistoryByDate(rows, ZoneId.of("Asia/Shanghai"))
        assertEquals(listOf(LocalDate.of(2027, 1, 1), LocalDate.of(2026, 12, 31)), grouped.keys.toList())
        assertEquals(listOf(2, 1), grouped.values.map { it.size })
        assertEquals(rows, grouped.values.flatten())
        assertEquals(rows, groupHistoryByDate(rows, ZoneOffset.UTC).values.single())
    }

    @Test
    fun cacheOnlyLocksDuringWorkOrWhileSuccessNoticeIsVisible() {
        val cache = CacheUiState()
        assertTrue(cache.canClearMedia())
        assertFalse(cache.copy(isClearingCache = true).canClearMedia())
        val cleared = cache.copy(clearNotice = CacheClearNotice.Cleared())
        assertEquals("已清理", cleared.clearActionLabel())
        assertFalse(cleared.canClearMedia())
        assertTrue(cleared.copy(clearNotice = null).canClearMedia())
        assertTrue(cache.copy(clearNotice = CacheClearNotice.Busy()).canClearMedia())
        assertTrue(cache.copy(clearNotice = CacheClearNotice.Failed()).canClearMedia())
    }

    @Test
    fun queueUsesSameTrackPaletteAcrossDuplicateEntriesAndFallsBackToEntryId() {
        val info = PlayerTrackInfo(101L, "m101", "曲目")
        fun aura(id: UUID, track: PlayerTrackInfo?) = mapQueueEntryUiState(
            QueueEntryView(id, track, true), 0, 0, PlayerSnapshot(), false
        ).aura
        val id = UUID(0, 1)
        assertEquals(FilmAura.forSong("101"), aura(id, info))
        assertEquals(aura(id, info), aura(UUID(0, 2), info))
        assertEquals(FilmAura.forSong(id.toString()), aura(id, null))
    }

    @Test
    fun unselectedNavigationUsesTertiaryInkOnlyForTabs() {
        val colors = ElymsColors()
        assertEquals(colors.inkTertiary, colors.pillInk(selected = false, tabs = true))
        assertEquals(colors.inkSecondary, colors.pillInk(selected = false, tabs = false))
        assertEquals(colors.inkPrimary, colors.pillInk(selected = true, tabs = true))
        assertEquals(colors.inkPrimary, colors.pillInk(selected = true, tabs = false))
    }
}
