package my.elyms.music.playback

import java.io.IOException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.FutureTask
import java.util.concurrent.TimeUnit
import my.elyms.music.domain.CacheClearResult
import org.junit.Assert.*
import org.junit.Test

class CacheGateTest {
    @Test fun oldLoaderAndNewServiceMustBothRelease() {
        val gate = CacheGate()
        gate.acquire()
        gate.acquire()
        gate.release()
        assertEquals(CacheClearResult.BUSY, gate.clear { fail("仍有占用") })
        gate.release()
        assertEquals(CacheClearResult.FAILED, gate.clear { throw IOException() })
        var removed = false
        assertEquals(CacheClearResult.CLEARED, gate.clear { removed = true })
        assertTrue(removed)
    }

    @Test fun serviceStartingDuringClearCanOnlyOpenAfterRelease() {
        val gate = CacheGate()
        val registered = CountDownLatch(1)
        var released = false
        val opening = FutureTask<Boolean> {
            gate.acquire()
            registered.countDown()
            gate.open { released }
        }
        assertEquals(CacheClearResult.CLEARED, gate.clear {
            Thread(opening).start()
            assertTrue(registered.await(5, TimeUnit.SECONDS))
            assertFalse(opening.isDone)
            released = true
        })
        assertTrue(opening.get(5, TimeUnit.SECONDS))
        gate.release()
    }
}
