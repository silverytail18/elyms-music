package my.elyms.music.ui.player.motion

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class HighRefreshPolicyTest {

    @Test
    fun enterRequestsHighRefreshAndLeaveRestoresDefault() {
        val recorded = mutableListOf<RefreshRateRequest>()
        val target = RefreshRateRequest.PreferHighRefresh(
            preferredModeId = 2,
            preferredRefreshRateHz = 120f,
        )
        val requester = HighRefreshRequester(
            sink = HighRefreshSink { recorded += it },
            targetRequestProvider = { target },
        )

        assertFalse(requester.isHighRefreshActive)

        requester.onScreenVisible()
        assertTrue(requester.isHighRefreshActive)
        assertEquals(listOf<RefreshRateRequest>(target), recorded)

        requester.onScreenHidden()
        assertFalse(requester.isHighRefreshActive)
        assertEquals(
            listOf(target, RefreshRateRequest.SystemDefault),
            recorded,
        )
    }

    @Test
    fun repeatedVisibleAndHiddenCallsAreIdempotent() {
        val recorded = mutableListOf<RefreshRateRequest>()
        val target = RefreshRateRequest.PreferHighRefresh(
            preferredModeId = 3,
            preferredRefreshRateHz = 120f,
        )
        val requester = HighRefreshRequester(
            sink = HighRefreshSink { recorded += it },
            targetRequestProvider = { target },
        )

        // Hidden before visible is a no-op.
        requester.onScreenHidden()
        assertTrue(recorded.isEmpty())

        // Repeated visible only dispatches once.
        requester.onScreenVisible()
        requester.onScreenVisible()
        requester.onScreenVisible()
        assertEquals(1, recorded.size)
        assertEquals(target, recorded.single())

        // Repeated hidden only restores once.
        requester.onScreenHidden()
        requester.onScreenHidden()
        assertEquals(2, recorded.size)
        assertEquals(RefreshRateRequest.SystemDefault, recorded.last())

        // Re-entering requests again cleanly.
        requester.onScreenVisible()
        assertEquals(3, recorded.size)
        assertEquals(target, recorded.last())
    }

    @Test
    fun systemDefaultTargetFromProviderDoesNotActivateOrWriteSink() {
        val recorded = mutableListOf<RefreshRateRequest>()
        val requester = HighRefreshRequester(
            sink = HighRefreshSink { recorded += it },
            targetRequestProvider = { RefreshRateRequest.SystemDefault },
        )

        requester.onScreenVisible()
        assertFalse(requester.isHighRefreshActive)
        assertTrue(recorded.isEmpty())

        requester.onScreenHidden()
        assertTrue(recorded.isEmpty())
    }

    @Test
    fun selectBestHighRefreshModePicksHighestMatchingResolutionMode() {
        val modes = listOf(
            DisplayModeCandidate(modeId = 1, physicalWidth = 1440, physicalHeight = 3200, refreshRateHz = 60f),
            DisplayModeCandidate(modeId = 2, physicalWidth = 1440, physicalHeight = 3200, refreshRateHz = 90f),
            DisplayModeCandidate(modeId = 3, physicalWidth = 1440, physicalHeight = 3200, refreshRateHz = 120f),
            // Higher refresh rate but mismatched resolution must be ignored.
            DisplayModeCandidate(modeId = 4, physicalWidth = 1080, physicalHeight = 2400, refreshRateHz = 144f),
        )

        val selected = selectBestHighRefreshMode(
            currentWidth = 1440,
            currentHeight = 3200,
            supportedModes = modes,
        )

        assertEquals(modes[2], selected)
    }

    @Test
    fun selectBestHighRefreshModeReturnsNullWhenOnlyStandardModesAvailable() {
        val modes = listOf(
            DisplayModeCandidate(modeId = 1, physicalWidth = 1440, physicalHeight = 3200, refreshRateHz = 60f),
        )

        assertNull(
            selectBestHighRefreshMode(
                currentWidth = 1440,
                currentHeight = 3200,
                supportedModes = modes,
            ),
        )
        assertNull(
            selectBestHighRefreshMode(
                currentWidth = 1440,
                currentHeight = 3200,
                supportedModes = emptyList(),
            ),
        )
    }
}
