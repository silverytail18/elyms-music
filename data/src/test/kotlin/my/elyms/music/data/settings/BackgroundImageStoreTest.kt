package my.elyms.music.data.settings

import my.elyms.music.domain.BackgroundStore
import my.elyms.music.domain.BgConfig
import my.elyms.music.domain.BgMode
import my.elyms.music.domain.LumMetrics
import my.elyms.music.domain.ThemeId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class BackgroundImageStoreTest {
    @get:Rule val folder = TemporaryFolder()

    private fun createStore(): BackgroundImageStore = BackgroundImageStore(
        directory = folder.root.resolve("backgrounds"),
        luminanceAnalyzer = { _, _, _ -> LumMetrics(0.2f, 0.2f, 0.2f, 0.35f) },
    )

    @Test
    fun slotNamingAndSafeFileValidationEnforceSpecConventions() {
        assertEquals("bg_global.webp", BackgroundImagePipelineSpec.slotFileName(null))
        assertEquals("bg_theme_elyms_astral.webp", BackgroundImagePipelineSpec.slotFileName(ThemeId.ASTRAL))
        assertEquals("bg_theme_lumiere_folio.webp", BackgroundImagePipelineSpec.slotFileName(ThemeId.FOLIO))

        assertTrue(BackgroundImagePipelineSpec.isSafeManagedFileName("bg_global.webp"))
        assertTrue(BackgroundImagePipelineSpec.isSafeManagedFileName("bg_theme_elyms_astral.webp"))
        assertFalse(BackgroundImagePipelineSpec.isSafeManagedFileName(""))
        assertFalse(BackgroundImagePipelineSpec.isSafeManagedFileName("../bg_global.webp"))
        assertFalse(BackgroundImagePipelineSpec.isSafeManagedFileName("sub/bg_global.webp"))
        assertFalse(BackgroundImagePipelineSpec.isSafeManagedFileName("bg_global.png"))
        assertFalse(BackgroundImagePipelineSpec.isSafeManagedFileName("bg_global.webp.tmp"))
    }

    @Test
    fun twoStepDecodeSampleSizeAndTargetScalingRespect2400PxCap() {
        // §7.5 规格示例：4000×6000 粗降采样 2 的幂次 inSampleSize=2，精确缩至 1600×2400
        assertEquals(2, BackgroundImagePipelineSpec.calculateInSampleSize(4000, 6000))
        assertEquals(1600 to 2400, BackgroundImagePipelineSpec.computeTargetSize(4000, 6000))

        // 超大图 12000×9000 -> sampleSize = 4 (3000×2250)，再精缩至 2400×1800
        assertEquals(4, BackgroundImagePipelineSpec.calculateInSampleSize(12000, 9000))
        assertEquals(2400 to 1800, BackgroundImagePipelineSpec.computeTargetSize(12000, 9000))

        // 1440×3200 -> sampleSize = 1，精缩至 1080×2400
        assertEquals(1, BackgroundImagePipelineSpec.calculateInSampleSize(1440, 3200))
        assertEquals(1080 to 2400, BackgroundImagePipelineSpec.computeTargetSize(1440, 3200))

        // 已 <= 2400px 不放大原图
        assertEquals(1, BackgroundImagePipelineSpec.calculateInSampleSize(1080, 1920))
        assertEquals(1080 to 1920, BackgroundImagePipelineSpec.computeTargetSize(1080, 1920))
    }

    @Test
    fun exifOrientationTransformsCoverAllEightStandardCases() {
        assertTrue(BackgroundImagePipelineSpec.resolveExifTransform(1).isIdentity)
        assertEquals(
            BackgroundImagePipelineSpec.ExifTransform(flipHorizontal = true),
            BackgroundImagePipelineSpec.resolveExifTransform(2),
        )
        assertEquals(
            BackgroundImagePipelineSpec.ExifTransform(rotationDegrees = 180f),
            BackgroundImagePipelineSpec.resolveExifTransform(3),
        )
        assertEquals(
            BackgroundImagePipelineSpec.ExifTransform(flipVertical = true),
            BackgroundImagePipelineSpec.resolveExifTransform(4),
        )
        assertEquals(
            BackgroundImagePipelineSpec.ExifTransform(rotationDegrees = 90f, flipHorizontal = true),
            BackgroundImagePipelineSpec.resolveExifTransform(5),
        )
        assertEquals(
            BackgroundImagePipelineSpec.ExifTransform(rotationDegrees = 90f),
            BackgroundImagePipelineSpec.resolveExifTransform(6),
        )
        assertEquals(
            BackgroundImagePipelineSpec.ExifTransform(rotationDegrees = 270f, flipHorizontal = true),
            BackgroundImagePipelineSpec.resolveExifTransform(7),
        )
        assertEquals(
            BackgroundImagePipelineSpec.ExifTransform(rotationDegrees = 270f),
            BackgroundImagePipelineSpec.resolveExifTransform(8),
        )
    }

    @Test
    fun webpQualityLadderStepsDownFrom85To80To75UntilUnder1500KbCap() {
        val tried = mutableListOf<Int>()
        val result = BackgroundImagePipelineSpec.selectCompressedWebp(
            maxBytes = BackgroundImagePipelineSpec.MAX_FILE_BYTES,
        ) { q ->
            tried.add(q)
            when (q) {
                85 -> ByteArray(1_900_000)
                80 -> ByteArray(1_600_000)
                75 -> ByteArray(1_200_000)
                else -> null
            }
        }
        assertEquals(listOf(85, 80, 75), tried)
        assertNotNull(result)
        assertEquals(75, result!!.quality)
        assertTrue(result.withinLimit)
        assertEquals(1_200_000, result.bytes.size)

        // 首档 85 达标时不浪费后续重压
        val fastTried = mutableListOf<Int>()
        val fastResult = BackgroundImagePipelineSpec.selectCompressedWebp { q ->
            fastTried.add(q)
            ByteArray(420_000)
        }
        assertEquals(listOf(85), fastTried)
        assertEquals(85, fastResult!!.quality)
        assertTrue(fastResult.withinLimit)
    }

    @Test
    fun atomicWriteCommitAndStaleCleanupPreserveReferencedSlots() {
        val store = createStore()
        val staged = BackgroundImagePipelineSpec.stagingFileName("bg_global.webp", 1001L)
        assertTrue(BackgroundImagePipelineSpec.isStagingFileName(staged))
        assertTrue(store.writeBytesAtomic(staged, byteArrayOf(1, 2, 3, 4)))
        assertTrue(store.existsAndNonEmpty(staged))
        assertFalse(folder.root.resolve("backgrounds/$staged.tmp").exists())

        assertTrue(store.commitToSlot(staged, "bg_global.webp"))
        assertFalse(store.existsAndNonEmpty(staged))
        assertTrue(store.existsAndNonEmpty("bg_global.webp"))

        // 写入一个额外主题覆盖文件和一个孤立文件
        assertTrue(store.writeBytesAtomic("bg_theme_elyms_astral.webp", byteArrayOf(9, 8, 7)))
        assertTrue(store.writeBytesAtomic("bg_theme_lumiere_folio.webp", byteArrayOf(5, 6)))
        assertTrue(store.writeBytesAtomic("bg_staging_999_bg_global.webp", byteArrayOf(1)))

        val bgState = BackgroundStore(
            global = BgConfig(mode = BgMode.CUSTOM, fileName = "bg_global.webp"),
            overrides = mapOf(
                ThemeId.ASTRAL.id to BgConfig(mode = BgMode.CUSTOM, fileName = "bg_theme_elyms_astral.webp"),
                ThemeId.FOLIO.id to BgConfig(mode = BgMode.THEME),
            ),
        )
        val removed = store.cleanupStaleFiles(bgState)
        assertEquals(2, removed)
        assertTrue(store.existsAndNonEmpty("bg_global.webp"))
        assertTrue(store.existsAndNonEmpty("bg_theme_elyms_astral.webp"))
        assertFalse(store.existsAndNonEmpty("bg_theme_lumiere_folio.webp"))
        assertFalse(store.existsAndNonEmpty("bg_staging_999_bg_global.webp"))

        // 非法路径一律拒绝解析
        assertNull(store.resolveManagedFile("../theme.json"))
    }
}
