package my.elyms.music.data.settings

import android.content.ContentResolver
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.media.ExifInterface
import android.net.Uri
import android.os.Build
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import kotlin.math.max
import kotlin.math.roundToInt
import my.elyms.music.domain.BackgroundStore
import my.elyms.music.domain.BgMode
import my.elyms.music.domain.LumMetrics
import my.elyms.music.domain.ThemeId

/**
 * 规格 §7.5 私有背景图片存储与处理管线的纯函数参数与规则集合（无 Android 框架依赖，全量 JVM 单测覆盖）。
 */
object BackgroundImagePipelineSpec {
    const val DIRECTORY_NAME: String = "backgrounds"
    const val GLOBAL_SLOT_FILE: String = "bg_global.webp"
    const val MAX_LONG_EDGE_PX: Int = 2400
    const val MAX_FILE_BYTES: Int = 1_500_000 // 硬上限 <= 1.5 MB（十进制与二进制均严格满足）
    const val LUMINANCE_SAMPLE_MAX_EDGE: Int = 160
    val WEBP_QUALITY_LADDER: IntArray = intArrayOf(85, 80, 75)
    private const val STAGING_PREFIX: String = "bg_staging_"
    private const val TEMP_SUFFIX: String = ".tmp"

    fun slotFileName(themeId: ThemeId?): String =
        if (themeId == null) GLOBAL_SLOT_FILE else "bg_theme_${themeId.id}.webp"

    fun stagingFileName(slotFileName: String, token: Long): String =
        "${STAGING_PREFIX}${token}_${slotFileName}"

    fun isStagingFileName(fileName: String): Boolean = fileName.startsWith(STAGING_PREFIX)

    fun isSafeManagedFileName(fileName: String): Boolean {
        if (fileName.isBlank()) return false
        if (fileName.contains('/') || fileName.contains('\\') || fileName.contains("..")) return false
        return fileName.endsWith(".webp") && !fileName.endsWith(TEMP_SUFFIX)
    }

    /**
     * 规格 §7.5 两步解码第一步：按长边上限 [maxLongEdge] 计算 2 的幂次 `inSampleSize` 粗降采样倍数。
     * 确保粗解码后的长边满足 `>= maxLongEdge`（除非原图本身更小），随后再做精确缩放到目标尺寸。
     */
    fun calculateInSampleSize(
        rawWidth: Int,
        rawHeight: Int,
        maxLongEdge: Int = MAX_LONG_EDGE_PX,
    ): Int {
        if (rawWidth <= 0 || rawHeight <= 0 || maxLongEdge <= 0) return 1
        val longEdge = max(rawWidth, rawHeight)
        var sampleSize = 1
        while (longEdge / (sampleSize * 2) >= maxLongEdge) {
            sampleSize *= 2
        }
        return sampleSize
    }

    /**
     * 计算精确缩放后的目标宽高（保持纵横比，长边不超过 [maxLongEdge]，不放大原图）。
     */
    fun computeTargetSize(
        width: Int,
        height: Int,
        maxLongEdge: Int = MAX_LONG_EDGE_PX,
    ): Pair<Int, Int> {
        require(width > 0 && height > 0) { "Invalid dimensions: ${width}x$height" }
        val longEdge = max(width, height)
        if (longEdge <= maxLongEdge) return width to height
        val scale = maxLongEdge.toDouble() / longEdge.toDouble()
        val targetW = (width * scale).roundToInt().coerceAtLeast(1)
        val targetH = (height * scale).roundToInt().coerceAtLeast(1)
        return targetW to targetH
    }

    /** Exif 方向标记的纯几何变换映射（旋转角度与水平/垂直镜像）。 */
    data class ExifTransform(
        val rotationDegrees: Float = 0f,
        val flipHorizontal: Boolean = false,
        val flipVertical: Boolean = false,
    ) {
        val isIdentity: Boolean
            get() = rotationDegrees == 0f && !flipHorizontal && !flipVertical
    }

    /** 将 `ExifInterface.ORIENTATION_*` 常量（1..8）映射为标准旋转/翻转变换。 */
    fun resolveExifTransform(orientation: Int): ExifTransform = when (orientation) {
        2 -> ExifTransform(flipHorizontal = true) // ORIENTATION_FLIP_HORIZONTAL
        3 -> ExifTransform(rotationDegrees = 180f) // ORIENTATION_ROTATE_180
        4 -> ExifTransform(flipVertical = true) // ORIENTATION_FLIP_VERTICAL
        5 -> ExifTransform(rotationDegrees = 90f, flipHorizontal = true) // ORIENTATION_TRANSPOSE
        6 -> ExifTransform(rotationDegrees = 90f) // ORIENTATION_ROTATE_90
        7 -> ExifTransform(rotationDegrees = 270f, flipHorizontal = true) // ORIENTATION_TRANSVERSE
        8 -> ExifTransform(rotationDegrees = 270f) // ORIENTATION_ROTATE_270
        else -> ExifTransform()
    }

    /**
     * 规格 §7.5 WebP 阶梯压缩选择器：依次尝试 [qualityLadder]（默认 85 → 80 → 75），
     * 命中首档 `<= maxBytes` 即返回；若全档均超限则返回最末档及其超限标记供调用方降分辨率再压。
     */
    data class EncodedWebpAttempt(
        val bytes: ByteArray,
        val quality: Int,
        val withinLimit: Boolean,
    )

    fun selectCompressedWebp(
        maxBytes: Int = MAX_FILE_BYTES,
        qualityLadder: IntArray = WEBP_QUALITY_LADDER,
        encodeAtQuality: (Int) -> ByteArray?,
    ): EncodedWebpAttempt? {
        var last: EncodedWebpAttempt? = null
        for (quality in qualityLadder) {
            val data = encodeAtQuality(quality) ?: continue
            if (data.isEmpty()) continue
            val attempt = EncodedWebpAttempt(
                bytes = data,
                quality = quality,
                withinLimit = data.size <= maxBytes,
            )
            if (attempt.withinLimit) return attempt
            last = attempt
        }
        return last
    }

    /**
     * 根据当前 [BackgroundStore] 计算应保留的私有文件名集合，供异步清理过期副本使用。
     */
    fun collectReferencedFileNames(store: BackgroundStore): Set<String> {
        val keep = LinkedHashSet<String>()
        if (store.global.mode == BgMode.CUSTOM) {
            store.global.fileName?.takeIf { isSafeManagedFileName(it) }?.let { keep.add(it) }
        }
        for (override in store.overrides.values) {
            if (override != null && override.mode == BgMode.CUSTOM) {
                override.fileName?.takeIf { isSafeManagedFileName(it) }?.let { keep.add(it) }
            }
        }
        return keep
    }

    /** 计算目录内可安全删除的过期/孤立文件列表（保留 [referenced] 及显式 [extraKeep] 中的活动暂存文件）。 */
    fun planStaleFileCleanup(
        existingFileNames: Iterable<String>,
        referenced: Set<String>,
        extraKeep: Set<String> = emptySet(),
    ): List<String> = existingFileNames.filter { name ->
        name !in referenced && name !in extraKeep
    }
}

/** 选图导入处理结果（对应 §7.5 异常分类，绝不向外抛出 OOM 或解码异常）。 */
sealed interface BackgroundImportOutcome {
    data class Success(
        val fileName: String,
        val widthPx: Int,
        val heightPx: Int,
        val sizeBytes: Int,
        val quality: Int,
        val lumMetrics: LumMetrics,
    ) : BackgroundImportOutcome

    enum class FailureReason {
        UNREADABLE_SOURCE,
        UNSUPPORTED_OR_CORRUPT,
        OUT_OF_MEMORY,
        ENCODE_OR_WRITE_FAILED,
    }

    data class Failed(val reason: FailureReason) : BackgroundImportOutcome
}

/**
 * 私有背景图片存储（`context.filesDir/backgrounds/`）。
 * 沿用 [ThemeConfigStore] 的同目录临时文件 + `fd.sync()` + `ATOMIC_MOVE` 原子落盘口径，
 * 绝不持久持有或依赖相册 `content://` URI 权限。
 */
class BackgroundImageStore(
    private val directory: File,
    private val luminanceAnalyzer: (pixels: IntArray, width: Int, height: Int) -> LumMetrics,
) {
    constructor(
        context: Context,
        luminanceAnalyzer: (pixels: IntArray, width: Int, height: Int) -> LumMetrics,
    ) : this(context.filesDir.resolve(BackgroundImagePipelineSpec.DIRECTORY_NAME), luminanceAnalyzer)

    fun resolveManagedFile(fileName: String): File? {
        if (!BackgroundImagePipelineSpec.isSafeManagedFileName(fileName)) return null
        val file = directory.resolve(fileName)
        return runCatching {
            if (file.canonicalFile.parentFile == directory.canonicalFile) file else null
        }.getOrNull()
    }

    fun existsAndNonEmpty(fileName: String): Boolean {
        val file = resolveManagedFile(fileName) ?: return false
        return file.isFile && file.length() > 0L
    }

    /** 原子落盘字节数组到受管文件名（供导入与 JVM 单测共用）。 */
    @Synchronized
    fun writeBytesAtomic(fileName: String, bytes: ByteArray): Boolean {
        if (!BackgroundImagePipelineSpec.isSafeManagedFileName(fileName) || bytes.isEmpty()) return false
        val target = directory.resolve(fileName)
        val temp = directory.resolve("$fileName.tmp")
        return try {
            Files.createDirectories(directory.toPath())
            FileOutputStream(temp).use { out ->
                out.write(bytes)
                out.fd.sync()
            }
            Files.move(
                temp.toPath(),
                target.toPath(),
                StandardCopyOption.ATOMIC_MOVE,
                StandardCopyOption.REPLACE_EXISTING,
            )
            true
        } catch (_: Exception) {
            false
        } finally {
            try {
                Files.deleteIfExists(temp.toPath())
            } catch (_: Exception) {
                // 清理临时文件失败不影响已提交文件
            }
        }
    }

    /**
     * 将编辑期暂存文件原子提交至正式槽位（`bg_global.webp` / `bg_theme_<id>.webp`）。
     * 若 [sourceFileName] 已等于 [targetSlotFileName]，仅校验其存在有效即可。
     */
    @Synchronized
    fun commitToSlot(sourceFileName: String, targetSlotFileName: String): Boolean {
        if (!BackgroundImagePipelineSpec.isSafeManagedFileName(sourceFileName) ||
            !BackgroundImagePipelineSpec.isSafeManagedFileName(targetSlotFileName)
        ) {
            return false
        }
        val source = directory.resolve(sourceFileName)
        val target = directory.resolve(targetSlotFileName)
        if (!source.isFile || source.length() <= 0L) return false
        if (sourceFileName == targetSlotFileName) return true
        return try {
            Files.createDirectories(directory.toPath())
            Files.move(
                source.toPath(),
                target.toPath(),
                StandardCopyOption.ATOMIC_MOVE,
                StandardCopyOption.REPLACE_EXISTING,
            )
            true
        } catch (_: Exception) {
            false
        }
    }

    /** 清理未被 [BackgroundStore] 引用且不在 [extraKeep] 中的过期/孤立私有副本。 */
    @Synchronized
    fun cleanupStaleFiles(store: BackgroundStore, extraKeep: Set<String> = emptySet()): Int {
        if (!directory.isDirectory) return 0
        val referenced = BackgroundImagePipelineSpec.collectReferencedFileNames(store)
        val existing = directory.list()?.toList().orEmpty()
        val toDelete = BackgroundImagePipelineSpec.planStaleFileCleanup(existing, referenced, extraKeep)
        var removed = 0
        for (name in toDelete) {
            val file = directory.resolve(name)
            if (file.isFile && runCatching { file.delete() }.getOrDefault(false)) {
                removed++
            }
        }
        return removed
    }

    /** 删除单个暂存或槽位文件。 */
    @Synchronized
    fun deleteFile(fileName: String): Boolean {
        if (!BackgroundImagePipelineSpec.isSafeManagedFileName(fileName)) return false
        val file = directory.resolve(fileName)
        return file.isFile && runCatching { file.delete() }.getOrDefault(false)
    }

    /**
     * 规格 §7.5 完整选图转码管线（必须在 IO 线程调用）：
     * 1. 读取 Exif 方向 + `inJustDecodeBounds = true` 读取原始宽高（禁止原图直解入内存）；
     * 2. 按长边上限 2400px 计算 2 的幂次 `inSampleSize` 粗降采样解码；
     * 3. 依 Exif 纠正方向并精确缩放到 `<= 2400px`；
     * 4. 对缩略采样图执行 WCAG 2.1 三区亮度预分析，产出 [LumMetrics]；
     * 5. 按 85 → 80 → 75 阶梯有损 WebP 编码至 `<= 1.5 MB`（若仍超限再缩 0.85× 兜底）并原子落盘。
     */
    fun importFromUri(
        resolver: ContentResolver,
        uri: Uri,
        outputFileName: String,
    ): BackgroundImportOutcome {
        if (!BackgroundImagePipelineSpec.isSafeManagedFileName(outputFileName)) {
            return BackgroundImportOutcome.Failed(BackgroundImportOutcome.FailureReason.ENCODE_OR_WRITE_FAILED)
        }
        return try {
            // Step 1a: 读取 Exif 方向（流独立打开，失败退回 NORMAL）
            val exifOrientation = runCatching {
                resolver.openInputStream(uri)?.use { stream ->
                    ExifInterface(stream).getAttributeInt(
                        ExifInterface.TAG_ORIENTATION,
                        ExifInterface.ORIENTATION_NORMAL,
                    )
                }
            }.getOrNull() ?: ExifInterface.ORIENTATION_NORMAL

            // Step 1b: 仅解尺寸，不分配像素内存
            val boundsOpts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            val openedBounds = resolver.openInputStream(uri)?.use { stream ->
                BitmapFactory.decodeStream(stream, null, boundsOpts)
                true
            } ?: false
            if (!openedBounds) {
                return BackgroundImportOutcome.Failed(BackgroundImportOutcome.FailureReason.UNREADABLE_SOURCE)
            }
            val rawW = boundsOpts.outWidth
            val rawH = boundsOpts.outHeight
            if (rawW <= 0 || rawH <= 0) {
                return BackgroundImportOutcome.Failed(BackgroundImportOutcome.FailureReason.UNSUPPORTED_OR_CORRUPT)
            }

            // Step 2: 2 的幂次 inSampleSize 粗降采样解码
            val sampleSize = BackgroundImagePipelineSpec.calculateInSampleSize(
                rawWidth = rawW,
                rawHeight = rawH,
                maxLongEdge = BackgroundImagePipelineSpec.MAX_LONG_EDGE_PX,
            )
            val decodeOpts = BitmapFactory.Options().apply {
                inSampleSize = sampleSize
                inPreferredConfig = Bitmap.Config.ARGB_8888
            }
            val decoded = resolver.openInputStream(uri)?.use { stream ->
                BitmapFactory.decodeStream(stream, null, decodeOpts)
            } ?: return BackgroundImportOutcome.Failed(BackgroundImportOutcome.FailureReason.UNSUPPORTED_OR_CORRUPT)

            var oriented: Bitmap? = null
            var scaled: Bitmap? = null
            var sampleForLum: Bitmap? = null
            var fallbackScaled: Bitmap? = null
            try {
                // Step 3a: Exif 方向纠正
                val exifTransform = BackgroundImagePipelineSpec.resolveExifTransform(exifOrientation)
                oriented = if (exifTransform.isIdentity) {
                    decoded
                } else {
                    val matrix = Matrix().apply {
                        if (exifTransform.flipHorizontal) postScale(-1f, 1f)
                        if (exifTransform.flipVertical) postScale(1f, -1f)
                        if (exifTransform.rotationDegrees != 0f) postRotate(exifTransform.rotationDegrees)
                    }
                    Bitmap.createBitmap(decoded, 0, 0, decoded.width, decoded.height, matrix, true)
                }

                // Step 3b: 精确缩放至长边 <= 2400px
                val (targetW, targetH) = BackgroundImagePipelineSpec.computeTargetSize(
                    width = oriented.width,
                    height = oriented.height,
                    maxLongEdge = BackgroundImagePipelineSpec.MAX_LONG_EDGE_PX,
                )
                scaled = if (targetW == oriented.width && targetH == oriented.height) {
                    oriented
                } else {
                    Bitmap.createScaledBitmap(oriented, targetW, targetH, true)
                }

                // Step 4: 三区亮度预分析（在 <= 160px 采样副本上执行，毫秒级、零 GC 压力）
                val (lumW, lumH) = BackgroundImagePipelineSpec.computeTargetSize(
                    width = scaled.width,
                    height = scaled.height,
                    maxLongEdge = BackgroundImagePipelineSpec.LUMINANCE_SAMPLE_MAX_EDGE,
                )
                sampleForLum = if (lumW == scaled.width && lumH == scaled.height) {
                    scaled
                } else {
                    Bitmap.createScaledBitmap(scaled, lumW, lumH, true)
                }
                val pixels = IntArray(sampleForLum.width * sampleForLum.height)
                sampleForLum.getPixels(pixels, 0, sampleForLum.width, 0, 0, sampleForLum.width, sampleForLum.height)
                val lumMetrics = luminanceAnalyzer(pixels, sampleForLum.width, sampleForLum.height)

                // Step 5: 有损 WebP 阶梯压缩（85 → 80 → 75，硬上限 <= 1.5 MB）
                val initialBitmap: Bitmap = scaled
                var activeBitmap = initialBitmap
                var attempt = BackgroundImagePipelineSpec.selectCompressedWebp { quality ->
                    compressBitmapToWebp(initialBitmap, quality)
                }
                if (attempt != null && !attempt.withinLimit) {
                    // 极端高频噪点图在 75 档仍超 1.5 MB 时，等比再降 0.80× 兜底保硬上限
                    val downW = (activeBitmap.width * 0.80f).roundToInt().coerceAtLeast(1)
                    val downH = (activeBitmap.height * 0.80f).roundToInt().coerceAtLeast(1)
                    val fallbackBitmap = Bitmap.createScaledBitmap(activeBitmap, downW, downH, true)
                    fallbackScaled = fallbackBitmap
                    activeBitmap = fallbackBitmap
                    attempt = BackgroundImagePipelineSpec.selectCompressedWebp(
                        qualityLadder = intArrayOf(75, 68),
                    ) { quality ->
                        compressBitmapToWebp(fallbackBitmap, quality)
                    }
                }
                val encoded = attempt
                    ?: return BackgroundImportOutcome.Failed(BackgroundImportOutcome.FailureReason.ENCODE_OR_WRITE_FAILED)
                if (!encoded.withinLimit) {
                    return BackgroundImportOutcome.Failed(BackgroundImportOutcome.FailureReason.ENCODE_OR_WRITE_FAILED)
                }

                if (!writeBytesAtomic(outputFileName, encoded.bytes)) {
                    return BackgroundImportOutcome.Failed(BackgroundImportOutcome.FailureReason.ENCODE_OR_WRITE_FAILED)
                }

                BackgroundImportOutcome.Success(
                    fileName = outputFileName,
                    widthPx = activeBitmap.width,
                    heightPx = activeBitmap.height,
                    sizeBytes = encoded.bytes.size,
                    quality = encoded.quality,
                    lumMetrics = lumMetrics,
                )
            } finally {
                if (sampleForLum != null && sampleForLum !== scaled && sampleForLum !== oriented && sampleForLum !== decoded) {
                    sampleForLum.recycle()
                }
                if (fallbackScaled != null && fallbackScaled !== scaled && fallbackScaled !== oriented && fallbackScaled !== decoded) {
                    fallbackScaled.recycle()
                }
                if (scaled != null && scaled !== oriented && scaled !== decoded) {
                    scaled.recycle()
                }
                if (oriented != null && oriented !== decoded) {
                    oriented.recycle()
                }
                decoded.recycle()
            }
        } catch (_: OutOfMemoryError) {
            BackgroundImportOutcome.Failed(BackgroundImportOutcome.FailureReason.OUT_OF_MEMORY)
        } catch (_: SecurityException) {
            BackgroundImportOutcome.Failed(BackgroundImportOutcome.FailureReason.UNREADABLE_SOURCE)
        } catch (_: Exception) {
            BackgroundImportOutcome.Failed(BackgroundImportOutcome.FailureReason.UNSUPPORTED_OR_CORRUPT)
        }
    }

    private fun compressBitmapToWebp(bitmap: Bitmap, quality: Int): ByteArray? {
        val stream = ByteArrayOutputStream()
        val format = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            Bitmap.CompressFormat.WEBP_LOSSY
        } else {
            @Suppress("DEPRECATION")
            Bitmap.CompressFormat.WEBP
        }
        return if (bitmap.compress(format, quality, stream)) stream.toByteArray() else null
    }
}
