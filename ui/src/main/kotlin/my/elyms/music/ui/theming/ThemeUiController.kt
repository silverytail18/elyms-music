package my.elyms.music.ui.theming

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import my.elyms.music.domain.AstralVariant
import my.elyms.music.domain.AuraIntensity
import my.elyms.music.domain.BackgroundStore
import my.elyms.music.domain.BgConfig
import my.elyms.music.domain.BgMode
import my.elyms.music.domain.ThemeConfig
import my.elyms.music.domain.ThemeConfigPort
import my.elyms.music.domain.ThemeId

/** 背景设置页作用域（§7.2 两层覆盖模型：全局底图 / 单主题独立覆盖）。 */
enum class BackgroundEditScope {
    GLOBAL,
    THEME_OVERRIDE,
}

val ThemeId.displayName: String
    get() = when (this) {
        ThemeId.ASTRAL -> "空想故知 · 溯星澜"
        ThemeId.FOLIO -> "柔光留声册"
    }

/** 只有可启用的包才有持久化 ID。未来主题不占用配置域。 */
sealed interface ThemePack {
    data class Available(val theme: ThemeId) : ThemePack
    data object Future : ThemePack
}

val themePacks = listOf(
    ThemePack.Available(ThemeId.ASTRAL),
    ThemePack.Available(ThemeId.FOLIO),
    ThemePack.Future,
)

enum class AstralEffect(val label: String) {
    SCENE("多层背景场景"),
    RIBBON("光带进度与歌词微流"),
    DUST("星尘微粒"),
    PETAL("粉紫花瓣"),
}

data class ThemeUiState(
    val config: ThemeConfig = ThemeConfig(),
    val saveFailed: Boolean = false,
) {
    val currentTheme get() = config.currentThemeId

    fun enabled(effect: AstralEffect) = with(config.astral.fx) {
        when (effect) {
            AstralEffect.SCENE -> scene
            AstralEffect.RIBBON -> ribbon
            AstralEffect.DUST -> dust
            AstralEffect.PETAL -> petal
        }
    }
}

/** 应用级主线程作用域。页面返回不会取消已经提交的选择。 */
class ThemeUiController(
    private val port: ThemeConfigPort,
    private val scope: CoroutineScope,
    private val io: CoroutineDispatcher = Dispatchers.IO,
) {
    private val changes = Mutex()
    private val mutableState = MutableStateFlow(ThemeUiState())
    val state = mutableState.asStateFlow()

    init {
        scope.launch {
            changes.withLock {
                mutableState.value = ThemeUiState(withContext(io) { port.read() })
            }
        }
    }

    fun activate(theme: ThemeId) = update { copy(currentThemeId = theme) }

    fun setVariant(variant: AstralVariant) = update { copy(astral = astral.copy(variant = variant)) }

    fun setEffect(effect: AstralEffect, enabled: Boolean) = update {
        val fx = with(astral.fx) {
            when (effect) {
                AstralEffect.SCENE -> copy(scene = enabled)
                AstralEffect.RIBBON -> copy(ribbon = enabled)
                AstralEffect.DUST -> copy(dust = enabled)
                AstralEffect.PETAL -> copy(petal = enabled)
            }
        }
        copy(astral = astral.copy(fx = fx))
    }

    fun setChibiMotion(enabled: Boolean) = update { copy(astral = astral.copy(chibiMotion = enabled)) }

    fun setAuraIntensity(intensity: AuraIntensity) = update {
        copy(folio = folio.copy(auraIntensity = intensity))
    }

    /** 规格 §7.1/§7.2 单一数据源更新：写入全局底图配置，不覆写任何单主题独立覆盖。 */
    fun setGlobalBackground(
        bg: BgConfig,
        onCommitted: ((BackgroundStore) -> Unit)? = null,
    ) = update(
        change = { copy(backgroundStore = backgroundStore.copy(global = bg)) },
        onCommitted = onCommitted?.let { cb -> { committed -> cb(committed.backgroundStore) } },
    )

    /** 规格 §7.1/§7.2 单一数据源更新：写入单主题覆盖（null 移除覆盖，显式 BgMode.THEME 屏蔽全局图）。 */
    fun setThemeBackgroundOverride(
        themeId: ThemeId,
        bg: BgConfig?,
        onCommitted: ((BackgroundStore) -> Unit)? = null,
    ) = update(
        change = {
            val nextOverrides = backgroundStore.overrides.toMutableMap().apply {
                if (bg == null) remove(themeId.id) else put(themeId.id, bg)
            }
            copy(backgroundStore = backgroundStore.copy(overrides = nextOverrides))
        },
        onCommitted = onCommitted?.let { cb -> { committed -> cb(committed.backgroundStore) } },
    )

    /**
     * 规格 §7.3 第 8 步一键恢复默认：
     * - 全局作用域：将全局底图退回 `BgMode.THEME`（保留其他主题的独立覆盖记录）；
     * - 单主题作用域：若全局仍为自定义，则写入显式 `BgMode.THEME` 屏蔽全局图以立即退回当前主题默认，
     *   否则移除该主题覆盖键，且绝不覆写全局底图或其他主题的独立覆盖记录。
     */
    fun restoreBackgroundDefault(
        scope: BackgroundEditScope,
        targetTheme: ThemeId,
        onCommitted: ((BackgroundStore) -> Unit)? = null,
    ) = update(
        change = {
            val nextStore = when (scope) {
                BackgroundEditScope.GLOBAL -> backgroundStore.copy(global = BgConfig(mode = BgMode.THEME))
                BackgroundEditScope.THEME_OVERRIDE -> {
                    val nextOverrides = backgroundStore.overrides.toMutableMap()
                    if (backgroundStore.global.mode == BgMode.CUSTOM) {
                        nextOverrides[targetTheme.id] = BgConfig(mode = BgMode.THEME)
                    } else {
                        nextOverrides.remove(targetTheme.id)
                    }
                    backgroundStore.copy(overrides = nextOverrides)
                }
            }
            copy(backgroundStore = nextStore)
        },
        onCommitted = onCommitted?.let { cb -> { committed -> cb(committed.backgroundStore) } },
    )

    private fun update(
        change: ThemeConfig.() -> ThemeConfig,
        onCommitted: ((ThemeConfig) -> Unit)? = null,
    ) {
        scope.launch {
            changes.withLock {
                val previous = state.value.config
                val next = previous.change()
                if (withContext(io) { port.write(next) }) {
                    mutableState.value = ThemeUiState(next)
                    onCommitted?.invoke(next)
                } else {
                    mutableState.value = ThemeUiState(previous, saveFailed = true)
                }
            }
        }
    }
}
