package my.elyms.music

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong
import kotlin.math.max
import kotlin.math.roundToInt
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import my.elyms.music.data.settings.BackgroundImagePipelineSpec
import my.elyms.music.data.settings.BackgroundImageStore
import my.elyms.music.data.settings.BackgroundImportOutcome
import my.elyms.music.domain.BackgroundStore
import my.elyms.music.domain.ThemeId
import my.elyms.music.ui.theme.background.BackgroundFileStatus
import my.elyms.music.ui.theme.background.CustomBackgroundGateway
import my.elyms.music.ui.theme.background.CustomBackgroundGuardrail
import my.elyms.music.ui.theme.background.ImportedBackgroundResult

/**
 * `:app` 宿主级自定义背景网关：
 * - 委托 `:data` 的 [BackgroundImageStore] 执行 `filesDir/backgrounds/` 原子读写、两步降采样、Exif 纠偏与 WebP 落盘；
 * - 注入 `:ui` 的 [CustomBackgroundGuardrail.analyzeThreeZoneLuminance] 单一亮度分析实现（零重复公式）；
 * - 维护线程安全位图缓存、API 29–30 降采样盒式模糊兜底缓存及去重后的异常回退提示条状态。
 */
internal class AppBackgroundGateway(
    private val context: Context,
) : CustomBackgroundGateway {
    private val ioScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val imageStore = BackgroundImageStore(
        context = context,
        luminanceAnalyzer = CustomBackgroundGuardrail::analyzeThreeZoneLuminance,
    )
    private val stagingCounter = AtomicLong(0L)
    private val bitmapCache = ConcurrentHashMap<String, ImageBitmap>()
    private val compatBlurCache = ConcurrentHashMap<String, ImageBitmap>()
    private val corruptFiles = ConcurrentHashMap.newKeySet<String>()
    private val reportedFallbacks = ConcurrentHashMap.newKeySet<String>()

    private val mutableRevision = MutableStateFlow(0)
    override val revision = mutableRevision.asStateFlow()

    private val mutableFallbackNotice = MutableStateFlow<String?>(null)
    override val fallbackNotice = mutableFallbackNotice.asStateFlow()

    override fun slotFileName(themeId: ThemeId?): String =
        BackgroundImagePipelineSpec.slotFileName(themeId)

    override fun checkFileStatus(fileName: String): BackgroundFileStatus {
        if (fileName in corruptFiles) return BackgroundFileStatus.CORRUPT_OR_UNREADABLE
        return if (imageStore.existsAndNonEmpty(fileName)) {
            BackgroundFileStatus.AVAILABLE
        } else {
            BackgroundFileStatus.MISSING
        }
    }

    override fun getCachedBitmap(fileName: String): ImageBitmap? = bitmapCache[fileName]

    override suspend fun loadBitmap(fileName: String): ImageBitmap? {
        bitmapCache[fileName]?.let { return it }
        if (fileName in corruptFiles) return null
        return withContext(Dispatchers.IO) {
            bitmapCache[fileName]?.let { return@withContext it }
            val file = imageStore.resolveManagedFile(fileName) ?: return@withContext null
            if (!file.isFile || file.length() <= 0L) return@withContext null
            try {
                // 两步安全解码（私有副本已 <= 2400px，仍带 bounds 检查防损坏文件 OOM）
                val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeFile(file.absolutePath, bounds)
                if (bounds.outWidth <= 0 || bounds.outHeight <= 0) {
                    markFileCorrupt(fileName)
                    return@withContext null
                }
                val sampleSize = BackgroundImagePipelineSpec.calculateInSampleSize(
                    rawWidth = bounds.outWidth,
                    rawHeight = bounds.outHeight,
                )
                val decoded = BitmapFactory.decodeFile(
                    file.absolutePath,
                    BitmapFactory.Options().apply { inSampleSize = sampleSize },
                )
                if (decoded == null) {
                    markFileCorrupt(fileName)
                    null
                } else {
                    decoded.asImageBitmap().also { img ->
                        bitmapCache[fileName] = img
                    }
                }
            } catch (_: OutOfMemoryError) {
                markFileCorrupt(fileName)
                null
            } catch (_: Exception) {
                markFileCorrupt(fileName)
                null
            }
        }
    }

    override suspend fun loadBlurredBitmapCompat(fileName: String, blurDp: Int): ImageBitmap? {
        val clampedBlur = blurDp.coerceIn(1, 24)
        val cacheKey = "$fileName#$clampedBlur"
        compatBlurCache[cacheKey]?.let { return it }
        return withContext(Dispatchers.Default) {
            compatBlurCache[cacheKey]?.let { return@withContext it }
            val file = imageStore.resolveManagedFile(fileName) ?: return@withContext null
            if (!file.isFile || file.length() <= 0L) return@withContext null
            try {
                val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeFile(file.absolutePath, bounds)
                if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return@withContext null
                val sampleSize = BackgroundImagePipelineSpec.calculateInSampleSize(
                    rawWidth = bounds.outWidth,
                    rawHeight = bounds.outHeight,
                    maxLongEdge = 240,
                )
                val small = BitmapFactory.decodeFile(
                    file.absolutePath,
                    BitmapFactory.Options().apply {
                        inSampleSize = sampleSize
                        inPreferredConfig = Bitmap.Config.ARGB_8888
                    },
                ) ?: return@withContext null
                try {
                    val (w, h) = BackgroundImagePipelineSpec.computeTargetSize(small.width, small.height, 220)
                    val scaled = if (w == small.width && h == small.height) {
                        small.copy(Bitmap.Config.ARGB_8888, true)
                    } else {
                        Bitmap.createScaledBitmap(small, w, h, true)
                    }
                    try {
                        val radius = max(1, (clampedBlur * 0.65f).roundToInt()).coerceAtMost(16)
                        val blurred = fastSeparableBoxBlur(scaled, radius)
                        blurred.asImageBitmap().also { img ->
                            compatBlurCache[cacheKey] = img
                        }
                    } finally {
                        scaled.recycle()
                    }
                } finally {
                    small.recycle()
                }
            } catch (_: Throwable) {
                null
            }
        }
    }

    override suspend fun importPickedImage(
        uriString: String,
        targetSlotFileName: String,
    ): ImportedBackgroundResult = withContext(Dispatchers.IO) {
        val uri = runCatching { Uri.parse(uriString) }.getOrNull()
            ?: return@withContext ImportedBackgroundResult.Failed(outOfMemory = false)
        val token = System.currentTimeMillis() * 1000L + (stagingCounter.incrementAndGet() % 1000L)
        val stagingName = BackgroundImagePipelineSpec.stagingFileName(targetSlotFileName, token)
        when (val outcome = imageStore.importFromUri(context.contentResolver, uri, stagingName)) {
            is BackgroundImportOutcome.Success -> {
                corruptFiles.remove(stagingName)
                evictFileCaches(stagingName)
                ImportedBackgroundResult.Success(
                    stagingFileName = outcome.fileName,
                    widthPx = outcome.widthPx,
                    heightPx = outcome.heightPx,
                    sizeBytes = outcome.sizeBytes,
                    lumMetrics = outcome.lumMetrics,
                )
            }

            is BackgroundImportOutcome.Failed -> ImportedBackgroundResult.Failed(
                outOfMemory = outcome.reason == BackgroundImportOutcome.FailureReason.OUT_OF_MEMORY,
            )
        }
    }

    override suspend fun commitStagedFile(sourceFileName: String, targetSlotFileName: String): Boolean =
        withContext(Dispatchers.IO) {
            val committed = imageStore.commitToSlot(sourceFileName, targetSlotFileName)
            if (committed) {
                corruptFiles.remove(targetSlotFileName)
                corruptFiles.remove(sourceFileName)
                evictFileCaches(sourceFileName)
                evictFileCaches(targetSlotFileName)
                reportedFallbacks.clear()
                mutableRevision.value += 1
            }
            committed
        }

    override suspend fun deleteFile(fileName: String) {
        withContext(Dispatchers.IO) {
            imageStore.deleteFile(fileName)
            evictFileCaches(fileName)
            corruptFiles.remove(fileName)
        }
    }

    override fun deleteFileAsync(fileName: String) {
        ioScope.launch {
            deleteFile(fileName)
        }
    }

    override suspend fun cleanupStaleFiles(store: BackgroundStore, extraKeep: Set<String>) {
        withContext(Dispatchers.IO) {
            val removed = imageStore.cleanupStaleFiles(store, extraKeep)
            if (removed > 0) {
                val referenced = BackgroundImagePipelineSpec.collectReferencedFileNames(store) + extraKeep
                bitmapCache.keys.filter { it !in referenced }.forEach { evictFileCaches(it) }
                corruptFiles.removeAll { it !in referenced }
            }
            mutableRevision.value += 1
        }
    }

    override fun cleanupStaleFilesAsync(store: BackgroundStore, extraKeep: Set<String>) {
        ioScope.launch {
            cleanupStaleFiles(store, extraKeep)
        }
    }

    override fun markFileCorrupt(fileName: String) {
        corruptFiles.add(fileName)
        evictFileCaches(fileName)
    }

    override fun reportFallback(themeId: ThemeId, fileName: String?, message: String) {
        val dedupeKey = "${themeId.id}:${fileName.orEmpty()}"
        if (reportedFallbacks.add(dedupeKey)) {
            mutableFallbackNotice.value = message
        }
    }

    override fun dismissFallbackNotice() {
        mutableFallbackNotice.value = null
    }

    private fun evictFileCaches(fileName: String) {
        bitmapCache.remove(fileName)
        val prefix = "$fileName#"
        compatBlurCache.keys.filter { it.startsWith(prefix) }.forEach { compatBlurCache.remove(it) }
    }

    /** API 29–30 轻量化两遍可分离盒式模糊（纯 Kotlin，无 RenderScript 弃用依赖）。 */
    private fun fastSeparableBoxBlur(source: Bitmap, radius: Int): Bitmap {
        val w = source.width
        val h = source.height
        val src = IntArray(w * h)
        val tmp = IntArray(w * h)
        source.getPixels(src, 0, w, 0, 0, w, h)
        repeat(2) {
            boxBlurHorizontal(src, tmp, w, h, radius)
            boxBlurVertical(tmp, src, w, h, radius)
        }
        return Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).apply {
            setPixels(src, 0, w, 0, 0, w, h)
        }
    }

    private fun boxBlurHorizontal(src: IntArray, dst: IntArray, w: Int, h: Int, r: Int) {
        val window = r * 2 + 1
        for (y in 0 until h) {
            val row = y * w
            var sr = 0
            var sg = 0
            var sb = 0
            for (i in -r..r) {
                val p = src[row + i.coerceIn(0, w - 1)]
                sr += (p ushr 16) and 0xFF
                sg += (p ushr 8) and 0xFF
                sb += p and 0xFF
            }
            for (x in 0 until w) {
                dst[row + x] = (0xFF shl 24) or ((sr / window) shl 16) or ((sg / window) shl 8) or (sb / window)
                val outP = src[row + (x - r).coerceIn(0, w - 1)]
                val inP = src[row + (x + r + 1).coerceIn(0, w - 1)]
                sr += ((inP ushr 16) and 0xFF) - ((outP ushr 16) and 0xFF)
                sg += ((inP ushr 8) and 0xFF) - ((outP ushr 8) and 0xFF)
                sb += (inP and 0xFF) - (outP and 0xFF)
            }
        }
    }

    private fun boxBlurVertical(src: IntArray, dst: IntArray, w: Int, h: Int, r: Int) {
        val window = r * 2 + 1
        for (x in 0 until w) {
            var sr = 0
            var sg = 0
            var sb = 0
            for (i in -r..r) {
                val p = src[i.coerceIn(0, h - 1) * w + x]
                sr += (p ushr 16) and 0xFF
                sg += (p ushr 8) and 0xFF
                sb += p and 0xFF
            }
            for (y in 0 until h) {
                dst[y * w + x] = (0xFF shl 24) or ((sr / window) shl 16) or ((sg / window) shl 8) or (sb / window)
                val outP = src[(y - r).coerceIn(0, h - 1) * w + x]
                val inP = src[(y + r + 1).coerceIn(0, h - 1) * w + x]
                sr += ((inP ushr 16) and 0xFF) - ((outP ushr 16) and 0xFF)
                sg += ((inP ushr 8) and 0xFF) - ((outP ushr 8) and 0xFF)
                sb += (inP and 0xFF) - (outP and 0xFF)
            }
        }
    }
}
