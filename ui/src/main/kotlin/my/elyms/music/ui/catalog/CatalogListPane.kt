package my.elyms.music.ui.catalog

import androidx.compose.animation.core.*
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.MotionDurationScale
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import my.elyms.music.ui.shell.*
import my.elyms.music.ui.theme.*
import my.elyms.music.ui.theme.astral.AstralFourPointStarIcon
import my.elyms.music.ui.theme.astral.AstralPetalFavoriteButton
import my.elyms.music.ui.theme.astral.LocalAstralSessionFavorites

internal fun primaryListBottom(navigationBottom: Dp) =
    ElymsInsets.primaryBottom - ElymsInsets.safeBottom + navigationBottom

@Composable
internal fun PrimaryEmpty(
    icon: Glyph,
    title: String,
    description: String,
    action: String? = null,
    onAction: (() -> Unit)? = null,
) {
    val bottom = primaryListBottom(WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding())
    FolioEmpty(icon, title, description, action = action, onAction = onAction, bottom = bottom)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CatalogListPane(
    state: CatalogListUiState<CatalogRowItem>,
    isRefreshing: Boolean,
    onRefresh: (() -> Unit)?,
    onRetry: () -> Unit,
    onItemClick: ((Long) -> Unit)?,
    modifier: Modifier = Modifier,
    onRowClick: ((CatalogRowItem) -> Unit)? = null,
    footer: (@Composable () -> Unit)? = null,
    secondary: Boolean = false,
    header: (@Composable () -> Unit)? = null,
    showFavoritePetal: Boolean = false,
    defaultFavorited: Boolean = false,
    onFavoriteLit: (() -> Unit)? = null,
) {
    val colors = LocalElymsColors.current
    val type = LocalElymsTypography.current
    val astral = LocalAstralPalette.current
    val favorites = LocalAstralSessionFavorites.current
    // 次级页外层已消费系统安全区。推荐、搜索（含分页）和我的统一走这里。
    val bottom = if (secondary) ElymsInsets.secondaryBottom - ElymsInsets.safeBottom
        else primaryListBottom(WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding())
    val content: @Composable () -> Unit = {
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(start = ElymsSpacing.page, end = ElymsSpacing.page,
                top = if (secondary) ElymsSpacing.sectionContent else 0.dp, bottom = bottom),
        ) {
            if (header != null) {
                item(key = "list_header") { header() }
            }
            when {
                isRefreshing || state is CatalogListUiState.Loading -> item { SkeletonRows() }
                state is CatalogListUiState.Content -> {
                    itemsIndexed(state.items, key = { index, row ->
                        row.itemKey.ifEmpty { catalogRowKey(state.scope, index, row.id) }
                    }) { index, row ->
                        PaperRow(index, state.items.lastIndex) {
                            CatalogRow(
                                item = row,
                                onClick = onRowClick?.let { click -> { click(row) } }
                                    ?: onItemClick?.let { click -> { click(row.id) } },
                                trailing = if (astral != null && showFavoritePetal) {
                                    {
                                        val isFav = favorites.isFavorited(row.id, defaultFavorited)
                                        AstralPetalFavoriteButton(
                                            favorited = isFav,
                                            onToggle = {
                                                val lit = favorites.toggle(row.id, defaultFavorited)
                                                if (lit) onFavoriteLit?.invoke()
                                            },
                                        )
                                    }
                                } else {
                                    null
                                },
                            )
                        }
                    }
                    item(key = "footer:${state.scope.accountKey}:${state.scope.generation}") {
                        if (footer != null) footer() else CatalogListFooter(state.footerState)
                    }
                }
                state is CatalogListUiState.Empty -> item {
                    Box(Modifier.fillParentMaxSize(), contentAlignment = Alignment.Center) {
                        Text(state.message, style = type.bodySmall, color = colors.inkSecondary)
                    }
                }
                state is CatalogListUiState.Error -> item {
                    Column(Modifier.fillParentMaxSize(), horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Center) {
                        Text(state.message, style = type.bodySmall, color = colors.accentDanger)
                        TextButton(onClick = onRetry) { Text("重试") }
                    }
                }
            }
        }
    }
    if (onRefresh != null) {
        PullToRefreshBox(isRefreshing, onRefresh, modifier.fillMaxSize()) { content() }
    } else {
        Box(modifier.fillMaxSize()) { content() }
    }
}

@Composable
internal fun PaperRow(index: Int, lastIndex: Int, content: @Composable () -> Unit) {
    val colors = LocalElymsColors.current
    val astral = LocalAstralPalette.current
    val paper = remember(colors, astral) { ElymsElevation.level1For(colors, astral) }
    val first = index == 0
    val last = index == lastIndex
    val top = if (first) ElymsRadius.card else 0.dp
    val lower = if (last) ElymsRadius.card else 0.dp
    Box(Modifier.paperEdges(paper, ElymsRadius.card, first, last)
        .clip(RoundedCornerShape(top, top, lower, lower))
        .background(colors.surfaceElevated).rowDivider(!last)) { content() }
}

@Composable
internal fun Modifier.rowDivider(visible: Boolean): Modifier {
    if (!visible) return this
    val color = LocalElymsColors.current.hairline
    return drawBehind {
        val thickness = ElymsSpacing.hairline.toPx()
        val start = ElymsSpacing.dividerStart.toPx()
        drawRect(color, Offset(start, size.height - thickness),
            Size((size.width - start - ElymsSpacing.dividerEnd.toPx()).coerceAtLeast(0f), thickness))
    }
}

@Composable
internal fun CatalogRow(
    item: CatalogRowItem,
    onClick: (() -> Unit)?,
    archive: Boolean = false,
    trailing: (@Composable () -> Unit)? = null,
) {
    val colors = LocalElymsColors.current
    val type = LocalElymsTypography.current
    val aura = FilmAura.forSong(item.id.toString())
    Row(Modifier.fillMaxWidth().then(if (onClick != null) Modifier.folioClick(onClick = onClick) else Modifier)
        .padding(horizontal = ElymsSpacing.rowHorizontal, vertical = ElymsSpacing.rowVertical),
        verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(ElymsSpacing.rowCover).clip(RoundedCornerShape(ElymsRadius.thumb))
            .background(Brush.linearGradient(listOf(aura.auraLight, aura.auraWarm, aura.auraDeep, aura.auraDark))),
            contentAlignment = Alignment.Center) {
            if (archive) FolioIcon(Glyph.History, color = colors.inkInverse)
            else Text(item.title.take(1), style = type.sectionTitle, color = colors.inkInverse)
        }
        Spacer(Modifier.width(ElymsSpacing.rowImageGap))
        Column(Modifier.weight(1f)) {
            Text(item.title, style = type.rowTitle, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Spacer(Modifier.height(ElymsSpacing.rowTextGap))
            Text(item.countLabel, style = type.metaCaption, color = colors.inkSecondary,
                maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        trailing?.invoke()
        if (archive) {
            Text("查看", style = type.metaCaption, color = colors.inkSecondary)
            FolioIcon(Glyph.More, color = colors.inkSecondary)
        }
    }
}

@Composable
internal fun SkeletonRows(message: String = "加载中") {
    val colors = LocalElymsColors.current
    val scale = rememberCoroutineScope().coroutineContext[MotionDurationScale]
    val sweep = if (scale?.scaleFactor != 0f) {
        rememberInfiniteTransition(label = "加载").animateFloat(-1f, 1f,
            infiniteRepeatable(tween(1400, easing = ElymsMotion.standardFluid)), label = "宣纸微光")
    } else null
    Column(Modifier.fillMaxWidth().semantics { contentDescription = message }.background(colors.surfaceElevated, RoundedCornerShape(ElymsRadius.card))) {
        repeat(5) { index ->
            Spacer(Modifier.fillMaxWidth().rowDivider(index < 4)
                .padding(horizontal = ElymsSpacing.rowHorizontal, vertical = ElymsSpacing.rowVertical)
                .height(ElymsSpacing.rowCover).drawBehind {
                    val x = (sweep?.value ?: -1f) * size.width
                    val brush = Brush.horizontalGradient(
                        listOf(colors.surfaceRecessed, colors.shimmer, colors.surfaceRecessed), x, x + size.width)
                    val start = size.height + ElymsSpacing.rowImageGap.toPx()
                    val width = (size.width - start).coerceAtLeast(0f)
                    fun block(left: Float, top: Float, w: Float, h: Float, r: Dp) {
                        drawRoundRect(brush, Offset(left, top), Size(w, h),
                            androidx.compose.ui.geometry.CornerRadius(r.toPx()))
                    }
                    block(0f, 0f, size.height, size.height, ElymsRadius.thumb)
                    block(start, 5.dp.toPx(), width * 0.62f, 14.dp.toPx(), ElymsRadius.micro)
                    block(start, 27.dp.toPx(), width * 0.40f, 11.dp.toPx(), ElymsRadius.micro)
                    block(size.width - 30.dp.toPx(), 16.dp.toPx(), 30.dp.toPx(), 12.dp.toPx(), ElymsRadius.micro)
                })
        }
    }
}

@Composable
private fun CatalogListFooter(footerState: ListFooterState) {
    val astral = LocalAstralPalette.current
    val colors = LocalElymsColors.current
    Row(Modifier.fillMaxWidth().padding(vertical = 16.dp), horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically) {
        if (footerState == ListFooterState.LoadingMore) {
            CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
            Spacer(Modifier.width(8.dp))
        } else if (astral != null && footerState == ListFooterState.AllLoaded) {
            AstralFourPointStarIcon(7.dp, colors.inkTertiary)
            Spacer(Modifier.width(8.dp))
        }
        Text(footerState.label, style = LocalElymsTypography.current.metaCaption,
            color = colors.inkSecondary)
        if (astral != null && footerState == ListFooterState.AllLoaded) {
            Spacer(Modifier.width(8.dp))
            AstralFourPointStarIcon(7.dp, colors.inkTertiary)
        }
    }
}
