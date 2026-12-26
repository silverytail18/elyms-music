package my.elyms.music.ui.player

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.ExperimentalSharedTransitionApi
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import java.util.UUID
import my.elyms.music.domain.AccountScope
import my.elyms.music.domain.LyricsPort
import my.elyms.music.domain.PlayerPort
import my.elyms.music.domain.QueuePort
import my.elyms.music.domain.RepeatMode
import my.elyms.music.ui.lyrics.DEFAULT_PUBLIC_LYRICS_SCOPE
import my.elyms.music.ui.lyrics.LyricsScreen
import my.elyms.music.ui.player.motion.AnimationLevel
import my.elyms.music.ui.player.motion.DegradationPolicy
import my.elyms.music.ui.player.motion.FrameBudgetSource
import my.elyms.music.ui.player.motion.PlayerHighRefreshEffect
import my.elyms.music.ui.player.motion.rememberEffectiveAnimationLevel
import my.elyms.music.ui.queue.QueueDrawerOverlay
import my.elyms.music.ui.shell.FolioAction
import my.elyms.music.ui.shell.FolioEmpty
import my.elyms.music.ui.shell.FolioIcon
import my.elyms.music.ui.shell.FolioSurface
import my.elyms.music.ui.shell.Glyph
import my.elyms.music.ui.shell.folioClick
import my.elyms.music.ui.shell.folioEnabled
import my.elyms.music.ui.shell.paperEdges
import my.elyms.music.ui.theme.ElymsElevation
import my.elyms.music.ui.theme.ElymsIcons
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
import my.elyms.music.ui.theme.astral.AstralAdaptiveSpec
import my.elyms.music.ui.theme.astral.AstralCoverSheenRim
import my.elyms.music.ui.theme.astral.AstralPetalFavoriteButton
import my.elyms.music.ui.theme.astral.AstralPlayerStageBackdrop
import my.elyms.music.ui.theme.astral.AstralStardustLayer
import my.elyms.music.ui.theme.astral.Chibi01PlayerCompanion
import my.elyms.music.ui.theme.astral.CompanionPlaybackState
import my.elyms.music.ui.theme.astral.FavoritePetalBurstOverlay
import my.elyms.music.ui.theme.astral.LocalAstralSessionFavorites
import my.elyms.music.ui.theme.astral.rememberAstralAdaptiveSpec
import my.elyms.music.ui.theme.astral.resolveAstralFxPresentation
import my.elyms.music.ui.theme.background.CustomBackgroundPlayerBackdrop
import my.elyms.music.ui.theme.background.CustomBackgroundPolarity
import my.elyms.music.ui.theme.background.RuntimeBackgroundResolution
import my.elyms.music.ui.theme.background.rememberResolvedBackground

/**
 * 全屏播放舞台（§3.5 / §3.6 / §5.2）：
 * - 覆盖双岛，封面态与逐字歌词态作为同台姊妹视景共享纸基、三层电影胶片柔焦光晕、顶部握把与极简顶栏；
 * - 支持共享元素 FLIP 展开/收起、同台封面↔缩略图转景、阻尼下拉顺势收起；
 * - 保持 `PlayerUiController` 全部既有状态语义（P8 seek、试听护栏、错误重试与节流）零改动。
 */
@OptIn(ExperimentalSharedTransitionApi::class)
@Composable
fun PlayerScreen(
    port: PlayerPort,
    modifier: Modifier = Modifier,
    queuePort: QueuePort? = null,
    lyricsPort: LyricsPort? = null,
    lyricsScope: AccountScope? = DEFAULT_PUBLIC_LYRICS_SCOPE,
    lyricsLines: List<String> = emptyList(),
    onBack: (() -> Unit)? = null,
    onOpenLyrics: (() -> Unit)? = null,
    onOpenQueue: (() -> Unit)? = null,
    animationLevel: AnimationLevel = AnimationLevel.LEVEL_0,
    frameBudgetSource: FrameBudgetSource? = null,
    degradationPolicy: DegradationPolicy = DegradationPolicy(),
    enableHighRefresh: Boolean = true,
    coverSlot: @Composable (coverKey: String?, modifier: Modifier) -> Unit = { coverKey, slotModifier ->
        StageDefaultCoverSlot(coverKey = coverKey, modifier = slotModifier)
    },
    controllerOverride: PlayerUiController? = null,
    stageVisible: Boolean = true,
    inLyricsOverride: Boolean? = null,
    onInLyricsChange: ((Boolean) -> Unit)? = null,
    onDismissByDrag: (() -> Unit)? = null,
    queueBackdropScale: Float = 1f,
    queueOpenExternal: Boolean = false,
) {
    PlayerHighRefreshEffect(enabled = enableHighRefresh && stageVisible)

    val effectiveAnimationLevel = rememberEffectiveAnimationLevel(
        baseLevel = animationLevel,
        frameBudgetSource = frameBudgetSource,
        policy = degradationPolicy,
    )

    val ownController = if (controllerOverride == null) {
        remember(port) {
            PlayerUiController(
                port = port,
                initialLyricsLines = lyricsLines,
            )
        }
    } else {
        null
    }
    val controller = controllerOverride ?: checkNotNull(ownController)

    if (ownController != null) {
        DisposableEffect(ownController) {
            ownController.start()
            onDispose { ownController.stop() }
        }
    }

    LaunchedEffect(controller, lyricsLines) {
        if (lyricsLines.isNotEmpty()) {
            controller.setPreviewLyrics(lyricsLines)
        }
    }

    val uiState by controller.state.collectAsState()
    val activeGestureHolder = remember(controller) { ActiveSeekGestureHolder() }
    var internalInLyrics by remember(port, lyricsPort) { mutableStateOf(false) }
    var internalQueueOpen by remember(port, queuePort) { mutableStateOf(false) }
    var stageTransitionMode by remember { mutableStateOf(StageTransitionMode.ExpandToPlayer) }

    val isInLyrics = inLyricsOverride ?: internalInLyrics
    val setInLyrics: (Boolean) -> Unit = { next ->
        stageTransitionMode = StageTransitionMode.ToggleLyrics
        if (onInLyricsChange != null) onInLyricsChange(next) else internalInLyrics = next
    }

    DisposableEffect(controller, uiState.entryId, uiState.progress.seekEnabled) {
        onDispose {
            activeGestureHolder.gesture?.let { stale ->
                controller.cancelSeek(stale)
            }
            activeGestureHolder.gesture = null
        }
    }

    val queueEntryClick: (() -> Unit)? = when {
        onOpenQueue != null -> onOpenQueue
        queuePort != null -> {
            { internalQueueOpen = true }
        }
        else -> null
    }
    val lyricsEntryClick: (() -> Unit)? = when {
        onOpenLyrics != null -> onOpenLyrics
        lyricsPort != null -> {
            { setInLyrics(true) }
        }
        else -> null
    }
    val hasLyricsScreenEntry = lyricsEntryClick != null

    val track = uiState.activeTrackContent()
    val aura = remember(track?.trackId, uiState.entryId) {
        FilmAura.forSong(track?.trackId?.toString() ?: uiState.entryId?.toString() ?: "0")
    }
    val reduced = isReducedMotionEnabled()

    val pullState = rememberPlayerPullDismissState(
        onDismissCommitted = {
            (onDismissByDrag ?: onBack)?.invoke()
        },
    )
    LaunchedEffect(stageVisible) {
        if (stageVisible) {
            stageTransitionMode = StageTransitionMode.ExpandToPlayer
            pullState.resetImmediate()
        }
    }

    // 宿主或本地打开队列抽屉时，播放舞台同步微缩至 0.968×（§5.2）。
    val anyQueueOpen = internalQueueOpen || queueOpenExternal
    val effectiveQueueScale by animateFloatAsState(
        targetValue = if (anyQueueOpen) QUEUE_BACKDROP_SCALE else queueBackdropScale,
        animationSpec = tween(
            durationMillis = resolveStageDuration(if (anyQueueOpen) ElymsMotion.T3 else 260, reduced),
            easing = when {
                reduced -> LinearEasing
                anyQueueOpen -> ElymsMotion.emphasizedDecel
                else -> ElymsMotion.standardFluid
            },
        ),
        label = "播放舞台队列微缩",
    )

    // 同台转景分拍（§5.2）：非共享控件退场 180ms / 入场 240ms + 60ms 延迟。
    val coverControlsProgress by animateFloatAsState(
        targetValue = if (!isInLyrics) 1f else 0f,
        animationSpec = if (!isInLyrics) {
            tween(
                durationMillis = resolveStageDuration(ElymsMotion.T2, reduced),
                delayMillis = resolveStageDuration(60, reduced),
                easing = if (reduced) LinearEasing else ElymsMotion.standardFluid,
            )
        } else {
            tween(
                durationMillis = resolveStageDuration(180, reduced),
                easing = if (reduced) LinearEasing else ElymsMotion.exitCrisp,
            )
        },
        label = "封面控件分拍",
    )
    val lyricsStagedProgress by animateFloatAsState(
        targetValue = if (isInLyrics) 1f else 0f,
        animationSpec = if (isInLyrics) {
            tween(
                durationMillis = resolveStageDuration(ElymsMotion.T2, reduced),
                delayMillis = resolveStageDuration(60, reduced),
                easing = if (reduced) LinearEasing else ElymsMotion.standardFluid,
            )
        } else {
            tween(
                durationMillis = resolveStageDuration(180, reduced),
                easing = if (reduced) LinearEasing else ElymsMotion.exitCrisp,
            )
        },
        label = "歌词控件分拍",
    )

    val parentMode = LocalStageTransitionMode.current
    val resolvedTransitionMode = if (!stageVisible) parentMode else stageTransitionMode
    val astral = LocalAstralPalette.current
    val resolvedBg = rememberResolvedBackground()
    val activeCustomBg = resolvedBg.active
    val customBgAvailable = resolvedBg.resolution is RuntimeBackgroundResolution.CustomActive
    val adaptive = if (astral != null) rememberAstralAdaptiveSpec() else null
    val wideSplitActive = astral != null && adaptive?.isWidePlayerLayout == true && lyricsPort != null

    Box(
        modifier = modifier
            .fillMaxSize()
            .onSizeChanged { if (it.height > 0) pullState.stageHeightPx = it.height.toFloat() },
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .applyPlayerPullTransform(pullState, effectiveQueueScale)
                .playerPullToDismiss(pullState, enabled = stageVisible && (onBack != null || onDismissByDrag != null)),
        ) {
            if (activeCustomBg != null) {
                CustomBackgroundPlayerBackdrop(
                    active = activeCustomBg,
                    inLyrics = isInLyrics && !wideSplitActive,
                    modifier = Modifier.fillMaxSize(),
                )
                if (astral != null && (!isInLyrics || wideSplitActive)) {
                    AstralStardustLayer(
                        isPlaying = uiState.controls.isPlaying,
                        modifier = Modifier.fillMaxSize(),
                    )
                }
            } else if (astral != null) {
                AstralPlayerStageBackdrop(
                    aura = aura,
                    inLyrics = isInLyrics && !wideSplitActive,
                    level = effectiveAnimationLevel,
                    modifier = Modifier.fillMaxSize(),
                    customBackgroundAvailable = customBgAvailable,
                )
                if (!isInLyrics || wideSplitActive) {
                    AstralStardustLayer(
                        isPlaying = uiState.controls.isPlaying,
                        modifier = Modifier.fillMaxSize(),
                    )
                }
            } else {
                FilmAuraStageBackground(
                    aura = aura,
                    level = effectiveAnimationLevel,
                    modifier = Modifier.fillMaxSize(),
                )
            }

            PlayerStagePolarityScope(useDarkScrimOverride = activeCustomBg != null) {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .statusBarsPadding(),
                ) {
                PlayerStageTopChrome(
                    onCollapse = onBack,
                    onOpenQueue = queueEntryClick,
                )

                // 封面态与逐字歌词态共享同一舞台体，封面锚点零父级位移以保证 FLIP 落点精准。
                CompositionLocalProvider(
                    LocalStageTransitionMode provides resolvedTransitionMode,
                    LocalStageSharedElementEnabled provides (!pullState.isDismissing && LocalStageSharedElementEnabled.current),
                    LocalPlayerCoverAura provides aura,
                ) {
                    if (wideSplitActive && lyricsPort != null) {
                        // §8.2 宽屏 >=600dp 左右分栏（左 42% 封面与播控 / 右 58% 常驻逐字歌词）
                        Row(modifier = Modifier.weight(1f).fillMaxWidth()) {
                            Box(modifier = Modifier.weight(AstralAdaptiveSpec.WIDE_LEFT_WEIGHT)) {
                                PlayerCoverStageBody(
                                    uiState = uiState,
                                    aura = aura,
                                    controlsProgress = 1f,
                                    onTogglePlayPause = { controller.togglePlayPause() },
                                    onSkipPrevious = { controller.previous() },
                                    onSkipNext = { controller.next() },
                                    onRetry = { controller.retry() },
                                    onSeekChange = { entryId, fraction ->
                                        if (entryId != null) {
                                            val current = activeGestureHolder.gesture
                                            val gesture = if (current != null && current.entryId == entryId) {
                                                current
                                            } else {
                                                controller.beginSeekGesture(expectedEntryId = entryId)?.also {
                                                    activeGestureHolder.gesture = it
                                                }
                                            }
                                            if (gesture != null) {
                                                controller.updateSeekFraction(gesture, fraction)
                                            }
                                        }
                                    },
                                    onSeekFinish = { entryId ->
                                        val gesture = activeGestureHolder.gesture
                                        if (entryId != null && gesture != null && gesture.entryId == entryId) {
                                            activeGestureHolder.gesture = null
                                            controller.finishSeek(gesture)
                                        }
                                    },
                                    onSeekCancel = { entryId ->
                                        val gesture = activeGestureHolder.gesture
                                        if (entryId != null && gesture != null && gesture.entryId == entryId) {
                                            activeGestureHolder.gesture = null
                                            controller.cancelSeek(gesture)
                                        }
                                    },
                                    onCycleRepeatMode = { controller.cycleRepeatMode() },
                                    onToggleShuffle = { controller.toggleShuffle() },
                                    onLyricsEntryClick = null,
                                    onQueueEntryClick = queueEntryClick,
                                    hasExternalLyricsEntry = false,
                                    coverSlot = coverSlot,
                                )
                            }
                            Box(modifier = Modifier.weight(AstralAdaptiveSpec.WIDE_RIGHT_WEIGHT)) {
                                LyricsScreen(
                                    playerPort = port,
                                    lyricsPort = lyricsPort,
                                    accountScope = lyricsScope,
                                    onBack = null,
                                    animationLevel = effectiveAnimationLevel,
                                    enableHighRefresh = false,
                                    coverSlot = coverSlot,
                                    sharedStage = true,
                                    nestedScrollConnection = pullState.nestedScrollConnection,
                                    stagedProgress = 1f,
                                    modifier = Modifier.fillMaxSize(),
                                )
                            }
                        }
                    } else {
                        Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
                            val coverExitDuration = resolveStageDuration(if (!stageVisible) ElymsMotion.T3 else 180, reduced)
                            StageLayerVisibility(
                                visible = stageVisible && !isInLyrics,
                                enter = fadeIn(
                                    tween(
                                        durationMillis = resolveStageDuration(ElymsMotion.T2, reduced),
                                        delayMillis = resolveStageDuration(40, reduced),
                                        easing = if (reduced) LinearEasing else ElymsMotion.standardFluid,
                                    ),
                                ),
                                exit = fadeOut(
                                    tween(
                                        durationMillis = coverExitDuration,
                                        easing = if (reduced) LinearEasing else ElymsMotion.exitCrisp,
                                    ),
                                ),
                            ) {
                                PlayerCoverStageBody(
                                    uiState = uiState,
                                    aura = aura,
                                    controlsProgress = coverControlsProgress,
                                    onTogglePlayPause = { controller.togglePlayPause() },
                                    onSkipPrevious = { controller.previous() },
                                    onSkipNext = { controller.next() },
                                    onRetry = { controller.retry() },
                                    onSeekChange = { entryId, fraction ->
                                        if (entryId != null) {
                                            val current = activeGestureHolder.gesture
                                            val gesture = if (current != null && current.entryId == entryId) {
                                                current
                                            } else {
                                                controller.beginSeekGesture(expectedEntryId = entryId)?.also {
                                                    activeGestureHolder.gesture = it
                                                }
                                            }
                                            if (gesture != null) {
                                                controller.updateSeekFraction(gesture, fraction)
                                            }
                                        }
                                    },
                                    onSeekFinish = { entryId ->
                                        val gesture = activeGestureHolder.gesture
                                        if (entryId != null && gesture != null && gesture.entryId == entryId) {
                                            activeGestureHolder.gesture = null
                                            controller.finishSeek(gesture)
                                        }
                                    },
                                    onSeekCancel = { entryId ->
                                        val gesture = activeGestureHolder.gesture
                                        if (entryId != null && gesture != null && gesture.entryId == entryId) {
                                            activeGestureHolder.gesture = null
                                            controller.cancelSeek(gesture)
                                        }
                                    },
                                    onCycleRepeatMode = { controller.cycleRepeatMode() },
                                    onToggleShuffle = { controller.toggleShuffle() },
                                    onLyricsEntryClick = lyricsEntryClick,
                                    onQueueEntryClick = queueEntryClick,
                                    hasExternalLyricsEntry = hasLyricsScreenEntry,
                                    coverSlot = coverSlot,
                                )
                            }

                            if (lyricsPort != null) {
                                val lyricsExitDuration = resolveStageDuration(if (!stageVisible) ElymsMotion.T3 else 180, reduced)
                                StageLayerVisibility(
                                    visible = stageVisible && isInLyrics,
                                    enter = fadeIn(
                                        tween(
                                            durationMillis = resolveStageDuration(ElymsMotion.T2, reduced),
                                            delayMillis = resolveStageDuration(40, reduced),
                                            easing = if (reduced) LinearEasing else ElymsMotion.standardFluid,
                                        ),
                                    ),
                                    exit = fadeOut(
                                        tween(
                                            durationMillis = lyricsExitDuration,
                                            easing = if (reduced) LinearEasing else ElymsMotion.exitCrisp,
                                        ),
                                    ),
                                ) {
                                    LyricsScreen(
                                        playerPort = port,
                                        lyricsPort = lyricsPort,
                                        accountScope = lyricsScope,
                                        onBack = { setInLyrics(false) },
                                        animationLevel = effectiveAnimationLevel,
                                        enableHighRefresh = false,
                                        coverSlot = coverSlot,
                                        sharedStage = true,
                                        nestedScrollConnection = pullState.nestedScrollConnection,
                                        stagedProgress = lyricsStagedProgress,
                                        modifier = Modifier.fillMaxSize(),
                                    )
                                }
                            }
                        }
                    }
                }
            }
            }
        }

        // 独立挂载 PlayerScreen 且未由宿主接管队列入口时，直接拉起同一套毛砂底部抽屉。
        if (queuePort != null && onOpenQueue == null) {
            QueueDrawerOverlay(
                visible = internalQueueOpen,
                queuePort = queuePort,
                playerPort = port,
                onDismiss = { internalQueueOpen = false },
                coverSlot = coverSlot,
            )
        }
    }
}

/**
 * 无状态全屏播放页布局，供独立预览与共享控制器宿主调用。
 */
@Composable
fun PlayerContent(
    uiState: PlayerUiState,
    onTogglePlayPause: () -> Unit,
    onSkipPrevious: () -> Unit,
    onSkipNext: () -> Unit,
    onRetry: () -> Unit,
    onSeekChange: (UUID?, Float) -> Unit,
    onSeekFinish: (UUID?) -> Unit,
    onCycleRepeatMode: () -> Unit,
    onToggleShuffle: () -> Unit,
    onLyricsEntryClick: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
    onQueueEntryClick: (() -> Unit)? = null,
    hasExternalLyricsEntry: Boolean = onLyricsEntryClick != null,
    onBack: (() -> Unit)? = null,
    animationLevel: AnimationLevel = AnimationLevel.LEVEL_0,
    coverSlot: @Composable (coverKey: String?, modifier: Modifier) -> Unit = { coverKey, slotModifier ->
        StageDefaultCoverSlot(coverKey = coverKey, modifier = slotModifier)
    },
) {
    val track = uiState.activeTrackContent()
    val aura = remember(track?.trackId, uiState.entryId) {
        FilmAura.forSong(track?.trackId?.toString() ?: uiState.entryId?.toString() ?: "0")
    }
    val astral = LocalAstralPalette.current
    val resolvedBg = rememberResolvedBackground()
    val activeCustomBg = resolvedBg.active
    val customBgAvailable = resolvedBg.resolution is RuntimeBackgroundResolution.CustomActive
    CompositionLocalProvider(LocalPlayerCoverAura provides aura) {
        Box(modifier = modifier.fillMaxSize()) {
            if (activeCustomBg != null) {
                CustomBackgroundPlayerBackdrop(
                    active = activeCustomBg,
                    inLyrics = false,
                    modifier = Modifier.fillMaxSize(),
                )
                if (astral != null) {
                    AstralStardustLayer(
                        isPlaying = uiState.controls.isPlaying,
                        modifier = Modifier.fillMaxSize(),
                    )
                }
            } else if (astral != null) {
                AstralPlayerStageBackdrop(
                    aura = aura,
                    inLyrics = false,
                    level = animationLevel,
                    modifier = Modifier.fillMaxSize(),
                    customBackgroundAvailable = customBgAvailable,
                )
                AstralStardustLayer(
                    isPlaying = uiState.controls.isPlaying,
                    modifier = Modifier.fillMaxSize(),
                )
            } else {
                FilmAuraStageBackground(
                    aura = aura,
                    level = animationLevel,
                    modifier = Modifier.fillMaxSize(),
                )
            }
            PlayerStagePolarityScope(useDarkScrimOverride = activeCustomBg != null) {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .statusBarsPadding(),
                ) {
                    PlayerStageTopChrome(
                        onCollapse = onBack,
                        onOpenQueue = onQueueEntryClick,
                    )
                    Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
                        PlayerCoverStageBody(
                            uiState = uiState,
                            aura = aura,
                            controlsProgress = 1f,
                            onTogglePlayPause = onTogglePlayPause,
                            onSkipPrevious = onSkipPrevious,
                            onSkipNext = onSkipNext,
                            onRetry = onRetry,
                            onSeekChange = onSeekChange,
                            onSeekFinish = onSeekFinish,
                            onSeekCancel = {},
                            onCycleRepeatMode = onCycleRepeatMode,
                            onToggleShuffle = onToggleShuffle,
                            onLyricsEntryClick = onLyricsEntryClick,
                            onQueueEntryClick = onQueueEntryClick,
                            hasExternalLyricsEntry = hasExternalLyricsEntry,
                            coverSlot = coverSlot,
                        )
                    }
                }
            }
        }
    }
}

/** 规格 §7.4 极性保护：自定义背景启用时，浅色主题播放舞台统一切换为高对比浅色字形覆盖。 */
@Composable
internal fun PlayerStagePolarityScope(
    useDarkScrimOverride: Boolean,
    content: @Composable () -> Unit,
) {
    if (!useDarkScrimOverride) {
        content()
        return
    }
    val baseColors = LocalElymsColors.current
    val baseAstral = LocalAstralPalette.current
    val (stageColors, stageAstral) = remember(baseColors, baseAstral) {
        CustomBackgroundPolarity.resolvePlayerStageTokens(baseColors, baseAstral)
    }
    CompositionLocalProvider(
        LocalElymsColors provides stageColors,
        LocalAstralPalette provides stageAstral,
        content = content,
    )
}

/**
 * 播放页与逐字歌词同台共用的顶部握把（34×4dp）+ 极简顶栏（左收起下箭头圆钮 / 中「正在播放」/ 右队列圆钮）。
 */
@Composable
internal fun PlayerStageTopChrome(
    onCollapse: (() -> Unit)?,
    onOpenQueue: (() -> Unit)?,
    modifier: Modifier = Modifier,
) {
    val colors = LocalElymsColors.current
    val type = LocalElymsTypography.current
    Column(
        modifier = modifier.fillMaxWidth(),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Spacer(Modifier.height(10.dp))
        Box(
            Modifier
                .size(width = 34.dp, height = 4.dp)
                .background(colors.hairlineStrong, CircleShape),
        )
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 18.dp, vertical = 6.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (onCollapse != null) {
                GhostCircleButton(
                    label = "收起播放页",
                    glyph = Glyph.ChevronDown,
                    onClick = onCollapse,
                )
            } else {
                Spacer(Modifier.size(36.dp))
            }

            Text(
                text = "正在播放",
                style = type.eyebrow.copy(letterSpacing = 0.12.em),
                color = colors.inkSecondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )

            if (onOpenQueue != null) {
                GhostCircleButton(
                    label = "打开播放队列",
                    glyph = Glyph.Queue,
                    onClick = onOpenQueue,
                )
            } else {
                Spacer(Modifier.size(36.dp))
            }
        }
    }
}

@Composable
private fun GhostCircleButton(
    label: String,
    glyph: Glyph,
    onClick: () -> Unit,
) {
    val colors = LocalElymsColors.current
    val astral = LocalAstralPalette.current
    val surface = astral?.surfaceGlass ?: colors.surfaceElevated.copy(alpha = 0.56f)
    val topLight = astral?.topEdgeHighlight ?: Color.White.copy(alpha = 0.90f)
    Box(
        modifier = Modifier
            .size(36.dp)
            .clip(CircleShape)
            .background(surface, CircleShape)
            .border(ElymsSpacing.hairline, colors.hairlineRim, CircleShape)
            .drawBehind {
                val edge = ElymsSpacing.hairline.toPx()
                drawLine(
                    topLight,
                    Offset(size.width * 0.25f, edge / 2f),
                    Offset(size.width * 0.75f, edge / 2f),
                    edge,
                )
            }
            .semantics { contentDescription = label }
            .folioClick(scale = 0.96f, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        FolioIcon(glyph = glyph, extent = ElymsIcons.control, color = colors.inkPrimary)
    }
}

@OptIn(ExperimentalSharedTransitionApi::class)
@Composable
private fun PlayerCoverStageBody(
    uiState: PlayerUiState,
    aura: FilmAura,
    controlsProgress: Float,
    onTogglePlayPause: () -> Unit,
    onSkipPrevious: () -> Unit,
    onSkipNext: () -> Unit,
    onRetry: () -> Unit,
    onSeekChange: (UUID?, Float) -> Unit,
    onSeekFinish: (UUID?) -> Unit,
    onSeekCancel: (UUID?) -> Unit,
    onCycleRepeatMode: () -> Unit,
    onToggleShuffle: () -> Unit,
    onLyricsEntryClick: (() -> Unit)?,
    onQueueEntryClick: (() -> Unit)?,
    hasExternalLyricsEntry: Boolean,
    coverSlot: @Composable (coverKey: String?, modifier: Modifier) -> Unit,
) {
    val reduced = isReducedMotionEnabled()
    val astral = LocalAstralPalette.current
    val adaptive = if (astral != null) rememberAstralAdaptiveSpec() else null
    val shortScreen = adaptive?.isShortScreen == true
    var favoriteHopToken by remember { mutableIntStateOf(0) }
    var favBurstToken by remember { mutableIntStateOf(0) }
    val companionState = when {
        uiState.controls.isPlaying -> CompanionPlaybackState.PLAYING
        uiState.contentState is PlayerContentState.Content -> CompanionPlaybackState.PAUSED
        else -> CompanionPlaybackState.IDLE
    }
    val onFavoriteLit: () -> Unit = {
        favoriteHopToken += 1
        favBurstToken += 1
    }
    val coverToTitleGap = if (shortScreen) 10.dp else ElymsSpacing.coverToTitle
    val titleToProgressGap = if (shortScreen) 14.dp else ElymsSpacing.titleToProgress
    val progressToControlsGap = if (shortScreen) 10.dp else ElymsSpacing.progressToControls
    val controlsToModeGap = if (shortScreen) 8.dp else ElymsSpacing.controlsToMode
    val modeToEntryGap = if (shortScreen) 10.dp else ElymsSpacing.modeToEntry

    val shiftPx = with(LocalDensity.current) { 8.dp.toPx() }
    val controlsModifier = if (controlsProgress < 1f && !reduced) {
        Modifier.graphicsLayer {
            alpha = controlsProgress
            translationY = shiftPx * (1f - controlsProgress)
            val s = 0.98f + 0.02f * controlsProgress
            scaleX = s
            scaleY = s
        }
    } else {
        Modifier
    }
    val canOpenLyrics = hasExternalLyricsEntry && onLyricsEntryClick != null

    Box(modifier = Modifier.fillMaxSize()) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = ElymsSpacing.playerPage)
                .padding(top = if (shortScreen) 2.dp else 8.dp)
                .navigationBarsPadding()
                .padding(bottom = ElymsInsets.playerBottom - ElymsInsets.safeBottom),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            when (val body = uiState.contentState) {
                is PlayerContentState.Empty -> {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(312.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        FolioEmpty(
                            icon = Glyph.Queue,
                            title = playerMessageText(body.messageKey),
                            description = "从推荐、搜索或我的歌单点播任意曲目开始聆听",
                        )
                    }
                }

                is PlayerContentState.Loading -> {
                    if (body.kind == PlayerLoadingKind.AwaitingItem || body.content == null) {
                        AwaitingItemLoadingPane(
                            message = playerMessageText(body.messageKey),
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(312.dp),
                        )
                    } else {
                        PlayerHeroCoverSection(
                            track = body.content,
                            aura = aura,
                            isPlaying = uiState.controls.isPlaying,
                            companionState = companionState,
                            favoriteHopToken = favoriteHopToken,
                            onCoverClick = if (canOpenLyrics) onLyricsEntryClick else null,
                            coverSlot = coverSlot,
                        )
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .then(controlsModifier),
                            horizontalAlignment = Alignment.CenterHorizontally,
                        ) {
                            Spacer(Modifier.height(coverToTitleGap))
                            TrackIdentityBlock(
                                track = body.content,
                                isPreview = uiState.progress.isPreview,
                                statusBanner = {
                                    LoadingStatusPill(message = playerMessageText(body.messageKey))
                                },
                                onFavoriteLit = onFavoriteLit,
                            )
                        }
                    }
                }

                is PlayerContentState.Error -> {
                    if (body.content != null) {
                        PlayerHeroCoverSection(
                            track = body.content,
                            aura = aura,
                            isPlaying = false,
                            companionState = CompanionPlaybackState.IDLE,
                            favoriteHopToken = favoriteHopToken,
                            onCoverClick = if (canOpenLyrics) onLyricsEntryClick else null,
                            coverSlot = coverSlot,
                        )
                    }
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .then(controlsModifier),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        if (body.content != null) {
                            Spacer(Modifier.height(coverToTitleGap))
                            TrackIdentityBlock(
                                track = body.content,
                                isPreview = false,
                                statusBanner = null,
                                onFavoriteLit = onFavoriteLit,
                            )
                            Spacer(Modifier.height(12.dp))
                        }
                        PlayerErrorBanner(
                            message = playerMessageText(body.messageKey),
                            canRetry = body.canRetry,
                            onRetry = onRetry,
                        )
                    }
                }

                is PlayerContentState.Content -> {
                    PlayerHeroCoverSection(
                        track = body.content,
                        aura = aura,
                        isPlaying = uiState.controls.isPlaying,
                        companionState = companionState,
                        favoriteHopToken = favoriteHopToken,
                        onCoverClick = if (canOpenLyrics) onLyricsEntryClick else null,
                        coverSlot = coverSlot,
                    )
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .then(controlsModifier),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        Spacer(Modifier.height(coverToTitleGap))
                        TrackIdentityBlock(
                            track = body.content,
                            isPreview = uiState.progress.isPreview,
                            statusBanner = null,
                            onFavoriteLit = onFavoriteLit,
                        )
                    }
                }
            }

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .then(controlsModifier),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Spacer(Modifier.height(titleToProgressGap))

                BespokeProgressSection(
                    entryId = uiState.entryId,
                    progress = uiState.progress,
                    aura = aura,
                    onSeekChange = onSeekChange,
                    onSeekFinish = onSeekFinish,
                    onSeekCancel = onSeekCancel,
                    modifier = Modifier.fillMaxWidth(),
                )

                Spacer(Modifier.height(progressToControlsGap))

                FiveButtonTransportRow(
                    controls = uiState.controls,
                    mode = uiState.mode,
                    onCycleRepeatMode = onCycleRepeatMode,
                    onSkipPrevious = onSkipPrevious,
                    onTogglePlayPause = onTogglePlayPause,
                    onSkipNext = onSkipNext,
                    onToggleShuffle = onToggleShuffle,
                    modifier = Modifier.fillMaxWidth(),
                )

                Spacer(Modifier.height(controlsToModeGap))

                Text(
                    text = "${uiState.mode.repeatLabel} · ${uiState.mode.shuffleLabel}",
                    style = LocalElymsTypography.current.microTime.copy(letterSpacing = 0.04.em),
                    color = LocalElymsColors.current.inkTertiary,
                    maxLines = 1,
                    textAlign = TextAlign.Center,
                )

                Spacer(Modifier.height(modeToEntryGap))

                PlayerBottomCapsules(
                    canOpenLyrics = canOpenLyrics,
                    onLyricsClick = onLyricsEntryClick,
                    onQueueClick = onQueueEntryClick,
                )
            }
        }
        if (astral != null) {
            FavoritePetalBurstOverlay(
                triggerToken = favBurstToken,
                originFraction = Offset(0.72f, 0.52f),
                modifier = Modifier.matchParentSize(),
            )
        }
    }
}

@OptIn(ExperimentalSharedTransitionApi::class)
@Composable
private fun PlayerHeroCoverSection(
    track: PlayerTrackContent,
    aura: FilmAura,
    isPlaying: Boolean,
    companionState: CompanionPlaybackState,
    favoriteHopToken: Int,
    onCoverClick: (() -> Unit)?,
    coverSlot: @Composable (coverKey: String?, modifier: Modifier) -> Unit,
) {
    val colors = LocalElymsColors.current
    val astral = LocalAstralPalette.current
    val adaptive = if (astral != null) rememberAstralAdaptiveSpec() else null
    val coverSize = adaptive?.playerCover ?: ElymsSpacing.playerCover
    val elevation = remember(colors) { ElymsElevation(colors) }
    val reduced = isReducedMotionEnabled()
    val sharedScope = LocalStageSharedTransitionScope.current
    val inSharedFlight = sharedScope?.isTransitionActive == true

    // 暂停收缩 0.935× 并收敛阴影、播放舒展 1.0×（420ms 丝帛阻尼）；共享飞行期归 1.0× 杜绝边界误差。
    val targetScale = if (isPlaying || reduced || inSharedFlight) 1f else 0.935f
    val coverScale by animateFloatAsState(
        targetValue = targetScale,
        animationSpec = tween(
            durationMillis = resolveStageDuration(420, reduced),
            easing = if (reduced) LinearEasing else ElymsMotion.emphasizedDecel,
        ),
        label = "封面呼吸缩放",
    )
    // 展开 FLIP 期间圆角 11dp → 22dp 连续插值（§5.2）。
    var settledRadius by remember { mutableStateOf(reduced) }
    LaunchedEffect(Unit) { settledRadius = true }
    val heroCornerRadius by animateDpAsState(
        targetValue = if (settledRadius) ElymsRadius.hero else ElymsRadius.miniCover,
        animationSpec = tween(
            durationMillis = resolveStageDuration(ElymsMotion.T4, reduced),
            easing = if (reduced) LinearEasing else ElymsMotion.emphasizedDecel,
        ),
        label = "封面圆角插值",
    )
    val shadowLevel = remember(elevation, aura, isPlaying) {
        elevation.level3(aura.auraDeep, paused = !isPlaying)
    }

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = if (adaptive?.isShortScreen == true) 4.dp else 8.dp),
        contentAlignment = Alignment.Center,
    ) {
        Box(contentAlignment = Alignment.Center) {
            // 共享元素锚点外层保持零 translationY/scale，缩放作用于内层载体（§6.3）。
            Box(
                modifier = Modifier
                    .size(coverSize)
                    .stageSharedCover(track.trackId, track.entryId, track.coverKey),
                contentAlignment = Alignment.Center,
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .then(
                            if (coverScale != 1f) {
                                Modifier.graphicsLayer {
                                    scaleX = coverScale
                                    scaleY = coverScale
                                }
                            } else {
                                Modifier
                            },
                        )
                        .paperEdges(shadowLevel, heroCornerRadius)
                        .clip(RoundedCornerShape(heroCornerRadius))
                        .then(
                            if (onCoverClick != null) {
                                Modifier.clickable(
                                    role = Role.Button,
                                    onClickLabel = "切换逐字歌词",
                                    onClick = onCoverClick,
                                )
                            } else {
                                Modifier
                            },
                        ),
                ) {
                    coverSlot(track.coverKey, Modifier.fillMaxSize())
                    // §2.3 焦点 #3：溯星澜封面 1dp 顺形发丝流光边（取代冲突圆环）
                    if (astral != null) {
                        AstralCoverSheenRim(
                            cornerRadius = heroCornerRadius,
                            isPlaying = isPlaying,
                            modifier = Modifier.fillMaxSize(),
                        )
                    }
                }
            }
            // §4.2 · 01 戴耳机听歌陪伴栖息位（封面区右下外缘，不遮封面视觉中心；<700dp 自动隐藏）
            if (astral != null && adaptive != null && !adaptive.hideCompanion01) {
                Chibi01PlayerCompanion(
                    playbackState = companionState,
                    width = adaptive.companion01,
                    favoriteHopToken = favoriteHopToken,
                    modifier = Modifier
                        .align(Alignment.BottomEnd)
                        .offset(x = 20.dp, y = 10.dp),
                )
            }
        }
    }
}

@Composable
private fun TrackIdentityBlock(
    track: PlayerTrackContent,
    isPreview: Boolean,
    statusBanner: (@Composable () -> Unit)?,
    onFavoriteLit: () -> Unit = {},
) {
    val colors = LocalElymsColors.current
    val type = LocalElymsTypography.current
    val astral = LocalAstralPalette.current
    val favorites = LocalAstralSessionFavorites.current
    val subtitle = if (track.album.isNullOrBlank()) track.artist else "${track.artist} · ${track.album}"

    Column(
        modifier = Modifier.fillMaxWidth(),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (astral != null) {
                // §2.3 焦点 #2：播放页曲名应用 HairGrad
                val titleBrush = remember(astral) { astral.hairGrad.toHorizontalBrush() }
                Text(
                    text = track.title,
                    style = type.playerTitle.copy(brush = titleBrush),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.weight(1f, fill = false),
                )
                val favId = track.trackId ?: track.title.hashCode().toLong()
                val isFav = favorites.isFavorited(favId)
                AstralPetalFavoriteButton(
                    favorited = isFav,
                    onToggle = {
                        val lit = favorites.toggle(favId)
                        if (lit) onFavoriteLit()
                    },
                )
            } else {
                Text(
                    text = track.title,
                    style = type.playerTitle,
                    color = colors.inkPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.weight(1f, fill = false),
                )
            }
            track.qualityBadge?.let { badge ->
                PlayerMicroBadge(
                    label = badge.label,
                    ink = colors.accentSage,
                    background = colors.accentSageSoft,
                )
            }
            if (isPreview) {
                val previewInk = if (astral != null) {
                    if (astral.isDark) astral.petal else astral.petalDeep
                } else {
                    colors.accentEmber
                }
                val previewBg = astral?.petalSoft ?: colors.accentEmberSoft
                PlayerMicroBadge(
                    label = PREVIEW_BADGE_LABEL,
                    ink = previewInk,
                    background = previewBg,
                )
            }
        }

        Spacer(Modifier.height(4.dp))

        Text(
            text = subtitle,
            style = type.playerCaption,
            color = colors.inkSecondary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            textAlign = TextAlign.Center,
            modifier = Modifier.fillMaxWidth(),
        )

        if (statusBanner != null) {
            Spacer(Modifier.height(10.dp))
            statusBanner()
        }
    }
}

@Composable
private fun PlayerMicroBadge(
    label: String,
    ink: Color,
    background: Color,
) {
    val shape = RoundedCornerShape(ElymsRadius.micro)
    Box(
        modifier = Modifier
            .height(16.dp)
            .background(background, shape)
            .border(0.75.dp, ink.copy(alpha = 0.28f), shape)
            .padding(horizontal = 5.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = label,
            style = LocalElymsTypography.current.qualityBadge,
            color = ink,
            maxLines = 1,
        )
    }
}

@Composable
private fun LoadingStatusPill(message: String) {
    val colors = LocalElymsColors.current
    val type = LocalElymsTypography.current
    Row(
        modifier = Modifier
            .background(colors.surfaceRecessed, CircleShape)
            .padding(horizontal = 12.dp, vertical = 5.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        CircularProgressIndicator(
            modifier = Modifier.size(12.dp),
            strokeWidth = 1.6.dp,
            color = colors.accentEmber,
        )
        Text(
            text = message,
            style = type.metaCaption,
            color = colors.inkSecondary,
            maxLines = 1,
        )
    }
}

@Composable
private fun AwaitingItemLoadingPane(
    message: String,
    modifier: Modifier = Modifier,
) {
    val colors = LocalElymsColors.current
    val type = LocalElymsTypography.current
    Column(
        modifier = modifier,
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        CircularProgressIndicator(
            modifier = Modifier.size(28.dp),
            strokeWidth = 2.dp,
            color = colors.accentEmber,
        )
        Spacer(Modifier.height(14.dp))
        Text(
            text = message,
            style = type.bodySmall,
            color = colors.inkSecondary,
            textAlign = TextAlign.Center,
        )
    }
}

@Composable
private fun PlayerErrorBanner(
    message: String,
    canRetry: Boolean,
    onRetry: () -> Unit,
) {
    val colors = LocalElymsColors.current
    val type = LocalElymsTypography.current
    FolioSurface(modifier = Modifier.fillMaxWidth(), radius = ElymsRadius.card) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .background(colors.dangerPressed)
                .padding(horizontal = 16.dp, vertical = 14.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text(
                text = message,
                style = type.bodySmall,
                color = colors.accentDanger,
                textAlign = TextAlign.Center,
            )
            if (canRetry) {
                Spacer(Modifier.height(10.dp))
                FolioAction(label = "重试", onClick = onRetry, selected = true)
            }
        }
    }
}

/**
 * 定制可拖进度条与定宽等宽时间轴（§4.1 / §6.6）：
 * - 触控热区 30dp；静止轨 3dp → 拖动膨至 5dp（140ms）；
 * - 已播轨 `auraAccent → AccentEmber` 水平渐变；手柄 12dp（SurfaceElevated + 2.5dp AccentInk 描边），
 *   拖动缩至 1.38× 并浮现 6dp AccentEmberSoft 外光环；
 * - 水平拖拽主动消费事件阻止父级下拉收起拦截；完整保留试听窗口高亮与整曲坐标钩子。
 */
@Composable
private fun BespokeProgressSection(
    entryId: UUID?,
    progress: PlayerProgressUiState,
    aura: FilmAura,
    onSeekChange: (UUID?, Float) -> Unit,
    onSeekFinish: (UUID?) -> Unit,
    onSeekCancel: (UUID?) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = LocalElymsColors.current
    val type = LocalElymsTypography.current
    val astral = LocalAstralPalette.current
    val reduced = isReducedMotionEnabled()
    val fxPresentation = resolveAstralFxPresentation(LocalThemeConfig.current, reduced)
    val preview = progress.previewWindow

    val accentColor by animateColorAsState(
        targetValue = aura.auraAccent,
        animationSpec = tween(
            durationMillis = resolveStageDuration(FolioAura.CrossfadeMs, reduced),
            easing = if (reduced) LinearEasing else ElymsMotion.standardFluid,
        ),
        label = "播放页进度首色",
    )

    var isDragging by remember(entryId, progress.seekEnabled) { mutableStateOf(false) }
    var barWidthPx by remember { mutableIntStateOf(1) }
    val activeDrag = isDragging || progress.isScrubbing
    val microDuration = resolveStageDuration(ElymsMotion.T1, reduced)
    val trackHeight by animateDpAsState(
        targetValue = if (activeDrag) 5.dp else 3.dp,
        animationSpec = tween(microDuration, easing = ElymsMotion.standardFluid),
        label = "进度轨高",
    )
    val thumbScale by animateFloatAsState(
        targetValue = if (activeDrag) 1.38f else 1f,
        animationSpec = tween(microDuration, easing = ElymsMotion.standardFluid),
        label = "手柄缩放",
    )

    Column(modifier = modifier) {
        if (preview != null) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = 4.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "${preview.label}片段 ${preview.rangeLabel}",
                    style = type.microTime,
                    color = colors.accentEmber,
                )
                Text(
                    text = "整曲 ${formatDurationMs(preview.trackPositionMs)}",
                    style = type.microTime,
                    color = colors.inkTertiary,
                )
            }
        }

        val boundEntryId = entryId
        val seekEnabled = progress.seekEnabled
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(30.dp)
                .folioEnabled(seekEnabled)
                .onSizeChanged { if (it.width > 0) barWidthPx = it.width }
                .then(
                    if (seekEnabled) {
                        Modifier
                            .pointerInput(boundEntryId, seekEnabled) {
                                detectTapGestures { offset ->
                                    val fraction = (offset.x / barWidthPx.coerceAtLeast(1)).coerceIn(0f, 1f)
                                    onSeekChange(boundEntryId, fraction)
                                    onSeekFinish(boundEntryId)
                                }
                            }
                            .pointerInput(boundEntryId, seekEnabled) {
                                detectHorizontalDragGestures(
                                    onDragStart = { offset ->
                                        isDragging = true
                                        val fraction = (offset.x / barWidthPx.coerceAtLeast(1)).coerceIn(0f, 1f)
                                        onSeekChange(boundEntryId, fraction)
                                    },
                                    onHorizontalDrag = { change, _ ->
                                        change.consume()
                                        val fraction = (change.position.x / barWidthPx.coerceAtLeast(1)).coerceIn(0f, 1f)
                                        onSeekChange(boundEntryId, fraction)
                                    },
                                    onDragEnd = {
                                        isDragging = false
                                        onSeekFinish(boundEntryId)
                                    },
                                    onDragCancel = {
                                        isDragging = false
                                        onSeekCancel(boundEntryId)
                                    },
                                )
                            }
                    } else {
                        Modifier
                    },
                )
                .semantics { contentDescription = "播放进度条" },
            contentAlignment = Alignment.Center,
        ) {
            val fraction = progress.sliderFraction.coerceIn(0f, 1f)
            Canvas(modifier = Modifier.fillMaxSize()) {
                val trackH = trackHeight.toPx()
                val centerY = size.height / 2f
                val trackTop = centerY - trackH / 2f
                val radius = CornerRadius(trackH / 2f, trackH / 2f)

                // 未播底轨 HairlineStrong (14%)
                drawRoundRect(
                    color = colors.hairlineStrong,
                    topLeft = Offset(0f, trackTop),
                    size = Size(size.width, trackH),
                    cornerRadius = radius,
                )

                // 试听窗口高亮段（如整曲坐标可用或片段模式）
                if (preview != null) {
                    val startX = (size.width * preview.highlightStartFraction).coerceIn(0f, size.width)
                    val endX = (size.width * preview.highlightEndFraction).coerceIn(startX, size.width)
                    drawRoundRect(
                        color = colors.accentEmber.copy(alpha = 0.24f),
                        topLeft = Offset(startX, trackTop),
                        size = Size((endX - startX).coerceAtLeast(2f), trackH),
                        cornerRadius = radius,
                    )
                }

                // 已播轨：溯星澜支持 Ribbon + 青色辉光（fx.ribbon 关闭回落纯色 AccentMain 零辉光）；Folio 维持 auraAccent → AccentEmber
                val thumbX = (size.width * fraction).coerceIn(0f, size.width)
                if (thumbX > 0f) {
                    if (astral != null) {
                        if (fxPresentation.useRibbonGradient) {
                            drawRoundRect(
                                brush = Brush.verticalGradient(
                                    0f to Color.Transparent,
                                    0.5f to Color(0x806CE3D8),
                                    1f to Color.Transparent,
                                    startY = trackTop - 5.dp.toPx(),
                                    endY = trackTop + trackH + 5.dp.toPx(),
                                ),
                                topLeft = Offset(0f, trackTop - 5.dp.toPx()),
                                size = Size(thumbX, trackH + 10.dp.toPx()),
                                cornerRadius = CornerRadius(6.dp.toPx(), 6.dp.toPx()),
                            )
                            drawRoundRect(
                                brush = astral.ribbon.toHorizontalBrush(0f, thumbX),
                                topLeft = Offset(0f, trackTop),
                                size = Size(thumbX, trackH),
                                cornerRadius = radius,
                            )
                        } else {
                            drawRoundRect(
                                color = astral.accentMain,
                                topLeft = Offset(0f, trackTop),
                                size = Size(thumbX, trackH),
                                cornerRadius = radius,
                            )
                        }
                    } else {
                        drawRoundRect(
                            brush = Brush.horizontalGradient(listOf(accentColor, colors.accentEmber)),
                            topLeft = Offset(0f, trackTop),
                            size = Size(thumbX, trackH),
                            cornerRadius = radius,
                        )
                    }
                }

                // 手柄：溯星澜为 12dp 瓷白圆环配青蓝描边 + 辉光，拖动扩 1.38× 并现 6dp 宝石光环；Folio 保持原样
                val baseThumbR = 6.dp.toPx()
                val scaledR = baseThumbR * thumbScale
                val center = Offset(thumbX.coerceIn(scaledR, (size.width - scaledR).coerceAtLeast(scaledR)), centerY)
                if (astral != null) {
                    if (fxPresentation.useRibbonGradient) {
                        drawCircle(
                            brush = Brush.radialGradient(
                                0f to Color(0x806CE3D8),
                                1f to Color.Transparent,
                                center = center,
                                radius = scaledR + 10.dp.toPx(),
                            ),
                            radius = scaledR + 10.dp.toPx(),
                            center = center,
                        )
                    }
                    if (thumbScale > 1.01f) {
                        val haloProgress = ((thumbScale - 1f) / 0.38f).coerceIn(0f, 1f)
                        val dragHaloColor = if (fxPresentation.useRibbonGradient) astral.gemSoft else astral.accentMainSoft
                        drawCircle(
                            color = dragHaloColor.copy(alpha = dragHaloColor.alpha * haloProgress),
                            radius = scaledR + 6.dp.toPx() * haloProgress,
                            center = center,
                        )
                    }
                    drawCircle(color = Color(0xFFFAF9FF), radius = scaledR, center = center)
                    drawCircle(
                        color = if (fxPresentation.useRibbonGradient) astral.gemBright else astral.accentMain,
                        radius = scaledR - 1.25.dp.toPx(),
                        center = center,
                        style = Stroke(width = 2.25.dp.toPx()),
                    )
                } else {
                    if (thumbScale > 1.01f) {
                        val haloProgress = ((thumbScale - 1f) / 0.38f).coerceIn(0f, 1f)
                        drawCircle(
                            color = colors.accentEmberSoft.copy(alpha = colors.accentEmberSoft.alpha * haloProgress),
                            radius = scaledR + 6.dp.toPx() * haloProgress,
                            center = center,
                        )
                    }
                    drawCircle(
                        color = Color(0xFF191612).copy(alpha = 0.16f),
                        radius = scaledR + 1.dp.toPx(),
                        center = Offset(center.x, center.y + 1.5.dp.toPx()),
                    )
                    drawCircle(color = colors.surfaceElevated, radius = scaledR, center = center)
                    drawCircle(
                        color = colors.accentInk,
                        radius = scaledR - 1.25.dp.toPx(),
                        center = center,
                        style = Stroke(width = 2.5.dp.toPx()),
                    )
                }
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                text = progress.formattedPosition,
                style = type.microTime,
                color = colors.inkTertiary,
                textAlign = TextAlign.Start,
                maxLines = 1,
                modifier = Modifier.widthIn(min = ElymsSpacing.playerTimeMin),
            )
            Text(
                text = progress.formattedDuration,
                style = type.microTime,
                color = colors.inkTertiary,
                textAlign = TextAlign.End,
                maxLines = 1,
                modifier = Modifier.widthIn(min = ElymsSpacing.playerTimeMin),
            )
        }
    }
}

@Composable
private fun FiveButtonTransportRow(
    controls: PlayerControlsUiState,
    mode: PlayerModeUiState,
    onCycleRepeatMode: () -> Unit,
    onSkipPrevious: () -> Unit,
    onTogglePlayPause: () -> Unit,
    onSkipNext: () -> Unit,
    onToggleShuffle: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = LocalElymsColors.current
    val type = LocalElymsTypography.current
    val reduced = isReducedMotionEnabled()

    Row(
        modifier = modifier,
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        // 1. 循环（单曲循环叠显等宽微字 1）
        val repeatActive = mode.repeatMode != RepeatMode.OFF
        Box(
            modifier = Modifier
                .size(38.dp)
                .clip(CircleShape)
                .background(if (repeatActive) colors.accentEmberSoft else Color.Transparent, CircleShape)
                .semantics { contentDescription = mode.repeatLabel }
                .folioClick(scale = 0.94f, onClick = onCycleRepeatMode),
            contentAlignment = Alignment.Center,
        ) {
            FolioIcon(
                glyph = Glyph.Repeat,
                extent = ElymsIcons.control,
                color = if (repeatActive) colors.accentEmber else colors.inkTertiary,
            )
            if (mode.repeatMode == RepeatMode.ONE) {
                Text(
                    text = "1",
                    style = type.microTime.copy(fontSize = 7.5.sp, lineHeight = 8.sp, fontWeight = FontWeight.Bold),
                    color = colors.accentEmber,
                    maxLines = 1,
                )
            }
        }

        // 2. 上一首
        Box(
            modifier = Modifier
                .size(44.dp)
                .folioEnabled(controls.canSkipPrevious)
                .clip(CircleShape)
                .semantics { contentDescription = "上一首" }
                .folioClick(enabled = controls.canSkipPrevious, scale = 0.94f, onClick = onSkipPrevious),
            contentAlignment = Alignment.Center,
        ) {
            FolioIcon(glyph = Glyph.Previous, extent = ElymsIcons.transport, color = colors.inkPrimary)
        }

        // 3. 64dp 曜墨圆盘播放键
        val playLabel = when {
            controls.isBusy -> "加载中，点击暂停"
            controls.isPlaying -> "暂停"
            controls.canRetry -> "重试"
            else -> "播放"
        }
        InkPlayOrb(
            size = 64.dp,
            isPlaying = controls.isPlaying,
            isBusy = controls.isBusy,
            enabled = controls.canTogglePlayPause,
            label = playLabel,
            onClick = onTogglePlayPause,
            reducedMotion = reduced,
        )

        // 4. 下一首
        Box(
            modifier = Modifier
                .size(44.dp)
                .folioEnabled(controls.canSkipNext)
                .clip(CircleShape)
                .semantics { contentDescription = "下一首" }
                .folioClick(enabled = controls.canSkipNext, scale = 0.94f, onClick = onSkipNext),
            contentAlignment = Alignment.Center,
        ) {
            FolioIcon(glyph = Glyph.Next, extent = ElymsIcons.transport, color = colors.inkPrimary)
        }

        // 5. 随机
        Box(
            modifier = Modifier
                .size(38.dp)
                .clip(CircleShape)
                .background(if (mode.shuffle) colors.accentEmberSoft else Color.Transparent, CircleShape)
                .semantics { contentDescription = mode.shuffleLabel }
                .folioClick(scale = 0.94f, onClick = onToggleShuffle),
            contentAlignment = Alignment.Center,
        ) {
            FolioIcon(
                glyph = Glyph.Shuffle,
                extent = ElymsIcons.control,
                color = if (mode.shuffle) colors.accentEmber else colors.inkTertiary,
            )
        }
    }
}

@Composable
private fun PlayerBottomCapsules(
    canOpenLyrics: Boolean,
    onLyricsClick: (() -> Unit)?,
    onQueueClick: (() -> Unit)?,
) {
    Row(
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        StageEntryCapsule(
            glyph = Glyph.Lyrics,
            label = "逐字歌词",
            enabled = canOpenLyrics && onLyricsClick != null,
            onClick = { onLyricsClick?.invoke() },
        )
        if (onQueueClick != null) {
            StageEntryCapsule(
                glyph = Glyph.Queue,
                label = "播放队列",
                enabled = true,
                onClick = onQueueClick,
            )
        }
    }
}

@Composable
private fun StageEntryCapsule(
    glyph: Glyph,
    label: String,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    val colors = LocalElymsColors.current
    val type = LocalElymsTypography.current
    val astral = LocalAstralPalette.current
    val surface = astral?.surfaceGlass ?: colors.surfaceElevated.copy(alpha = 0.74f)
    val topLight = astral?.topEdgeHighlight ?: Color.White.copy(alpha = 0.90f)
    Row(
        modifier = Modifier
            .folioEnabled(enabled)
            .clip(CircleShape)
            .background(surface, CircleShape)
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
            .folioClick(enabled = enabled, scale = 0.965f, onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        FolioIcon(glyph = glyph, extent = ElymsIcons.inline, color = colors.inkPrimary)
        Text(
            text = label,
            style = type.bodySmall.copy(lineHeight = 18.sp, fontWeight = FontWeight.Medium),
            color = colors.inkPrimary,
            maxLines = 1,
        )
    }
}

private fun PlayerUiState.activeTrackContent(): PlayerTrackContent? = when (val body = contentState) {
    is PlayerContentState.Content -> body.content
    is PlayerContentState.Loading -> body.content
    is PlayerContentState.Error -> body.content
    is PlayerContentState.Empty -> null
}

private val LocalPlayerCoverAura = staticCompositionLocalOf { FilmAura.TokyoMidnight }

@Composable
private fun StageDefaultCoverSlot(
    coverKey: String?,
    modifier: Modifier = Modifier,
) {
    val aura = LocalPlayerCoverAura.current
    CoverSlot(
        coverKey = coverKey,
        modifier = modifier,
        cornerRadius = ElymsRadius.hero,
    ) {
        FilmCoverArtwork(aura = aura, showCenterDot = true)
    }
}

/**
 * Independent cover slot composable.
 * Reserves [coverKey] for future local-key image lookup without issuing network requests.
 * Callers may override [content] to inject custom cover rendering.
 */
@Composable
fun CoverSlot(
    coverKey: String?,
    modifier: Modifier = Modifier,
    cornerRadius: Dp = ElymsRadius.hero,
    content: @Composable (coverKey: String?) -> Unit = {
        DefaultCoverPlaceholder(coverKey = it, cornerRadius = cornerRadius)
    },
) {
    Box(
        modifier = modifier
            .aspectRatio(1f)
            .clip(RoundedCornerShape(cornerRadius)),
        contentAlignment = Alignment.Center,
    ) {
        content(coverKey)
    }
}

@Composable
fun DefaultCoverPlaceholder(
    coverKey: String?,
    modifier: Modifier = Modifier,
    cornerRadius: Dp = ElymsRadius.hero,
    iconSize: Dp = 64.dp,
) {
    val description = if (coverKey != null) "曲目封面占位" else "默认封面占位"
    val aura = LocalPlayerCoverAura.current
    Box(
        modifier = modifier
            .fillMaxSize()
            .clip(RoundedCornerShape(cornerRadius))
            .semantics { contentDescription = description },
        contentAlignment = Alignment.Center,
    ) {
        FilmCoverArtwork(aura = aura, showCenterDot = iconSize >= 48.dp)
    }
}

private class ActiveSeekGestureHolder {
    var gesture: SeekGesture? = null
}

/**
 * 移出 `ColumnScope` 上下文调用顶层 [AnimatedVisibility]，避免在 `Column { Box { ... } }` 中
 * 被 `ColumnScope.AnimatedVisibility` 扩展重载遮蔽并触发 `@LayoutScopeMarker` 隐式接收者编译错误，
 * 同时向子树注入当前层的 [LocalStageAnimatedVisibilityScope]。
 */
@Composable
private fun StageLayerVisibility(
    visible: Boolean,
    enter: EnterTransition,
    exit: ExitTransition,
    content: @Composable () -> Unit,
) {
    AnimatedVisibility(
        visible = visible,
        enter = enter,
        exit = exit,
    ) {
        CompositionLocalProvider(LocalStageAnimatedVisibilityScope provides this) {
            content()
        }
    }
}

/**
 * 宿主级全屏播放舞台覆盖层：挂载在主壳之上的独立层，消费同一根 `SharedTransitionLayout`，
 * 支持按钮 FLIP（展开 440ms Emphasized Decel / 收起 340ms Standard Fluid）、同台歌词转景与下拉顺势收起。
 */
@Composable
fun PlayerStageOverlay(
    expanded: Boolean,
    inLyrics: Boolean,
    queueOpen: Boolean,
    dragDismissed: Boolean,
    port: PlayerPort,
    queuePort: QueuePort,
    lyricsPort: LyricsPort,
    lyricsScope: AccountScope?,
    controller: PlayerUiController,
    onInLyricsChange: (Boolean) -> Unit,
    onOpenQueue: () -> Unit,
    onCollapseByButton: () -> Unit,
    onCollapseByDrag: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val reduced = isReducedMotionEnabled()
    val transitionMode = when {
        dragDismissed -> StageTransitionMode.Instant
        expanded -> StageTransitionMode.ExpandToPlayer
        else -> StageTransitionMode.CollapseToMini
    }
    val enterDuration = resolveStageDuration(ElymsMotion.T4, reduced)
    val exitDuration = if (dragDismissed) 0 else resolveStageDuration(ElymsMotion.T3, reduced)

    CompositionLocalProvider(
        LocalStageTransitionMode provides transitionMode,
        LocalStageSharedElementEnabled provides !dragDismissed,
    ) {
        AnimatedVisibility(
            visible = expanded,
            modifier = modifier.fillMaxSize(),
            enter = fadeIn(
                tween(
                    durationMillis = enterDuration,
                    easing = if (reduced) LinearEasing else ElymsMotion.emphasizedDecel,
                ),
            ),
            exit = fadeOut(
                tween(
                    durationMillis = exitDuration,
                    easing = if (reduced) LinearEasing else ElymsMotion.standardFluid,
                ),
            ),
        ) {
            PlayerScreen(
                port = port,
                queuePort = queuePort,
                lyricsPort = lyricsPort,
                lyricsScope = lyricsScope,
                onBack = onCollapseByButton,
                onOpenQueue = onOpenQueue,
                controllerOverride = controller,
                stageVisible = expanded,
                inLyricsOverride = inLyrics,
                onInLyricsChange = onInLyricsChange,
                onDismissByDrag = onCollapseByDrag,
                queueOpenExternal = queueOpen,
                modifier = Modifier.fillMaxSize(),
            )
        }
    }
}
