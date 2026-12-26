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
import my.elyms.music.domain.ThemeConfig
import my.elyms.music.domain.ThemeConfigPort
import my.elyms.music.domain.ThemeId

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

    private fun update(change: ThemeConfig.() -> ThemeConfig) {
        scope.launch {
            changes.withLock {
                val previous = state.value.config
                val next = previous.change()
                mutableState.value = if (withContext(io) { port.write(next) }) {
                    ThemeUiState(next)
                } else {
                    ThemeUiState(previous, saveFailed = true)
                }
            }
        }
    }
}
