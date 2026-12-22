package my.elyms.music.ui.player.motion

import java.util.Collections
import java.util.concurrent.CountDownLatch
import java.util.concurrent.CyclicBarrier
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ManualFrameBudgetSourceExceptionTest {

    @Test
    fun throwingListenerOnWindow1DoesNotBlockListenerBOrReorderWindows() {
        val reportedErrors = mutableListOf<Pair<Long, String?>>()
        val source = ManualFrameBudgetSource(
            onListenerError = { window, error ->
                reportedErrors.add(window.windowId to error.message)
            },
        )
        val trace = mutableListOf<String>()
        val controller = MotionDegradationController(
            source = source,
            policy = DegradationPolicy(debounceWindowCount = 2),
        )

        val listenerA = source.observeWindows { window ->
            trace.add("A:${window.windowId}:enter")
            if (window.windowId == 1L) {
                throw IllegalStateException("A failed on window 1")
            }
            trace.add("A:${window.windowId}:exit")
        }
        controller.start()
        val listenerB = source.observeWindows { window ->
            trace.add("B:${window.windowId}")
        }

        try {
            val gpuBreach = MotionSignalSnapshot(gpuFrameTimeP95OverBudget = true)
            val w1 = source.emitWindow(gpuBreach)
            val w2 = source.emitWindow(gpuBreach)

            assertEquals(1L, w1.windowId)
            assertEquals(2L, w2.windowId)
            assertEquals(
                listOf(
                    "A:1:enter",
                    "B:1",
                    "A:2:enter",
                    "A:2:exit",
                    "B:2",
                ),
                trace,
            )
            assertEquals(AnimationLevel.LEVEL_1, controller.currentLevel)
            assertEquals(1L, source.listenerErrorCount)
            assertEquals(0L, source.errorCallbackFailureCount)
            assertEquals(listOf(1L to "A failed on window 1"), reportedErrors)
        } finally {
            listenerB.close()
            controller.close()
            listenerA.close()
        }
    }

    @Test
    fun throwingListenerRemainsSubscribedForSubsequentWindowsAndCountsAccurately() {
        val reportedErrors = mutableListOf<Pair<Long, String?>>()
        val source = ManualFrameBudgetSource(
            onListenerError = { window, error ->
                reportedErrors.add(window.windowId to error.message)
            },
        )
        val receivedByA = mutableListOf<Long>()
        val receivedByB = mutableListOf<Long>()

        val listenerA = source.observeWindows { window ->
            receivedByA.add(window.windowId)
            if (window.windowId == 1L || window.windowId == 3L) {
                throw IllegalStateException("A-${window.windowId}")
            }
        }
        val listenerB = source.observeWindows { window ->
            receivedByB.add(window.windowId)
            if (window.windowId == 2L) {
                throw IllegalArgumentException("B-${window.windowId}")
            }
        }

        try {
            source.emitWindow(MotionSignalSnapshot())
            source.emitWindow(MotionSignalSnapshot())
            source.emitWindow(MotionSignalSnapshot())

            assertEquals(listOf(1L, 2L, 3L), receivedByA)
            assertEquals(listOf(1L, 2L, 3L), receivedByB)
            assertEquals(3L, source.listenerErrorCount)
            assertEquals(0L, source.errorCallbackFailureCount)
            assertEquals(
                listOf(
                    1L to "A-1",
                    2L to "B-2",
                    3L to "A-3",
                ),
                reportedErrors,
            )
        } finally {
            listenerB.close()
            listenerA.close()
        }
    }

    @Test
    fun errorCallbackThrowingItselfDoesNotRecurseOrAbortDispatch() {
        val errorCallbackInvocations = AtomicInteger(0)
        val source = ManualFrameBudgetSource(
            onListenerError = { window, _ ->
                errorCallbackInvocations.incrementAndGet()
                throw IllegalStateException("onListenerError failed on ${window.windowId}")
            },
        )
        val receivedByA = mutableListOf<Long>()
        val receivedByB = mutableListOf<Long>()

        val listenerA = source.observeWindows { window ->
            receivedByA.add(window.windowId)
            throw RuntimeException("listener failure ${window.windowId}")
        }
        val listenerB = source.observeWindows { window ->
            receivedByB.add(window.windowId)
        }

        try {
            source.emitWindow(MotionSignalSnapshot())
            source.emitWindow(MotionSignalSnapshot())

            assertEquals(listOf(1L, 2L), receivedByA)
            assertEquals(listOf(1L, 2L), receivedByB)
            assertEquals(2, errorCallbackInvocations.get())
            assertEquals(2L, source.listenerErrorCount)
            assertEquals(2L, source.errorCallbackFailureCount)
        } finally {
            listenerB.close()
            listenerA.close()
        }
    }

    @Test
    fun replayPathAppliesSameExceptionIsolationAndDoesNotThrowToSubscriber() {
        val gpuBreach = MotionSignalSnapshot(gpuFrameTimeP95OverBudget = true)
        val reportedErrors = mutableListOf<Pair<Long, String?>>()
        val source = ManualFrameBudgetSource(
            initial = gpuBreach,
            onListenerError = { window, error ->
                reportedErrors.add(window.windowId to error.message)
            },
        )
        val trace = mutableListOf<String>()
        val controller = MotionDegradationController(
            source = source,
            policy = DegradationPolicy(debounceWindowCount = 2),
        )
        var listenerB: AutoCloseable? = null

        val listenerA = source.observeWindows { window ->
            trace.add("A:${window.windowId}:enter")
            if (window.windowId == 1L) {
                controller.start()
                listenerB = source.observeWindows { replayedOrLive ->
                    trace.add("B:${replayedOrLive.windowId}:enter")
                    if (replayedOrLive.windowId == 1L) {
                        throw IllegalStateException("B replay failure")
                    }
                    trace.add("B:${replayedOrLive.windowId}:exit")
                }
                source.emitWindow(gpuBreach)
                throw IllegalStateException("A replay failure")
            }
            trace.add("A:${window.windowId}:exit")
        }

        try {
            // Replay of ID 1 for A throws after queueing controller replay, B replay, and live ID 2.
            // Queue must finish B's replay of ID 1 (which also throws) and then deliver live ID 2
            // to A, controller, and B in strict non-nested FIFO order.
            assertEquals(
                listOf(
                    "A:1:enter",
                    "B:1:enter",
                    "A:2:enter",
                    "A:2:exit",
                    "B:2:enter",
                    "B:2:exit",
                ),
                trace,
            )
            assertEquals(AnimationLevel.LEVEL_1, controller.currentLevel)
            assertEquals(2L, source.listenerErrorCount)
            assertEquals(0L, source.errorCallbackFailureCount)
            assertEquals(
                listOf(
                    1L to "A replay failure",
                    1L to "B replay failure",
                ),
                reportedErrors,
            )
        } finally {
            listenerB?.close()
            controller.close()
            listenerA.close()
        }
    }

    @Test
    fun listenerSelfUnsubscribeAndPeerUnsubscribeCombinedWithException() {
        // Case 1: listener A closes itself inside callback and then throws.
        val selfSource = ManualFrameBudgetSource()
        val selfReceivedByA = mutableListOf<Long>()
        val selfReceivedByB = mutableListOf<Long>()
        var handleA: AutoCloseable? = null
        handleA = selfSource.observeWindows { window ->
            selfReceivedByA.add(window.windowId)
            if (window.windowId == 1L) {
                handleA?.close()
                throw IllegalStateException("A self-closed then threw")
            }
        }
        val handleB = selfSource.observeWindows { window ->
            selfReceivedByB.add(window.windowId)
        }
        try {
            selfSource.emitWindow(MotionSignalSnapshot())
            selfSource.emitWindow(MotionSignalSnapshot())

            assertEquals(listOf(1L), selfReceivedByA)
            assertEquals(listOf(1L, 2L), selfReceivedByB)
            assertEquals(1L, selfSource.listenerErrorCount)
        } finally {
            handleB.close()
            handleA?.close()
        }

        // Case 2: listener A closes peer B inside callback and then throws; C still receives all.
        val peerSource = ManualFrameBudgetSource()
        val peerReceivedByA = mutableListOf<Long>()
        val peerReceivedByB = mutableListOf<Long>()
        val peerReceivedByC = mutableListOf<Long>()
        var peerHandleB: AutoCloseable? = null
        val peerHandleA = peerSource.observeWindows { window ->
            peerReceivedByA.add(window.windowId)
            if (window.windowId == 1L) {
                peerHandleB?.close()
                throw IllegalStateException("A closed B then threw")
            }
        }
        peerHandleB = peerSource.observeWindows { window ->
            peerReceivedByB.add(window.windowId)
        }
        val peerHandleC = peerSource.observeWindows { window ->
            peerReceivedByC.add(window.windowId)
        }
        try {
            peerSource.emitWindow(MotionSignalSnapshot())
            peerSource.emitWindow(MotionSignalSnapshot())

            assertEquals(listOf(1L, 2L), peerReceivedByA)
            assertTrue(peerReceivedByB.isEmpty())
            assertEquals(listOf(1L, 2L), peerReceivedByC)
            assertEquals(1L, peerSource.listenerErrorCount)
        } finally {
            peerHandleC.close()
            peerHandleB?.close()
            peerHandleA.close()
        }
    }

    @Test
    fun reentrantEmitBeforeThrowDrainsImmediatelyInFifoOrderWithoutStall() {
        val source = ManualFrameBudgetSource()
        val gpuBreach = MotionSignalSnapshot(gpuFrameTimeP95OverBudget = true)
        val trace = mutableListOf<String>()
        var reentrantWindow: MotionSampleWindow? = null

        val listenerA = source.observeWindows { window ->
            trace.add("A:${window.windowId}:enter")
            if (window.windowId == 1L) {
                reentrantWindow = source.emitWindow(gpuBreach)
                throw IllegalStateException("A threw after reentrant emit")
            }
            trace.add("A:${window.windowId}:exit")
        }
        val controller = MotionDegradationController(
            source = source,
            policy = DegradationPolicy(debounceWindowCount = 2),
        )
        controller.start()
        val listenerB = source.observeWindows { window ->
            trace.add("B:${window.windowId}")
        }

        try {
            val first = source.emitWindow(gpuBreach)
            assertEquals(1L, first.windowId)
            assertEquals(2L, reentrantWindow?.windowId)

            // Without any additional emitWindow call, window 1 finished B/controller and queued
            // window 2 drained immediately in FIFO order.
            assertEquals(
                listOf(
                    "A:1:enter",
                    "B:1",
                    "A:2:enter",
                    "A:2:exit",
                    "B:2",
                ),
                trace,
            )
            assertEquals(AnimationLevel.LEVEL_1, controller.currentLevel)
            assertEquals(1L, source.listenerErrorCount)
        } finally {
            listenerB.close()
            controller.close()
            listenerA.close()
        }
    }

    @Test
    fun concurrentEmitWindowWithThrowingListenerAndReentrantEmitPreservesFifoWithoutLossOrDuplicates() {
        val reportedErrorIds = Collections.synchronizedList(mutableListOf<Long>())
        val source = ManualFrameBudgetSource(
            onListenerError = { window, _ ->
                reportedErrorIds.add(window.windowId)
            },
        )
        val inWindow1Latch = CountDownLatch(1)
        val concurrentEnqueuedLatch = CountDownLatch(1)
        val workersDoneLatch = CountDownLatch(2)
        val threadFailure = AtomicReference<Throwable?>(null)

        val trace = Collections.synchronizedList(mutableListOf<String>())
        val receivedByA = Collections.synchronizedList(mutableListOf<Long>())
        val receivedByB = Collections.synchronizedList(mutableListOf<Long>())
        val reentrantId = AtomicReference<Long?>(null)

        val listenerA = source.observeWindows { window ->
            receivedByA.add(window.windowId)
            trace.add("A:${window.windowId}:enter")
            if (window.windowId == 1L) {
                inWindow1Latch.countDown()
                val released = concurrentEnqueuedLatch.await(5, TimeUnit.SECONDS)
                if (!released) {
                    threadFailure.compareAndSet(null, AssertionError("Timed out waiting for concurrent enqueues"))
                }
                val reentrant = source.emitWindow(MotionSignalSnapshot(gpuFrameTimeP95OverBudget = true))
                reentrantId.set(reentrant.windowId)
                throw IllegalStateException("A failed on window 1 after reentrant emit")
            }
            if (window.windowId == 3L) {
                throw IllegalStateException("A failed on window 3")
            }
            trace.add("A:${window.windowId}:exit")
        }
        val controller = MotionDegradationController(
            source = source,
            policy = DegradationPolicy(debounceWindowCount = 2),
        )
        controller.start()
        val listenerB = source.observeWindows { window ->
            receivedByB.add(window.windowId)
            trace.add("B:${window.windowId}")
        }

        val workerIds = Collections.synchronizedList(mutableListOf<Long>())
        val t1 = Thread({
            try {
                source.emitWindow(MotionSignalSnapshot(gpuFrameTimeP95OverBudget = true))
            } catch (t: Throwable) {
                threadFailure.compareAndSet(null, t)
            }
        }, "emit-owner")

        fun spawnConcurrentProducer(name: String): Thread = Thread({
            try {
                assertTrue("Timed out waiting for window 1 dispatch", inWindow1Latch.await(5, TimeUnit.SECONDS))
                val emitted = source.emitWindow(MotionSignalSnapshot(gpuFrameTimeP95OverBudget = true))
                workerIds.add(emitted.windowId)
            } catch (t: Throwable) {
                threadFailure.compareAndSet(null, t)
            } finally {
                workersDoneLatch.countDown()
            }
        }, name)

        val t2 = spawnConcurrentProducer("emit-concurrent-1")
        val t3 = spawnConcurrentProducer("emit-concurrent-2")

        try {
            t1.start()
            t2.start()
            t3.start()

            // Wait deterministically for both concurrent emitWindow calls to enqueue and return
            // while t1 is still paused inside listener A for window 1.
            assertTrue("Timed out waiting for concurrent producers", workersDoneLatch.await(5, TimeUnit.SECONDS))
            concurrentEnqueuedLatch.countDown()

            t1.join(5_000L)
            t2.join(5_000L)
            t3.join(5_000L)
            assertTrue("Threads did not terminate in time", !t1.isAlive && !t2.isAlive && !t3.isAlive)
            assertNull("Unexpected worker thread failure: ${threadFailure.get()}", threadFailure.get())

            assertEquals(setOf(2L, 3L), workerIds.toSet())
            assertEquals(4L, reentrantId.get())
            assertEquals(listOf(1L, 2L, 3L, 4L), receivedByA)
            assertEquals(listOf(1L, 2L, 3L, 4L), receivedByB)
            assertEquals(
                listOf(
                    "A:1:enter",
                    "B:1",
                    "A:2:enter",
                    "A:2:exit",
                    "B:2",
                    "A:3:enter",
                    "B:3",
                    "A:4:enter",
                    "A:4:exit",
                    "B:4",
                ),
                trace,
            )
            assertEquals(2L, source.listenerErrorCount)
            assertEquals(0L, source.errorCallbackFailureCount)
            assertEquals(listOf(1L, 3L), reportedErrorIds)
            assertEquals(AnimationLevel.LEVEL_2, controller.currentLevel)
        } finally {
            listenerB.close()
            controller.close()
            listenerA.close()
        }
    }

    @Test
    fun multiThreadedStressEmitWithInterleavedExceptionsAndReentrancyPreservesStrictFifo() {
        val producerCount = 4
        val emitsPerProducer = 25
        val reentrantBudget = 10
        val expectedTotalWindows = producerCount * emitsPerProducer + reentrantBudget
        val errorCallbackCount = AtomicInteger(0)

        val source = ManualFrameBudgetSource(
            onListenerError = { _, _ ->
                if (errorCallbackCount.incrementAndGet() % 2 == 0) {
                    throw IllegalStateException("Interleaved error callback failure")
                }
            },
        )

        val reentrantRemaining = AtomicInteger(reentrantBudget)
        val receivedByA = Collections.synchronizedList(mutableListOf<Long>())
        val receivedByB = Collections.synchronizedList(mutableListOf<Long>())
        val perWindowTrace = Collections.synchronizedList(mutableListOf<Pair<Char, Long>>())

        val listenerA = source.observeWindows { window ->
            receivedByA.add(window.windowId)
            perWindowTrace.add('A' to window.windowId)
            if (window.windowId % 5L == 0L) {
                if (reentrantRemaining.getAndDecrement() > 0) {
                    source.emitWindow(MotionSignalSnapshot())
                }
                throw RuntimeException("Periodic failure on ${window.windowId}")
            }
        }
        val listenerB = source.observeWindows { window ->
            receivedByB.add(window.windowId)
            perWindowTrace.add('B' to window.windowId)
        }

        val startBarrier = CyclicBarrier(producerCount)
        val threadFailure = AtomicReference<Throwable?>(null)
        val threads = (1..producerCount).map { idx ->
            Thread({
                try {
                    startBarrier.await(5, TimeUnit.SECONDS)
                    repeat(emitsPerProducer) {
                        source.emitWindow(MotionSignalSnapshot(overBudgetFrameRatio = 0.02f))
                    }
                } catch (t: Throwable) {
                    threadFailure.compareAndSet(null, t)
                }
            }, "stress-producer-$idx")
        }

        try {
            threads.forEach { it.start() }
            threads.forEach { it.join(10_000L) }
            assertTrue("Producer threads did not finish in time", threads.none { it.isAlive })
            assertNull("Unexpected failure in stress thread: ${threadFailure.get()}", threadFailure.get())

            val expectedIds = (1L..expectedTotalWindows.toLong()).toList()
            assertEquals(expectedIds, receivedByA)
            assertEquals(expectedIds, receivedByB)

            // Every window ID must complete A then B sequentially before the next window ID starts.
            val expectedTrace = expectedIds.flatMap { id -> listOf('A' to id, 'B' to id) }
            assertEquals(expectedTrace, perWindowTrace)

            val expectedListenerErrors = (expectedTotalWindows / 5).toLong()
            assertEquals(expectedListenerErrors, source.listenerErrorCount)
            assertEquals(expectedListenerErrors / 2L, source.errorCallbackFailureCount)
        } finally {
            listenerB.close()
            listenerA.close()
        }
    }
}
