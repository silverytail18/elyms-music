package my.elyms.music.ui.shell

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.*
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import my.elyms.music.ui.theme.*
import my.elyms.music.ui.theme.astral.Chibi04EmptyMedallion

internal fun Modifier.folioEnabled(enabled: Boolean): Modifier {
    if (enabled) return this
    val paint = Paint().apply {
        colorFilter = ColorFilter.colorMatrix(ColorMatrix().apply { setToSaturation(0.4f) })
        alpha = 0.38f
    }
    return drawWithContent {
        drawContext.canvas.saveLayer(Rect(Offset.Zero, size), paint)
        drawContent()
        drawContext.canvas.restore()
    }
}

@Composable
internal fun Modifier.folioClick(
    enabled: Boolean = true,
    scale: Float = 1f,
    danger: Boolean = false,
    surface: Color? = null,
    onClick: () -> Unit,
): Modifier {
    val colors = LocalElymsColors.current
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val amount by animateFloatAsState(if (pressed && enabled) 1f else 0f,
        tween(ElymsMotion.T1, easing = ElymsMotion.standardFluid), label = "按下")
    val tint = if (danger) colors.dangerPressed else colors.surfacePressed
    return graphicsLayer {
        scaleX = 1f - (1f - scale) * amount
        scaleY = scaleX
        if (scale == 1f) alpha = 1f - 0.08f * amount
    }.drawBehind {
        if (surface != null) drawRoundRect(surface, cornerRadius = CornerRadius(size.height / 2))
        if (amount > 0f) drawRoundRect(tint.copy(alpha = tint.alpha * amount),
            cornerRadius = CornerRadius(if (surface == null) 0f else size.height / 2))
    }.clickable(interaction, indication = null, enabled = enabled, role = Role.Button, onClick = onClick)
}

@Composable
internal fun FolioAction(
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    selected: Boolean = false,
    danger: Boolean = false,
) {
    val colors = LocalElymsColors.current
    val surface = when {
        selected -> colors.accentInk
        danger -> Color.Transparent
        else -> colors.surfaceRecessed
    }
    val ink = when {
        selected -> colors.inkInverse
        danger -> colors.accentDanger
        else -> colors.inkPrimary
    }
    Box(modifier.folioEnabled(enabled).clip(CircleShape)
        .then(if (danger) Modifier.border(1.dp, colors.dangerOutline, CircleShape) else Modifier)
        .folioClick(enabled, 0.965f, danger, surface, onClick)
        .heightIn(min = 34.dp).padding(horizontal = 14.dp), contentAlignment = Alignment.Center) {
        Text(label, style = LocalElymsTypography.current.metaCaption, color = ink, maxLines = 1)
    }
}

@Composable
internal fun FolioEmpty(
    icon: Glyph,
    title: String,
    description: String,
    modifier: Modifier = Modifier,
    action: String? = null,
    onAction: (() -> Unit)? = null,
    bottom: Dp = 0.dp,
) {
    val colors = LocalElymsColors.current
    val type = LocalElymsTypography.current
    val astral = LocalAstralPalette.current
    Column(modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(top = 12.dp, bottom = bottom + 12.dp),
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
        if (astral != null) {
            Chibi04EmptyMedallion()
        } else {
            Box(Modifier.size(48.dp).background(colors.surfaceRecessed, CircleShape),
                contentAlignment = Alignment.Center) {
                FolioIcon(icon, ElymsIcons.transport, colors.inkSecondary)
            }
        }
        Spacer(Modifier.height(12.dp))
        Text(title, style = type.sectionTitle.copy(fontSize = 15.5.sp), textAlign = TextAlign.Center)
        Spacer(Modifier.height(ElymsSpacing.descriptionGap))
        Text(description, Modifier.widthIn(max = 240.dp), style = type.bodySmall.copy(lineHeight = 20.sp),
            color = colors.inkSecondary, textAlign = TextAlign.Center)
        if (action != null && onAction != null) {
            Spacer(Modifier.height(16.dp))
            FolioAction(action, onAction)
        }
    }
}

@Composable
internal fun Modifier.barLine(): Modifier {
    val color = LocalElymsColors.current.hairlineBar
    return drawBehind {
        val line = ElymsSpacing.hairline.toPx()
        val y = size.height - line / 2
        drawLine(color, Offset(0f, y), Offset(size.width, y), line)
    }
}

@Composable
internal fun SecondaryHeader(
    title: String,
    onBack: (() -> Unit)?,
    subtitle: String? = null,
    action: @Composable () -> Unit = {},
) {
    val type = LocalElymsTypography.current
    Row(Modifier.fillMaxWidth().padding(horizontal = ElymsSpacing.barInset).barLine().padding(vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Row(Modifier.width(68.dp).height(36.dp)
            .then(if (onBack != null) Modifier.folioClick(onClick = onBack) else Modifier),
            verticalAlignment = Alignment.CenterVertically) {
            if (onBack != null) {
                FolioIcon(Glyph.Back)
                Text("我的", style = type.rowTitle)
            }
        }
        Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
            Text(title, style = type.subTopTitle, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (subtitle != null) Text(subtitle, style = type.metaCaption, color = LocalElymsColors.current.inkSecondary)
        }
        Box(Modifier.width(68.dp), contentAlignment = Alignment.CenterEnd) { action() }
    }
}

@Composable
internal fun BoxScope.BottomFog(height: Dp = ElymsInsets.secondaryFog) {
    val color = LocalElymsColors.current.canvas
    Box(Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(height)
        .background(Brush.verticalGradient(listOf(color.copy(alpha = 0f), color))))
}

@Composable
internal fun InlineNotice(
    message: String,
    onDismiss: () -> Unit,
    error: Boolean = false,
    success: Boolean = false,
) {
    val colors = LocalElymsColors.current
    val type = LocalElymsTypography.current
    val ink = when {
        error -> colors.accentDanger
        success -> colors.accentSage
        else -> colors.inkSecondary
    }
    Row(Modifier.padding(top = 8.dp).fillMaxWidth()
        .background(ink.copy(alpha = 0.08f), RoundedCornerShape(ElymsRadius.thumb))
        .padding(horizontal = 12.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(message, Modifier.weight(1f), color = ink, style = type.bodySmall)
        Text("知道了", Modifier.folioClick(onClick = onDismiss).padding(8.dp), color = ink, style = type.metaCaption)
    }
}
