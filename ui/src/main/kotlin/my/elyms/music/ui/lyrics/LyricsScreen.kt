package my.elyms.music.ui.lyrics

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.DragInteraction
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import my.elyms.music.domain.AccountScope
import my.elyms.music.domain.LyricsPort
import my.elyms.music.domain.PlayerPort
import my.elyms.music.ui.catalog.SlidingPill
import my.elyms.music.ui.player.CoverSlot
import my.elyms.music.ui.player.FilmAuraStageBackground
import my.elyms.music.ui.player.FilmCoverArtwork
import my.elyms.music.ui.player.InkPlayOrb
import my.elyms.music.ui.player.PlayerStagePolarityScope
import my.elyms.music.ui.player.PlayerStageTopChrome
import my.elyms.music.ui.player.isReducedMotionEnabled
import my.elyms.music.ui.player.motion.AnimationLevel
import my.elyms.music.ui.player.motion.DegradationPolicy
import my.elyms.music.ui.player.motion.FrameBudgetSource
import my.elyms.music.ui.player.motion.HighRefreshRequester
import my.elyms.music.ui.player.motion.PlayerHighRefreshEffect
import my.elyms.music.ui.player.motion.rememberEffectiveAnimationLevel
import my.elyms.music.ui.player.resolveStageDuration
import my.elyms.music.ui.player.stageSharedCover
import my.elyms.music.ui.shell.FolioAction
import my.elyms.music.ui.shell.FolioEmpty
import my.elyms.music.ui.shell.FolioSurface
import my.elyms.music.ui.shell.Glyph
import my.elyms.music.ui.shell.folioClick
import my.elyms.music.ui.shell.paperEdges
import my.elyms.music.ui.theme.ElevationLevel
import my.elyms.music.ui.theme.ElymsInsets
import my.elyms.music.ui.theme.ElymsMotion
import my.elyms.music.ui.theme.ElymsRadius
import my.elyms.music.ui.theme.ElymsSpacing
import my.elyms.music.ui.theme.FilmAura
import my.elyms.music.ui.theme.FolioAura
import my.elyms.music.ui.theme.LocalAstralPalette
import my.elyms.music.ui.theme.LocalElymsColors
import my.elyms.music.ui.theme.LocalElymsTypography
import my.elyms.music.ui.theme.LocalThemeConfig
import my.elyms.music.ui.theme.ShadowLayer
import my.elyms.music.ui.theme.astral.AstralLyricsPetalMarker
import my.elyms.music.ui.theme.astral.AstralPlayerStageBackdrop
import my.elyms.music.ui.theme.astral.resolveAstralFxPresentation
import my.elyms.music.ui.theme.background.CustomBackgroundPlayerBackdrop
import my.elyms.music.ui.theme.background.RuntimeBackgroundResolution
import my.elyms.music.ui.theme.background.rememberResolvedBackground

/**
 * 逐字歌词同台视景（§3.6 / §6.1 / §6.5）：
 * - 直接消费 `LocalElymsColors` + 当前曲目 `FilmAura` 三层光晕，彻底移除旧蓝紫独立色板；
 * - 零装饰槽（SYNTHESIS §5）；
 * - 在播放态仅由单一活动行在 Draw 阶段读取 `withFrameNanos` 推进 <=200ms 外推与 8% 柔边扫光，
 *   非活动行固定 22sp 基字号并通过 GPU `scale(0.82)` 与三档景深透明呈现，杜绝字号重排抖动；
 * - 既可作为播放页同台姊妹视景（`sharedStage = true`，共享舞台纸基、三层光晕与顶栏），
 *   也可独立挂载预览/测试（`sharedStage = false`）。
 */
@Composable
fun LyricsScreen(
    playerPort: PlayerPort,
    lyricsPort: LyricsPort,
    modifier: Modifier = Modifier,
    accountScope: AccountScope? = DEFAULT_PUBLIC_LYRICS_SCOPE,
    onBack: (() -> Unit)? = null,
    animationLevel: AnimationLevel = AnimationLevel.LEVEL_0,
    frameBudgetSource: FrameBudgetSource? = null,
    degradationPolicy: DegradationPolicy = DegradationPolicy(),
    enableHighRefresh: Boolean = true,
    highRefreshRequesterOverride: HighRefreshRequester? = null,
    clockMs: () -> Long = { System.nanoTime() / 1_000_000L },
    coverSlot: @Composable (coverKey: String?, modifier: Modifier) -> Unit = { coverKey, slotModifier ->
        LyricsCoverSlot(coverKey = coverKey, modifier = slotModifier)
    },
    sharedStage: Boolean = false,
    onOpenQueue: (() -> Unit)? = null,
    nestedScrollConnection: NestedScrollConnection? = null,
    stagedProgress: Float = 1f,
) {
    PlayerHighRefreshEffect(
        enabled = enableHighRefresh,
        requesterOverride = highRefreshRequesterOverride,
    )

    val effectiveAnimationLevel = rememberEffectiveAnimationLevel(
        baseLevel = animationLevel,
        frameBudgetSource = frameBudgetSource,
        policy = degradationPolicy,
    )

    key(accountScope, playerPort, lyricsPort) {
        val coroutineScope = rememberCoroutineScope()
        val controller = remember(playerPort, lyricsPort, accountScope, coroutineScope) {
            LyricsUiController(
                playerPort = playerPort,
                lyricsPort = lyricsPort,
                coroutineScope = coroutineScope,
                initialScope = accountScope,
                clockMs = clockMs,
            )
        }

        DisposableEffect(controller) {
            controller.start()
            onDispose { controller.stop() }
        }

        val rawState by controller.state.collectAsState()
        val uiState = resolveScopedLyricsUiState(expectedScope = accountScope, state = rawState)

        val effectiveTrackPositionMs = remember { mutableLongStateOf(uiState.anchor.anchorTrackPositionMs) }
        LaunchedEffect(controller, uiState.anchor) {
            val currentAnchor = uiState.anchor
            val effectiveCapMs = controller.maxExtrapolationMs.coerceIn(0L, MAX_LYRICS_EXTRAPOLATION_MS)
            val initialNowMs = clockMs()
            val initialPosMs = computeEffectiveTrackPositionMs(
                anchor = currentAnchor,
                nowMonotonicMs = initialNowMs,
                maxExtrapolationMs = effectiveCapMs,
            )
            effectiveTrackPositionMs.longValue = initialPosMs
            if (!currentAnchor.canExtrapolate || effectiveCapMs <= 0L) return@LaunchedEffect
            if (
                initialNowMs - currentAnchor.capturedAtMonotonicMs >= effectiveCapMs ||
                (currentAnchor.maxTrackPositionMs != null && initialPosMs >= currentAnchor.maxTrackPositionMs)
            ) {
                return@LaunchedEffect
            }
            while (true) {
                var reachedCap = false
                withFrameNanos {
                    val nowMs = clockMs()
                    val posMs = computeEffectiveTrackPositionMs(
                        anchor = currentAnchor,
                        nowMonotonicMs = nowMs,
                        maxExtrapolationMs = effectiveCapMs,
                    )
                    effectiveTrackPositionMs.longValue = posMs
                    controller.syncActiveLineAt(nowMs)
                    val elapsedMs = nowMs - currentAnchor.capturedAtMonotonicMs
                    val hitMaxTrack = currentAnchor.maxTrackPositionMs != null &&
                        posMs >= currentAnchor.maxTrackPositionMs
                    if (elapsedMs >= effectiveCapMs || hitMaxTrack) {
                        reachedCap = true
                    }
                }
                if (reachedCap) break
            }
        }

        val holdUntilMs = uiState.scrollFollow.autoFollowSuspendedUntilMs
        LaunchedEffect(controller, holdUntilMs) {
            if (holdUntilMs != null) {
                val remainingMs = (holdUntilMs - clockMs()).coerceAtLeast(0L)
                if (remainingMs > 0L) {
                    delay(remainingMs)
                }
                controller.checkAutoFollowResume()
            }
        }

        LyricsContent(
            uiState = uiState,
            trackPositionProvider = { effectiveTrackPositionMs.longValue },
            onSelectTrackMode = { mode -> controller.selectTrackMode(mode) },
            onLineClick = { index -> controller.seekToLine(index) },
            onRetryLyrics = { controller.retryLyrics() },
            onTogglePlayPause = { controller.togglePlayPause() },
            onUserScrollStarted = { controller.onUserScrollStarted() },
            onUserScrollEnded = { controller.onUserScrollEnded() },
            onRecenter = { controller.recenterToActiveLine() },
            onBack = onBack,
            animationLevel = effectiveAnimationLevel,
            coverSlot = coverSlot,
            modifier = modifier,
            sharedStage = sharedStage,
            onOpenQueue = onOpenQueue,
            onSeekFraction = { fraction -> controller.seekToFraction(fraction) },
            nestedScrollConnection = nestedScrollConnection,
            stagedProgress = stagedProgress,
        )
    }
}

/**
 * 无状态逐字歌词布局，供同台播放舞台与独立预览/测试共用。严格零装饰槽。
 */
@Composable
fun LyricsContent(
    uiState: LyricsUiState,
    trackPositionProvider: () -> Long,
    onSelectTrackMode: (LyricsTrackMode) -> Unit,
    onLineClick: (Int) -> Unit,
    onRetryLyrics: () -> Unit,
    onTogglePlayPause: () -> Unit,
    onUserScrollStarted: () -> Unit,
    onUserScrollEnded: () -> Unit,
    onRecenter: () -> Unit,
    modifier: Modifier = Modifier,
    onBack: (() -> Unit)? = null,
    animationLevel: AnimationLevel = AnimationLevel.LEVEL_0,
    coverSlot: @Composable (coverKey: String?, modifier: Modifier) -> Unit = { coverKey, slotModifier ->
        LyricsCoverSlot(coverKey = coverKey, modifier = slotModifier)
    },
    sharedStage: Boolean = false,
    onOpenQueue: (() -> Unit)? = null,
    onSeekFraction: ((Float) -> Unit)? = null,
    nestedScrollConnection: NestedScrollConnection? = null,
    stagedProgress: Float = 1f,
) {
    val colors = LocalElymsColors.current
    val reduced = isReducedMotionEnabled()
    val header = uiState.trackHeader
    val aura = remember(header?.trackId, header?.entryId) {
        FilmAura.forSong(header?.trackId?.toString() ?: header?.entryId?.toString() ?: "0")
    }
    val stagedOffsetPx = with(LocalDensity.current) { 14.dp.toPx() }
    val stagedModifier = if (stagedProgress < 1f && !reduced) {
        Modifier.graphicsLayer {
            translationY = stagedOffsetPx * (1f - stagedProgress)
            alpha = stagedProgress
        }
    } else {
        Modifier
    }

    Box(modifier = modifier.fillMaxSize()) {
        val astral = LocalAstralPalette.current
        val resolvedBg = if (!sharedStage) rememberResolvedBackground() else null
        val activeCustomBg = resolvedBg?.active
        val customBgAvailable = resolvedBg?.resolution is RuntimeBackgroundResolution.CustomActive
        if (!sharedStage) {
            if (activeCustomBg != null) {
                CustomBackgroundPlayerBackdrop(
                    active = activeCustomBg,
                    inLyrics = true,
                    modifier = Modifier.fillMaxSize(),
                )
            } else if (astral != null) {
                AstralPlayerStageBackdrop(
                    aura = aura,
                    inLyrics = true,
                    level = animationLevel,
                    modifier = Modifier.fillMaxSize(),
                    customBackgroundAvailable = customBgAvailable,
                )
            } else {
                FilmAuraStageBackground(
                    aura = aura,
                    level = animationLevel,
                    modifier = Modifier.fillMaxSize(),
                )
            }
        }

        PlayerStagePolarityScope(useDarkScrimOverride = !sharedStage && activeCustomBg != null) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .then(if (!sharedStage) Modifier.statusBarsPadding() else Modifier),
            ) {
            if (!sharedStage) {
                PlayerStageTopChrome(
                    onCollapse = onBack,
                    onOpenQueue = onOpenQueue,
                )
            }

            // 顶区（严格零 translationY/scale，确保 42dp 缩略封面 FLIP 落点精准无跳变）。
            LyricsHeaderStrip(
                header = header,
                aura = aura,
                onBackToCover = onBack,
                coverSlot = coverSlot,
            )

            // 非共享内容分拍交接区（模式滑块 / 歌词羽化视窗 / 底部三栏控条）。
            Column(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .then(stagedModifier),
            ) {
                LyricsModeSegmentedBar(
                    selectedMode = uiState.selectedMode,
                    onSelectMode = onSelectTrackMode,
                    modifier = Modifier
                        .padding(horizontal = ElymsSpacing.lyricsPage)
                        .padding(bottom = 8.dp),
                )

                Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
                    when (val body = uiState.body) {
                        is LyricsBodyState.Empty -> {
                            FolioEmpty(
                                icon = Glyph.Lyrics,
                                title = lyricsMessageText(body.messageKey),
                                description = "选择并播放歌曲后，这里将同步展示逐字歌词",
                            )
                        }

                        is LyricsBodyState.Loading -> {
                            LyricsLoadingPane(message = lyricsMessageText(body.messageKey))
                        }

                        is LyricsBodyState.NoLyrics -> {
                            FolioEmpty(
                                icon = Glyph.Lyrics,
                                title = lyricsMessageText(body.messageKey),
                                description = "当前曲目未收录可用歌词",
                            )
                        }

                        is LyricsBodyState.Instrumental -> {
                            FolioEmpty(
                                icon = Glyph.Lyrics,
                                title = lyricsMessageText(body.messageKey),
                                description = "当前曲目为纯音乐，无伴唱歌词",
                            )
                        }

                        is LyricsBodyState.Failed -> {
                            FolioEmpty(
                                icon = Glyph.Lyrics,
                                title = "歌词加载失败",
                                description = lyricsMessageText(body.messageKey),
                                action = if (body.canRetry) "重试加载歌词" else null,
                                onAction = if (body.canRetry) onRetryLyrics else null,
                            )
                        }

                        is LyricsBodyState.Available -> {
                            val missingKey = body.missingTrackMessageKey
                            if (missingKey != null) {
                                LyricsMissingTrackPane(
                                    message = lyricsMessageText(missingKey),
                                    availableModes = body.availability.availableModes(),
                                    onSelectMode = onSelectTrackMode,
                                )
                            } else {
                                LyricsLinesPane(
                                    body = body,
                                    isPlaying = uiState.isPlaying,
                                    trackPositionProvider = trackPositionProvider,
                                    scrollFollow = uiState.scrollFollow,
                                    seekEnabled = uiState.transport.seekEnabled,
                                    lastSeekFeedbackLineIndex = uiState.lastSeekFeedbackLineIndex,
                                    onLineClick = onLineClick,
                                    onUserScrollStarted = onUserScrollStarted,
                                    onUserScrollEnded = onUserScrollEnded,
                                    onRecenter = onRecenter,
                                    nestedScrollConnection = nestedScrollConnection,
                                )
                            }
                        }
                    }
                }

                LyricsBottomTransportBar(
                    transport = uiState.transport,
                    aura = aura,
                    onTogglePlayPause = onTogglePlayPause,
                    onSeekFraction = onSeekFraction,
                    reducedMotion = reduced,
                )
            }
        }
        }
    }
}

@Composable
private fun LyricsHeaderStrip(
    header: LyricsTrackHeaderUiState?,
    aura: FilmAura,
    onBackToCover: (() -> Unit)?,
    coverSlot: @Composable (coverKey: String?, modifier: Modifier) -> Unit,
) {
    val colors = LocalElymsColors.current
    val type = LocalElymsTypography.current
    val thumbShadow = remember(aura) {
        ElevationLevel(
            surface = Color.Transparent,
            shadows = listOf(ShadowLayer(y = 6.dp, blur = 14.dp, alpha = 0.24f, spread = (-2).dp, color = aura.auraDeep)),
        )
    }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = ElymsSpacing.lyricsPage)
            .padding(top = 6.dp, bottom = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (header != null) {
            val coverModifier = Modifier
                .size(ElymsSpacing.miniCover)
                .stageSharedCover(header.trackId, header.entryId, header.coverKey)
                .paperEdges(thumbShadow, ElymsRadius.thumb)
                .clip(RoundedCornerShape(ElymsRadius.thumb))
                .then(
                    if (onBackToCover != null) {
                        Modifier.clickable(
                            role = Role.Button,
                            onClickLabel = "返回封面",
                            onClick = onBackToCover,
                        )
                    } else {
                        Modifier
                    },
                )
            CompositionLocalProviderForLyricsAura(aura) {
                coverSlot(header.coverKey, coverModifier)
            }
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    text = header.title,
                    style = type.sectionTitle.copy(fontSize = 16.sp, lineHeight = 22.sp),
                    color = colors.inkPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(Modifier.height(1.dp))
                Text(
                    text = header.subtitle,
                    style = type.metaCaption,
                    color = colors.inkSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        } else {
            Text(
                text = "逐字歌词",
                style = type.sectionTitle,
                color = colors.inkPrimary,
                modifier = Modifier.weight(1f),
            )
        }

        if (onBackToCover != null) {
            Spacer(Modifier.width(10.dp))
            val astral = LocalAstralPalette.current
            val pillSurface = astral?.surfaceGlass ?: colors.surfaceElevated.copy(alpha = 0.74f)
            val topLight = astral?.topEdgeHighlight ?: Color.White.copy(alpha = 0.90f)
            Box(
                modifier = Modifier
                    .clip(CircleShape)
                    .background(pillSurface, CircleShape)
                    .border(ElymsSpacing.hairline, colors.hairlineRim, CircleShape)
                    .drawBehind {
                        val edge = ElymsSpacing.hairline.toPx()
                        drawLine(
                            topLight,
                            Offset(size.height / 2f, edge / 2f),
                            Offset(size.width - size.height / 2f, edge / 2f),
                            edge,
                        )
                    }
                    .folioClick(scale = 0.96f, onClick = onBackToCover)
                    .padding(horizontal = 12.dp, vertical = 6.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = "封面",
                    style = type.metaCaption.copy(fontWeight = FontWeight.Medium),
                    color = colors.inkPrimary,
                    maxLines = 1,
                )
            }
        }
    }
}

@Composable
private fun LyricsModeSegmentedBar(
    selectedMode: LyricsTrackMode,
    onSelectMode: (LyricsTrackMode) -> Unit,
    modifier: Modifier = Modifier,
) {
    val astral = LocalAstralPalette.current
    val trackBg = if (astral != null) astral.surfaceRecessed else Color(0x0F191612) // rgba(25,22,18,0.06) per §4.1
    SlidingPill(
        labels = LyricsTrackMode.entries.map { it.label },
        selected = lyricsModeIndex(selectedMode),
        onSelect = { onSelectMode(lyricsModeFromIndex(it)) },
        modifier = modifier
            .width(174.dp)
            .height(34.dp)
            .background(trackBg, CircleShape),
        tabs = false,
    )
}

@Composable
private fun LyricsLinesPane(
    body: LyricsBodyState.Available,
    isPlaying: Boolean,
    trackPositionProvider: () -> Long,
    scrollFollow: LyricsScrollFollowUiState,
    seekEnabled: Boolean,
    lastSeekFeedbackLineIndex: Int?,
    onLineClick: (Int) -> Unit,
    onUserScrollStarted: () -> Unit,
    onUserScrollEnded: () -> Unit,
    onRecenter: () -> Unit,
    nestedScrollConnection: NestedScrollConnection?,
) {
    val listState = rememberLazyListState()
    val density = LocalDensity.current
    var viewportHeightPx by remember { mutableIntStateOf(0) }
    val estimatedLineHeightPx = with(density) { 58.dp.roundToPx() }

    val viewportPadding = remember(viewportHeightPx, estimatedLineHeightPx) {
        computeLyricsViewportPaddingPx(
            viewportHeightPx = viewportHeightPx,
            estimatedLineHeightPx = estimatedLineHeightPx,
            anchorFraction = ACTIVE_LINE_VIEWPORT_FRACTION,
        )
    }

    LaunchedEffect(listState) {
        listState.interactionSource.interactions.collect { interaction ->
            when (interaction) {
                is DragInteraction.Start -> onUserScrollStarted()
                is DragInteraction.Stop,
                is DragInteraction.Cancel,
                -> onUserScrollEnded()
            }
        }
    }

    val scrollRequest = scrollFollow.scrollRequest
    val isViewportMeasured = viewportHeightPx > 0
    var lastConsumedScrollToken by remember { mutableLongStateOf(0L) }
    LaunchedEffect(
        scrollRequest?.token,
        isViewportMeasured,
        body.entryId,
        body.trackId,
        body.selectedMode,
        body.activeLineIndex,
        scrollFollow.isAutoFollowPaused,
    ) {
        if (!isViewportMeasured) return@LaunchedEffect
        if (
            !shouldConsumeLyricsScrollRequest(
                request = scrollRequest,
                lastConsumedToken = lastConsumedScrollToken,
                body = body,
                scrollFollow = scrollFollow,
            )
        ) {
            return@LaunchedEffect
        }
        val request = scrollRequest ?: return@LaunchedEffect
        val targetIndex = request.targetLineIndex

        lastConsumedScrollToken = request.token
        val measuredItemHeight = listState.layoutInfo.visibleItemsInfo
            .firstOrNull { it.index == targetIndex }
            ?.size
            ?: estimatedLineHeightPx
        val scrollOffset = computeLyricsScrollOffsetPx(
            viewportHeightPx = viewportHeightPx,
            itemHeightPx = measuredItemHeight,
            topPaddingPx = viewportPadding.topPx,
            anchorFraction = ACTIVE_LINE_VIEWPORT_FRACTION,
        )
        listState.animateScrollToItem(
            index = targetIndex,
            scrollOffset = scrollOffset,
        )
    }

    val topPaddingDp = with(density) { viewportPadding.topPx.toDp() }
    val bottomPaddingDp = with(density) { viewportPadding.bottomPx.toDp() }
    val featherBrush = remember {
        Brush.verticalGradient(
            0f to Color.Transparent,
            0.13f to Color.Black,
            0.84f to Color.Black,
            1f to Color.Transparent,
        )
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .onSizeChanged { size ->
                if (size.height > 0 && size.height != viewportHeightPx) {
                    viewportHeightPx = size.height
                }
            },
    ) {
        LazyColumn(
            state = listState,
            modifier = Modifier
                .fillMaxSize()
                .then(
                    if (nestedScrollConnection != null) Modifier.nestedScroll(nestedScrollConnection)
                    else Modifier,
                )
                .graphicsLayer(compositingStrategy = CompositingStrategy.Offscreen)
                .drawWithContent {
                    drawContent()
                    drawRect(brush = featherBrush, blendMode = BlendMode.DstIn)
                },
            contentPadding = PaddingValues(
                start = ElymsSpacing.lyricsPage,
                end = ElymsSpacing.lyricsPage,
                top = topPaddingDp,
                bottom = bottomPaddingDp,
            ),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            items(
                items = body.lines,
                key = { line -> "${body.entryId}:${body.selectedMode.name}:${line.index}:${line.startMs}" },
            ) { line ->
                val isActive = line.index == body.activeLineIndex
                val isSeekFeedbackTarget = line.index == lastSeekFeedbackLineIndex
                LyricsLineRow(
                    line = line,
                    isActive = isActive,
                    activeLineIndex = body.activeLineIndex,
                    isPlaying = isPlaying,
                    isSeekFeedbackTarget = isSeekFeedbackTarget,
                    seekEnabled = seekEnabled,
                    trackPositionProvider = trackPositionProvider,
                    onClick = { onLineClick(line.index) },
                )
            }
        }

        if (scrollFollow.isAutoFollowPaused && body.activeLineIndex >= 0) {
            FolioAction(
                label = "回到当前",
                onClick = onRecenter,
                selected = true,
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(horizontal = ElymsSpacing.lyricsPage, vertical = 12.dp),
            )
        }
    }
}

@Composable
private fun LyricsLineRow(
    line: LyricsDisplayLine,
    isActive: Boolean,
    activeLineIndex: Int,
    isPlaying: Boolean,
    isSeekFeedbackTarget: Boolean,
    seekEnabled: Boolean,
    trackPositionProvider: () -> Long,
    onClick: () -> Unit,
) {
    val colors = LocalElymsColors.current
    val type = LocalElymsTypography.current
    val astral = LocalAstralPalette.current
    val themeConfig = LocalThemeConfig.current
    val reduced = isReducedMotionEnabled()
    val fxPresentation = resolveAstralFxPresentation(themeConfig, reduced)

    val targetScale = lyricLineScale(isActive, type.lyricInactiveScale)
    val animatedScale by animateFloatAsState(
        targetValue = targetScale,
        animationSpec = tween(
            durationMillis = resolveStageDuration(420, reduced),
            easing = if (reduced) LinearEasing else ElymsMotion.emphasizedDecel,
        ),
        label = "歌词行GPU缩放",
    )
    val targetAlpha = lyricLineDepthAlpha(
        lineIndex = line.index,
        activeLineIndex = activeLineIndex,
        nearAlpha = type.lyricNearAlpha,
        farAlpha = type.lyricFarAlpha,
    )
    val animatedAlpha by animateFloatAsState(
        targetValue = targetAlpha,
        animationSpec = tween(
            durationMillis = resolveStageDuration(420, reduced),
            easing = if (reduced) LinearEasing else ElymsMotion.standardFluid,
        ),
        label = "歌词景深透明",
    )
    val activeShiftPx = with(LocalDensity.current) { 2.dp.toPx() }
    val rowBackground = if (isSeekFeedbackTarget) colors.accentEmberSoft else Color.Transparent

    // 播放态 2800ms 暖晕呼吸，暂停或减弱动画立即退出 InfiniteTransition（§6.7）。
    val breathAlpha = if (isActive && isPlaying && !reduced) {
        val transition = rememberInfiniteTransition(label = "歌词暖晕呼吸")
        val value by transition.animateFloat(
            initialValue = 0.08f,
            targetValue = 0.20f,
            animationSpec = infiniteRepeatable(
                animation = tween(2800, easing = ElymsMotion.standardFluid),
                repeatMode = RepeatMode.Reverse,
            ),
            label = "暖晕强度",
        )
        value
    } else {
        0f
    }

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(ElymsRadius.thumb))
            .background(rowBackground)
            .then(
                if (isActive && astral != null) {
                    Modifier.drawBehind {
                        drawRoundRect(
                            brush = Brush.horizontalGradient(
                                0.0f to astral.gemBright.copy(alpha = if (astral.isDark) 0.14f else 0.10f),
                                0.62f to astral.accentMain.copy(alpha = 0.06f),
                                1.0f to Color.Transparent,
                            ),
                            cornerRadius = CornerRadius(ElymsRadius.thumb.toPx(), ElymsRadius.thumb.toPx()),
                        )
                    }
                } else {
                    Modifier
                },
            )
            .clickable(enabled = seekEnabled, onClick = onClick)
            .padding(vertical = 8.dp)
            .graphicsLayer {
                scaleX = animatedScale
                scaleY = animatedScale
                transformOrigin = TransformOrigin(0f, 0.5f)
                alpha = animatedAlpha
                if (isActive && !reduced) {
                    translationX = activeShiftPx
                }
            },
    ) {
        val shadowColor = astral?.lyricSweepAfterglow ?: colors.accentEmber
        val activeStyle = type.lyricActive.copy(
            shadow = if (breathAlpha > 0f) {
                Shadow(
                    color = shadowColor.copy(alpha = breathAlpha),
                    offset = Offset.Zero,
                    blurRadius = 14f,
                )
            } else {
                null
            },
        )
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (isActive && astral != null) {
                AstralLyricsPetalMarker()
                Spacer(Modifier.width(9.dp))
            }
            Box(Modifier.weight(1f)) {
                if (isActive) {
                    if (line.isWordTimed) {
                        ActiveWordSweepLine(
                            line = line,
                            style = activeStyle,
                            unsungColor = astral?.lyricUnsung ?: colors.inkPrimary.copy(alpha = 0.28f),
                            highlightColor = astral?.lyricSweepMain ?: colors.accentEmber,
                            afterglowColor = astral?.lyricSweepAfterglow,
                            ribbonBrush = if (astral != null && fxPresentation.showLyricsMicroFlow) {
                                astral.ribbon.toHorizontalBrush()
                            } else {
                                null
                            },
                            trackPositionProvider = trackPositionProvider,
                        )
                    } else {
                        Column(Modifier.fillMaxWidth()) {
                            Text(
                                text = line.text,
                                style = activeStyle,
                                color = astral?.lyricSweepMain ?: colors.accentEmber,
                                textAlign = TextAlign.Start,
                                modifier = Modifier.fillMaxWidth(),
                            )
                            if (astral != null && fxPresentation.showLyricsMicroFlow) {
                                Spacer(Modifier.height(4.dp))
                                Box(
                                    Modifier
                                        .fillMaxWidth(0.82f)
                                        .height(2.dp)
                                        .clip(CircleShape)
                                        .background(astral.ribbon.toHorizontalBrush()),
                                )
                            }
                        }
                    }
                } else {
                    // 非活动行固定 22sp 基字号（交由 GPU scale(0.82) 呈现），使用实心不透明 inkSecondary（>= 4.5:1）。
                    Text(
                        text = line.text,
                        style = type.lyricInactive,
                        color = colors.inkSecondary,
                        textAlign = TextAlign.Start,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }
        }
    }
}

/**
 * 活动行逐字柔边光学扫光（§6.5 / 溯星澜 §3.2）：
 * - Folio：`AccentEmber`（0..sweep）→ `54%` 暖过渡（+3.5%）→ `28% InkPrimary`（+8%..100%）。
 * - Astral：`lyricSweepMain`（夜 `#CBC4FF` / 晨 `#5350A4`）+ 前沿 `14%` 余晖至青色 `#6CE3D8` / `#2EAAC2`
 *   + `8%` 柔边褪入未扫字，行下配 `2dp` `Ribbon` 微流（宽度 = `sweep × 0.82`，受 `fx.ribbon` 控制）。
 * 严格在 Draw 阶段读取 `trackPositionProvider()`，120 Hz 期间零重组、零重排。
 */
@Composable
private fun ActiveWordSweepLine(
    line: LyricsDisplayLine,
    style: TextStyle,
    unsungColor: Color,
    highlightColor: Color,
    afterglowColor: Color? = null,
    ribbonBrush: Brush? = null,
    trackPositionProvider: () -> Long,
) {
    var cachedLayout by remember(line.text, style) { mutableStateOf<TextLayoutResult?>(null) }

    Column(modifier = Modifier.fillMaxWidth()) {
        Box(modifier = Modifier.fillMaxWidth()) {
            // 底层：未唱基色
            Text(
                text = line.text,
                style = style.copy(shadow = null),
                color = unsungColor,
                textAlign = TextAlign.Start,
                onTextLayout = { cachedLayout = it },
                modifier = Modifier.fillMaxWidth(),
            )
            // 顶层：经 Offscreen + DstIn 按每行真实 TimedWord 进度施加 8% 柔边遮罩；溯星澜额外叠前沿 14% 青色余晖
            Text(
                text = line.text,
                style = style,
                color = highlightColor,
                textAlign = TextAlign.Start,
                modifier = Modifier
                    .fillMaxWidth()
                    .clearAndSetSemantics {}
                    .graphicsLayer(compositingStrategy = CompositingStrategy.Offscreen)
                    .drawWithContent {
                        val layout = cachedLayout ?: return@drawWithContent
                        val positionMs = trackPositionProvider()
                        val highlight = computeLineHighlightProgress(
                            lineStartMs = line.startMs,
                            lineTextLength = line.text.length,
                            words = line.words,
                            trackPositionMs = positionMs,
                        )
                        drawContent()
                        if (afterglowColor != null) {
                            drawAstralAfterglowTint(
                                layoutResult = layout,
                                highlight = highlight,
                                mainColor = highlightColor,
                                afterglowColor = afterglowColor,
                            )
                        }
                        drawSoftEdgeWordSweepMask(layoutResult = layout, highlight = highlight)
                    },
            )
        }
        if (ribbonBrush != null) {
            Spacer(Modifier.height(4.dp))
            Canvas(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(2.dp),
            ) {
                val positionMs = trackPositionProvider()
                val highlight = computeLineHighlightProgress(
                    lineStartMs = line.startMs,
                    lineTextLength = line.text.length,
                    words = line.words,
                    trackPositionMs = positionMs,
                )
                val sweep = computeOverallLineSweepFraction(highlight)
                val barW = size.width * (sweep * 0.82f).coerceIn(0f, 0.82f)
                if (barW > 0f) {
                    val r = CornerRadius(size.height / 2f, size.height / 2f)
                    drawRoundRect(
                        brush = ribbonBrush,
                        size = Size(barW, size.height),
                        cornerRadius = r,
                    )
                }
            }
        }
    }
}

private fun computeOverallLineSweepFraction(highlight: LineHighlightProgress): Float {
    if (highlight.segments.isEmpty()) return 0f
    var totalChars = 0f
    var sweptChars = 0f
    for (seg in highlight.segments) {
        val len = (seg.charEnd - seg.charStart).coerceAtLeast(0).toFloat()
        totalChars += len
        sweptChars += len * seg.progress.coerceIn(0f, 1f)
    }
    return if (totalChars <= 0f) 0f else (sweptChars / totalChars).coerceIn(0f, 1f)
}

/** 在活动行 Offscreen 画布上以 `BlendMode.SrcIn` 为前沿 `14%` 施加青色余晖过渡。 */
private fun androidx.compose.ui.graphics.drawscope.DrawScope.drawAstralAfterglowTint(
    layoutResult: TextLayoutResult,
    highlight: LineHighlightProgress,
    mainColor: Color,
    afterglowColor: Color,
) {
    val textLength = layoutResult.layoutInput.text.length
    val lineCount = layoutResult.lineCount
    if (textLength <= 0 || lineCount <= 0) return

    val lineSweepRight = FloatArray(lineCount) { Float.NEGATIVE_INFINITY }
    for (segment in highlight.segments) {
        val progress = segment.progress.coerceIn(0f, 1f)
        if (progress <= 0f || segment.charEnd <= segment.charStart) continue
        val safeStart = segment.charStart.coerceIn(0, textLength - 1)
        val safeEnd = (segment.charEnd - 1).coerceIn(safeStart, textLength - 1)
        val startLine = layoutResult.getLineForOffset(safeStart)
        val endLine = layoutResult.getLineForOffset(safeEnd)
        for (lineIdx in startLine..endLine) {
            val left = if (lineIdx == startLine) layoutResult.getBoundingBox(safeStart).left else layoutResult.getLineLeft(lineIdx)
            val right = if (lineIdx == endLine) layoutResult.getBoundingBox(safeEnd).right else layoutResult.getLineRight(lineIdx)
            val swept = left + (right - left) * progress
            if (swept > lineSweepRight[lineIdx]) lineSweepRight[lineIdx] = swept
        }
    }
    val totalW = size.width.coerceAtLeast(1f)
    for (lineIdx in 0 until lineCount) {
        val swept = lineSweepRight[lineIdx]
        if (swept == Float.NEGATIVE_INFINITY) continue
        val top = layoutResult.getLineTop(lineIdx)
        val bottom = layoutResult.getLineBottom(lineIdx)
        if (bottom <= top) continue
        val lineW = (layoutResult.getLineRight(lineIdx) - layoutResult.getLineLeft(lineIdx)).coerceAtLeast(1f)
        val leadStart = ((swept - lineW * 0.14f) / totalW).coerceIn(0f, 1f)
        val leadEnd = (swept / totalW).coerceIn(leadStart, 1f)
        val afterglowBrush = Brush.horizontalGradient(
            0f to mainColor,
            leadStart to mainColor,
            leadEnd to afterglowColor,
            1f to afterglowColor,
            startX = 0f,
            endX = totalW,
        )
        drawRect(
            brush = afterglowBrush,
            topLeft = Offset(0f, top),
            size = Size(totalW, bottom - top),
            blendMode = BlendMode.SrcIn,
        )
    }
}

/**
 * 在 Offscreen 活动行画布上以 `BlendMode.DstIn` 绘制逐行 8% 柔边扫光遮罩：
 * 已唱部分保留 `1.0` 不透明（AccentEmber），前沿 `3.5%` 过渡至 `0.54`，`8%` 处柔落至 `0.0` 透出底层 28% 墨灰。
 */
private fun androidx.compose.ui.graphics.drawscope.DrawScope.drawSoftEdgeWordSweepMask(
    layoutResult: TextLayoutResult,
    highlight: LineHighlightProgress,
) {
    val textLength = layoutResult.layoutInput.text.length
    val lineCount = layoutResult.lineCount
    if (textLength <= 0 || lineCount <= 0) {
        drawRect(Color.Transparent, blendMode = BlendMode.DstIn)
        return
    }

    val lineSweepRight = FloatArray(lineCount) { Float.NEGATIVE_INFINITY }
    val lineFullySung = BooleanArray(lineCount) { false }

    for (segment in highlight.segments) {
        val progress = segment.progress.coerceIn(0f, 1f)
        if (progress <= 0f || segment.charEnd <= segment.charStart) continue

        val safeStart = segment.charStart.coerceIn(0, textLength - 1)
        val safeEndInclusive = (segment.charEnd - 1).coerceIn(safeStart, textLength - 1)
        val startLine = layoutResult.getLineForOffset(safeStart)
        val endLine = layoutResult.getLineForOffset(safeEndInclusive)

        if (startLine == endLine) {
            val startBox = layoutResult.getBoundingBox(safeStart)
            val endBox = layoutResult.getBoundingBox(safeEndInclusive)
            val left = minOf(startBox.left, endBox.left)
            val right = maxOf(startBox.right, endBox.right)
            val sweptRight = left + (right - left) * progress
            if (sweptRight > lineSweepRight[startLine]) {
                lineSweepRight[startLine] = sweptRight
            }
            if (progress >= 1f && right >= layoutResult.getLineRight(startLine) - 1f) {
                lineFullySung[startLine] = true
            }
        } else {
            var totalWidth = 0f
            for (lineIndex in startLine..endLine) {
                val spanLeft = if (lineIndex == startLine) {
                    layoutResult.getBoundingBox(safeStart).left
                } else {
                    layoutResult.getLineLeft(lineIndex)
                }
                val spanRight = if (lineIndex == endLine) {
                    layoutResult.getBoundingBox(safeEndInclusive).right
                } else {
                    layoutResult.getLineRight(lineIndex)
                }
                totalWidth += (spanRight - spanLeft).coerceAtLeast(0f)
            }
            var remainingSweep = totalWidth * progress
            for (lineIndex in startLine..endLine) {
                if (remainingSweep <= 0f) break
                val spanLeft = if (lineIndex == startLine) {
                    layoutResult.getBoundingBox(safeStart).left
                } else {
                    layoutResult.getLineLeft(lineIndex)
                }
                val spanRight = if (lineIndex == endLine) {
                    layoutResult.getBoundingBox(safeEndInclusive).right
                } else {
                    layoutResult.getLineRight(lineIndex)
                }
                val spanWidth = (spanRight - spanLeft).coerceAtLeast(0f)
                val drawnWidth = remainingSweep.coerceIn(0f, spanWidth)
                val sweptRight = spanLeft + drawnWidth
                if (sweptRight > lineSweepRight[lineIndex]) {
                    lineSweepRight[lineIndex] = sweptRight
                }
                if (drawnWidth >= spanWidth - 0.5f && spanRight >= layoutResult.getLineRight(lineIndex) - 1f) {
                    lineFullySung[lineIndex] = true
                }
                remainingSweep -= drawnWidth
            }
        }
    }

    for (lineIndex in 0 until lineCount) {
        val top = layoutResult.getLineTop(lineIndex)
        val bottom = layoutResult.getLineBottom(lineIndex)
        if (bottom <= top) continue
        val lineLeft = layoutResult.getLineLeft(lineIndex)
        val lineRight = layoutResult.getLineRight(lineIndex)
        val lineWidth = (lineRight - lineLeft).coerceAtLeast(1f)
        val swept = lineSweepRight[lineIndex]

        when {
            swept == Float.NEGATIVE_INFINITY -> {
                drawRect(
                    color = Color.Transparent,
                    topLeft = Offset(0f, top),
                    size = Size(size.width, bottom - top),
                    blendMode = BlendMode.DstIn,
                )
            }
            lineFullySung[lineIndex] -> {
                // 整行已唱完，保留 100% AccentEmber。
            }
            else -> {
                val totalW = size.width.coerceAtLeast(1f)
                val sweepStop = (swept / totalW).coerceIn(0f, 1f)
                val midStop = ((swept + lineWidth * 0.035f) / totalW).coerceIn(sweepStop, 1f)
                val endStop = ((swept + lineWidth * 0.08f) / totalW).coerceIn(midStop, 1f)
                val maskBrush = Brush.horizontalGradient(
                    0f to Color.Black,
                    sweepStop to Color.Black,
                    midStop to Color.Black.copy(alpha = 0.54f),
                    endStop to Color.Transparent,
                    1f to Color.Transparent,
                    startX = 0f,
                    endX = totalW,
                )
                drawRect(
                    brush = maskBrush,
                    topLeft = Offset(0f, top),
                    size = Size(totalW, bottom - top),
                    blendMode = BlendMode.DstIn,
                )
            }
        }
    }
}

/**
 * 保留供内部/工具验证的逐字矩形路径构造器。
 */
internal fun buildWordSweepClipPath(
    layoutResult: TextLayoutResult,
    highlight: LineHighlightProgress,
    targetPath: Path,
): Boolean {
    targetPath.reset()
    val textLength = layoutResult.layoutInput.text.length
    if (textLength <= 0 || layoutResult.lineCount <= 0) return false

    var added = false
    for (segment in highlight.segments) {
        val progress = segment.progress.coerceIn(0f, 1f)
        if (progress <= 0f || segment.charEnd <= segment.charStart) continue

        val safeStart = segment.charStart.coerceIn(0, textLength - 1)
        val safeEndInclusive = (segment.charEnd - 1).coerceIn(safeStart, textLength - 1)

        val startLine = layoutResult.getLineForOffset(safeStart)
        val endLine = layoutResult.getLineForOffset(safeEndInclusive)

        if (startLine == endLine) {
            val startBox = layoutResult.getBoundingBox(safeStart)
            val endBox = layoutResult.getBoundingBox(safeEndInclusive)
            val left = minOf(startBox.left, endBox.left)
            val right = maxOf(startBox.right, endBox.right)
            val sweptRight = left + (right - left) * progress
            val top = layoutResult.getLineTop(startLine)
            val bottom = layoutResult.getLineBottom(startLine)
            if (sweptRight > left && bottom > top) {
                targetPath.addRect(Rect(left = left, top = top, right = sweptRight, bottom = bottom))
                added = true
            }
        } else {
            var totalWidth = 0f
            for (lineIndex in startLine..endLine) {
                val spanLeft = if (lineIndex == startLine) {
                    layoutResult.getBoundingBox(safeStart).left
                } else {
                    layoutResult.getLineLeft(lineIndex)
                }
                val spanRight = if (lineIndex == endLine) {
                    layoutResult.getBoundingBox(safeEndInclusive).right
                } else {
                    layoutResult.getLineRight(lineIndex)
                }
                totalWidth += (spanRight - spanLeft).coerceAtLeast(0f)
            }
            var remainingSweep = totalWidth * progress
            for (lineIndex in startLine..endLine) {
                if (remainingSweep <= 0f) break
                val spanLeft = if (lineIndex == startLine) {
                    layoutResult.getBoundingBox(safeStart).left
                } else {
                    layoutResult.getLineLeft(lineIndex)
                }
                val spanRight = if (lineIndex == endLine) {
                    layoutResult.getBoundingBox(safeEndInclusive).right
                } else {
                    layoutResult.getLineRight(lineIndex)
                }
                val spanWidth = (spanRight - spanLeft).coerceAtLeast(0f)
                val drawnWidth = remainingSweep.coerceIn(0f, spanWidth)
                val top = layoutResult.getLineTop(lineIndex)
                val bottom = layoutResult.getLineBottom(lineIndex)
                if (drawnWidth > 0f && bottom > top) {
                    targetPath.addRect(
                        Rect(
                            left = spanLeft,
                            top = top,
                            right = spanLeft + drawnWidth,
                            bottom = bottom,
                        ),
                    )
                    added = true
                }
                remainingSweep -= drawnWidth
            }
        }
    }
    return added
}

@Composable
private fun LyricsLoadingPane(message: String) {
    val colors = LocalElymsColors.current
    val type = LocalElymsTypography.current
    Box(
        modifier = Modifier
            .fillMaxSize()
            .padding(ElymsSpacing.lyricsPage),
        contentAlignment = Alignment.Center,
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            CircularProgressIndicator(
                modifier = Modifier.size(28.dp),
                color = colors.accentEmber,
                strokeWidth = 2.dp,
            )
            Spacer(modifier = Modifier.height(14.dp))
            Text(
                text = message,
                style = type.bodySmall,
                color = colors.inkSecondary,
                textAlign = TextAlign.Center,
            )
        }
    }
}

@Composable
private fun LyricsMissingTrackPane(
    message: String,
    availableModes: List<LyricsTrackMode>,
    onSelectMode: (LyricsTrackMode) -> Unit,
) {
    val colors = LocalElymsColors.current
    val type = LocalElymsTypography.current
    Box(
        modifier = Modifier
            .fillMaxSize()
            .padding(ElymsSpacing.lyricsPage),
        contentAlignment = Alignment.Center,
    ) {
        FolioSurface(radius = ElymsRadius.card) {
            Column(
                modifier = Modifier.padding(horizontal = 24.dp, vertical = 20.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Text(
                    text = message,
                    style = type.sectionTitle.copy(fontSize = 15.5.sp),
                    color = colors.inkPrimary,
                    textAlign = TextAlign.Center,
                )
                if (availableModes.isNotEmpty()) {
                    Spacer(modifier = Modifier.height(ElymsSpacing.descriptionGap))
                    Text(
                        text = "可切换至本曲可用音轨：",
                        style = type.bodySmall,
                        color = colors.inkSecondary,
                        textAlign = TextAlign.Center,
                    )
                    Spacer(modifier = Modifier.height(14.dp))
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        availableModes.forEach { mode ->
                            FolioAction(
                                label = "查看${mode.label}",
                                onClick = { onSelectMode(mode) },
                            )
                        }
                    }
                }
            }
        }
    }
}

/**
 * 歌词底区（§3.6）：`2dp` 胶片发丝进度轨（轻触/横向拖拽定位，seek 语义不变）+
 * 三栏对称网格（左 40dp 等宽已播时间 / 正中 48dp 曜墨圆盘 / 右 40dp 等宽总时长），
 * 底部保留 34dp 安全区（14dp + navigationBarsPadding），不再重复队列按钮。
 */
@Composable
private fun LyricsBottomTransportBar(
    transport: LyricsTransportUiState,
    aura: FilmAura,
    onTogglePlayPause: () -> Unit,
    onSeekFraction: ((Float) -> Unit)?,
    reducedMotion: Boolean,
) {
    val colors = LocalElymsColors.current
    val type = LocalElymsTypography.current
    val astral = LocalAstralPalette.current
    val fxPresentation = resolveAstralFxPresentation(LocalThemeConfig.current, reducedMotion)
    val accentColor by animateColorAsState(
        targetValue = aura.auraAccent,
        animationSpec = tween(
            durationMillis = resolveStageDuration(FolioAura.CrossfadeMs, reducedMotion),
            easing = if (reducedMotion) LinearEasing else ElymsMotion.standardFluid,
        ),
        label = "歌词进度首色",
    )
    var trackWidthPx by remember { mutableIntStateOf(1) }
    var draggingFraction by remember { mutableStateOf<Float?>(null) }
    val canSeek = transport.seekEnabled && onSeekFraction != null
    val displayedFraction = (draggingFraction ?: transport.progressFraction).coerceIn(0f, 1f)

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = ElymsSpacing.lyricsPage)
            .padding(top = 6.dp)
            .navigationBarsPadding()
            .padding(bottom = ElymsInsets.lyricsBottom - ElymsInsets.safeBottom),
    ) {
        transport.previewBadge?.let { preview ->
            Text(
                text = "${preview.label}片段 ${preview.rangeLabel}",
                style = type.microTime,
                color = colors.accentEmber,
                modifier = Modifier.padding(bottom = 4.dp),
            )
        }

        // 2dp 胶片发丝进度轨（18dp 触控热区，水平拖拽消费事件防止父级拦截，松手一次性提交 seek）。
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(18.dp)
                .onSizeChanged { if (it.width > 0) trackWidthPx = it.width }
                .then(
                    if (canSeek) {
                        Modifier
                            .pointerInput(canSeek) {
                                detectTapGestures { offset ->
                                    val fraction = (offset.x / trackWidthPx.coerceAtLeast(1)).coerceIn(0f, 1f)
                                    onSeekFraction?.invoke(fraction)
                                }
                            }
                            .pointerInput(canSeek) {
                                detectHorizontalDragGestures(
                                    onDragStart = { offset ->
                                        draggingFraction = (offset.x / trackWidthPx.coerceAtLeast(1)).coerceIn(0f, 1f)
                                    },
                                    onHorizontalDrag = { change, _ ->
                                        change.consume()
                                        draggingFraction = (change.position.x / trackWidthPx.coerceAtLeast(1)).coerceIn(0f, 1f)
                                    },
                                    onDragEnd = {
                                        val finalFraction = draggingFraction
                                        draggingFraction = null
                                        if (finalFraction != null) {
                                            onSeekFraction?.invoke(finalFraction)
                                        }
                                    },
                                    onDragCancel = {
                                        draggingFraction = null
                                    },
                                )
                            }
                    } else {
                        Modifier
                    },
                )
                .semantics { contentDescription = "歌词进度条" },
            contentAlignment = Alignment.Center,
        ) {
            Canvas(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(2.dp),
            ) {
                val radius = CornerRadius(size.height / 2f, size.height / 2f)
                drawRoundRect(color = colors.hairlineStrong, cornerRadius = radius)
                val fillW = size.width * displayedFraction
                if (fillW > 0f) {
                    if (astral != null) {
                        if (fxPresentation.useRibbonGradient) {
                            drawRoundRect(
                                color = Color(0x806CE3D8),
                                topLeft = Offset(0f, -1.dp.toPx()),
                                size = Size(fillW, size.height + 2.dp.toPx()),
                                cornerRadius = CornerRadius(size.height, size.height),
                            )
                            drawRoundRect(
                                brush = astral.ribbon.toHorizontalBrush(0f, fillW),
                                size = Size(fillW, size.height),
                                cornerRadius = radius,
                            )
                        } else {
                            drawRoundRect(
                                color = astral.accentMain,
                                size = Size(fillW, size.height),
                                cornerRadius = radius,
                            )
                        }
                    } else {
                        drawRoundRect(
                            brush = Brush.horizontalGradient(listOf(accentColor, colors.accentEmber)),
                            size = Size(fillW, size.height),
                            cornerRadius = radius,
                        )
                    }
                }
            }
        }

        Spacer(Modifier.height(6.dp))

        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = transport.formattedPosition,
                style = type.microTime.copy(fontSize = 11.5.sp),
                color = colors.inkTertiary,
                textAlign = TextAlign.Start,
                maxLines = 1,
                modifier = Modifier
                    .weight(1f)
                    .widthIn(min = ElymsSpacing.lyricsTimeMin),
            )

            val playLabel = when {
                transport.isBusy -> "加载中，点击暂停"
                transport.isPlaying -> "暂停"
                else -> "播放"
            }
            InkPlayOrb(
                size = 48.dp,
                isPlaying = transport.isPlaying,
                isBusy = transport.isBusy,
                enabled = transport.canTogglePlayPause,
                label = playLabel,
                onClick = onTogglePlayPause,
                reducedMotion = reducedMotion,
            )

            Text(
                text = transport.formattedDuration,
                style = type.microTime.copy(fontSize = 11.5.sp),
                color = colors.inkTertiary,
                textAlign = TextAlign.End,
                maxLines = 1,
                modifier = Modifier
                    .weight(1f)
                    .widthIn(min = ElymsSpacing.lyricsTimeMin),
            )
        }
    }
}

private val LocalLyricsCoverAura = androidx.compose.runtime.staticCompositionLocalOf { FilmAura.TokyoMidnight }

@Composable
private fun CompositionLocalProviderForLyricsAura(
    aura: FilmAura,
    content: @Composable () -> Unit,
) {
    androidx.compose.runtime.CompositionLocalProvider(LocalLyricsCoverAura provides aura, content = content)
}

@Composable
private fun LyricsCoverSlot(
    coverKey: String?,
    modifier: Modifier = Modifier,
) {
    val aura = LocalLyricsCoverAura.current
    CoverSlot(
        coverKey = coverKey,
        modifier = modifier,
        cornerRadius = ElymsRadius.thumb,
    ) {
        FilmCoverArtwork(aura = aura)
    }
}
