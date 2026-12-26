package my.elyms.music.ui.catalog

import androidx.compose.foundation.layout.*
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import my.elyms.music.ui.shell.*
import my.elyms.music.ui.theme.*
import my.elyms.music.ui.theme.astral.AstralFourPointStarIcon

@Composable
fun CollectionPane(
    backLabel: String,
    title: String,
    subtitle: String,
    state: CatalogListUiState<CatalogRowItem>,
    onBack: () -> Unit,
    onRetry: () -> Unit,
    onPlay: ((CatalogRowItem) -> Unit)?,
    onMore: (() -> Unit)?,
    loadingMore: Boolean,
    moreError: String? = null,
    modifier: Modifier = Modifier,
) {
    val type = LocalElymsTypography.current
    val colors = LocalElymsColors.current
    Column(modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().padding(horizontal = ElymsSpacing.page)
            .padding(bottom = ElymsSpacing.sectionContent), verticalAlignment = Alignment.CenterVertically) {
            FolioAction(backLabel, onBack)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(title, style = type.sectionTitle, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(subtitle, style = type.metaCaption, color = colors.inkSecondary)
            }
        }
        when (state) {
            is CatalogListUiState.Empty -> PrimaryEmpty(Glyph.Book, state.message, "可以返回查看其他内容")
            is CatalogListUiState.Error -> PrimaryEmpty(Glyph.Book, "未能载入曲目", state.message, "重试", onRetry)
            else -> CatalogListPane(state, false, null, onRetry, null, onRowClick = onPlay,
                footer = { PageFooter(onMore, loadingMore, moreError) })
        }
    }
}

@Composable
internal fun PageFooter(onMore: (() -> Unit)?, loading: Boolean, error: String?) {
    val colors = LocalElymsColors.current
    val type = LocalElymsTypography.current
    val astral = LocalAstralPalette.current
    Column(Modifier.fillMaxWidth().padding(vertical = 12.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        when {
            loading -> Text("加载中…", style = type.metaCaption, color = colors.inkSecondary)
            onMore == null -> Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (astral != null) AstralFourPointStarIcon(7.dp, colors.inkTertiary)
                Text("已加载全部", style = type.metaCaption, color = colors.inkSecondary)
                if (astral != null) AstralFourPointStarIcon(7.dp, colors.inkTertiary)
            }
            !error.isNullOrBlank() -> {
                Text(error, style = type.bodySmall, color = colors.accentDanger)
                Spacer(Modifier.height(8.dp))
                FolioAction("重试", onMore)
            }
            else -> FolioAction("加载更多", onMore)
        }
    }
}
