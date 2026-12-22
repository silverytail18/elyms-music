package my.elyms.music.ui.player.motion

/**
 * Pure Kotlin motion timing constants and per-level presentation specs aligned with SYNTHESIS §5.
 *
 * Note: AGSL cover-flow shader implementation and device frame-rate verification belong to E6
 * (T19/T20); E5 defines the timing contract, state-driven cover rotation math, and deterministic
 * cover palette mapping.
 */
object PlayerMotionSpec {
    /** Mini-bar -> player expand transition duration in milliseconds (§5). */
    const val EXPAND_DURATION_MS: Int = 340

    /** Player -> mini-bar collapse transition duration in milliseconds (§5). */
    const val COLLAPSE_DURATION_MS: Int = 260

    /** Auxiliary cross-fade duration paired with Level 0 container transition in milliseconds. */
    const val LEVEL_0_AUXILIARY_FADE_DURATION_MS: Int = 160

    /** Auxiliary cross-fade duration paired with Level 1 container transition in milliseconds. */
    const val LEVEL_1_AUXILIARY_FADE_DURATION_MS: Int = 140

    /** Level 3 solid background and container opacity-only fade duration in milliseconds (§5). */
    const val LEVEL_3_FADE_DURATION_MS: Int = 120

    /** Track-switch background palette crossfade duration in milliseconds (§5). */
    const val TRACK_CROSSFADE_DURATION_MS: Int = 520

    /** Background drift cycle period in milliseconds (§5: 14 s). */
    const val BACKGROUND_FLOW_PERIOD_MS: Long = 14_000L

    /** Slow vinyl-like cover rotation angular velocity (18 deg/s => 20 s per full turn). */
    const val COVER_ROTATION_DEG_PER_SEC: Float = 18f

    /** Damping ratio for Level 0 shared-element/bounds spring expand transition. */
    const val LEVEL_0_SPRING_DAMPING_RATIO: Float = 0.82f

    /** Stiffness for Level 0 shared-element/bounds spring expand transition. */
    const val LEVEL_0_SPRING_STIFFNESS: Float = 400f

    /** Stable shared-bounds key linking the mini-bar slot and full-screen player slot. */
    const val SHARED_CONTAINER_KEY: String = "elyms_player_expandable_container"

    /** Stable shared-element key prefix linking the mini-bar cover and full-screen hero cover. */
    const val SHARED_COVER_KEY_PREFIX: String = "elyms_player_shared_cover:"
}

/**
 * Deterministic shared-element key pairing the mini-bar cover and player hero cover for a track.
 */
fun resolveSharedCoverElementKey(coverKey: String?): String =
    "${PlayerMotionSpec.SHARED_COVER_KEY_PREFIX}${coverKey?.trim().orEmpty()}"

/**
 * Result of converting a frame nanosecond delta into whole elapsed milliseconds plus carried
 * sub-millisecond remainder so high-refresh frames (e.g. 120 Hz = 8.33 ms) do not lose time to
 * per-frame integer truncation.
 */
data class FrameDeltaAccumulation(
    val elapsedMs: Long,
    val remainderNanos: Long,
)

/**
 * Accumulates [deltaNanos] with [remainderNanos] into whole milliseconds and remaining nanoseconds.
 */
fun accumulateFrameMillis(
    deltaNanos: Long,
    remainderNanos: Long = 0L,
): FrameDeltaAccumulation {
    val safeDelta = deltaNanos.coerceAtLeast(0L)
    val safeRemainder = remainderNanos.coerceAtLeast(0L)
    val totalNanos = safeDelta + safeRemainder
    return FrameDeltaAccumulation(
        elapsedMs = totalNanos / 1_000_000L,
        remainderNanos = totalNanos % 1_000_000L,
    )
}

/**
 * Presentation capabilities derived from a single [AnimationLevel] switch.
 */
data class LevelMotionConfig(
    val level: AnimationLevel,
    val expandDurationMs: Int,
    val collapseDurationMs: Int,
    val useSpringTransition: Boolean,
    val sharedElementTransitionEnabled: Boolean,
    val coverRotationEnabled: Boolean,
    val backgroundFlowEnabled: Boolean,
    val useStaticCoverBackdrop: Boolean,
    val useSolidFadeOnly: Boolean,
)

/**
 * Pure mapping from [AnimationLevel] to [LevelMotionConfig].
 */
fun motionConfigFor(level: AnimationLevel): LevelMotionConfig = when (level) {
    AnimationLevel.LEVEL_0 -> LevelMotionConfig(
        level = AnimationLevel.LEVEL_0,
        expandDurationMs = PlayerMotionSpec.EXPAND_DURATION_MS,
        collapseDurationMs = PlayerMotionSpec.COLLAPSE_DURATION_MS,
        useSpringTransition = true,
        sharedElementTransitionEnabled = true,
        coverRotationEnabled = true,
        backgroundFlowEnabled = true,
        useStaticCoverBackdrop = false,
        useSolidFadeOnly = false,
    )

    AnimationLevel.LEVEL_1 -> LevelMotionConfig(
        level = AnimationLevel.LEVEL_1,
        expandDurationMs = PlayerMotionSpec.EXPAND_DURATION_MS,
        collapseDurationMs = PlayerMotionSpec.COLLAPSE_DURATION_MS,
        useSpringTransition = false,
        sharedElementTransitionEnabled = true,
        coverRotationEnabled = false,
        backgroundFlowEnabled = false,
        useStaticCoverBackdrop = false,
        useSolidFadeOnly = false,
    )

    AnimationLevel.LEVEL_2 -> LevelMotionConfig(
        level = AnimationLevel.LEVEL_2,
        expandDurationMs = 0,
        collapseDurationMs = 0,
        useSpringTransition = false,
        sharedElementTransitionEnabled = false,
        coverRotationEnabled = false,
        backgroundFlowEnabled = false,
        useStaticCoverBackdrop = true,
        useSolidFadeOnly = false,
    )

    AnimationLevel.LEVEL_3 -> LevelMotionConfig(
        level = AnimationLevel.LEVEL_3,
        expandDurationMs = PlayerMotionSpec.LEVEL_3_FADE_DURATION_MS,
        collapseDurationMs = PlayerMotionSpec.LEVEL_3_FADE_DURATION_MS,
        useSpringTransition = false,
        sharedElementTransitionEnabled = false,
        coverRotationEnabled = false,
        backgroundFlowEnabled = false,
        useStaticCoverBackdrop = false,
        useSolidFadeOnly = true,
    )
}

/**
 * Pure state-driven rotation integrator for the player cover.
 *
 * - Advances smoothly only when [level] enables cover rotation ([AnimationLevel.LEVEL_0])
 *   and [isPlaying] is true.
 * - Freezes at [currentDegrees] when paused or when degraded below [AnimationLevel.LEVEL_0].
 * - Driven strictly by UI frame deltas, never coupled to the playback clock or playback commands.
 */
fun advanceCoverRotation(
    currentDegrees: Float,
    deltaMs: Long,
    isPlaying: Boolean,
    level: AnimationLevel,
    degreesPerSecond: Float = PlayerMotionSpec.COVER_ROTATION_DEG_PER_SEC,
): Float {
    val normalizedCurrent = normalizeDegrees(currentDegrees)
    if (!isPlaying || !motionConfigFor(level).coverRotationEnabled || deltaMs <= 0L) {
        return normalizedCurrent
    }
    val deltaDegrees = (deltaMs.toFloat() / 1_000f) * degreesPerSecond
    return normalizeDegrees(normalizedCurrent + deltaDegrees)
}

private fun normalizeDegrees(degrees: Float): Float {
    if (!degrees.isFinite()) return 0f
    val mod = degrees % 360f
    return if (mod < 0f) mod + 360f else mod
}

/**
 * Pure ARGB two-color palette representation for cover-derived player backgrounds.
 */
data class CoverPaletteArgb(
    val primaryArgb: Long,
    val secondaryArgb: Long,
)

/**
 * Curated restrained palette pairs (aligned with SYNTHESIS §5 muted aesthetic) keyed deterministically
 * by local `coverKey`. No network requests or bitmap decoding occur here.
 */
private val DEFAULT_COVER_PALETTES: List<CoverPaletteArgb> = listOf(
    // Pine teal & misty sage
    CoverPaletteArgb(primaryArgb = 0xFF1E5B53L, secondaryArgb = 0xFF394F64L),
    // Warm slate & dusk rose
    CoverPaletteArgb(primaryArgb = 0xFF474E68L, secondaryArgb = 0xFF6B4E5AL),
    // Cedar amber & muted moss
    CoverPaletteArgb(primaryArgb = 0xFF6A523CL, secondaryArgb = 0xFF3D594CL),
    // Deep fjord & twilight indigo
    CoverPaletteArgb(primaryArgb = 0xFF284B63L, secondaryArgb = 0xFF3F3D66L),
    // Terracotta dusk & stone blue
    CoverPaletteArgb(primaryArgb = 0xFF6E473BL, secondaryArgb = 0xFF435361L),
    // Quiet eucalyptus & ink slate
    CoverPaletteArgb(primaryArgb = 0xFF2F5D50L, secondaryArgb = 0xFF2C3E50L),
)

/**
 * Deterministically maps a local [coverKey] to a two-color [CoverPaletteArgb].
 *
 * - When [coverKey] is null or blank, falls back to theme-derived [fallbackPrimaryArgb] and
 *   [fallbackSecondaryArgb].
 * - Explicit [overrides] take precedence when provided.
 */
fun resolveCoverPaletteArgb(
    coverKey: String?,
    fallbackPrimaryArgb: Long,
    fallbackSecondaryArgb: Long,
    overrides: Map<String, CoverPaletteArgb> = emptyMap(),
): CoverPaletteArgb {
    val trimmed = coverKey?.trim()
    if (trimmed.isNullOrEmpty()) {
        return CoverPaletteArgb(
            primaryArgb = fallbackPrimaryArgb,
            secondaryArgb = fallbackSecondaryArgb,
        )
    }
    overrides[trimmed]?.let { return it }
    val index = stableHashIndex(trimmed, DEFAULT_COVER_PALETTES.size)
    return DEFAULT_COVER_PALETTES[index]
}

private fun stableHashIndex(key: String, bucketCount: Int): Int {
    var hash = 0x811C9DC5.toInt()
    for (ch in key) {
        hash = hash xor ch.code
        hash *= 0x01000193
    }
    return (hash and 0x7FFFFFFF) % bucketCount
}
