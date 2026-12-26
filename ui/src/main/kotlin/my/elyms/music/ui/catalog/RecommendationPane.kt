package my.elyms.music.ui.catalog

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import my.elyms.music.ui.shell.*
import my.elyms.music.ui.theme.*

@Composable
internal fun RecommendationEmpty(message: String? = null, retry: (() -> Unit)? = null) {
    PrimaryEmpty(Glyph.Compass, "推荐", message ?: "推荐内容将在后续版本接入", "重试", retry)
}

/** 歌单及曲目独立返回。切代首帧不使用旧歌单的曲目作为播放目标。 */
internal fun recommendationTracks(
    playlists: CatalogListUiState<CatalogRowItem>,
    songs: CatalogListUiState<CatalogRowItem>,
): List<CatalogRowItem> {
    if (playlists !is CatalogListUiState.Content || playlists.items.isEmpty() ||
        songs !is CatalogListUiState.Content || songs.scope != playlists.scope) return emptyList()
    return songs.items.take(6)
}

@Composable
fun RecommendationPane(
    playlists: CatalogListUiState<CatalogRowItem>,
    songs: CatalogListUiState<CatalogRowItem>,
    onPlaylist: (CatalogRowItem) -> Unit,
    onPlay: ((CatalogRowItem) -> Unit)?,
    onRetry: () -> Unit,
    onRetrySongs: () -> Unit,
    onMore: (() -> Unit)?,
) {
    when (playlists) {
        is CatalogListUiState.Empty -> RecommendationEmpty()
        is CatalogListUiState.Error -> RecommendationEmpty(playlists.message, onRetry)
        is CatalogListUiState.Loading -> CatalogListPane(playlists, false, null, onRetry, null)
        is CatalogListUiState.Content -> {
            val first = playlists.items.firstOrNull()
            if (first == null) RecommendationEmpty()
            else FeaturedPlaylists(playlists, first, songs, onPlaylist, onPlay, onRetrySongs, onMore)
        }
    }
}

@Composable
private fun FeaturedPlaylists(
    playlists: CatalogListUiState.Content<CatalogRowItem>,
    first: CatalogRowItem,
    songs: CatalogListUiState<CatalogRowItem>,
    onPlaylist: (CatalogRowItem) -> Unit,
    onPlay: ((CatalogRowItem) -> Unit)?,
    onRetrySongs: () -> Unit,
    onMore: (() -> Unit)?,
) {
    val bottom = primaryListBottom(WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding())
    val type = LocalElymsTypography.current
    val colors = LocalElymsColors.current
    val tracks = recommendationTracks(playlists, songs)
    val featured = tracks.firstOrNull()
    val loadingMore = playlists.footerState == ListFooterState.LoadingMore
    val inset = Modifier.padding(horizontal = ElymsSpacing.page)
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = bottom)) {
        item("hero") {
            val playable = featured != null && onPlay != null
            Hero(first, featured, playable, inset) {
                if (featured != null && onPlay != null) onPlay(featured) else onPlaylist(first)
            }
        }
        item("playlists") {
            SectionHeading("精选歌单", inset.padding(top = ElymsSpacing.afterHero)) {
                when {
                    loadingMore -> Text("加载中…", style = type.metaCaption, color = colors.inkSecondary)
                    onMore != null -> MetaLink("加载更多", onMore)
                    else -> Text("共 ${playlists.items.size} 张", style = type.metaCaption, color = colors.inkSecondary)
                }
            }
            LazyRow(contentPadding = PaddingValues(horizontal = ElymsSpacing.page),
                horizontalArrangement = Arrangement.spacedBy(ElymsSpacing.sectionContent)) {
                itemsIndexed(playlists.items, key = { index, row -> catalogRowKey(playlists.scope, index, row.id) }) { _, row ->
                    Column(Modifier.width(116.dp).folioClick(scale = 0.96f) { onPlaylist(row) }) {
                        Box(Modifier.size(116.dp).filmCover(row.id, false), contentAlignment = Alignment.Center) {
                            Text(row.title.take(1), color = colors.inkInverse, style = type.displayHero)
                        }
                        Text(row.title, Modifier.padding(top = 8.dp), style = type.rowTitle,
                            maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
        }
        item("songs") {
            SectionHeading("静听片刻", inset.padding(top = ElymsSpacing.afterRail)) {
                MetaLink("查看歌单") { onPlaylist(first) }
            }
        }
        when (songs) {
            is CatalogListUiState.Loading -> item { Box(inset) { SkeletonRows() } }
            is CatalogListUiState.Error -> item {
                Row(inset.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text(songs.message, Modifier.weight(1f), style = type.bodySmall, color = colors.accentDanger)
                    FolioAction("重试", onRetrySongs)
                }
            }
            is CatalogListUiState.Empty -> item {
                Text(songs.message, inset, style = type.bodySmall, color = colors.inkSecondary)
            }
            is CatalogListUiState.Content -> itemsIndexed(tracks,
                key = { index, row -> catalogRowKey(songs.scope, index, row.id) }) { index, row ->
                Box(inset) {
                    PaperRow(index, tracks.lastIndex) { CatalogRow(row, onPlay?.let { play -> { play(row) } }) }
                }
            }
        }
    }
}

@Composable
private fun SectionHeading(title: String, modifier: Modifier, end: @Composable () -> Unit) {
    Row(modifier.fillMaxWidth().padding(bottom = ElymsSpacing.sectionContent),
        verticalAlignment = Alignment.CenterVertically) {
        Text(title, Modifier.weight(1f), style = LocalElymsTypography.current.sectionTitle)
        end()
    }
}

@Composable
private fun MetaLink(label: String, onClick: () -> Unit) {
    val color = LocalElymsColors.current.inkSecondary
    Row(Modifier.heightIn(min = 24.dp).folioClick(onClick = onClick), verticalAlignment = Alignment.CenterVertically) {
        Text(label, color = color, style = LocalElymsTypography.current.metaCaption)
        FolioIcon(Glyph.More, color = color)
    }
}

@Composable
private fun Hero(
    playlist: CatalogRowItem,
    song: CatalogRowItem?,
    playable: Boolean,
    modifier: Modifier,
    onClick: () -> Unit,
) {
    val colors = LocalElymsColors.current
    val type = LocalElymsTypography.current
    val item = song ?: playlist
    Column(modifier.fillMaxWidth().heightIn(min = 224.dp).filmCover(item.id, true)
        .folioClick(scale = 0.96f, onClick = onClick).padding(ElymsSpacing.page),
        verticalArrangement = Arrangement.SpaceBetween) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            FolioIcon(Glyph.Compass, color = colors.inkInverse)
            Text("你好，今天听点什么？", Modifier.padding(start = 8.dp), style = type.sectionTitle,
                color = colors.inkInverse)
        }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Column(Modifier.weight(1f)) {
                Text(item.title, style = type.displayHero, color = colors.inkInverse,
                    maxLines = 2, overflow = TextOverflow.Ellipsis)
                Text(if (song == null) "精选歌单" else playlist.title, Modifier.padding(top = 6.dp),
                    style = type.metaCaption, color = colors.inkInverse, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            Box(Modifier.size(48.dp).background(colors.surfaceElevated, CircleShape), contentAlignment = Alignment.Center) {
                FolioIcon(if (playable) Glyph.Play else Glyph.More, ElymsIcons.transport)
            }
        }
    }
}

@Composable
private fun Modifier.filmCover(id: Long, hero: Boolean): Modifier {
    val aura = FilmAura.forSong(id.toString())
    val colors = LocalElymsColors.current
    val shape = RoundedCornerShape(if (hero) ElymsRadius.hero else ElymsRadius.card)
    val elevation = remember(colors, aura) { ElymsElevation(colors).level3(aura.auraDeep) }
    val base = if (hero) paperEdges(elevation, ElymsRadius.hero) else this
    return base.clip(shape).background(Brush.linearGradient(
        listOf(aura.auraLight, aura.auraWarm, aura.auraDeep, aura.auraDark)
    )).drawBehind {
        val origin = Offset(size.width * 0.82f, size.height * 0.32f)
        repeat(4) {
            drawCircle(colors.inkInverse.copy(alpha = 0.35f), size.height * (0.12f + it * 0.065f),
                origin, style = Stroke(ElymsSpacing.hairline.toPx()))
        }
        drawRect(Brush.verticalGradient(listOf(aura.auraDark.copy(alpha = 0.48f),
            aura.auraDark.copy(alpha = 0.12f), aura.auraDark.copy(alpha = 0.86f))))
    }
}
