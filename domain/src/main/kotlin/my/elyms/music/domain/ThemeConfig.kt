package my.elyms.music.domain

enum class ThemeId(val id: String) {
    FOLIO("lumiere_folio"),
    ASTRAL("elyms_astral"),
}

enum class AstralVariant { NOCTURNE, DAWN }
enum class AuraIntensity { WEAK, STANDARD, STRONG }
enum class BgMode { THEME, CUSTOM }

data class AstralFx(
    val scene: Boolean = true,
    val ribbon: Boolean = true,
    val dust: Boolean = true,
    val petal: Boolean = true,
)

data class AstralConfig(
    val variant: AstralVariant = AstralVariant.NOCTURNE,
    val fx: AstralFx = AstralFx(),
    val chibiMotion: Boolean = true,
)

data class FolioConfig(val auraIntensity: AuraIntensity = AuraIntensity.STANDARD)

data class LumMetrics(val lumMean: Float, val lumTop: Float, val lumBot: Float, val floorDim: Float)

data class BgConfig(
    val mode: BgMode = BgMode.THEME,
    val fileName: String? = null,
    val scale: Float = 1f,
    val posX: Float = 0f,
    val posY: Float = 0f,
    val manualDim: Float = 0f,
    val blurDp: Float = 0f,
    val lumMetrics: LumMetrics? = null,
)

data class BackgroundStore(
    val global: BgConfig = BgConfig(),
    val overrides: Map<String, BgConfig?> = emptyMap(),
)

data class ThemeConfig(
    val currentThemeId: ThemeId = ThemeId.FOLIO,
    val astral: AstralConfig = AstralConfig(),
    val folio: FolioConfig = FolioConfig(),
    val backgroundStore: BackgroundStore = BackgroundStore(),
)

/** 全机外观配置。阻塞读写由调用方调度到 IO 线程。 */
interface ThemeConfigPort {
    fun read(): ThemeConfig
    fun write(config: ThemeConfig): Boolean
}
