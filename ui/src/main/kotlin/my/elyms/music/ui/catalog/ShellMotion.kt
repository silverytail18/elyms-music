package my.elyms.music.ui.catalog

import androidx.compose.animation.*
import androidx.compose.animation.core.*
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.dp
import my.elyms.music.ui.shell.*
import my.elyms.music.ui.theme.*

internal val AppTab.indicatorIndex get() = AppTab.entries.indexOf(this)

@Composable
internal fun <T : Enum<T>> PeerPages(selected: T, modifier: Modifier, content: @Composable (T) -> Unit) {
    val distance = with(LocalDensity.current) { 10.dp.roundToPx() }
    AnimatedContent(selected, modifier, transitionSpec = {
        val dx = if (targetState > initialState) distance else -distance
        val move = tween<androidx.compose.ui.unit.IntOffset>(ElymsMotion.T2, easing = ElymsMotion.standardFluid)
        val fade = tween<Float>(ElymsMotion.T2, easing = ElymsMotion.standardFluid)
        (slideInHorizontally(move) { dx } + fadeIn(fade)) togetherWith
            (slideOutHorizontally(move) { -dx } + fadeOut(fade))
    }, label = "同级页面") { page ->
        Box(Modifier.fillMaxSize()) {
            content(page)
            if (page != selected) InputShield()
        }
    }
}

@Composable
private fun InputShield() {
    Box(Modifier.fillMaxSize().pointerInput(Unit) {
        awaitPointerEventScope {
            while (true) awaitPointerEvent().changes.forEach { it.consume() }
        }
    })
}

internal fun ElymsColors.pillInk(selected: Boolean, tabs: Boolean) = when {
    selected -> inkPrimary
    tabs -> inkTertiary
    else -> inkSecondary
}

@Composable
internal fun SlidingPill(
    labels: List<String>,
    selected: Int,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier,
    tabs: Boolean = false,
    enabled: Boolean = true,
) {
    val colors = LocalElymsColors.current
    val type = LocalElymsTypography.current
    val position by animateFloatAsState(selected.toFloat(),
        tween(ElymsMotion.T2, easing = ElymsMotion.standardFluid), label = "选中位置")
    Box(modifier.folioEnabled(enabled).padding(if (tabs) ElymsSpacing.baseline else 3.dp)) {
        val thumb = Modifier.fillMaxHeight().fillMaxWidth(1f / labels.size)
            .graphicsLayer { translationX = size.width * position }
        if (selected in labels.indices) {
            if (tabs) Box(thumb.background(colors.surfaceRecessed, CircleShape))
            else FolioSurface(thumb, radius = ElymsRadius.pill) {}
        }
        Row(Modifier.fillMaxSize().selectableGroup()) {
            labels.forEachIndexed { index, title ->
                val ink by animateColorAsState(
                    colors.pillInk(index == selected, tabs),
                    tween(ElymsMotion.T2, easing = ElymsMotion.standardFluid), label = "分段文字",
                )
                Row(
                    Modifier.weight(1f).fillMaxHeight().clip(CircleShape)
                        .selectable(index == selected, enabled = enabled, role = Role.Tab, onClick = { onSelect(index) }),
                    horizontalArrangement = Arrangement.Center,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (tabs) {
                        val icon = when (AppTab.entries[index]) {
                            AppTab.Recommend -> Glyph.Compass
                            AppTab.Search -> Glyph.Search
                            AppTab.Mine -> Glyph.Book
                        }
                        FolioIcon(icon, color = ink)
                        Spacer(Modifier.width(6.dp))
                    }
                    Text(title, color = ink, style = type.metaCaption, maxLines = 1)
                }
            }
        }
    }
}

@Composable
internal fun ShellLayers(
    pushed: Boolean,
    tab: AppTab,
    onSelectTab: (AppTab) -> Unit,
    player: @Composable () -> Unit,
    primary: @Composable () -> Unit,
    secondary: @Composable () -> Unit,
) {
    val colors = LocalElymsColors.current
    val backdrop = rememberBackdrop()
    val transition = updateTransition(pushed, label = "次级页")
    val depth by transition.animateFloat(transitionSpec = {
        if (targetState) tween(ElymsMotion.T3, easing = ElymsMotion.emphasizedDecel)
        else tween(280, easing = ElymsMotion.standardFluid)
    }, label = "推入深度") { if (it) 1f else 0f }
    val fog = remember(colors) {
        Brush.verticalGradient(*ElymsInsets.maskStops.map { (stop, alpha) ->
            stop to colors.canvas.copy(alpha = alpha)
        }.toTypedArray())
    }
    Box(Modifier.fillMaxSize().background(colors.canvas)) {
        Box(Modifier.fillMaxSize().graphicsLayer { translationX = -size.width * 0.18f * depth }
            .drawWithContent {
                drawContent()
                drawRect(colors.pushScrim, alpha = depth)
            }.recordPage(backdrop).then(if (pushed) Modifier.clearAndSetSemantics {} else Modifier)) {
            Box(Modifier.fillMaxSize().windowInsetsPadding(
                WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal)
            ).imePadding()) { primary() }
            Box(Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(ElymsInsets.maskHeight).background(fog))
        }
        CompositionLocalProvider(LocalBackdrop provides backdrop) {
            val drop = with(LocalDensity.current) { 16.dp.roundToPx() }
            AnimatedVisibility(
                visible = !pushed,
                modifier = Modifier.align(Alignment.BottomCenter),
                enter = fadeIn(tween(300, easing = ElymsMotion.emphasizedDecel)) +
                    slideInVertically(tween(300, easing = ElymsMotion.emphasizedDecel)) { drop },
                exit = fadeOut(tween(ElymsMotion.T2, easing = ElymsMotion.exitCrisp)) +
                    slideOutVertically(tween(ElymsMotion.T2, easing = ElymsMotion.exitCrisp)) { drop },
            ) {
                Box(contentAlignment = Alignment.BottomCenter) {
                    FolioSurface(
                        Modifier.navigationBarsPadding().padding(bottom = ElymsInsets.gestureGap)
                            .padding(horizontal = 32.dp).fillMaxWidth().height(ElymsInsets.navigation),
                        radius = ElymsRadius.pill, floating = true,
                    ) {
                        SlidingPill(AppTab.entries.map { it.title }, tab.indicatorIndex,
                            { onSelectTab(AppTab.entries[it]) }, Modifier.fillMaxSize(), tabs = true)
                    }
                    player()
                }
            }
        }
        // 退出期间保留页面和左缘投影；阻断从空白区穿透到底页的点击。
        if (pushed || depth > 0f) {
            InputShield()
            Box(Modifier.fillMaxSize().graphicsLayer { translationX = size.width * (1f - depth) }) {
                Box(Modifier.fillMaxHeight().width(32.dp).offset(x = (-32).dp)
                    .graphicsLayer { alpha = depth }
                    .background(Brush.horizontalGradient(listOf(Color.Transparent, colors.pushScrim.copy(alpha = 0.09f)))))
                Box(Modifier.fillMaxSize().background(colors.canvas).safeDrawingPadding()) { secondary() }
            }
            if (!pushed) InputShield()
        }
    }
}
