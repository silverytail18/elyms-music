package my.elyms.music.ui.lyrics

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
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
import my.elyms.music.ui.player.CoverSlot
import my.elyms.music.ui.player.DefaultCoverPlaceholder
import my.elyms.music.ui.player.motion.AnimationLevel
import my.elyms.music.ui.player.motion.DegradationPolicy
import my.elyms.music.ui.player.motion.FrameBudgetSource
import my.elyms.music.ui.player.motion.HighRefreshRequester
import my.elyms.music.ui.player.motion.PlayerBackgroundLayer
import my.elyms.music.ui.player.motion.PlayerHighRefreshEffect
import my.elyms.music.ui.player.motion.rememberEffectiveAnimationLevel

/**
 * Full-screen word-by-word lyrics page wired to [PlayerPort] and [LyricsPort].
 *
 * Design & contract invariants:
 * - Zero decoration slots (SYNTHESIS §5: lyrics page forbids all stickers/corner decorations).
 * - Requests high refresh rate via existing P11 [PlayerHighRefreshEffect] while visible and
 *   restores system default on exit (hosts that already manage high refresh on an enclosing
 *   container such as `PlayerScreen` pass `enableHighRefresh = false` to avoid clobbering the
 *   container's active request on back navigation).
 * - Uses [withFrameNanos] strictly while playing for bounded <=200 ms forward extrapolation,
 *   reading the frame position ONLY inside the single active line's local `drawWithContent` +
 *   `clipPath` pass so non-active rows and the list container never recompose or redraw at 120 Hz.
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

    // Isolate controller, state collection, and effects strictly by (accountScope, playerPort,
    // lyricsPort) and shield the first frame synchronously so switching account generation or
    // logging out (null scope) can never render stale lyrics from a previous account.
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

        // Drive <=200 ms frame-level extrapolation strictly while playing; freezes immediately on
        // pause, buffering, error, or pending seek re-anchor, and stops once the anchor's cap is
        // reached until a fresh PlayerPort snapshot arrives.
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

        // Drive the 3-second post-manual-scroll cooldown resume strictly against controller's clock.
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
        )
    }
}

/**
 * Stateless lyrics screen layout suitable for previews and shared-controller hosts.
 * Strictly decoration-free per SYNTHESIS §5.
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
) {
    val tokens = resolveLyricsColorTokens()
    val availableBody = uiState.body as? LyricsBodyState.Available

    Box(modifier = modifier.fillMaxSize()) {
        PlayerBackgroundLayer(
            level = animationLevel,
            coverKey = uiState.trackHeader?.coverKey,
            isPlaying = uiState.isPlaying,
            coverSlot = coverSlot,
            modifier = Modifier.fillMaxSize(),
        )

        // Contrast-guard scrim preserving >= 4.5:1 legibility across all cover palettes and tiers.
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(tokens.lyricScrim),
        )

        Scaffold(
            modifier = Modifier.fillMaxSize(),
            containerColor = Color.Transparent,
            topBar = {
                LyricsTopBar(
                    header = uiState.trackHeader,
                    selectedMode = uiState.selectedMode,
                    availability = availableBody?.availability,
                    tokens = tokens,
                    onSelectMode = onSelectTrackMode,
                    onBack = onBack,
                    coverSlot = coverSlot,
                )
            },
            bottomBar = {
                LyricsBottomTransportBar(
                    transport = uiState.transport,
                    tokens = tokens,
                    onTogglePlayPause = onTogglePlayPause,
                )
            },
        ) { innerPadding ->
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding),
            ) {
                when (val body = uiState.body) {
                    is LyricsBodyState.Empty -> {
                        LyricsStatusCardPane(
                            title = lyricsMessageText(body.messageKey),
                            subtitle = "选择并播放歌曲后，这里将同步展示逐字歌词",
                            containerColor = MaterialTheme.colorScheme.surfaceVariant,
                            titleColor = tokens.onSurface,
                            subtitleColor = tokens.onSurfaceMuted,
                        )
                    }

                    is LyricsBodyState.Loading -> {
                        LyricsLoadingPane(
                            message = lyricsMessageText(body.messageKey),
                            tokens = tokens,
                        )
                    }

                    is LyricsBodyState.NoLyrics -> {
                        LyricsStatusCardPane(
                            title = lyricsMessageText(body.messageKey),
                            subtitle = "当前曲目未收录可用歌词",
                            containerColor = MaterialTheme.colorScheme.surfaceVariant,
                            titleColor = tokens.onSurface,
                            subtitleColor = tokens.onSurfaceMuted,
                        )
                    }

                    is LyricsBodyState.Instrumental -> {
                        LyricsInstrumentalPane(
                            title = lyricsMessageText(body.messageKey),
                            tokens = tokens,
                        )
                    }

                    is LyricsBodyState.Failed -> {
                        LyricsErrorPane(
                            message = lyricsMessageText(body.messageKey),
                            canRetry = body.canRetry,
                            onRetry = onRetryLyrics,
                        )
                    }

                    is LyricsBodyState.Available -> {
                        val missingKey = body.missingTrackMessageKey
                        if (missingKey != null) {
                            LyricsMissingTrackPane(
                                message = lyricsMessageText(missingKey),
                                availableModes = body.availability.availableModes(),
                                tokens = tokens,
                                onSelectMode = onSelectTrackMode,
                            )
                        } else {
                            LyricsLinesPane(
                                body = body,
                                trackPositionProvider = trackPositionProvider,
                                scrollFollow = uiState.scrollFollow,
                                seekEnabled = uiState.transport.seekEnabled,
                                lastSeekFeedbackLineIndex = uiState.lastSeekFeedbackLineIndex,
                                tokens = tokens,
                                onLineClick = onLineClick,
                                onUserScrollStarted = onUserScrollStarted,
                                onUserScrollEnded = onUserScrollEnded,
                                onRecenter = onRecenter,
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun LyricsTopBar(
    header: LyricsTrackHeaderUiState?,
    selectedMode: LyricsTrackMode,
    availability: LyricsTrackAvailability?,
    tokens: LyricsColorTokens,
    onSelectMode: (LyricsTrackMode) -> Unit,
    onBack: (() -> Unit)?,
    coverSlot: @Composable (coverKey: String?, modifier: Modifier) -> Unit,
) {
    Surface(
        color = tokens.lyricBackground.copy(alpha = 0.86f),
        tonalElevation = 1.dp,
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (onBack != null) {
                    TextButton(onClick = onBack) {
                        Text(text = "返回")
                    }
                    Spacer(modifier = Modifier.width(6.dp))
                }
                if (header != null) {
                    coverSlot(header.coverKey, Modifier.size(40.dp))
                    Spacer(modifier = Modifier.width(12.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = header.title,
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold,
                            color = tokens.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            text = header.artist,
                            style = MaterialTheme.typography.bodySmall,
                            color = tokens.onSurfaceMuted,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                } else {
                    Text(
                        text = "歌词",
                        style = MaterialTheme.typography.titleMedium,
                        color = tokens.onSurface,
                        modifier = Modifier.weight(1f),
                    )
                }
            }

            LyricsTrackModeBar(
                selectedMode = selectedMode,
                availability = availability,
                tokens = tokens,
                onSelectMode = onSelectMode,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 6.dp),
            )

            HorizontalDivider()
        }
    }
}

@Composable
private fun LyricsTrackModeBar(
    selectedMode: LyricsTrackMode,
    availability: LyricsTrackAvailability?,
    tokens: LyricsColorTokens,
    onSelectMode: (LyricsTrackMode) -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        LyricsTrackMode.entries.forEach { mode ->
            val isSelected = mode == selectedMode
            val isAvailable = availability?.hasTrack(mode)
            val labelText = when {
                isAvailable == false -> "${mode.label}·缺"
                else -> mode.label
            }
            val containerColor = when {
                isSelected -> tokens.accentLyric
                else -> MaterialTheme.colorScheme.surfaceVariant
            }
            val contentColor = when {
                isSelected -> tokens.onAccentLyric
                else -> tokens.onSurfaceMuted
            }
            Surface(
                shape = RoundedCornerShape(999.dp),
                color = containerColor,
                modifier = Modifier
                    .clip(RoundedCornerShape(999.dp))
                    .clickable { onSelectMode(mode) }
                    .semantics {
                        contentDescription = if (isAvailable == false) {
                            "${mode.label}，当前曲目缺失"
                        } else {
                            mode.label
                        }
                    },
            ) {
                Text(
                    text = labelText,
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Medium,
                    color = contentColor,
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                )
            }
        }
    }
}

@Composable
private fun LyricsLinesPane(
    body: LyricsBodyState.Available,
    trackPositionProvider: () -> Long,
    scrollFollow: LyricsScrollFollowUiState,
    seekEnabled: Boolean,
    lastSeekFeedbackLineIndex: Int?,
    tokens: LyricsColorTokens,
    onLineClick: (Int) -> Unit,
    onUserScrollStarted: () -> Unit,
    onUserScrollEnded: () -> Unit,
    onRecenter: () -> Unit,
) {
    val listState = rememberLazyListState()
    val density = LocalDensity.current
    var viewportHeightPx by remember { mutableIntStateOf(0) }
    val estimatedLineHeightPx = with(density) { 56.dp.roundToPx() }

    val viewportPadding = remember(viewportHeightPx, estimatedLineHeightPx) {
        computeLyricsViewportPaddingPx(
            viewportHeightPx = viewportHeightPx,
            estimatedLineHeightPx = estimatedLineHeightPx,
            anchorFraction = ACTIVE_LINE_VIEWPORT_FRACTION,
        )
    }

    // Observe real user drag gestures exclusively so programmatic animateScrollToItem never
    // triggers a false user-scroll pause, and user drags immediately interrupt active animations.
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

    // Consume each monotonic scrollRequest.token at most once once viewport size is measured,
    // verifying target track/entry/mode, active line, and manual-scroll pause state so stale
    // requests can never replay during intro silence, track-mode switches, or scroll cooldown.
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
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(
                start = 24.dp,
                end = 24.dp,
                top = topPaddingDp,
                bottom = bottomPaddingDp,
            ),
            verticalArrangement = Arrangement.spacedBy(14.dp),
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
                    isSeekFeedbackTarget = isSeekFeedbackTarget,
                    seekEnabled = seekEnabled,
                    tokens = tokens,
                    trackPositionProvider = trackPositionProvider,
                    onClick = { onLineClick(line.index) },
                )
            }
        }

        if (scrollFollow.isAutoFollowPaused && body.activeLineIndex >= 0) {
            FilledTonalButton(
                onClick = onRecenter,
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(16.dp),
            ) {
                Text(text = "回到当前")
            }
        }
    }
}

@Composable
private fun LyricsLineRow(
    line: LyricsDisplayLine,
    isActive: Boolean,
    isSeekFeedbackTarget: Boolean,
    seekEnabled: Boolean,
    tokens: LyricsColorTokens,
    trackPositionProvider: () -> Long,
    onClick: () -> Unit,
) {
    val rowBackground = if (isSeekFeedbackTarget) {
        tokens.accentLyric.copy(alpha = 0.12f)
    } else {
        Color.Transparent
    }

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .background(rowBackground)
            .clickable(enabled = seekEnabled, onClick = onClick)
            .padding(horizontal = 8.dp, vertical = 6.dp),
    ) {
        if (isActive) {
            val activeStyle = MaterialTheme.typography.headlineSmall.copy(
                fontSize = 24.sp,
                lineHeight = 34.sp,
                fontWeight = FontWeight.Bold,
            )
            if (line.isWordTimed) {
                ActiveWordSweepLine(
                    line = line,
                    style = activeStyle,
                    baseColor = tokens.onSurfaceMuted,
                    highlightColor = tokens.accentLyric,
                    trackPositionProvider = trackPositionProvider,
                )
            } else {
                // Line-level highlight for LRC, QRC fallback, translation, or romanization tracks.
                Text(
                    text = line.text,
                    style = activeStyle,
                    color = tokens.accentLyric,
                    textAlign = TextAlign.Start,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        } else {
            // Non-active lines strictly use solid opaque onSurfaceMuted (contrast >= 4.5:1, alpha == 1f).
            Text(
                text = line.text,
                style = MaterialTheme.typography.bodyLarge.copy(
                    fontSize = 18.sp,
                    lineHeight = 28.sp,
                    fontWeight = FontWeight.Normal,
                ),
                color = tokens.onSurfaceMuted,
                textAlign = TextAlign.Start,
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}

/**
 * Local active-line word-by-word sweep renderer (SYNTHESIS §5: local clipPath only on active row).
 *
 * Reads [trackPositionProvider] strictly inside the Draw phase (`drawWithContent`), updating a
 * remembered reusable [Path] without triggering composition or layout passes on 120 Hz frames.
 */
@Composable
private fun ActiveWordSweepLine(
    line: LyricsDisplayLine,
    style: TextStyle,
    baseColor: Color,
    highlightColor: Color,
    trackPositionProvider: () -> Long,
) {
    var cachedLayout by remember(line.text, style) { mutableStateOf<TextLayoutResult?>(null) }
    val sweepPath = remember { Path() }

    Box(modifier = Modifier.fillMaxWidth()) {
        Text(
            text = line.text,
            style = style,
            color = baseColor,
            textAlign = TextAlign.Start,
            onTextLayout = { cachedLayout = it },
            modifier = Modifier.fillMaxWidth(),
        )
        Text(
            text = line.text,
            style = style,
            color = highlightColor,
            textAlign = TextAlign.Start,
            modifier = Modifier
                .fillMaxWidth()
                .clearAndSetSemantics {}
                .drawWithContent {
                    val layout = cachedLayout ?: return@drawWithContent
                    val positionMs = trackPositionProvider()
                    val highlight = computeLineHighlightProgress(
                        lineStartMs = line.startMs,
                        lineTextLength = line.text.length,
                        words = line.words,
                        trackPositionMs = positionMs,
                    )
                    val hasSweep = buildWordSweepClipPath(
                        layoutResult = layout,
                        highlight = highlight,
                        targetPath = sweepPath,
                    )
                    if (hasSweep) {
                        clipPath(sweepPath) {
                            this@drawWithContent.drawContent()
                        }
                    }
                },
        )
    }
}

/**
 * Populates [targetPath] with local horizontal sweep rectangles across single-line or wrapped
 * visual lines for every partially or fully sung [WordHighlightSegment].
 *
 * Returns `true` when [targetPath] contains at least one non-empty sweep rectangle.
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
private fun LyricsLoadingPane(
    message: String,
    tokens: LyricsColorTokens,
) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .padding(24.dp),
        contentAlignment = Alignment.Center,
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            CircularProgressIndicator(color = tokens.accentLyric)
            Spacer(modifier = Modifier.height(14.dp))
            Text(
                text = message,
                style = MaterialTheme.typography.bodyMedium,
                color = tokens.onSurfaceMuted,
                textAlign = TextAlign.Center,
            )
        }
    }
}

@Composable
private fun LyricsInstrumentalPane(
    title: String,
    tokens: LyricsColorTokens,
) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .padding(24.dp),
        contentAlignment = Alignment.Center,
    ) {
        Surface(
            shape = RoundedCornerShape(16.dp),
            color = MaterialTheme.colorScheme.secondaryContainer,
        ) {
            Column(
                modifier = Modifier.padding(horizontal = 24.dp, vertical = 20.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Surface(
                    shape = RoundedCornerShape(999.dp),
                    color = tokens.accentLyric,
                ) {
                    Text(
                        text = "纯音乐",
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = tokens.onAccentLyric,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp),
                    )
                }
                Spacer(modifier = Modifier.height(12.dp))
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSecondaryContainer,
                    textAlign = TextAlign.Center,
                )
                Spacer(modifier = Modifier.height(6.dp))
                Text(
                    text = "当前曲目为纯音乐，无伴唱歌词",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSecondaryContainer,
                    textAlign = TextAlign.Center,
                )
            }
        }
    }
}

@Composable
private fun LyricsStatusCardPane(
    title: String,
    subtitle: String,
    containerColor: Color,
    titleColor: Color,
    subtitleColor: Color,
) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .padding(24.dp),
        contentAlignment = Alignment.Center,
    ) {
        Surface(
            shape = RoundedCornerShape(16.dp),
            color = containerColor,
        ) {
            Column(
                modifier = Modifier.padding(horizontal = 24.dp, vertical = 20.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Medium,
                    color = titleColor,
                    textAlign = TextAlign.Center,
                )
                Spacer(modifier = Modifier.height(6.dp))
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = subtitleColor,
                    textAlign = TextAlign.Center,
                )
            }
        }
    }
}

@Composable
private fun LyricsMissingTrackPane(
    message: String,
    availableModes: List<LyricsTrackMode>,
    tokens: LyricsColorTokens,
    onSelectMode: (LyricsTrackMode) -> Unit,
) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .padding(24.dp),
        contentAlignment = Alignment.Center,
    ) {
        Surface(
            shape = RoundedCornerShape(16.dp),
            color = MaterialTheme.colorScheme.surfaceVariant,
        ) {
            Column(
                modifier = Modifier.padding(horizontal = 24.dp, vertical = 20.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Text(
                    text = message,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Medium,
                    color = tokens.onSurface,
                    textAlign = TextAlign.Center,
                )
                if (availableModes.isNotEmpty()) {
                    Spacer(modifier = Modifier.height(8.dp))
                    Text(
                        text = "可切换至本曲可用音轨：",
                        style = MaterialTheme.typography.bodySmall,
                        color = tokens.onSurfaceMuted,
                        textAlign = TextAlign.Center,
                    )
                    Spacer(modifier = Modifier.height(12.dp))
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        availableModes.forEach { mode ->
                            OutlinedButton(onClick = { onSelectMode(mode) }) {
                                Text(text = "查看${mode.label}")
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun LyricsErrorPane(
    message: String,
    canRetry: Boolean,
    onRetry: () -> Unit,
) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .padding(24.dp),
        contentAlignment = Alignment.Center,
    ) {
        Surface(
            shape = RoundedCornerShape(16.dp),
            color = MaterialTheme.colorScheme.errorContainer,
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 24.dp, vertical = 20.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Text(
                    text = message,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onErrorContainer,
                    textAlign = TextAlign.Center,
                )
                if (canRetry) {
                    Spacer(modifier = Modifier.height(12.dp))
                    Button(onClick = onRetry) {
                        Text(text = "重试加载歌词")
                    }
                }
            }
        }
    }
}

@Composable
private fun LyricsBottomTransportBar(
    transport: LyricsTransportUiState,
    tokens: LyricsColorTokens,
    onTogglePlayPause: () -> Unit,
) {
    Surface(
        color = tokens.lyricBackground.copy(alpha = 0.90f),
        tonalElevation = 2.dp,
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            HorizontalDivider()
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 12.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "${transport.formattedPosition} / ${transport.formattedDuration}",
                        style = MaterialTheme.typography.labelLarge,
                        color = tokens.onSurface,
                    )
                    transport.previewBadge?.let { preview ->
                        Spacer(modifier = Modifier.height(2.dp))
                        Text(
                            text = "${preview.label}片段 ${preview.rangeLabel}",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.tertiary,
                        )
                    }
                }

                Button(
                    onClick = onTogglePlayPause,
                    enabled = transport.canTogglePlayPause,
                    shape = CircleShape,
                    modifier = Modifier.height(44.dp),
                ) {
                    if (transport.isBusy) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(18.dp),
                            strokeWidth = 2.dp,
                            color = MaterialTheme.colorScheme.onPrimary,
                        )
                    } else {
                        Text(
                            text = if (transport.isPlaying) "暂停" else "播放",
                            style = MaterialTheme.typography.labelLarge,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun LyricsCoverSlot(
    coverKey: String?,
    modifier: Modifier = Modifier,
) {
    CoverSlot(
        coverKey = coverKey,
        modifier = modifier,
        cornerRadius = 8.dp,
    ) { key ->
        DefaultCoverPlaceholder(
            coverKey = key,
            cornerRadius = 8.dp,
            iconSize = 20.dp,
        )
    }
}
