package my.elyms.music.ui.player.motion

import my.elyms.music.domain.PlayerPhase
import my.elyms.music.ui.player.FakePlayerPort
import my.elyms.music.ui.player.PlayerPortCommand
import my.elyms.music.ui.player.PlayerUiController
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

    @Test
    fun modeQueryFailureIsIsolatedLeavesPlayerSubscriptionHealthyAndRetriesSuccessfully() {
        val port = FakePlayerPort.samplePlaying()
        val playerController = PlayerUiController(port = port)
        playerController.start()
        try {
            var queryAttempts = 0
            val recorded = mutableListOf<RefreshRateRequest>()
            val failures = mutableListOf<HighRefreshFailurePhase>()
            val target = RefreshRateRequest.PreferHighRefresh(
                preferredModeId = 3,
                preferredRefreshRateHz = 120f,
            )

            val requester = HighRefreshRequester(
                sink = HighRefreshSink { recorded += it },
                targetRequestProvider = {
                    queryAttempts += 1
                    if (queryAttempts == 1) {
                        throw IllegalStateException("Display mode query failed")
                    }
                    target
                },
                onFailure = { phase, _ -> failures += phase },
            )

            // 1st attempt fails during mode query -> isolated, inactive, sink not touched.
            assertFalse(requester.onScreenVisible())
            assertFalse(requester.isHighRefreshActive)
            assertTrue(recorded.isEmpty())
            assertEquals(listOf(HighRefreshFailurePhase.QUERY_MODE), failures)

            // Player subscription and commands remain completely unaffected.
            assertEquals(1, port.activeObserverCount)
            port.advancePosition(60_000L)
            assertEquals(60_000L, playerController.state.value.progress.positionMs)
            assertTrue(playerController.togglePlayPause())
            assertEquals(listOf<PlayerPortCommand>(PlayerPortCommand.Pause), port.recordedCommands)

            // Retry succeeds cleanly.
            assertTrue(requester.onScreenVisible())
            assertTrue(requester.isHighRefreshActive)
            assertEquals(listOf<RefreshRateRequest>(target), recorded)
        } finally {
            playerController.close()
        }
    }

    @Test
    fun applyWriteFailureIsIsolatedKeepsInactiveStateLeavesPlayerHealthyAndRetriesSuccessfully() {
        val port = FakePlayerPort.samplePlaying()
        val playerController = PlayerUiController(port = port)
        playerController.start()
        try {
            var applyAttempts = 0
            val succeeded = mutableListOf<RefreshRateRequest>()
            val failures = mutableListOf<HighRefreshFailurePhase>()
            val target = RefreshRateRequest.PreferHighRefresh(
                preferredModeId = 2,
                preferredRefreshRateHz = 120f,
            )

            val requester = HighRefreshRequester(
                sink = HighRefreshSink { request ->
                    if (request is RefreshRateRequest.PreferHighRefresh) {
                        applyAttempts += 1
                        if (applyAttempts == 1) {
                            throw SecurityException("Window attributes write rejected")
                        }
                    }
                    succeeded += request
                },
                targetRequestProvider = { target },
                onFailure = { phase, _ -> failures += phase },
            )

            // 1st apply fails -> exception isolated, state remains inactive so retry is possible.
            assertFalse(requester.onScreenVisible())
            assertFalse(requester.isHighRefreshActive)
            assertTrue(succeeded.isEmpty())
            assertEquals(listOf(HighRefreshFailurePhase.APPLY_HIGH_REFRESH), failures)

            // Player subscription & state updates stay healthy.
            assertEquals(1, port.activeObserverCount)
            port.advancePhase(PlayerPhase.Paused)
            assertFalse(playerController.state.value.controls.isPlaying)
            assertTrue(playerController.togglePlayPause())
            assertEquals(listOf<PlayerPortCommand>(PlayerPortCommand.Play), port.recordedCommands)

            // Retry succeeds and marks active; subsequent hide restores default.
            assertTrue(requester.onScreenVisible())
            assertTrue(requester.isHighRefreshActive)
            assertEquals(listOf<RefreshRateRequest>(target), succeeded)

            assertTrue(requester.onScreenHidden())
            assertFalse(requester.isHighRefreshActive)
            assertEquals(listOf(target, RefreshRateRequest.SystemDefault), succeeded)
        } finally {
            playerController.close()
        }
    }

    @Test
    fun restoreWriteFailureIsIsolatedPreservesRetryOpportunityLeavesPlayerHealthyAndRetriesSuccessfully() {
        val port = FakePlayerPort.samplePlaying()
        val playerController = PlayerUiController(port = port)
        playerController.start()
        try {
            var restoreAttempts = 0
            val succeeded = mutableListOf<RefreshRateRequest>()
            val failures = mutableListOf<HighRefreshFailurePhase>()
            val target = RefreshRateRequest.PreferHighRefresh(
                preferredModeId = 4,
                preferredRefreshRateHz = 120f,
            )

            val requester = HighRefreshRequester(
                sink = HighRefreshSink { request ->
                    if (request is RefreshRateRequest.SystemDefault) {
                        restoreAttempts += 1
                        if (restoreAttempts == 1) {
                            throw RuntimeException("Window restore failed on pause")
                        }
                    }
                    succeeded += request
                },
                targetRequestProvider = { target },
                onFailure = { phase, _ -> failures += phase },
            )

            assertTrue(requester.onScreenVisible())
            assertTrue(requester.isHighRefreshActive)

            // 1st restore fails -> exception isolated AND active stays true so retry is NOT swallowed.
            assertFalse(requester.onScreenHidden())
            assertTrue(requester.isHighRefreshActive)
            assertEquals(listOf(HighRefreshFailurePhase.RESTORE_DEFAULT), failures)
            assertEquals(listOf<RefreshRateRequest>(target), succeeded)

            // Player subscription continues receiving updates without interruption.
            assertEquals(1, port.activeObserverCount)
            port.advancePosition(90_000L)
            assertEquals(90_000L, playerController.state.value.progress.positionMs)

            // Subsequent hide/stop/dispose retries restore and succeeds.
            assertTrue(requester.onScreenHidden())
            assertFalse(requester.isHighRefreshActive)
            assertEquals(listOf(target, RefreshRateRequest.SystemDefault), succeeded)

            // Once restored, further hide calls are idempotent no-ops.
            assertTrue(requester.onScreenHidden())
            assertEquals(2, succeeded.size)
        } finally {
            playerController.close()
        }
    }

    @Test
    fun onFailureCallbackExceptionDoesNotEscapeHighRefreshBoundary() {
        val requester = HighRefreshRequester(
            sink = HighRefreshSink { throw RuntimeException("Write failed") },
            targetRequestProvider = { RefreshRateRequest.PreferHighRefresh(1, 120f) },
            onFailure = { _, _ -> throw IllegalStateException("Logger failed") },
        )

        assertFalse(requester.onScreenVisible())
        assertFalse(requester.isHighRefreshActive)
    }
}
