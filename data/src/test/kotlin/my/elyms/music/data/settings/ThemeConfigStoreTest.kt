package my.elyms.music.data.settings

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import my.elyms.music.domain.*
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class ThemeConfigStoreTest {
    @get:Rule val folder = TemporaryFolder()
    private val file get() = folder.root.resolve("theme.json")
    private fun store() = ThemeConfigStore(folder.root)

    @Test
    fun missingFileUsesFullDefaultsWithoutCreatingAFile() {
        val config = store().read()
        assertFalse(file.exists())
        assertEquals(ThemeId.FOLIO, config.currentThemeId)
        assertEquals(AstralVariant.NOCTURNE, config.astral.variant)
        assertEquals(AstralFx(true, true, true, true), config.astral.fx)
        assertTrue(config.astral.chibiMotion)
        assertEquals(AuraIntensity.STANDARD, config.folio.auraIntensity)
        assertEquals(BgConfig(BgMode.THEME, null, 1f, 0f, 0f, 0f, 0f, null), config.backgroundStore.global)
        assertTrue(config.backgroundStore.overrides.isEmpty())
        for (id in ThemeId.entries) assertNull(config.backgroundStore.overrides[id.id])
    }

    @Test
    fun jsonIncludesDefaultDomainsAndExactWireNames() {
        assertTrue(store().write(ThemeConfig()))
        val root = Json.parseToJsonElement(file.readText()).jsonObject
        assertEquals(setOf("currentThemeId", "elyms_astral", "lumiere_folio", "background_store"), root.keys)
        assertEquals("lumiere_folio", root.getValue("currentThemeId").jsonPrimitive.content)
        val astral = root.getValue("elyms_astral").jsonObject
        assertEquals("nocturne", astral.getValue("variant").jsonPrimitive.content)
        assertEquals("true", astral.getValue("chibiMotion").toString())
        assertEquals(setOf("scene", "ribbon", "dust", "petal"), astral.getValue("fx").jsonObject.keys)
        assertEquals("standard", root.getValue("lumiere_folio").jsonObject.getValue("auraIntensity").jsonPrimitive.content)
        val bg = root.getValue("background_store").jsonObject
        assertEquals("theme", bg.getValue("global").jsonObject.getValue("mode").jsonPrimitive.content)
        assertTrue(bg.getValue("overrides").jsonObject.isEmpty())
    }

    @Test
    fun roundTripPreservesBothDomainsAndNullableOverridesAcrossSwitches() {
        val custom = BgConfig(
            BgMode.CUSTOM, "bg_global.webp", 1.25f, -2f, 4f, 35f, 3f,
            LumMetrics(0.5f, 0.4f, 0.6f, 0.28f),
        )
        val config = ThemeConfig(
            ThemeId.ASTRAL,
            AstralConfig(AstralVariant.DAWN, AstralFx(false, true, false, true), chibiMotion = false),
            FolioConfig(AuraIntensity.STRONG),
            BackgroundStore(custom, mapOf("lumiere_folio" to BgConfig(), "elyms_astral" to null)),
        )
        assertTrue(store().write(config))
        assertEquals(config, store().read())
        val switched = store().read().copy(currentThemeId = ThemeId.FOLIO, folio = FolioConfig(AuraIntensity.WEAK))
        assertTrue(store().write(switched))
        assertEquals(config.astral, store().read().astral)
        assertEquals(config.backgroundStore, store().read().backgroundStore)
        assertEquals(switched, store().read())
        assertFalse(folder.root.resolve("theme.json.tmp").exists())
    }

    @Test
    fun corruptOrUnknownValuesFallBackAndNextSaveRepairsFile() {
        for (value in listOf("{", "null", """{"currentThemeId":"invalid"}""", """{"elyms_astral":{"variant":"?"}}""")) {
            file.writeText(value)
            assertEquals(ThemeConfig(), store().read())
        }
        val valid = ThemeConfig(ThemeId.ASTRAL)
        assertTrue(store().write(valid))
        assertEquals(valid, store().read())
    }

    @Test
    fun failedReplacementPreservesPreviousFile() {
        val saved = ThemeConfig(ThemeId.ASTRAL)
        assertTrue(store().write(saved))
        folder.newFolder("theme.json.tmp")
        assertFalse(store().write(ThemeConfig()))
        assertEquals(saved, store().read())
    }
}
