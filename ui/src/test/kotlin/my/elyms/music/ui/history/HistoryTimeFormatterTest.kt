package my.elyms.music.ui.history

import java.time.ZoneId
import java.time.ZonedDateTime
import org.junit.Assert.assertEquals
import org.junit.Test

class HistoryTimeFormatterTest {

    private val shanghai: ZoneId = ZoneId.of("Asia/Shanghai")
    private val utc: ZoneId = ZoneId.of("UTC")

    private fun epochMs(
        year: Int,
        month: Int,
        day: Int,
        hour: Int,
        minute: Int,
        second: Int = 0,
        zoneId: ZoneId = shanghai,
    ): Long = ZonedDateTime.of(year, month, day, hour, minute, second, 0, zoneId)
        .toInstant()
        .toEpochMilli()

    @Test
    fun formatsSameDayAsTodayWithHourAndMinute() {
        val nowMs = epochMs(2026, 12, 22, 18, 30)
        assertEquals(
            "今天 14:20",
            formatHistoryPlayedAt(
                playedAtMs = epochMs(2026, 12, 22, 14, 20),
                nowMs = nowMs,
                zoneId = shanghai,
            ),
        )
        assertEquals(
            "今天 00:00",
            formatHistoryPlayedAt(
                playedAtMs = epochMs(2026, 12, 22, 0, 0),
                nowMs = nowMs,
                zoneId = shanghai,
            ),
        )
    }

    @Test
    fun handlesCrossDayBoundaryAtMidnight() {
        val nowMs = epochMs(2026, 12, 22, 0, 0, 0)
        val yesterdayLastSecond = epochMs(2026, 12, 21, 23, 59, 59)
        assertEquals(
            "昨天 23:59",
            formatHistoryPlayedAt(
                playedAtMs = yesterdayLastSecond,
                nowMs = nowMs,
                zoneId = shanghai,
            ),
        )

        val twoDaysAgo = epochMs(2026, 12, 20, 23, 59, 59)
        assertEquals(
            "12-20",
            formatHistoryPlayedAt(
                playedAtMs = twoDaysAgo,
                nowMs = nowMs,
                zoneId = shanghai,
            ),
        )
    }

    @Test
    fun handlesCrossYearBoundaryForYesterdayAndOlderDates() {
        val newYearNow = epochMs(2026, 1, 1, 0, 1, 0)
        val dec31 = epochMs(2025, 12, 31, 23, 59, 0)
        val dec30 = epochMs(2025, 12, 30, 23, 59, 0)

        assertEquals(
            "昨天 23:59",
            formatHistoryPlayedAt(
                playedAtMs = dec31,
                nowMs = newYearNow,
                zoneId = shanghai,
            ),
        )
        assertEquals(
            "2025-12-30",
            formatHistoryPlayedAt(
                playedAtMs = dec30,
                nowMs = newYearNow,
                zoneId = shanghai,
            ),
        )
    }

    @Test
    fun handlesLeapYearAndSameYearEarlierDates() {
        val mar1 = epochMs(2024, 3, 1, 8, 0)
        val mar2 = epochMs(2024, 3, 2, 8, 0)
        val feb29 = epochMs(2024, 2, 29, 12, 5)

        assertEquals("昨天 12:05", formatHistoryPlayedAt(feb29, mar1, shanghai))
        assertEquals("02-29", formatHistoryPlayedAt(feb29, mar2, shanghai))
    }

    @Test
    fun handlesClockRollbackFutureDateSafely() {
        val nowMs = epochMs(2026, 6, 10, 14, 0)
        val sameInstant = epochMs(2026, 6, 10, 14, 0)
        val sameDayOneMsAhead = nowMs + 1L
        val sameDayFuture = epochMs(2026, 6, 10, 15, 0)
        val futureDay = epochMs(2026, 6, 12, 9, 30)
        val nextYear = epochMs(2027, 1, 1, 0, 0)

        assertEquals("今天 14:00", formatHistoryPlayedAt(sameInstant, nowMs, shanghai))
        assertEquals("2026-06-10", formatHistoryPlayedAt(sameDayOneMsAhead, nowMs, shanghai))
        assertEquals("2026-06-10", formatHistoryPlayedAt(sameDayFuture, nowMs, shanghai))
        assertEquals("2026-06-12", formatHistoryPlayedAt(futureDay, nowMs, shanghai))
        assertEquals("2027-01-01", formatHistoryPlayedAt(nextYear, nowMs, shanghai))
    }

    @Test
    fun respectsExplicitZoneIdAcrossUtcMidnight() {
        // 2026-12-21 16:30 UTC == 2026-12-22 00:30 Asia/Shanghai
        val playedAtMs = epochMs(2026, 12, 21, 16, 30, zoneId = utc)
        // 2026-12-22 01:00 UTC == 2026-12-22 09:00 Asia/Shanghai
        val nowMs = epochMs(2026, 12, 22, 1, 0, zoneId = utc)

        assertEquals("今天 00:30", formatHistoryPlayedAt(playedAtMs, nowMs, shanghai))
        assertEquals("昨天 16:30", formatHistoryPlayedAt(playedAtMs, nowMs, utc))
    }
}
