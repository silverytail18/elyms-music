package my.elyms.music.domain

import org.junit.Assert.assertEquals
import org.junit.Test

class SnapshotTest {
    @Test fun snapshotCopiesInput() {
        val rows = mutableListOf(Track(1, "demo"))
        val snapshot = Snapshot(rows)
        rows.clear()
        assertEquals("demo", snapshot.single().title)
    }
}
