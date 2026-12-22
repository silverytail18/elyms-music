package my.elyms.music.ui.player

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import java.util.UUID
import my.elyms.music.ui.player.motion.playerSharedCoverElement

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
    val title: String = "",
    val artist: String = "",
    val coverKey: String? = null,
    val isPreview: Boolean = false,
    val previewBadgeLabel: String? = null,
    val isPlaying: Boolean = false,
    val isBusy: Boolean = false,
    val canTogglePlayPause: Boolean = false,
    val progress: MiniPlayerProgress = MiniPlayerProgress.Indeterminate,
)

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
        title = track.title,
        artist = track.artist,
        coverKey = track.coverKey,
        isPreview = previewActive,
        previewBadgeLabel = previewLabel,
        isPlaying = controls.isPlaying,
        isBusy = controls.isBusy,
        canTogglePlayPause = controls.canTogglePlayPause,
        progress = barProgress,
    )
}

/**
 * Bottom mini player bar sharing [PlayerUiState] from [PlayerUiController].
 * Renders nothing when no current queue entry is active.
 */
@Composable
fun MiniPlayerBar(
    uiState: PlayerUiState,
    onTogglePlayPause: () -> Unit,
    onExpand: () -> Unit,
    modifier: Modifier = Modifier,
    coverSlot: @Composable (coverKey: String?, modifier: Modifier) -> Unit = { coverKey, slotModifier ->
        MiniCoverSlot(coverKey = coverKey, modifier = slotModifier)
    },
) {
    val miniState = uiState.toMiniPlayerBarUiState()
    if (!miniState.visible) return

    Surface(
        modifier = modifier
            .fillMaxWidth()
            .clickable(onClick = onExpand),
        color = MaterialTheme.colorScheme.surfaceContainer,
        tonalElevation = 3.dp,
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                coverSlot(
                    miniState.coverKey,
                    Modifier
                        .size(44.dp)
                        .playerSharedCoverElement(miniState.coverKey),
                )

                Spacer(modifier = Modifier.width(12.dp))

                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.Center,
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Text(
                            text = miniState.title,
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.Medium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f, fill = false),
                        )
                        miniState.previewBadgeLabel?.let { label ->
                            MiniPreviewBadge(text = label)
                        }
                    }

                    Spacer(modifier = Modifier.height(2.dp))

                    Text(
                        text = miniState.artist,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }

                Spacer(modifier = Modifier.width(8.dp))

                FilledTonalButton(
                    onClick = onTogglePlayPause,
                    enabled = miniState.canTogglePlayPause,
                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 0.dp),
                    modifier = Modifier
                        .height(36.dp)
                        .semantics {
                            contentDescription = when {
                                miniState.isBusy -> "加载中，点击暂停"
                                miniState.isPlaying -> "暂停"
                                else -> "播放"
                            }
                        },
                ) {
                    if (miniState.isBusy) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(16.dp),
                            strokeWidth = 2.dp,
                            color = MaterialTheme.colorScheme.onSecondaryContainer,
                        )
                    } else {
                        Text(
                            text = if (miniState.isPlaying) "暂停" else "播放",
                            style = MaterialTheme.typography.labelLarge,
                        )
                    }
                }
            }

            when (val barProgress = miniState.progress) {
                is MiniPlayerProgress.Determinate -> {
                    LinearProgressIndicator(
                        progress = { barProgress.fraction },
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(2.dp),
                    )
                }

                MiniPlayerProgress.Indeterminate -> {
                    LinearProgressIndicator(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(2.dp),
                    )
                }
            }
        }
    }
}

@Composable
private fun MiniCoverSlot(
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
            iconSize = 22.dp,
        )
    }
}

@Composable
private fun MiniPreviewBadge(
    text: String,
) {
    Surface(
        shape = RoundedCornerShape(999.dp),
        color = MaterialTheme.colorScheme.tertiaryContainer,
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.labelSmall,
            fontWeight = FontWeight.Medium,
            color = MaterialTheme.colorScheme.onTertiaryContainer,
            modifier = Modifier.padding(horizontal = 6.dp, vertical = 1.dp),
        )
    }
}
