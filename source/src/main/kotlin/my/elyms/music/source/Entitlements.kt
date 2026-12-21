package my.elyms.music.source

import my.elyms.music.domain.*

internal class Metadata(
    val song: String, val media: String, val type: Int,
    val paid: Boolean, val removed: Boolean, val regionDenied: Boolean,
    val sizes: Map<Quality, Long?>, val preview: Availability.Preview?
)

internal sealed interface Plan {
    class Request(val grant: Availability) : Plan
    class Stop(val reason: Refusal) : Plan
}

// The production guest has only standard access. Higher ceilings require an explicit grant.
internal fun select(track: Metadata, preferred: Quality, ceiling: Quality = Quality.STANDARD): Plan {
    if (track.regionDenied) return Plan.Stop(Refusal.REGION)
    if (track.removed) return Plan.Stop(Refusal.REMOVED)
    if (track.paid) return track.preview?.let { Plan.Request(it) } ?: Plan.Stop(Refusal.PAYMENT)
    val start = minOf(preferred, ceiling)
    for (tier in Quality.entries.reversed()) {
        if (tier > start || track.sizes[tier] == 0L) continue
        val reason = when {
            tier < start -> Downgrade.TIER_UNAVAILABLE
            tier < preferred -> Downgrade.ACCOUNT_LIMIT
            else -> null
        }
        return Plan.Request(Availability.Full(tier, reason))
    }
    return Plan.Stop(Refusal.MISSING)
}
