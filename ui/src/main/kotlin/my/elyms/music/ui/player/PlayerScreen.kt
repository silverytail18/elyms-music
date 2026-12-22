package my.elyms.music.ui.player

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import java.util.UUID
import my.elyms.music.domain.AccountScope
import my.elyms.music.domain.LyricsPort
import my.elyms.music.domain.PlayerPort
import my.elyms.music.domain.QueuePort
import my.elyms.music.ui.lyrics.DEFAULT_PUBLIC_LYRICS_SCOPE
import my.elyms.music.ui.lyrics.LyricsScreen
import my.elyms.music.ui.player.motion.AnimationLevel
import my.elyms.music.ui.player.motion.DegradationPolicy
import my.elyms.music.ui.player.motion.FrameBudgetSource
import my.elyms.music.ui.player.motion.PlayerBackgroundLayer
import my.elyms.music.ui.player.motion.PlayerHighRefreshEffect
import my.elyms.music.ui.player.motion.RotatingCoverFrame
import my.elyms.music.ui.player.motion.playerSharedCoverElement
import my.elyms.music.ui.player.motion.rememberEffectiveAnimationLevel
import my.elyms.music.ui.queue.QueueScreen

/**
 * Full-screen player page wired to [PlayerPort].
 * Subscribes on composition entry and closes the subscription on disposal.
 */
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
        CoverSlot(coverKey = coverKey, modifier = slotModifier)
    },
) {
    PlayerHighRefreshEffect(enabled = enableHighRefresh)

    val effectiveAnimationLevel = rememberEffectiveAnimationLevel(
        baseLevel = animationLevel,
        frameBudgetSource = frameBudgetSource,
        policy = degradationPolicy,
    )

    val controller = remember(port) {
        PlayerUiController(
            port = port,
            initialLyricsLines = lyricsLines,
        )
    }

    DisposableEffect(controller) {
        controller.start()
        onDispose { controller.stop() }
    }

    LaunchedEffect(controller, lyricsLines) {
        controller.setPreviewLyrics(lyricsLines)
    }

    val uiState by controller.state.collectAsState()
    val activeGestureHolder = remember(controller) { ActiveSeekGestureHolder() }
    var activeOverlay by remember(port, queuePort, lyricsPort) {
        mutableStateOf(PlayerInScreenOverlay.None)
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
            { activeOverlay = PlayerInScreenOverlay.Queue }
        }
        else -> null
    }
    val hasLyricsScreenEntry = onOpenLyrics != null || lyricsPort != null

    Box(modifier = modifier.fillMaxSize()) {
        when {
            activeOverlay == PlayerInScreenOverlay.Queue && queuePort != null -> {
                QueueScreen(
                    queuePort = queuePort,
                    playerPort = port,
                    onBack = { activeOverlay = PlayerInScreenOverlay.None },
                    coverSlot = coverSlot,
                    modifier = Modifier.fillMaxSize(),
                )
            }

            activeOverlay == PlayerInScreenOverlay.Lyrics && lyricsPort != null -> {
                LyricsScreen(
                    playerPort = port,
                    lyricsPort = lyricsPort,
                    accountScope = lyricsScope,
                    onBack = { activeOverlay = PlayerInScreenOverlay.None },
                    animationLevel = effectiveAnimationLevel,
                    enableHighRefresh = false,
                    coverSlot = coverSlot,
                    modifier = Modifier.fillMaxSize(),
                )
            }

            else -> {
                PlayerContent(
                    uiState = uiState,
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
                    onCycleRepeatMode = { controller.cycleRepeatMode() },
                    onToggleShuffle = { controller.toggleShuffle() },
                    onLyricsEntryClick = {
                        when {
                            onOpenLyrics != null -> onOpenLyrics()
                            lyricsPort != null -> activeOverlay = PlayerInScreenOverlay.Lyrics
                            else -> controller.toggleLyricsPreview()
                        }
                    },
                    onQueueEntryClick = queueEntryClick,
                    hasExternalLyricsEntry = hasLyricsScreenEntry,
                    onBack = onBack,
                    animationLevel = effectiveAnimationLevel,
                    coverSlot = coverSlot,
                    modifier = Modifier.fillMaxSize(),
                )
            }
        }
    }
}

/**
 * Stateless full-screen player layout suitable for previews and shared-controller hosts.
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
    onLyricsEntryClick: () -> Unit,
    modifier: Modifier = Modifier,
    onQueueEntryClick: (() -> Unit)? = null,
    hasExternalLyricsEntry: Boolean = false,
    onBack: (() -> Unit)? = null,
    animationLevel: AnimationLevel = AnimationLevel.LEVEL_0,
    coverSlot: @Composable (coverKey: String?, modifier: Modifier) -> Unit = { coverKey, slotModifier ->
        CoverSlot(coverKey = coverKey, modifier = slotModifier)
    },
) {
    val currentCoverKey = when (val body = uiState.contentState) {
        is PlayerContentState.Content -> body.content.coverKey
        is PlayerContentState.Loading -> body.content?.coverKey
        is PlayerContentState.Error -> body.content?.coverKey
        is PlayerContentState.Empty -> null
    }

    Box(modifier = modifier.fillMaxSize()) {
        PlayerBackgroundLayer(
            level = animationLevel,
            coverKey = currentCoverKey,
            isPlaying = uiState.controls.isPlaying,
            coverSlot = coverSlot,
            modifier = Modifier.fillMaxSize(),
        )

        Scaffold(
            modifier = Modifier.fillMaxSize(),
            containerColor = Color.Transparent,
            topBar = {
                PlayerTopBar(
                    onBack = onBack,
                )
            },
        ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 24.dp, vertical = 16.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            when (val body = uiState.contentState) {
                is PlayerContentState.Empty -> {
                    EmptyPlayerPane(
                        message = playerMessageText(body.messageKey),
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 32.dp),
                    )
                }

                is PlayerContentState.Loading -> {
                    if (body.kind == PlayerLoadingKind.AwaitingItem || body.content == null) {
                        AwaitingItemLoadingPane(
                            message = playerMessageText(body.messageKey),
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 32.dp),
                        )
                    } else {
                        TrackHeroSection(
                            track = body.content,
                            isPreview = uiState.progress.isPreview,
                            isPlaying = uiState.controls.isPlaying,
                            animationLevel = animationLevel,
                            statusBanner = {
                                LoadingStatusChip(
                                    kind = body.kind,
                                    message = playerMessageText(body.messageKey),
                                )
                            },
                            coverSlot = coverSlot,
                        )
                    }
                }

                is PlayerContentState.Error -> {
                    if (body.content != null) {
                        TrackHeroSection(
                            track = body.content,
                            isPreview = false,
                            isPlaying = false,
                            animationLevel = animationLevel,
                            statusBanner = null,
                            coverSlot = coverSlot,
                        )
                        Spacer(modifier = Modifier.height(16.dp))
                    }
                    PlayerErrorCard(
                        message = playerMessageText(body.messageKey),
                        canRetry = body.canRetry,
                        onRetry = onRetry,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }

                is PlayerContentState.Content -> {
                    TrackHeroSection(
                        track = body.content,
                        isPreview = uiState.progress.isPreview,
                        isPlaying = uiState.controls.isPlaying,
                        animationLevel = animationLevel,
                        statusBanner = null,
                        coverSlot = coverSlot,
                    )
                }
            }

            Spacer(modifier = Modifier.height(20.dp))

            PlayerProgressSection(
                entryId = uiState.entryId,
                progress = uiState.progress,
                onSeekChange = onSeekChange,
                onSeekFinish = onSeekFinish,
                modifier = Modifier.fillMaxWidth(),
            )

            Spacer(modifier = Modifier.height(20.dp))

            PlayerTransportSection(
                controls = uiState.controls,
                onSkipPrevious = onSkipPrevious,
                onTogglePlayPause = onTogglePlayPause,
                onSkipNext = onSkipNext,
                modifier = Modifier.fillMaxWidth(),
            )

            Spacer(modifier = Modifier.height(16.dp))

            PlayerModeSection(
                mode = uiState.mode,
                onCycleRepeatMode = onCycleRepeatMode,
                onToggleShuffle = onToggleShuffle,
                modifier = Modifier.fillMaxWidth(),
            )

            Spacer(modifier = Modifier.height(20.dp))

            if (onQueueEntryClick != null) {
                PlayerSecondaryEntriesRow(
                    hasExternalLyricsEntry = hasExternalLyricsEntry,
                    onLyricsEntryClick = onLyricsEntryClick,
                    onQueueEntryClick = onQueueEntryClick,
                    modifier = Modifier.fillMaxWidth(),
                )
                Spacer(modifier = Modifier.height(12.dp))
            }

            PlayerLyricsPreviewSection(
                lyrics = uiState.lyrics,
                hasExternalEntry = hasExternalLyricsEntry,
                onEntryClick = onLyricsEntryClick,
                modifier = Modifier.fillMaxWidth(),
            )
        }
        }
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
    cornerRadius: Dp = 20.dp,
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
    cornerRadius: Dp = 20.dp,
    iconSize: Dp = 64.dp,
) {
    val description = if (coverKey != null) "曲目封面占位" else "默认封面占位"
    val noteColor = MaterialTheme.colorScheme.onSurfaceVariant
    Surface(
        modifier = modifier
            .fillMaxSize()
            .semantics { contentDescription = description },
        shape = RoundedCornerShape(cornerRadius),
        color = MaterialTheme.colorScheme.surfaceVariant,
    ) {
        Box(
            modifier = Modifier.fillMaxSize(),
            contentAlignment = Alignment.Center,
        ) {
            MusicNoteGlyph(
                color = noteColor,
                modifier = Modifier.size(iconSize),
            )
        }
    }
}

@Composable
private fun MusicNoteGlyph(
    color: Color,
    modifier: Modifier = Modifier,
) {
    Canvas(modifier = modifier) {
        val w = size.width
        val h = size.height
        val strokeWidth = (w * 0.085f).coerceAtLeast(2f)

        val beamPath = Path().apply {
            moveTo(w * 0.42f, h * 0.72f)
            lineTo(w * 0.42f, h * 0.24f)
            lineTo(w * 0.78f, h * 0.16f)
            lineTo(w * 0.78f, h * 0.64f)
        }
        drawPath(
            path = beamPath,
            color = color,
            style = Stroke(
                width = strokeWidth,
                cap = StrokeCap.Round,
                join = StrokeJoin.Round,
            ),
        )
        drawOval(
            color = color,
            topLeft = Offset(w * 0.20f, h * 0.64f),
            size = Size(w * 0.25f, h * 0.18f),
        )
        drawOval(
            color = color,
            topLeft = Offset(w * 0.56f, h * 0.56f),
            size = Size(w * 0.25f, h * 0.18f),
        )
    }
}

@Composable
private fun PlayerTopBar(
    onBack: (() -> Unit)?,
) {
    Surface(
        color = MaterialTheme.colorScheme.surface.copy(alpha = 0.85f),
        tonalElevation = 1.dp,
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (onBack != null) {
                    TextButton(onClick = onBack) {
                        Text(text = "返回")
                    }
                    Spacer(modifier = Modifier.width(8.dp))
                }
                Text(
                    text = "正在播放",
                    style = MaterialTheme.typography.titleMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            HorizontalDivider()
        }
    }
}

@Composable
private fun TrackHeroSection(
    track: PlayerTrackContent,
    isPreview: Boolean,
    isPlaying: Boolean,
    animationLevel: AnimationLevel,
    statusBanner: (@Composable () -> Unit)?,
    coverSlot: @Composable (coverKey: String?, modifier: Modifier) -> Unit,
) {
    Column(
        modifier = Modifier.fillMaxWidth(),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        RotatingCoverFrame(
            level = animationLevel,
            isPlaying = isPlaying,
            trackKey = track.entryId,
            modifier = Modifier
                .fillMaxWidth(0.78f)
                .padding(vertical = 8.dp),
        ) {
            coverSlot(
                track.coverKey,
                Modifier
                    .fillMaxWidth()
                    .playerSharedCoverElement(track.coverKey),
            )
        }

        Spacer(modifier = Modifier.height(16.dp))

        Text(
            text = track.title,
            style = MaterialTheme.typography.headlineSmall,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            textAlign = TextAlign.Center,
        )

        Spacer(modifier = Modifier.height(4.dp))

        Text(
            text = track.artist,
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            textAlign = TextAlign.Center,
        )

        track.album?.let { albumName ->
            Spacer(modifier = Modifier.height(2.dp))
            Text(
                text = albumName,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                textAlign = TextAlign.Center,
            )
        }

        if (track.qualityBadge != null || isPreview) {
            Spacer(modifier = Modifier.height(10.dp))
            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                track.qualityBadge?.let { badge ->
                    PlayerCapsuleBadge(
                        text = badge.label,
                        containerColor = MaterialTheme.colorScheme.secondaryContainer,
                        contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
                    )
                }
                if (isPreview) {
                    PlayerCapsuleBadge(
                        text = PREVIEW_BADGE_LABEL,
                        containerColor = MaterialTheme.colorScheme.tertiaryContainer,
                        contentColor = MaterialTheme.colorScheme.onTertiaryContainer,
                    )
                }
            }
        }

        if (statusBanner != null) {
            Spacer(modifier = Modifier.height(12.dp))
            statusBanner()
        }
    }
}

@Composable
private fun LoadingStatusChip(
    kind: PlayerLoadingKind,
    message: String,
) {
    val containerColor = when (kind) {
        PlayerLoadingKind.Preparing -> MaterialTheme.colorScheme.surfaceVariant
        PlayerLoadingKind.Buffering -> MaterialTheme.colorScheme.primaryContainer
        PlayerLoadingKind.AwaitingItem -> MaterialTheme.colorScheme.surfaceVariant
    }
    val contentColor = when (kind) {
        PlayerLoadingKind.Preparing -> MaterialTheme.colorScheme.onSurfaceVariant
        PlayerLoadingKind.Buffering -> MaterialTheme.colorScheme.onPrimaryContainer
        PlayerLoadingKind.AwaitingItem -> MaterialTheme.colorScheme.onSurfaceVariant
    }
    Surface(
        shape = RoundedCornerShape(999.dp),
        color = containerColor,
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            CircularProgressIndicator(
                modifier = Modifier.size(14.dp),
                strokeWidth = 2.dp,
                color = contentColor,
            )
            Spacer(modifier = Modifier.width(8.dp))
            Text(
                text = message,
                style = MaterialTheme.typography.labelMedium,
                color = contentColor,
            )
        }
    }
}

@Composable
private fun PlayerCapsuleBadge(
    text: String,
    containerColor: Color,
    contentColor: Color,
) {
    Surface(
        shape = RoundedCornerShape(999.dp),
        color = containerColor,
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.labelMedium,
            fontWeight = FontWeight.Medium,
            color = contentColor,
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
        )
    }
}

@Composable
private fun EmptyPlayerPane(
    message: String,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        CoverSlot(
            coverKey = null,
            modifier = Modifier.fillMaxWidth(0.55f),
        )
        Spacer(modifier = Modifier.height(16.dp))
        Text(
            text = message,
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
        )
    }
}

@Composable
private fun AwaitingItemLoadingPane(
    message: String,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        CircularProgressIndicator()
        Spacer(modifier = Modifier.height(16.dp))
        Text(
            text = message,
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
        )
    }
}

@Composable
private fun PlayerErrorCard(
    message: String,
    canRetry: Boolean,
    onRetry: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.errorContainer,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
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
                    Text(text = "重试")
                }
            }
        }
    }
}

@Composable
private fun PlayerProgressSection(
    entryId: UUID?,
    progress: PlayerProgressUiState,
    onSeekChange: (UUID?, Float) -> Unit,
    onSeekFinish: (UUID?) -> Unit,
    modifier: Modifier = Modifier,
) {
    val preview = progress.previewWindow
    val trackBaseColor = MaterialTheme.colorScheme.surfaceVariant
    val previewHighlightColor = MaterialTheme.colorScheme.tertiary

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
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.tertiary,
                )
                Text(
                    text = "整曲 ${formatDurationMs(preview.trackPositionMs)}",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }

        Box(
            modifier = Modifier.fillMaxWidth(),
            contentAlignment = Alignment.Center,
        ) {
            if (preview != null) {
                Canvas(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 10.dp)
                        .height(6.dp),
                ) {
                    val radius = CornerRadius(size.height / 2f, size.height / 2f)
                    drawRoundRect(
                        color = trackBaseColor,
                        cornerRadius = radius,
                    )
                    val startX = (size.width * preview.highlightStartFraction).coerceIn(0f, size.width)
                    val endX = (size.width * preview.highlightEndFraction).coerceIn(startX, size.width)
                    drawRoundRect(
                        color = previewHighlightColor.copy(alpha = 0.45f),
                        topLeft = Offset(startX, 0f),
                        size = Size((endX - startX).coerceAtLeast(2f), size.height),
                        cornerRadius = radius,
                    )
                }
            }

            key(entryId, progress.seekEnabled) {
                val boundEntryId = entryId
                Slider(
                    value = progress.sliderFraction,
                    onValueChange = { fraction -> onSeekChange(boundEntryId, fraction) },
                    onValueChangeFinished = { onSeekFinish(boundEntryId) },
                    enabled = progress.seekEnabled,
                    valueRange = 0f..1f,
                    colors = if (preview != null) {
                        SliderDefaults.colors(
                            thumbColor = previewHighlightColor,
                            activeTrackColor = previewHighlightColor,
                            inactiveTrackColor = Color.Transparent,
                            disabledInactiveTrackColor = Color.Transparent,
                        )
                    } else {
                        SliderDefaults.colors()
                    },
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                text = progress.formattedPosition,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text(
                text = progress.formattedDuration,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun PlayerTransportSection(
    controls: PlayerControlsUiState,
    onSkipPrevious: () -> Unit,
    onTogglePlayPause: () -> Unit,
    onSkipNext: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier,
        horizontalArrangement = Arrangement.SpaceEvenly,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        OutlinedButton(
            onClick = onSkipPrevious,
            enabled = controls.canSkipPrevious,
        ) {
            Text(text = "上一首")
        }

        Button(
            onClick = onTogglePlayPause,
            enabled = controls.canTogglePlayPause,
            shape = CircleShape,
            modifier = Modifier
                .size(width = 112.dp, height = 56.dp)
                .semantics {
                    if (controls.isBusy) {
                        contentDescription = "加载中，点击暂停"
                    }
                },
        ) {
            if (controls.isBusy) {
                CircularProgressIndicator(
                    modifier = Modifier.size(20.dp),
                    strokeWidth = 2.dp,
                    color = MaterialTheme.colorScheme.onPrimary,
                )
            } else {
                Text(
                    text = if (controls.isPlaying) "暂停" else "播放",
                    style = MaterialTheme.typography.titleMedium,
                )
            }
        }

        OutlinedButton(
            onClick = onSkipNext,
            enabled = controls.canSkipNext,
        ) {
            Text(text = "下一首")
        }
    }
}

@Composable
private fun PlayerModeSection(
    mode: PlayerModeUiState,
    onCycleRepeatMode: () -> Unit,
    onToggleShuffle: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier,
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        FilledTonalButton(onClick = onCycleRepeatMode) {
            Text(text = mode.repeatLabel)
        }
        if (mode.shuffle) {
            Button(onClick = onToggleShuffle) {
                Text(text = mode.shuffleLabel)
            }
        } else {
            OutlinedButton(onClick = onToggleShuffle) {
                Text(text = mode.shuffleLabel)
            }
        }
    }
}

@Composable
private fun PlayerSecondaryEntriesRow(
    hasExternalLyricsEntry: Boolean,
    onLyricsEntryClick: () -> Unit,
    onQueueEntryClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        OutlinedButton(
            onClick = onLyricsEntryClick,
            modifier = Modifier.weight(1f),
        ) {
            Text(text = if (hasExternalLyricsEntry) "歌词" else "歌词预览")
        }
        FilledTonalButton(
            onClick = onQueueEntryClick,
            modifier = Modifier.weight(1f),
        ) {
            Text(text = "播放队列")
        }
    }
}

@Composable
private fun PlayerLyricsPreviewSection(
    lyrics: PlayerLyricsPreviewUiState,
    hasExternalEntry: Boolean,
    onEntryClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f),
    ) {
        Column(
            modifier = Modifier.fillMaxWidth(),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable(onClick = onEntryClick)
                    .padding(horizontal = 16.dp, vertical = 12.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = lyrics.entryLabel,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Medium,
                )
                Text(
                    text = when {
                        hasExternalEntry -> "查看歌词"
                        lyrics.hasLyrics && lyrics.isExpanded -> "收起预览"
                        lyrics.hasLyrics -> "展开预览"
                        else -> "无歌词"
                    },
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.primary,
                )
            }

            HorizontalDivider()

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                if (lyrics.hasLyrics) {
                    val visibleLines = if (lyrics.isExpanded) {
                        lyrics.lines
                    } else {
                        lyrics.lines.take(3)
                    }
                    visibleLines.forEach { line ->
                        Text(
                            text = line,
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                } else {
                    Text(
                        text = lyrics.emptyLabel,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    }
}

private enum class PlayerInScreenOverlay {
    None,
    Queue,
    Lyrics,
}

private class ActiveSeekGestureHolder {
    var gesture: SeekGesture? = null
}
