package my.elyms.music.ui.catalog

import androidx.compose.ui.unit.Dp
import my.elyms.music.ui.theme.ElymsInsets

// 胶囊下沿到屏底：手势 0～8dp → 20dp，三键 48dp → 48dp。
// 2K 手势也先按密度换算，例如 4 倍密度下 32px → 8dp，最终净空 20dp（80px）。
internal fun dockBottom(navigationBottom: Dp): Dp =
    maxOf(navigationBottom, ElymsInsets.safeBottom)

// 设计留白已含 safeBottom，替换后仍在双岛上方保留 32dp 渐变区。
internal fun primaryListBottom(navigationBottom: Dp): Dp =
    ElymsInsets.primaryBottom - ElymsInsets.safeBottom + dockBottom(navigationBottom)
