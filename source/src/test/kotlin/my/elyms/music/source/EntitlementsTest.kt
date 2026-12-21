package my.elyms.music.source

import my.elyms.music.domain.*
import org.junit.Assert.*
import org.junit.Test

class EntitlementsTest {
    private fun track(paid: Boolean = false, removed: Boolean = false, region: Boolean = false,
        preview: Availability.Preview? = null) = Metadata("demo", "media", 0, paid, removed, region,
        mapOf(Quality.SQ to 0L, Quality.HQ to 12L, Quality.STANDARD to 8L), preview)

    @Test fun limitsAndMissingTiers() {
        val guest = select(track(), Quality.SQ) as Plan.Request
        assertEquals(Availability.Full(Quality.STANDARD, Downgrade.ACCOUNT_LIMIT), guest.grant)
        val allowed = select(track(), Quality.SQ, Quality.SQ) as Plan.Request
        assertEquals(Availability.Full(Quality.HQ, Downgrade.TIER_UNAVAILABLE), allowed.grant)
    }

    @Test fun restrictionsPrecedePreview() {
        val clip = Availability.Preview(100, 250)
        assertEquals(Refusal.REGION, (select(track(true, true, true, clip), Quality.SQ) as Plan.Stop).reason)
        assertEquals(Refusal.REMOVED, (select(track(removed = true), Quality.SQ) as Plan.Stop).reason)
        assertEquals(Refusal.PAYMENT, (select(track(true), Quality.SQ) as Plan.Stop).reason)
        assertEquals(clip, (select(track(true, preview = clip), Quality.SQ) as Plan.Request).grant)
        assertTrue((select(track(preview = clip), Quality.SQ) as Plan.Request).grant is Availability.Full)
    }
}
