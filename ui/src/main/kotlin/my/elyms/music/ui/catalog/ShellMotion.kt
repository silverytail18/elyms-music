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
import my.elyms.music.ui.player.LocalStageAnimatedVisibilityScope
import my.elyms.music.ui.player.LocalStageSharedTransitionScope
import my.elyms.music.ui.player.LocalStageTransitionMode
import my.elyms.music.ui.player.QUEUE_BACKDROP_SCALE
import my.elyms.music.ui.player.StageTransitionMode
import my.elyms.music.ui.player.isReducedMotionEnabled
import my.elyms.music.ui.player.resolveStageDuration
import my.elyms.music.ui.shell.*
import my.elyms.music.ui.theme.*
import my.elyms.music.ui.theme.astral.AstralGlobalBackdrop
import my.elyms.music.ui.theme.background.CustomBackgroundGlobalBackdrop
import my.elyms.music.ui.theme.background.RuntimeBackgroundResolution
import my.elyms.music.ui.theme.background.rememberResolvedBackground

internal val AppTab.indicatorIndex get() = AppTab.entries.indexOf(this)

@Composable
internal fun <T : Enum<T>> PeerPages(selected: T, modifier: Modifier, content: @Composable (T) -> Unit) {
    val distance = with(LocalDensity.current) { 10.dp.roundToPx() }
    val reduced = isReducedMotionEnabled()
    AnimatedContent(selected, modifier, transitionSpec = {
        val duration = resolveStageDuration(ElymsMotion.T2, reduced)
        val easing = if (reduced) LinearEasing else ElymsMotion.standardFluid
        if (reduced) {
            fadeIn(tween(duration, easing = easing)) togetherWith fadeOut(tween(duration, easing = easing))
        } else {
            val dx = if (targetState > initialState) distance else -distance
            val move = tween<androidx.compose.ui.unit.IntOffset>(duration, easing = easing)
            val fade = tween<Float>(duration, easing = easing)
            (slideInHorizontally(move) { dx } + fadeIn(fade)) togetherWith
                (slideOutHorizontally(move) { -dx } + fadeOut(fade))
        }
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
    val reduced = isReducedMotionEnabled()
    val duration = resolveStageDuration(ElymsMotion.T2, reduced)
    val easing = if (reduced) LinearEasing else ElymsMotion.standardFluid
    val position by animateFloatAsState(
        selected.toFloat(),
        tween(duration, easing = easing),
        label = "选中位置",
    )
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
                    tween(duration, easing = easing),
                    label = "分段文字",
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

@OptIn(ExperimentalSharedTransitionApi::class)
@Composable
internal fun ShellLayers(
    pushed: Boolean,
    tab: AppTab,
    onSelectTab: (AppTab) -> Unit,
    player: @Composable () -> Unit,
    primary: @Composable () -> Unit,
    secondary: @Composable () -> Unit,
    playerExpanded: Boolean = false,
    queueOpen: Boolean = false,
    playerOverlay: @Composable () -> Unit = {},
    queueOverlay: @Composable () -> Unit = {},
) {
    val existingSharedScope = LocalStageSharedTransitionScope.current
    if (existingSharedScope != null) {
        ShellLayersBody(
            pushed = pushed,
            tab = tab,
            onSelectTab = onSelectTab,
            player = player,
            primary = primary,
            secondary = secondary,
            playerExpanded = playerExpanded,
            queueOpen = queueOpen,
            playerOverlay = playerOverlay,
            queueOverlay = queueOverlay,
        )
    } else {
        SharedTransitionLayout(Modifier.fillMaxSize()) {
            CompositionLocalProvider(LocalStageSharedTransitionScope provides this) {
                ShellLayersBody(
                    pushed = pushed,
                    tab = tab,
                    onSelectTab = onSelectTab,
                    player = player,
                    primary = primary,
                    secondary = secondary,
                    playerExpanded = playerExpanded,
                    queueOpen = queueOpen,
                    playerOverlay = playerOverlay,
                    queueOverlay = queueOverlay,
                )
            }
        }
    }
}

@Composable
private fun ShellLayersBody(
    pushed: Boolean,
    tab: AppTab,
    onSelectTab: (AppTab) -> Unit,
    player: @Composable () -> Unit,
    primary: @Composable () -> Unit,
    secondary: @Composable () -> Unit,
    playerExpanded: Boolean,
    queueOpen: Boolean,
    playerOverlay: @Composable () -> Unit,
    queueOverlay: @Composable () -> Unit,
) {
    val colors = LocalElymsColors.current
    val astral = LocalAstralPalette.current
    val resolvedBg = rememberResolvedBackground()
    val activeCustomBg = resolvedBg.active
    val customBgAvailable = resolvedBg.resolution is RuntimeBackgroundResolution.CustomActive
    val reduced = isReducedMotionEnabled()
    val sceneBackdrop = if (astral != null || activeCustomBg != null) rememberBackdrop() else null
    val dockBackdrop = rememberBackdrop()
    val sheetBackdrop = rememberBackdrop()
    val transition = updateTransition(pushed, label = "次级页")
    val depth by transition.animateFloat(transitionSpec = {
        val duration = resolveStageDuration(if (targetState) ElymsMotion.T3 else 280, reduced)
        val easing = when {
            reduced -> LinearEasing
            targetState -> ElymsMotion.emphasizedDecel
            else -> ElymsMotion.standardFluid
        }
        tween(duration, easing = easing)
    }, label = "推入深度") { if (it) 1f else 0f }

    // 宿主解耦（R-U2A 建议 4）：次级页推入只令双岛视觉下沉淡出，绝不卸载 player() 节点或销毁控制器。
    val dockDropPx = with(LocalDensity.current) { 16.dp.toPx() }
    val pushedDockVisible by animateFloatAsState(
        targetValue = if (pushed) 0f else 1f,
        animationSpec = tween(
            durationMillis = resolveStageDuration(if (pushed) ElymsMotion.T2 else 300, reduced),
            easing = when {
                reduced -> LinearEasing
                pushed -> ElymsMotion.exitCrisp
                else -> ElymsMotion.emphasizedDecel
            },
        ),
        label = "次级页双岛显隐",
    )
    val navVisible by animateFloatAsState(
        targetValue = if (pushed || playerExpanded) 0f else 1f,
        animationSpec = tween(
            durationMillis = resolveStageDuration(if (pushed || playerExpanded) ElymsMotion.T2 else 300, reduced),
            easing = when {
                reduced -> LinearEasing
                pushed || playerExpanded -> ElymsMotion.exitCrisp
                else -> ElymsMotion.emphasizedDecel
            },
        ),
        label = "导航胶囊显隐",
    )
    // 队列抽屉升起时，底壳与双岛协同微缩至 0.968×（仅主壳态；播放页打开时由播放舞台自行微缩）。
    val shellScale by animateFloatAsState(
        targetValue = if (queueOpen && !playerExpanded) QUEUE_BACKDROP_SCALE else 1f,
        animationSpec = tween(
            durationMillis = resolveStageDuration(if (queueOpen) ElymsMotion.T3 else 260, reduced),
            easing = when {
                reduced -> LinearEasing
                queueOpen -> ElymsMotion.emphasizedDecel
                else -> ElymsMotion.standardFluid
            },
        ),
        label = "队列底壳微缩",
    )

    val navigationBars = WindowInsets.navigationBars
    val navigationBottom = navigationBars.asPaddingValues().calculateBottomPadding()
    val fog = remember(colors) {
        Brush.verticalGradient(*ElymsInsets.maskStops.map { (stop, alpha) ->
            stop to colors.canvas.copy(alpha = alpha)
        }.toTypedArray())
    }

    Box(Modifier.fillMaxSize().background(colors.canvas)) {
        // 录制队列抽屉之下的整层舞台（主壳+双岛 或 播放舞台），供 API 31+ 毛砂抽屉模糊重放。
        Box(Modifier.fillMaxSize().recordPage(sheetBackdrop)) {
            Box(
                Modifier.fillMaxSize()
                    .then(
                        if (shellScale != 1f) {
                            Modifier.graphicsLayer {
                                scaleX = shellScale
                                scaleY = shellScale
                            }
                        } else {
                            Modifier
                        },
                    ),
            ) {
                Box(
                    Modifier.fillMaxSize()
                        .then(
                            if (depth > 0f && !reduced) {
                                Modifier.graphicsLayer { translationX = -size.width * 0.18f * depth }
                            } else {
                                Modifier
                            },
                        )
                        .drawWithContent {
                            drawContent()
                            if (depth > 0f) drawRect(colors.pushScrim, alpha = depth)
                        }
                        .recordPage(dockBackdrop)
                        .then(if (pushed || playerExpanded) Modifier.clearAndSetSemantics {} else Modifier),
                ) {
                    if (activeCustomBg != null) {
                        Box(Modifier.fillMaxSize().recordPage(sceneBackdrop)) {
                            CustomBackgroundGlobalBackdrop(active = activeCustomBg, modifier = Modifier.fillMaxSize())
                        }
                    } else if (astral != null) {
                        Box(Modifier.fillMaxSize().recordPage(sceneBackdrop)) {
                            AstralGlobalBackdrop(
                                modifier = Modifier.fillMaxSize(),
                                customBackgroundAvailable = customBgAvailable,
                            )
                        }
                    }
                    CompositionLocalProvider(LocalBackdrop provides sceneBackdrop) {
                        Box(
                            Modifier.fillMaxSize().windowInsetsPadding(
                                WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal),
                            ).imePadding(),
                        ) { primary() }
                    }
                    Box(
                        Modifier.align(Alignment.BottomCenter)
                            .fillMaxWidth()
                            .height(primaryListBottom(navigationBottom))
                            .background(fog),
                    )
                }

                // 悬浮双岛层：导航胶囊随次级页或播放页展开下沉淡出；迷你条节点全程常驻不销毁，
                // 仅在次级页推入时视觉下沉淡出；展开/收起播放页时不向共享封面祖先施加 translationY/scale。
                CompositionLocalProvider(LocalBackdrop provides dockBackdrop) {
                    Box(
                        Modifier.align(Alignment.BottomCenter)
                            .windowInsetsPadding(navigationBars.only(WindowInsetsSides.Horizontal))
                            .padding(bottom = dockBottom(navigationBottom)),
                        contentAlignment = Alignment.BottomCenter,
                    ) {
                        Box(
                            Modifier
                                .graphicsLayer {
                                    alpha = navVisible
                                    translationY = if (reduced) 0f else dockDropPx * (1f - navVisible)
                                }
                                .then(if (pushed || playerExpanded) Modifier.clearAndSetSemantics {} else Modifier),
                        ) {
                            FolioSurface(
                                Modifier.padding(horizontal = 32.dp).fillMaxWidth().height(ElymsInsets.navigation),
                                radius = ElymsRadius.pill, floating = true,
                            ) {
                                SlidingPill(
                                    AppTab.entries.map { it.title },
                                    tab.indicatorIndex,
                                    { onSelectTab(AppTab.entries[it]) },
                                    Modifier.fillMaxSize(),
                                    tabs = true,
                                    enabled = !pushed && !playerExpanded,
                                )
                            }
                        }

                        // 迷你条：!pushed 时零 translationY/scale，确保反向 FLIP 落点精准无上跳。
                        val miniModifier = if (pushed || pushedDockVisible < 1f) {
                            Modifier
                                .graphicsLayer {
                                    alpha = pushedDockVisible
                                    translationY = if (reduced) 0f else dockDropPx * (1f - pushedDockVisible)
                                }
                                .then(if (pushed) Modifier.clearAndSetSemantics {} else Modifier)
                        } else {
                            Modifier
                        }
                        Box(miniModifier, contentAlignment = Alignment.BottomCenter) {
                            AnimatedVisibility(
                                visible = !playerExpanded,
                                enter = fadeIn(
                                    tween(
                                        durationMillis = resolveStageDuration(ElymsMotion.T3, reduced),
                                        easing = if (reduced) LinearEasing else ElymsMotion.standardFluid,
                                    ),
                                ),
                                exit = fadeOut(
                                    tween(
                                        durationMillis = resolveStageDuration(180, reduced),
                                        easing = if (reduced) LinearEasing else ElymsMotion.exitCrisp,
                                    ),
                                ),
                            ) {
                                val dockTransitionMode = if (playerExpanded) {
                                    StageTransitionMode.ExpandToPlayer
                                } else {
                                    StageTransitionMode.CollapseToMini
                                }
                                CompositionLocalProvider(
                                    LocalStageAnimatedVisibilityScope provides this,
                                    LocalStageTransitionMode provides dockTransitionMode,
                                ) {
                                    player()
                                }
                            }
                            if (pushed) {
                                Box(Modifier.matchParentSize().pointerInput(Unit) {
                                    awaitPointerEventScope {
                                        while (true) awaitPointerEvent().changes.forEach { it.consume() }
                                    }
                                })
                            }
                        }
                    }
                }

                // 退出期间保留次级页和左缘投影；阻断从空白区穿透到底页的点击。
                if (pushed || depth > 0f) {
                    InputShield()
                    Box(
                        Modifier.fillMaxSize().graphicsLayer {
                            translationX = if (reduced) 0f else size.width * (1f - depth)
                        },
                    ) {
                        Box(
                            Modifier.fillMaxHeight().width(32.dp).offset(x = (-32).dp)
                                .graphicsLayer { alpha = depth }
                                .background(
                                    Brush.horizontalGradient(
                                        listOf(Color.Transparent, colors.pushScrim.copy(alpha = 0.09f)),
                                    ),
                                ),
                        )
                        val secondaryBg = if (astral != null) {
                            Modifier.background(Brush.verticalGradient(listOf(astral.sky0, astral.sky1, astral.sky2)))
                        } else {
                            Modifier.background(colors.canvas)
                        }
                        Box(Modifier.fillMaxSize().then(secondaryBg).safeDrawingPadding()) { secondary() }
                    }
                    if (!pushed) InputShield()
                }
            }

            // 独立全屏播放舞台覆盖层（位于主壳与次级页之上，始终挂在同一根 SharedTransitionLayout 下）。
            playerOverlay()
        }

        // 单一毛砂队列底部抽屉覆盖层（位于播放舞台与主壳之上，消费 sheetBackdrop 实现 API 31+ 真实毛砂模糊）。
        CompositionLocalProvider(LocalBackdrop provides sheetBackdrop) {
            queueOverlay()
        }
    }
}
