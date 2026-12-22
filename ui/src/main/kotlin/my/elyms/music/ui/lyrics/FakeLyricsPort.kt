package my.elyms.music.ui.lyrics

import my.elyms.music.domain.AccountScope
import my.elyms.music.domain.LyricLine
import my.elyms.music.domain.LyricsDocument
import my.elyms.music.domain.LyricsError
import my.elyms.music.domain.LyricsPort
import my.elyms.music.domain.LyricsResult
import my.elyms.music.domain.Snapshot
import my.elyms.music.domain.TimedLine
import my.elyms.music.domain.TimedWord

/**
 * Recorded invocation against [FakeLyricsPort] for JVM unit test assertions.
 */
data class LyricsPortRequest(
    val scope: AccountScope,
    val trackId: Long,
)

/**
 * In-memory fake [LyricsPort] for Compose previews and JVM unit tests.
 *
 * Follows the same pattern as `FakePlayerPort` / `FakeCatalogPort` / `FakeQueuePort`:
 * - Records every `(scope, trackId)` invocation in [recordedRequests].
 * - Supports per-`(scope, trackId)` results, per-`trackId` fallback results, and a custom
 *   suspending [handler] (ideal for `CompletableDeferred` out-of-order/cancellation tests).
 * - Uses strictly synthetic placeholder lyrics and never performs real network or account I/O.
 */
class FakeLyricsPort(
    private val defaultResult: LyricsResult = LyricsResult.NoLyrics,
    var handler: (suspend (AccountScope, Long) -> LyricsResult)? = null,
) : LyricsPort {

    private val resultsByScopeAndTrack = mutableMapOf<Pair<AccountScope, Long>, LyricsResult>()
    private val resultsByTrack = mutableMapOf<Long, LyricsResult>()
    private val requests = mutableListOf<LyricsPortRequest>()

    val recordedRequests: List<LyricsPortRequest>
        get() = requests.toList()

    fun clearRecordedRequests() {
        requests.clear()
    }

    fun setResult(trackId: Long, result: LyricsResult) {
        resultsByTrack[trackId] = result
    }

    fun setResult(scope: AccountScope, trackId: Long, result: LyricsResult) {
        resultsByScopeAndTrack[scope to trackId] = result
    }

    fun removeResult(trackId: Long) {
        resultsByTrack.remove(trackId)
    }

    override suspend fun lyrics(scope: AccountScope, trackId: Long): LyricsResult {
        requests += LyricsPortRequest(scope = scope, trackId = trackId)
        handler?.let { custom ->
            return custom(scope, trackId)
        }
        resultsByScopeAndTrack[scope to trackId]?.let { return it }
        resultsByTrack[trackId]?.let { return it }
        return defaultResult
    }

    companion object {
        const val SAMPLE_WORD_TIMED_TRACK_ID: Long = 1001L
        const val SAMPLE_INSTRUMENTAL_TRACK_ID: Long = 1002L
        const val SAMPLE_NO_LYRICS_TRACK_ID: Long = 1003L
        const val SAMPLE_NETWORK_ERROR_TRACK_ID: Long = 1004L

        fun sampleDocument(
            scope: AccountScope = DEFAULT_PUBLIC_LYRICS_SCOPE,
            trackId: Long = SAMPLE_WORD_TIMED_TRACK_ID,
        ): LyricsDocument = LyricsDocument(
            scope = scope,
            trackId = trackId,
            original = Snapshot(
                listOf(
                    LyricLine(
                        startMs = 2_000L,
                        text = "风吹过寂静的夜空",
                        words = Snapshot(
                            listOf(
                                TimedWord(2_000L, 2_500L, "风"),
                                TimedWord(2_500L, 3_200L, "吹过"),
                                TimedWord(3_200L, 4_000L, "寂静的"),
                                TimedWord(4_000L, 5_000L, "夜空"),
                            ),
                        ),
                    ),
                    LyricLine(
                        startMs = 6_000L,
                        text = "星光落在未眠的窗台",
                        words = Snapshot(
                            listOf(
                                TimedWord(6_000L, 6_800L, "星光"),
                                TimedWord(6_800L, 7_600L, "落在"),
                                TimedWord(7_600L, 8_600L, "未眠的"),
                                TimedWord(8_600L, 9_800L, "窗台"),
                            ),
                        ),
                    ),
                    LyricLine(
                        startMs = 11_000L,
                        text = "沿着旋律驶向远方",
                        words = Snapshot(
                            listOf(
                                TimedWord(11_000L, 12_000L, "沿着"),
                                TimedWord(12_000L, 13_000L, "旋律"),
                                TimedWord(13_000L, 14_200L, "驶向"),
                                TimedWord(14_200L, 15_500L, "远方"),
                            ),
                        ),
                    ),
                    LyricLine(
                        startMs = 17_000L,
                        text = "直到天明也未曾停歇",
                        words = Snapshot(emptyList()), // line-level fallback example
                    ),
                ),
            ),
            translation = Snapshot(
                listOf(
                    TimedLine(2_000L, "Wind drifts across the quiet night sky"),
                    TimedLine(6_000L, "Starlight rests upon the sleepless sill"),
                    TimedLine(11_000L, "Sailing afar along the melody"),
                    TimedLine(17_000L, "Never resting until dawn arrives"),
                ),
            ),
            romanization = Snapshot(
                listOf(
                    TimedLine(2_000L, "feng chui guo ji jing de ye kong"),
                    TimedLine(6_000L, "xing guang luo zai wei mian de chuang tai"),
                    TimedLine(11_000L, "yan zhe xuan lv shi xiang yuan fang"),
                    TimedLine(17_000L, "zhi dao tian ming ye wei ceng ting xie"),
                ),
            ),
        )

        fun sample(scope: AccountScope = DEFAULT_PUBLIC_LYRICS_SCOPE): FakeLyricsPort =
            FakeLyricsPort().apply {
                setResult(
                    scope = scope,
                    trackId = SAMPLE_WORD_TIMED_TRACK_ID,
                    result = LyricsResult.Available(sampleDocument(scope, SAMPLE_WORD_TIMED_TRACK_ID)),
                )
                setResult(SAMPLE_INSTRUMENTAL_TRACK_ID, LyricsResult.Instrumental)
                setResult(SAMPLE_NO_LYRICS_TRACK_ID, LyricsResult.NoLyrics)
                setResult(SAMPLE_NETWORK_ERROR_TRACK_ID, LyricsResult.Failed(LyricsError.NETWORK))
            }
    }
}
