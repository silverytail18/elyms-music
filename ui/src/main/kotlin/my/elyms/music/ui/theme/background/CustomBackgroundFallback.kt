package my.elyms.music.ui.theme.background

import my.elyms.music.domain.BgConfig
import my.elyms.music.domain.BgMode
import my.elyms.music.domain.ThemeConfig
import my.elyms.music.domain.ThemeId
import my.elyms.music.ui.theme.astral.resolveEffectiveBgConfig

/** 私有目录背景文件的运行期可用性状态。 */
enum class BackgroundFileStatus {
    AVAILABLE,
    MISSING,
    CORRUPT_OR_UNREADABLE,
}

/** 规格 §7.5 四类异常分支的事件类型（纯函数判定，全量 JVM 单测覆盖）。 */
sealed interface BackgroundFailureEvent {
    /** 分支 ①：用户取消相册选图。 */
    data object PickerCancelled : BackgroundFailureEvent

    /** 分支 ②：所选图片格式不支持 / 文件损坏 / OOM 解码失败。 */
    data class ImportDecodeFailed(val outOfMemory: Boolean = false) : BackgroundFailureEvent

    /** 分支 ③：已保存的私有文件被清理或损坏，在加载解码阶段被捕获。 */
    data class StoredFileDecodeError(val fileName: String) : BackgroundFailureEvent

    /** 分支 ④：切屏或冷启动校验时发现私有文件不存在。 */
    data class StoredFileMissing(val fileName: String) : BackgroundFailureEvent
}

/** 异常分支决策结果（明确区分「保留原背景」与「静默回退主题默认」，且永不破坏持久配置）。 */
data class BackgroundFailureDecision(
    val keepExistingBackground: Boolean,
    val fallbackToThemeDefaultInMemory: Boolean,
    val mutatePersistedConfig: Boolean,
    val noticeMessage: String?,
)

/** 三阶解析后的生效来源标签。 */
enum class EffectiveBgSource {
    THEME_OVERRIDE,
    GLOBAL_CUSTOM,
    THEME_DEFAULT,
}

/** 运行期背景解析终态（消费 U4 的 `resolveEffectiveBgConfig`，不另造第二套三阶解析）。 */
sealed interface RuntimeBackgroundResolution {
    data class BuiltInDefault(
        val source: EffectiveBgSource,
        val masksGlobalCustom: Boolean,
    ) : RuntimeBackgroundResolution

    data class CustomActive(
        val config: BgConfig,
        val fileName: String,
        val source: EffectiveBgSource,
    ) : RuntimeBackgroundResolution

    data class FallbackToDefault(
        val failedFileName: String?,
        val reason: BackgroundFailureEvent,
        val noticeMessage: String,
    ) : RuntimeBackgroundResolution
}

object CustomBackgroundFallback {
    const val FALLBACK_TO_DEFAULT_NOTICE: String = "自定义背景不可用，已自动回退至主题默认背景"
    const val IMPORT_DECODE_FAILED_NOTICE: String = "图片格式不支持或文件已损坏，已保留当前背景"
    const val IMPORT_OOM_NOTICE: String = "图片分辨率过高无法解码，已保留当前背景"

    /**
     * 规格 §7.5 四类异常的纯函数判定：
     * - ① 取消选图：保持原配置不动，不回退，不弹误导提示；
     * - ② 选图解码/OOM 失败：保留原背景，不修改持久配置，弹温和提示；
     * - ③ 已存私有文件读取损坏 / ④ 冷启或切屏校验文件缺失：静默在内存态回退主题默认，
     *   **不写坏持久配置**，弹轻量提示条。
     */
    fun decide(event: BackgroundFailureEvent): BackgroundFailureDecision = when (event) {
        BackgroundFailureEvent.PickerCancelled -> BackgroundFailureDecision(
            keepExistingBackground = true,
            fallbackToThemeDefaultInMemory = false,
            mutatePersistedConfig = false,
            noticeMessage = null,
        )

        is BackgroundFailureEvent.ImportDecodeFailed -> BackgroundFailureDecision(
            keepExistingBackground = true,
            fallbackToThemeDefaultInMemory = false,
            mutatePersistedConfig = false,
            noticeMessage = if (event.outOfMemory) IMPORT_OOM_NOTICE else IMPORT_DECODE_FAILED_NOTICE,
        )

        is BackgroundFailureEvent.StoredFileDecodeError -> BackgroundFailureDecision(
            keepExistingBackground = false,
            fallbackToThemeDefaultInMemory = true,
            mutatePersistedConfig = false,
            noticeMessage = FALLBACK_TO_DEFAULT_NOTICE,
        )

        is BackgroundFailureEvent.StoredFileMissing -> BackgroundFailureDecision(
            keepExistingBackground = false,
            fallbackToThemeDefaultInMemory = true,
            mutatePersistedConfig = false,
            noticeMessage = FALLBACK_TO_DEFAULT_NOTICE,
        )
    }

    /**
     * 复用 U4 的 `resolveEffectiveBgConfig` 执行三阶解析，再结合文件存在/解码校验产出运行期渲染态。
     */
    fun resolveRuntime(
        config: ThemeConfig,
        themeId: ThemeId = config.currentThemeId,
        fileStatus: (String) -> BackgroundFileStatus,
    ): RuntimeBackgroundResolution {
        val override = config.backgroundStore.overrides[themeId.id]
        val effective = resolveEffectiveBgConfig(config, themeId)
        val source = when {
            override != null -> EffectiveBgSource.THEME_OVERRIDE
            effective.mode == BgMode.CUSTOM -> EffectiveBgSource.GLOBAL_CUSTOM
            else -> EffectiveBgSource.THEME_DEFAULT
        }

        if (effective.mode != BgMode.CUSTOM) {
            val masksGlobal = override != null && config.backgroundStore.global.mode == BgMode.CUSTOM
            return RuntimeBackgroundResolution.BuiltInDefault(
                source = source,
                masksGlobalCustom = masksGlobal,
            )
        }

        val fileName = effective.fileName
        if (fileName.isNullOrBlank()) {
            val event = BackgroundFailureEvent.StoredFileMissing("")
            return RuntimeBackgroundResolution.FallbackToDefault(
                failedFileName = null,
                reason = event,
                noticeMessage = decide(event).noticeMessage ?: FALLBACK_TO_DEFAULT_NOTICE,
            )
        }

        return when (fileStatus(fileName)) {
            BackgroundFileStatus.AVAILABLE -> RuntimeBackgroundResolution.CustomActive(
                config = effective,
                fileName = fileName,
                source = source,
            )

            BackgroundFileStatus.MISSING -> {
                val event = BackgroundFailureEvent.StoredFileMissing(fileName)
                RuntimeBackgroundResolution.FallbackToDefault(
                    failedFileName = fileName,
                    reason = event,
                    noticeMessage = decide(event).noticeMessage ?: FALLBACK_TO_DEFAULT_NOTICE,
                )
            }

            BackgroundFileStatus.CORRUPT_OR_UNREADABLE -> {
                val event = BackgroundFailureEvent.StoredFileDecodeError(fileName)
                RuntimeBackgroundResolution.FallbackToDefault(
                    failedFileName = fileName,
                    reason = event,
                    noticeMessage = decide(event).noticeMessage ?: FALLBACK_TO_DEFAULT_NOTICE,
                )
            }
        }
    }
}
