package my.elyms.music.ui.search

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import my.elyms.music.domain.AccountScope
import my.elyms.music.domain.BrowsePort
import my.elyms.music.domain.Category
import my.elyms.music.ui.catalog.*
import my.elyms.music.ui.shell.*
import my.elyms.music.ui.theme.*

/**
 * 搜索页入口：接入 [BrowsePort] 四类搜索与二级曲目明细，单曲点击通过 [onTrackClick] 走同代起播链。
 */
@Composable
fun SearchScreen(
    browsePort: BrowsePort,
    scope: AccountScope,
    onTrackClick: ((CatalogRowItem) -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    // 按 (scope, browsePort) 严格隔离控制器、状态与协程，避免切号/换代残留旧搜索结果。
    key(scope, browsePort) {
        val currentOnTrackClick by rememberUpdatedState(onTrackClick)
        val coroutineScope = rememberCoroutineScope()
        val controller = remember(scope, browsePort) {
            SearchUiController(
                browsePort = browsePort,
                initialScope = scope,
                coroutineScope = coroutineScope,
                onTrackClick = { row -> currentOnTrackClick?.invoke(row) },
            )
        }
        val rawState by controller.state.collectAsState()
        val uiState = resolveScopedSearchUiState(expectedScope = scope, state = rawState)

        DisposableEffect(controller) {
            onDispose { controller.close() }
        }

        SearchContent(
            uiState = uiState,
            onQueryChange = { controller.onQueryChange(it) },
            onClearQuery = { controller.clearQuery() },
            onSubmitSearch = { controller.submitSearch() },
            onSelectCategory = { controller.selectCategory(it) },
            onRetrySearch = { controller.retrySearch() },
            onLoadMoreSearch = { controller.loadMore() },
            onResultRowClick = { controller.onResultRowClick(it) },
            onCloseDetail = { controller.closeDetail() },
            onRetryDetail = { controller.retryDetail() },
            onLoadMoreDetail = { controller.loadMoreDetail() },
            onDetailTrackClick = { controller.onDetailTrackClick(it) },
            modifier = modifier,
        )
    }
}

@Composable
fun SearchContent(
    uiState: SearchUiState,
    onQueryChange: (String) -> Unit,
    onClearQuery: () -> Unit,
    onSubmitSearch: () -> Unit,
    onSelectCategory: (Category) -> Unit,
    onRetrySearch: () -> Unit,
    onLoadMoreSearch: () -> Unit,
    onResultRowClick: (CatalogRowItem) -> Unit,
    onCloseDetail: () -> Unit,
    onRetryDetail: () -> Unit,
    onLoadMoreDetail: () -> Unit,
    onDetailTrackClick: (CatalogRowItem) -> Unit,
    modifier: Modifier = Modifier,
) {
    val detail = uiState.detail
    if (detail != null) {
        val category = collectionCategoryLabel(detail.collection.category)
        CollectionPane("返回搜索", detail.collection.title, detail.total?.let { "$category · $it 首曲目" } ?: category,
            detail.listState, onCloseDetail, onRetryDetail, onDetailTrackClick,
            onLoadMoreDetail.takeIf { detail.nextOffset != null }, detail.isLoadingMore,
            detail.loadMoreErrorMessage, modifier)
        return
    }

    val inset = Modifier.fillMaxWidth().padding(horizontal = ElymsSpacing.page)
    Column(modifier.fillMaxSize()) {
        SearchField(uiState.query, onQueryChange, onClearQuery, onSubmitSearch, inset)
        Spacer(Modifier.height(ElymsSpacing.controlGap))
        Row(inset.selectableGroup(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            SearchTab.entries.forEach { tab ->
                val active = tab.category == uiState.selectedCategory
                FolioAction(tab.title, { onSelectCategory(tab.category) },
                    Modifier.weight(1f).semantics { selected = active }, selected = active)
            }
        }
        Spacer(Modifier.height(ElymsSpacing.controlToResults))
        when (val state = uiState.listState) {
            is CatalogListUiState.Empty -> {
                if (uiState.submittedQuery.isBlank()) {
                    PrimaryEmpty(Glyph.Search, state.message, "可搜索单曲、歌手、专辑或歌单")
                } else {
                    PrimaryEmpty(Glyph.Search, uiState.emptyResultTitle(), "试试其他关键词或切换分类",
                        "清空筛选", onClearQuery)
                }
            }
            is CatalogListUiState.Error -> PrimaryEmpty(Glyph.Search, "搜索未完成", state.message, "重试", onRetrySearch)
            else -> CatalogListPane(state, false, null, onRetrySearch, null, onRowClick = onResultRowClick,
                footer = {
                    PageFooter(onLoadMoreSearch.takeIf { uiState.nextPage != null },
                        uiState.isLoadingMore, uiState.loadMoreErrorMessage)
                })
        }
    }
}

internal fun SearchUiState.emptyResultTitle(): String =
    if (selectedCategory == Category.SONG) "未寻得相关曲目" else emptySearchMessage(selectedCategory)

@Composable
private fun SearchField(
    query: String,
    onChange: (String) -> Unit,
    onClear: () -> Unit,
    onSubmit: () -> Unit,
    modifier: Modifier,
) {
    val type = LocalElymsTypography.current
    val colors = LocalElymsColors.current
    var focused by remember { mutableStateOf(false) }
    val outline by animateColorAsState(if (focused) colors.accentSage else Color.Transparent,
        tween(ElymsMotion.T1, easing = ElymsMotion.standardFluid), label = "搜索焦点")
    Row(modifier.background(colors.surfaceRecessed, CircleShape).border(1.dp, outline, CircleShape)
        .heightIn(min = 46.dp).padding(start = 16.dp, end = 6.dp),
        verticalAlignment = Alignment.CenterVertically) {
        FolioIcon(Glyph.Search, color = colors.inkSecondary)
        Spacer(Modifier.width(10.dp))
        BasicTextField(
            value = query,
            onValueChange = onChange,
            textStyle = type.rowTitle.copy(color = colors.inkPrimary),
            cursorBrush = SolidColor(colors.accentSage),
            singleLine = true,
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
            keyboardActions = KeyboardActions(onSearch = { onSubmit() }),
            modifier = Modifier.weight(1f).onFocusChanged { focused = it.isFocused }
                .semantics { contentDescription = "搜索关键词" },
            decorationBox = { field ->
                Box(Modifier.heightIn(min = 44.dp), contentAlignment = Alignment.CenterStart) {
                    if (query.isEmpty()) Text("搜索单曲、歌手、专辑或歌单", style = type.rowTitle,
                        color = colors.inkTertiary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    field()
                }
            },
        )
        if (query.isNotEmpty()) {
            Box(Modifier.size(36.dp).clip(CircleShape).semantics { contentDescription = "清空" }
                .folioClick(scale = 0.965f, onClick = onClear), contentAlignment = Alignment.Center) {
                FolioIcon(Glyph.Close, color = colors.inkSecondary)
            }
        }
        FolioAction("搜索", onSubmit, enabled = query.isNotBlank(), selected = true)
    }
}
