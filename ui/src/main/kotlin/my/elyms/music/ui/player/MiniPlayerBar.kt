package my.elyms.music.ui.player

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.*
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.MotionDurationScale
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import java.util.UUID
import kotlin.math.cos
import my.elyms.music.ui.shell.*
import my.elyms.music.ui.theme.*
import my.elyms.music.ui.theme.astral.AstralGemRhythm
import my.elyms.music.ui.theme.astral.MiniBarExpandRippleOverlay
import my.elyms.music.ui.theme.astral.resolveAstralFxPresentation

/**
 * Progress representation for the 2dp hairline bar at the bottom of [MiniPlayerBar].
 */
sealed interface MiniPlayerProgress {
    data class Determinate(val fraction: Float) : MiniPlayerProgress
    data object Indeterminate : MiniPlayerProgress
}

/**
 * Presentation subset derived directly from [PlayerUiState] for [MiniPlayerBar].
 * Never maintains its own subscription or timer.
 */
data class MiniPlayerBarUiState(
    val visible: Boolean = false,
    val entryId: UUID? = null,
    val trackId: Long? = null,
    val title: String = "",
    val artist: String = "",
    val coverKey: String? = null,
    val isPreview: Boolean = false,
    val previewBadgeLabel: String? = null,
    val isPlaying: Boolean = false,
    val isBusy: Boolean = false,
    val canTogglePlayPause: Boolean = false,
    val progress: MiniPlayerProgress = MiniPlayerProgress.Indeterminate,
    val aura: FilmAura = FilmAura.TokyoMidnight,
) {
    val animateRhythm get() = visible && isPlaying
    val sharedCoverKey get() = sharedStageCoverKey(trackId, entryId)
}

/**
 * Projects [PlayerUiState] into [MiniPlayerBarUiState].
 *
 * - Invisible when there is no active queue entry or track content.
 * - Preview badge semantics match [PlayerContent]: shown when playing/loading a preview clip,
 *   suppressed in [PlayerContentState.Error].
 * - Uses determinate progress (`positionMs / durationMs`) when duration is known and positive,
 *   and indeterminate progress when duration is unknown.
 */
fun PlayerUiState.toMiniPlayerBarUiState(): MiniPlayerBarUiState {
    val track = when (val body = contentState) {
        is PlayerContentState.Content -> body.content
        is PlayerContentState.Loading -> body.content
        is PlayerContentState.Error -> body.content
        is PlayerContentState.Empty -> null
    }
    val currentEntryId = entryId
    if (currentEntryId == null || track == null) {
        return MiniPlayerBarUiState(visible = false)
    }

    val previewActive = contentState !is PlayerContentState.Error && progress.isPreview
    val previewLabel = if (previewActive) {
        progress.previewWindow?.label ?: PREVIEW_BADGE_LABEL
    } else {
        null
    }
    val barProgress = if (progress.durationMs != null && progress.durationMs > 0L) {
        MiniPlayerProgress.Determinate(progress.progressFraction.coerceIn(0f, 1f))
    } else {
        MiniPlayerProgress.Indeterminate
    }

    return MiniPlayerBarUiState(
        visible = true,
        entryId = currentEntryId,
        trackId = track.trackId,
        title = track.title,
        artist = track.artist,
        coverKey = track.coverKey,
        isPreview = previewActive,
        previewBadgeLabel = previewLabel,
        isPlaying = controls.isPlaying,
        isBusy = controls.isBusy,
        canTogglePlayPause = controls.canTogglePlayPause,
        progress = barProgress,
        aura = FilmAura.forSong(track.trackId?.toString() ?: currentEntryId.toString()),
    )
}

/** 保留原有入口和尾随封面槽。 */
@Composable
fun MiniPlayerBar(
    uiState: PlayerUiState,
    onTogglePlayPause: () -> Unit,
    onExpand: () -> Unit,
    modifier: Modifier = Modifier,
    coverSlot: @Composable (coverKey: String?, modifier: Modifier) -> Unit = { key, slot ->
        MiniCoverSlot(key, slot, uiState.toMiniPlayerBarUiState().aura)
    },
) {
    MiniPlayerBar(uiState, onTogglePlayPause, onExpand, null, null, modifier, coverSlot)
}

@Composable
fun MiniPlayerBar(
    uiState: PlayerUiState,
    onTogglePlayPause: () -> Unit,
    onExpand: () -> Unit,
    onNext: (() -> Unit)?,
    onOpenQueue: (() -> Unit)?,
    modifier: Modifier = Modifier,
    coverSlot: (@Composable (String?, Modifier) -> Unit)? = null,
) {
    val mini = uiState.toMiniPlayerBarUiState()
    if (!mini.visible) return

    val colors = LocalElymsColors.current
    val type = LocalElymsTypography.current
    val astral = LocalAstralPalette.current
    val themeConfig = LocalThemeConfig.current
    val reducedMotion = isReducedMotionEnabled()
    val fxPresentation = resolveAstralFxPresentation(themeConfig, reducedMotion)
    var expandRippleToken by remember { mutableIntStateOf(0) }
    var lastTapOrigin by remember { mutableStateOf(Offset.Unspecified) }
    val fade = tween<Color>(
        durationMillis = resolveStageDuration(FolioAura.CrossfadeMs, reducedMotion),
        easing = if (reducedMotion) LinearEasing else ElymsMotion.standardFluid,
    )
    val progressColor by animateColorAsState(mini.aura.auraAccent, fade, label = "进度首色")
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (pressed) 0.985f else 1f,
        animationSpec = tween(resolveStageDuration(ElymsMotion.T1, reducedMotion), easing = ElymsMotion.standardFluid),
        label = "迷你条按下",
    )
    FolioSurface(
        modifier.padding(horizontal = 14.dp).fillMaxWidth().height(ElymsInsets.miniBar)
            .then(if (scale != 1f) Modifier.graphicsLayer { scaleX = scale; scaleY = scale } else Modifier),
        radius = ElymsRadius.miniBar,
        floating = true,
    ) {
        Row(
            Modifier.fillMaxSize().edgeGlow(mini.aura)
                .then(
                    if (astral != null && !reducedMotion) {
                        Modifier.pointerInput(Unit) {
                            awaitPointerEventScope {
                                while (true) {
                                    val event = awaitPointerEvent(PointerEventPass.Initial)
                                    val down = event.changes.firstOrNull { it.pressed }
                                    if (down != null) lastTapOrigin = down.position
                                }
                            }
                        }
                    } else {
                        Modifier
                    },
                )
                .clickable(
                    interaction,
                    indication = null,
                    onClickLabel = "展开播放页",
                    onClick = {
                        if (astral != null && !reducedMotion) expandRippleToken += 1
                        onExpand()
                    },
                )
                .padding(horizontal = 9.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            val slot = Modifier.size(ElymsSpacing.miniCover).stageSharedCover(mini.trackId, mini.entryId, mini.coverKey)
            if (coverSlot != null) coverSlot(mini.coverKey, slot)
            else MiniCoverSlot(mini.coverKey, slot, mini.aura)
            Spacer(Modifier.width(11.dp))
            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Rhythm(mini.animateRhythm)
                    Text(mini.title, Modifier.weight(1f, fill = false), style = type.rowTitle,
                        maxLines = 1, overflow = TextOverflow.Ellipsis)
                    mini.previewBadgeLabel?.let { label ->
                        val shape = RoundedCornerShape(ElymsRadius.micro)
                        Text(label, Modifier.background(colors.accentEmberSoft, shape)
                            .border(0.75.dp, colors.accentEmber.copy(alpha = 0.28f), shape)
                            .padding(horizontal = 5.dp), style = type.qualityBadge,
                            color = colors.accentEmber, maxLines = 1)
                    }
                }
                Text(mini.artist, style = type.metaCaption, color = colors.inkSecondary,
                    maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            Spacer(Modifier.width(4.dp))
            val playLabel = when {
                mini.isBusy -> "加载中，点击暂停"
                mini.isPlaying -> "暂停"
                uiState.controls.canRetry -> "重试"
                else -> "播放"
            }
            InkPlayOrb(
                size = 36.dp,
                touchSize = 40.dp,
                isPlaying = mini.isPlaying,
                isBusy = mini.isBusy,
                enabled = mini.canTogglePlayPause,
                label = playLabel,
                onClick = onTogglePlayPause,
                reducedMotion = reducedMotion,
            )
            if (onNext != null) MiniButton("下一首", uiState.controls.canSkipNext, onNext) {
                FolioIcon(Glyph.Next, ElymsIcons.transport)
            }
            if (onOpenQueue != null) MiniButton("播放队列", true, onOpenQueue) {
                FolioIcon(Glyph.Queue, ElymsIcons.control)
            }
        }
        if (astral != null) {
            MiniBarExpandRippleOverlay(
                triggerToken = expandRippleToken,
                tapOrigin = lastTapOrigin,
                modifier = Modifier.matchParentSize(),
            )
        }
        val track = Modifier.align(Alignment.BottomCenter).padding(horizontal = 16.dp)
            .fillMaxWidth().height(2.dp).clip(CircleShape)
        when (val progress = mini.progress) {
            is MiniPlayerProgress.Determinate -> Canvas(track) {
                drawRect(colors.hairline)
                val fillW = size.width * progress.fraction
                if (fillW > 0f) {
                    if (astral != null) {
                        if (fxPresentation.useRibbonGradient) {
                            drawRect(
                                Color(0x806CE3D8),
                                size = size.copy(width = fillW),
                            )
                            drawRect(
                                astral.ribbon.toHorizontalBrush(0f, fillW),
                                size = size.copy(width = fillW),
                            )
                        } else {
                            drawRect(astral.accentMain, size = size.copy(width = fillW))
                        }
                    } else {
                        drawRect(Brush.horizontalGradient(listOf(progressColor, colors.accentEmber)),
                            size = size.copy(width = fillW))
                    }
                }
            }
            MiniPlayerProgress.Indeterminate -> LinearProgressIndicator(
                modifier = track,
                color = if (astral != null) astral.accentMain else colors.accentEmber,
                trackColor = colors.hairline,
            )
        }
    }
}

@Composable
private fun MiniButton(
    label: String,
    enabled: Boolean,
    onClick: () -> Unit,
    content: @Composable () -> Unit,
) {
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val reducedMotion = isReducedMotionEnabled()
    val scale by animateFloatAsState(
        targetValue = if (pressed && enabled) 0.94f else 1f,
        animationSpec = tween(resolveStageDuration(ElymsMotion.T1, reducedMotion), easing = ElymsMotion.standardFluid),
        label = "播控按下",
    )
    Box(Modifier.size(40.dp).folioEnabled(enabled).graphicsLayer {
            scaleX = scale
            scaleY = scale
        }.clip(CircleShape).semantics { contentDescription = label }
        .clickable(interaction, indication = null, enabled = enabled, role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.Center) {
        content()
    }
}

@Composable
internal fun Rhythm(playing: Boolean) {
    if (LocalAstralPalette.current != null) {
        AstralGemRhythm(playing = playing)
        return
    }
    val color = LocalElymsColors.current.accentEmber
    val scale = rememberCoroutineScope().coroutineContext[MotionDurationScale]
    val phase = if (playing && scale?.scaleFactor != 0f) {
        rememberInfiniteTransition(label = "播放律动").animateFloat(
            0f, 920f, infiniteRepeatable(tween(920, easing = LinearEasing)), label = "三柱相位")
    } else null
    Canvas(Modifier.size(10.dp, 11.dp)) {
        val tip = 1.dp.toPx()
        repeat(3) { index ->
            val delay = when (index) {
                0 -> 0f
                1 -> 220f
                else -> 460f
            }
            val wave = phase?.let { (1f - cos((it.value - delay) * 2f * Math.PI.toFloat() / 920f)) / 2f } ?: 0f
            val x = tip + index * 4.dp.toPx()
            drawLine(color, Offset(x, size.height - tip), Offset(x, size.height - (2f + 8f * wave) * tip),
                strokeWidth = 2 * tip, cap = ElymsIcons.cap)
        }
    }
}

@Composable
internal fun MiniCoverSlot(
    key: String?,
    modifier: Modifier,
    aura: FilmAura,
    radius: androidx.compose.ui.unit.Dp = ElymsRadius.miniCover,
) {
    CoverSlot(key, modifier, cornerRadius = radius) {
        FilmCoverArtwork(aura = aura)
    }
}

@Composable
internal fun Modifier.edgeGlow(aura: FilmAura, active: Boolean = true): Modifier {
    val reduced = isReducedMotionEnabled()
    val glow by animateColorAsState(
        targetValue = aura.auraLight.copy(alpha = if (active) FolioAura.MiniBarAlpha else 0f),
        animationSpec = tween(
            durationMillis = resolveStageDuration(FolioAura.CrossfadeMs, reduced),
            easing = if (reduced) LinearEasing else ElymsMotion.standardFluid,
        ),
        label = "边晕",
    )
    return drawBehind {
        if (glow.alpha > 0f) drawRect(Brush.radialGradient(
            listOf(glow, glow.copy(alpha = 0f)), center = Offset(48.dp.toPx(), center.y), radius = 116.dp.toPx()))
    }
}
