package my.elyms.music.playback

import kotlin.math.abs

internal class Seek {
    data class Target(val sequence: Long, val positionMs: Long)

    private var sequence = 0L
    private var latest: Target? = null

    fun request(positionMs: Long, durationMs: Long?): Target {
        val end = durationMs?.takeIf { it >= 0 } ?: Long.MAX_VALUE
        return Target(++sequence, positionMs.coerceIn(0, end)).also { latest = it }
    }

    fun cancel() { latest = null }

    fun consume(target: Target): Long? {
        if (latest != target) return null
        cancel()
        return target.positionMs
    }

    companion object {
        fun deviationMs(targetMs: Long, firstOutputMs: Long): Long {
            require(targetMs >= 0 && firstOutputMs >= 0)
            return abs(firstOutputMs - targetMs)
        }

        fun withinTolerance(targetMs: Long, firstOutputMs: Long) =
            deviationMs(targetMs, firstOutputMs) <= 200
    }
}
