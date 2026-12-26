package my.elyms.music.ui.queue

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import my.elyms.music.domain.PlayerPort
import my.elyms.music.domain.QueuePort
import my.elyms.music.ui.player.isReducedMotionEnabled
import my.elyms.music.ui.player.resolveStageDuration
import my.elyms.music.ui.shell.FolioSheetSurface
import my.elyms.music.ui.theme.ElymsMotion
import my.elyms.music.ui.theme.ElymsRadius
import my.elyms.music.ui.theme.LocalElymsColors

/**
 * 全 App 单一毛砂队列底部抽屉（§3.7 / §5.2 / §6.4）：
 * - 从播放页、歌词页、迷你条、壳层四处入口打开的均为此唯一实现；
 * - 高度 70% 屏高、`26dp` 顶部双圆角、`94%` 暖白毛砂（API 31+ 26dp 模糊 / API 29–30 0.96 SurfaceElevated 降级）；
 * - 升起 `340ms Emphasized Decel` / 收起 `260ms Standard Fluid`（`102% ↔ 0%`），
 *   遮罩入 `240ms Emphasized Decel` / 出 `200ms Exit Crisp`；系统减弱动画时 `<= 10ms` 线性瞬切；
 * - 内部直接复用 [QueueScreenBody] 与 [QueueUiController]，拖拽重排、滑删、延迟提交撤销方案 A 与超时检查零改动。
 */
@Composable
fun QueueDrawerOverlay(
    visible: Boolean,
    queuePort: QueuePort,
    playerPort: PlayerPort,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
    onLoadFeaturedQueue: (() -> Unit)? = null,
    coverSlot: (@Composable (coverKey: String?, modifier: Modifier) -> Unit)? = null,
) {
    val colors = LocalElymsColors.current
    val reduced = isReducedMotionEnabled()

    val scrimAlpha by animateFloatAsState(
        targetValue = if (visible) 1f else 0f,
        animationSpec = tween(
            durationMillis = resolveStageDuration(if (visible) ElymsMotion.T2 else 200, reduced),
            easing = when {
                reduced -> LinearEasing
                visible -> ElymsMotion.emphasizedDecel
                else -> ElymsMotion.exitCrisp
            },
        ),
        label = "队列遮罩透明",
    )
    val sheetProgress by animateFloatAsState(
        targetValue = if (visible) 1f else 0f,
        animationSpec = tween(
            durationMillis = resolveStageDuration(if (visible) ElymsMotion.T3 else 260, reduced),
            easing = when {
                reduced -> LinearEasing
                visible -> ElymsMotion.emphasizedDecel
                else -> ElymsMotion.standardFluid
            },
        ),
        label = "队列抽屉进退场",
    )

    if (!visible && sheetProgress <= 0.001f && scrimAlpha <= 0.001f) return

    val dismissInteraction = remember { MutableInteractionSource() }
    val sheetConsumeInteraction = remember { MutableInteractionSource() }
    Box(modifier = modifier.fillMaxSize()) {
        // 半透明遮罩（点击收起抽屉）
        Box(
            modifier = Modifier
                .fillMaxSize()
                .graphicsLayer { alpha = scrimAlpha }
                .background(colors.scrim)
                .clickable(
                    interactionSource = dismissInteraction,
                    indication = null,
                    enabled = visible,
                    onClickLabel = "关闭播放队列",
                    onClick = onDismiss,
                ),
        )

        // 毛砂底部抽屉本体（70% 屏高，102% → 0% 升收）
        FolioSheetSurface(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .fillMaxHeight(0.70f)
                .graphicsLayer {
                    translationY = size.height * 1.02f * (1f - sheetProgress)
                }
                .clickable(
                    interactionSource = sheetConsumeInteraction,
                    indication = null,
                    onClick = {},
                ),
            topRadius = ElymsRadius.sheet,
        ) {
            QueueScreenBody(
                queuePort = queuePort,
                playerPort = playerPort,
                onBack = onDismiss,
                onLoadFeaturedQueue = onLoadFeaturedQueue,
                coverSlot = coverSlot,
                modifier = Modifier.fillMaxSize(),
            )
        }
    }
}
