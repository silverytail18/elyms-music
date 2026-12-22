package my.elyms.music.ui.history

import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

private val TIME_FORMATTER: DateTimeFormatter = DateTimeFormatter.ofPattern("HH:mm", Locale.ROOT)
private val MONTH_DAY_FORMATTER: DateTimeFormatter = DateTimeFormatter.ofPattern("MM-dd", Locale.ROOT)
private val FULL_DATE_FORMATTER: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyy-MM-dd", Locale.ROOT)

/**
 * Pure relative-time formatter for local playback history timestamps.
 *
 * Rules (evaluated in [zoneId]):
 * - Any timestamp strictly after [nowMs] (including same-day future timestamps due to system clock rollback): "yyyy-MM-dd"
 * - Same calendar day as [nowMs] (and not after [nowMs]): "今天 HH:mm"
 * - Previous calendar day (including Dec 31 -> Jan 1 across year boundary): "昨天 HH:mm"
 * - Earlier date in the same calendar year: "MM-dd"
 * - Any date in a different calendar year: "yyyy-MM-dd"
 */
fun formatHistoryPlayedAt(
    playedAtMs: Long,
    nowMs: Long,
    zoneId: ZoneId = ZoneId.systemDefault(),
): String {
    val safePlayedAtMs = playedAtMs.coerceAtLeast(0L)
    val safeNowMs = nowMs.coerceAtLeast(0L)
    val playedZdt = Instant.ofEpochMilli(safePlayedAtMs).atZone(zoneId)
    val nowZdt = Instant.ofEpochMilli(safeNowMs).atZone(zoneId)
    val playedDate = playedZdt.toLocalDate()
    val nowDate = nowZdt.toLocalDate()

    return when {
        safePlayedAtMs > safeNowMs -> FULL_DATE_FORMATTER.format(playedZdt)
        playedDate == nowDate -> "今天 ${TIME_FORMATTER.format(playedZdt)}"
        playedDate == nowDate.minusDays(1) -> "昨天 ${TIME_FORMATTER.format(playedZdt)}"
        playedDate.isBefore(nowDate) && playedDate.year == nowDate.year ->
            MONTH_DAY_FORMATTER.format(playedZdt)
        else -> FULL_DATE_FORMATTER.format(playedZdt)
    }
}
