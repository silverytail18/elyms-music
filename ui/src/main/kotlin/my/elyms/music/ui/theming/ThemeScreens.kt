package my.elyms.music.ui.theming

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import my.elyms.music.domain.AstralVariant
import my.elyms.music.domain.AuraIntensity
import my.elyms.music.domain.BgMode
import my.elyms.music.domain.ThemeId
import my.elyms.music.ui.theme.*
import my.elyms.music.ui.theme.astral.AstralRiverImageCropped
import my.elyms.music.ui.theme.astral.AstralSceneFraming
import my.elyms.music.ui.theme.astral.resolveEffectiveBgConfig

/** 设置页仅在宿主提供导航时展示入口。 */
val LocalOpenThemeManager = staticCompositionLocalOf<(() -> Unit)?> { null }

@Composable
internal fun ThemeSettingsRow(onOpen: () -> Unit) {
    val colors = LocalElymsColors.current
    val type = LocalElymsTypography.current
    PaperCard(onClick = onOpen) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("主题管理", style = type.rowTitle)
            Spacer(Modifier.width(ElymsSpacing.rowImageGap))
            Text(
                LocalThemeConfig.current.currentThemeId.displayName,
                modifier = Modifier.weight(1f),
                textAlign = TextAlign.End,
                style = type.metaCaption, color = colors.inkSecondary,
                maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
fun ThemeManagerScreen(
    controller: ThemeUiController,
    onBack: () -> Unit,
    onConfigure: (ThemeId) -> Unit,
    onBackground: () -> Unit,
) {
    val state by controller.state.collectAsState()
    ThemePage("主题管理", onBack, state.saveFailed) {
        BackgroundSection(state.currentTheme, onBackground, showPreview = true)
        Section("主题列表") {
            for (pack in themePacks) {
                when (pack) {
                    is ThemePack.Available -> ThemeCard(
                        pack.theme, pack.theme == state.currentTheme,
                        onActivate = { controller.activate(pack.theme) },
                        onConfigure = { onConfigure(pack.theme) },
                    )
                    ThemePack.Future -> PaperCard {
                        Text("未来主题", style = LocalElymsTypography.current.rowTitle)
                        Caption("暂不可用")
                    }
                }
            }
        }
    }
}

@Composable
private fun ThemeCard(theme: ThemeId, active: Boolean, onActivate: () -> Unit, onConfigure: () -> Unit) {
    val colors = LocalElymsColors.current
    val type = LocalElymsTypography.current
    Surface(shape = RoundedCornerShape(ElymsRadius.card), color = colors.surfaceElevated) {
        Column {
            Box(Modifier.fillMaxWidth().height(108.dp)) {
                Preview(theme, Modifier.matchParentSize(), thumbnail = false)
                Column(Modifier.align(Alignment.BottomStart).padding(horizontal = 16.dp, vertical = 14.dp)) {
                    if (theme == ThemeId.ASTRAL) {
                        Text(theme.displayName, style = type.subTopTitle, color = Color(0xFFF3F2FC))
                        Text(
                            "光河源头 · 双变体角色主题",
                            style = type.bodySmall,
                            color = Color(0xCCF3F2FC),
                        )
                    } else {
                        Text(theme.displayName, style = type.subTopTitle, color = Color(0xFF191715))
                        Text("宣白纸基 · 胶片光晕", style = type.bodySmall, color = Color(0xFF625C55))
                    }
                }
            }
            Row(
                Modifier.fillMaxWidth().padding(horizontal = ElymsSpacing.cardHorizontal, vertical = ElymsSpacing.groupLabelGap),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (active) {
                    Text(
                        "当前启用",
                        Modifier.background(colors.accentSageSoft, RoundedCornerShape(ElymsRadius.pill))
                            .padding(horizontal = ElymsSpacing.controlGap, vertical = ElymsSpacing.baseline),
                        color = colors.accentSage, style = type.metaCaption,
                    )
                } else {
                    Button(onClick = onActivate) { Text("启用") }
                }
                TextButton(onClick = onConfigure) { Text("配置 →") }
            }
        }
    }
}

@Composable
private fun Preview(theme: ThemeId, modifier: Modifier, thumbnail: Boolean = true) {
    if (theme == ThemeId.ASTRAL) {
        if (thumbnail) {
            // §5.3 主题管理当前背景缩略 48×64dp，center top 取顶约 60%
            Box(modifier.background(Color(0xFF100E24))) {
                AstralRiverImageCropped(
                    spec = AstralSceneFraming.ThemeManagerBgThumb,
                    variant = AstralVariant.NOCTURNE,
                    modifier = Modifier.matchParentSize(),
                )
            }
        } else {
            // §5.3 主题管理主题卡横图，right 42%，最下缘 ≤ 横图 y=351px
            Box(modifier.background(Color(0xFF0E0B22))) {
                AstralRiverImageCropped(
                    spec = AstralSceneFraming.ThemeManagerCard,
                    variant = AstralVariant.NOCTURNE,
                    modifier = Modifier.matchParentSize(),
                )
                Box(
                    Modifier
                        .matchParentSize()
                        .background(
                            Brush.horizontalGradient(
                                0.00f to Color(0xCC0B091A),
                                0.56f to Color(0x520B091A),
                                1.00f to Color(0x140B091A),
                            ),
                        ),
                )
            }
        }
    } else {
        val aura = FilmAura.TokyoMidnight
        val glow = Brush.radialGradient(
            0f to aura.auraWarm.copy(alpha = 0.45f),
            0.62f to aura.auraDeep.copy(alpha = 0.16f),
            0.74f to Color.Transparent,
        )
        Box(
            modifier.background(Brush.linearGradient(listOf(Color(0xFFFCFBF8), Color(0xFFF4F1EA), Color(0xFFEAE5DB)))),
        ) {
            if (thumbnail) {
                Spacer(Modifier.matchParentSize().background(glow))
            } else {
                Spacer(Modifier.align(Alignment.TopEnd).padding(top = 12.dp, end = 16.dp).size(52.dp).background(glow))
            }
        }
    }
}

@Composable
fun AstralConfigScreen(controller: ThemeUiController, onBack: () -> Unit, onBackground: () -> Unit) {
    val state by controller.state.collectAsState()
    val config = state.config.astral
    ThemePage("空想故知 · 配置", onBack, state.saveFailed) {
        Section("深浅变体") {
            Segments(
                listOf(AstralVariant.NOCTURNE to "星澜夜", AstralVariant.DAWN to "银霜晨"),
                config.variant, controller::setVariant,
            )
        }
        Section("特效") {
            PaperCard {
                AstralEffect.entries.forEachIndexed { index, effect ->
                    if (index > 0) Hairline()
                    ToggleRow(effect.label, state.enabled(effect)) { controller.setEffect(effect, it) }
                }
            }
        }
        PaperCard {
            ToggleRow("Q 版动态", config.chibiMotion, controller::setChibiMotion)
            Caption(chibiMotionNotice())
        }
        BackgroundSection(ThemeId.ASTRAL, onBackground)
    }
}

@Composable
fun FolioConfigScreen(controller: ThemeUiController, onBack: () -> Unit, onBackground: () -> Unit) {
    val state by controller.state.collectAsState()
    ThemePage("柔光留声册 · 配置", onBack, state.saveFailed) {
        Section("胶片氛围光晕强度") {
            Segments(
                listOf(AuraIntensity.WEAK to "弱", AuraIntensity.STANDARD to "标准", AuraIntensity.STRONG to "强"),
                state.config.folio.auraIntensity, controller::setAuraIntensity,
            )
        }
        BackgroundSection(ThemeId.FOLIO, onBackground)
    }
}

@Composable
private fun BackgroundSection(theme: ThemeId, onOpen: () -> Unit, showPreview: Boolean = false) {
    val effectiveBg = resolveEffectiveBgConfig(LocalThemeConfig.current, theme)
    val summary = when {
        effectiveBg.mode == BgMode.CUSTOM -> "自定义背景已生效"
        theme == ThemeId.FOLIO -> "跟随主题 · 柔光留声册"
        else -> "跟随主题 · 光河源头"
    }
    Section("背景") {
        PaperCard(onClick = onOpen) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (showPreview) {
                    Preview(theme, Modifier.size(48.dp, 64.dp).clip(RoundedCornerShape(ElymsRadius.thumb)))
                    Spacer(Modifier.width(ElymsSpacing.rowImageGap))
                }
                Column(Modifier.weight(1f)) {
                    Text("主题背景", style = LocalElymsTypography.current.rowTitle)
                    Caption(summary)
                }
                Text("背景设置 →", style = LocalElymsTypography.current.metaCaption)
            }
        }
    }
}

@Composable
fun BackgroundSettingsPlaceholder(theme: ThemeId?, onBack: () -> Unit) {
    val activeTheme = theme ?: LocalThemeConfig.current.currentThemeId
    ThemePage("背景设置", onBack) {
        PaperCard {
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (activeTheme == ThemeId.ASTRAL) {
                    // §5.3 背景设置默认预览 46×62dp，center top 取顶约 60.65%
                    Box(
                        Modifier
                            .size(46.dp, 62.dp)
                            .clip(RoundedCornerShape(ElymsRadius.thumb))
                            .background(Color(0xFF100E24)),
                    ) {
                        AstralRiverImageCropped(
                            spec = AstralSceneFraming.BgSettingsDefaultPreview,
                            variant = AstralVariant.NOCTURNE,
                            modifier = Modifier.matchParentSize(),
                        )
                    }
                    Spacer(Modifier.width(ElymsSpacing.rowImageGap))
                }
                Column(Modifier.weight(1f)) {
                    Text(theme?.displayName ?: "全局底图", style = LocalElymsTypography.current.rowTitle)
                    Caption(
                        if (activeTheme == ThemeId.ASTRAL) {
                            "当前跟随主题 · 定选剪影「光河源头」。自定义背景将在 U5 开放。"
                        } else {
                            "当前跟随主题。自定义背景将在 U5 开放。"
                        },
                    )
                }
            }
        }
    }
}

@Composable
private fun ThemePage(
    title: String,
    onBack: () -> Unit,
    saveFailed: Boolean = false,
    content: @Composable ColumnScope.() -> Unit,
) {
    val colors = LocalElymsColors.current
    val type = LocalElymsTypography.current
    Column(Modifier.fillMaxSize().background(colors.canvas).padding(horizontal = ElymsSpacing.page)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            TextButton(onClick = onBack) { Text("返回") }
            Text(title, style = type.subTopTitle)
        }
        HorizontalDivider(thickness = ElymsSpacing.hairline, color = colors.hairlineBar)
        if (saveFailed) Text("保存失败，已保留原设置，请重试", style = type.bodySmall, color = colors.accentDanger)
        Column(
            Modifier.fillMaxWidth().verticalScroll(rememberScrollState())
                .padding(top = ElymsSpacing.sectionTop, bottom = ElymsInsets.secondaryBottom),
            verticalArrangement = Arrangement.spacedBy(ElymsSpacing.groupGap),
            content = content,
        )
    }
}

@Composable
private fun Section(label: String, content: @Composable ColumnScope.() -> Unit) {
    Column {
        Text(label, color = LocalElymsColors.current.inkSecondary, style = LocalElymsTypography.current.eyebrow)
        Spacer(Modifier.height(ElymsSpacing.groupLabelGap))
        Column(verticalArrangement = Arrangement.spacedBy(ElymsSpacing.sectionContent), content = content)
    }
}

@Composable
private fun PaperCard(onClick: (() -> Unit)? = null, content: @Composable ColumnScope.() -> Unit) {
    Surface(color = LocalElymsColors.current.surfaceElevated, shape = RoundedCornerShape(ElymsRadius.card)) {
        Column(
            Modifier.fillMaxWidth().then(if (onClick == null) Modifier else Modifier.clickable(onClick = onClick))
                .padding(horizontal = ElymsSpacing.cardHorizontal, vertical = ElymsSpacing.cardVertical),
            verticalArrangement = Arrangement.spacedBy(ElymsSpacing.descriptionGap),
            content = content,
        )
    }
}

@Composable
private fun Caption(text: String) {
    Text(text, style = LocalElymsTypography.current.bodySmall, color = LocalElymsColors.current.inkSecondary)
}

@Composable
private fun Hairline() {
    HorizontalDivider(thickness = ElymsSpacing.hairline, color = LocalElymsColors.current.hairline)
}

@Composable
private fun ToggleRow(label: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 48.dp).toggleable(checked, role = Role.Switch, onValueChange = onChange),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(label, Modifier.weight(1f), style = LocalElymsTypography.current.rowTitle)
        Switch(checked = checked, onCheckedChange = null)
    }
}

@Composable
private fun <T> Segments(options: List<Pair<T, String>>, selection: T, onSelect: (T) -> Unit) {
    val colors = LocalElymsColors.current
    val motion = LocalElymsMotion.current
    val pill = RoundedCornerShape(ElymsRadius.pill)
    Row(
        Modifier.fillMaxWidth().selectableGroup().background(colors.surfaceRecessed, pill)
            .padding(ElymsSpacing.baseline),
    ) {
        for ((value, label) in options) {
            val active = value == selection
            val fill by animateColorAsState(
                if (active) colors.surfaceElevated else Color.Transparent,
                animationSpec = tween(ElymsMotion.T2, easing = motion.standardFluid),
                label = "分段选择",
            )
            Box(
                Modifier.weight(1f).clip(pill).background(fill)
                    .selectable(active, role = Role.RadioButton) { onSelect(value) }
                    .heightIn(min = 48.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(label, style = LocalElymsTypography.current.rowTitle,
                    color = if (active) colors.inkPrimary else colors.inkSecondary)
            }
        }
    }
}
