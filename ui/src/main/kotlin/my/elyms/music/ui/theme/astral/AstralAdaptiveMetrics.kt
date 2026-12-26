package my.elyms.music.ui.theme.astral

import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/** 规格 §8.1 三档实测视口断点（紧凑 360×740 / 主流 393×873 / 旗舰 412×915dp）。 */
enum class ViewportTier {
    COMPACT,
    MAINSTREAM,
    FLAGSHIP,
}

/**
 * 规格 §8 分辨率自适应集中尺寸档位表：
 * - 绝不等比缩放整屏；
 * - 字阶 dp 恒定、列表条目恒定 68dp；
 * - 短屏 <750dp 收紧纵向间距并将陪伴角 01 缩至 60dp；<700dp 陪伴角淡出收起；
 * - 宽屏 >=600dp 播放页转为左右分栏（左 42% 封面播控 / 右 58% 常驻逐字歌词）。
 */
@Immutable
data class AstralAdaptiveSpec(
    val tier: ViewportTier,
    val viewportWidthDp: Int,
    val viewportHeightDp: Int,
    val playerCoverDp: Int,
    val heroHeightDp: Int,
    val companion01Dp: Int,
    val splash02Dp: Int,
    val playlistCardWidthDp: Int,
    val listRowHeightDp: Int,
    val isShortScreen: Boolean,
    val hideCompanion01: Boolean,
    val isWidePlayerLayout: Boolean,
) {
    val playerCover: Dp get() = playerCoverDp.dp
    val heroHeight: Dp get() = heroHeightDp.dp
    val companion01: Dp get() = companion01Dp.dp
    val splash02: Dp get() = splash02Dp.dp
    val playlistCardWidth: Dp get() = playlistCardWidthDp.dp
    val listRowHeight: Dp get() = listRowHeightDp.dp

    companion object {
        const val LIST_ROW_HEIGHT_DP = 68
        const val SHORT_SCREEN_MAX_HEIGHT_DP = 750
        const val HIDE_COMPANION_MAX_HEIGHT_DP = 700
        const val WIDE_LAYOUT_MIN_WIDTH_DP = 600
        const val WIDE_LEFT_WEIGHT = 0.42f
        const val WIDE_RIGHT_WEIGHT = 0.58f
    }
}

/** 纯函数：按逻辑视口宽高（dp）计算 §8 档位与保护策略。 */
fun computeAstralAdaptiveSpec(widthDp: Int, heightDp: Int): AstralAdaptiveSpec {
    val isWide = widthDp >= AstralAdaptiveSpec.WIDE_LAYOUT_MIN_WIDTH_DP
    val isShort = heightDp < AstralAdaptiveSpec.SHORT_SCREEN_MAX_HEIGHT_DP
    val hideCompanion = heightDp < AstralAdaptiveSpec.HIDE_COMPANION_MAX_HEIGHT_DP

    val tier = when {
        widthDp <= 375 || heightDp < 780 -> ViewportTier.COMPACT
        widthDp >= 406 && heightDp >= 900 -> ViewportTier.FLAGSHIP
        else -> ViewportTier.MAINSTREAM
    }

    val playerCover = when (tier) {
        ViewportTier.COMPACT -> 224
        ViewportTier.MAINSTREAM -> 264
        ViewportTier.FLAGSHIP -> 288
    }
    val heroHeight = when (tier) {
        ViewportTier.COMPACT -> 196
        ViewportTier.MAINSTREAM -> 224
        ViewportTier.FLAGSHIP -> 248
    }
    val rawCompanion01 = when (tier) {
        ViewportTier.COMPACT -> 60
        ViewportTier.MAINSTREAM -> 82
        ViewportTier.FLAGSHIP -> 96
    }
    val companion01 = if (isShort) minOf(rawCompanion01, 60) else rawCompanion01
    val splash02 = when (tier) {
        ViewportTier.COMPACT -> 118
        ViewportTier.MAINSTREAM -> 142
        ViewportTier.FLAGSHIP -> 156
    }
    val playlistCardWidth = when (tier) {
        ViewportTier.COMPACT -> 108
        ViewportTier.MAINSTREAM -> 116
        ViewportTier.FLAGSHIP -> 126
    }

    return AstralAdaptiveSpec(
        tier = tier,
        viewportWidthDp = widthDp,
        viewportHeightDp = heightDp,
        playerCoverDp = playerCover,
        heroHeightDp = heroHeight,
        companion01Dp = companion01,
        splash02Dp = splash02,
        playlistCardWidthDp = playlistCardWidth,
        listRowHeightDp = AstralAdaptiveSpec.LIST_ROW_HEIGHT_DP,
        isShortScreen = isShort,
        hideCompanion01 = hideCompanion,
        isWidePlayerLayout = isWide,
    )
}

@Composable
internal fun rememberAstralAdaptiveSpec(): AstralAdaptiveSpec {
    val configuration = LocalConfiguration.current
    val widthDp = configuration.screenWidthDp
    val heightDp = configuration.screenHeightDp
    return remember(widthDp, heightDp) { computeAstralAdaptiveSpec(widthDp, heightDp) }
}
