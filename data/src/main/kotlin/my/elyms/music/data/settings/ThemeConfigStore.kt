package my.elyms.music.data.settings

import java.io.File
import java.io.FileOutputStream
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import my.elyms.music.domain.AstralConfig
import my.elyms.music.domain.AstralFx
import my.elyms.music.domain.AstralVariant
import my.elyms.music.domain.AuraIntensity
import my.elyms.music.domain.BackgroundStore
import my.elyms.music.domain.BgConfig
import my.elyms.music.domain.BgMode
import my.elyms.music.domain.FolioConfig
import my.elyms.music.domain.LumMetrics
import my.elyms.music.domain.ThemeConfig
import my.elyms.music.domain.ThemeConfigPort
import my.elyms.music.domain.ThemeId

/** 全进程共享一个实例，写完同目录临时文件再整体替换。 */
class ThemeConfigStore(directory: File) : ThemeConfigPort {
    private val target = directory.resolve("theme.json")
    private val temp = directory.resolve("theme.json.tmp")
    private val json = Json {
        encodeDefaults = true
        ignoreUnknownKeys = true
    }

    @Synchronized
    override fun read(): ThemeConfig = try {
        json.decodeFromString<ThemeRecord>(target.readText()).config()
    } catch (_: Exception) {
        ThemeConfig()
    }

    @Synchronized
    override fun write(config: ThemeConfig): Boolean = try {
        Files.createDirectories(target.toPath().parent)
        FileOutputStream(temp).use {
            it.write(json.encodeToString(config.record()).toByteArray())
            it.fd.sync()
        }
        Files.move(temp.toPath(), target.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
        true
    } catch (_: Exception) {
        false
    } finally {
        try { Files.deleteIfExists(temp.toPath()) } catch (_: Exception) { /* 读取只看正式文件 */ }
    }
}

// JSON 名称只在持久层定义，领域快照无需依赖序列化插件。
@Serializable
private data class ThemeRecord(
    val currentThemeId: String = ThemeId.FOLIO.id,
    @SerialName("elyms_astral") val astral: AstralRecord = AstralRecord(),
    @SerialName("lumiere_folio") val folio: FolioRecord = FolioRecord(),
    @SerialName("background_store") val background: BackgroundRecord = BackgroundRecord(),
) {
    fun config() = ThemeConfig(
        currentThemeId = ThemeId.entries.first { it.id == currentThemeId },
        astral = AstralConfig(
            AstralVariant.valueOf(astral.variant.uppercase()),
            with(astral.fx) { AstralFx(scene, ribbon, dust, petal) },
            astral.chibiMotion,
        ),
        folio = FolioConfig(AuraIntensity.valueOf(folio.auraIntensity.uppercase())),
        backgroundStore = BackgroundStore(
            background.global.config(),
            background.overrides.mapValues { it.value?.config() },
        ),
    )
}

@Serializable
private data class AstralRecord(
    val variant: String = "nocturne",
    val fx: FxRecord = FxRecord(),
    val chibiMotion: Boolean = true,
)

@Serializable
private data class FxRecord(
    val scene: Boolean = true,
    val ribbon: Boolean = true,
    val dust: Boolean = true,
    val petal: Boolean = true,
)

@Serializable
private data class FolioRecord(val auraIntensity: String = "standard")

@Serializable
private data class BackgroundRecord(
    val global: BgRecord = BgRecord(),
    val overrides: Map<String, BgRecord?> = emptyMap(),
)

@Serializable
private data class BgRecord(
    val mode: String = "theme",
    val fileName: String? = null,
    val scale: Float = 1f,
    val posX: Float = 0f,
    val posY: Float = 0f,
    val manualDim: Float = 0f,
    val blurDp: Float = 0f,
    val lumMetrics: MetricsRecord? = null,
) {
    fun config() = BgConfig(
        BgMode.valueOf(mode.uppercase()), fileName, scale, posX, posY, manualDim, blurDp,
        lumMetrics?.run { LumMetrics(lumMean, lumTop, lumBot, floorDim) },
    )
}

@Serializable
private data class MetricsRecord(val lumMean: Float, val lumTop: Float, val lumBot: Float, val floorDim: Float)

private fun BgConfig.record() = BgRecord(
    mode.name.lowercase(), fileName, scale, posX, posY, manualDim, blurDp,
    lumMetrics?.run { MetricsRecord(lumMean, lumTop, lumBot, floorDim) },
)

private fun ThemeConfig.record() = ThemeRecord(
    currentThemeId.id,
    AstralRecord(
        astral.variant.name.lowercase(),
        with(astral.fx) { FxRecord(scene, ribbon, dust, petal) },
        astral.chibiMotion,
    ),
    FolioRecord(folio.auraIntensity.name.lowercase()),
    BackgroundRecord(
        backgroundStore.global.record(),
        backgroundStore.overrides.mapValues { it.value?.record() },
    ),
)
