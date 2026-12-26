package my.elyms.music.ui.catalog

import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import my.elyms.music.ui.theme.ElymsInsets
import org.junit.Assert.assertEquals
import org.junit.Test

class DockInsetsTest {
    @Test
    fun gestureNavigationKeepsDesignMinimum() {
        for (inset in listOf(0.dp, 4.dp, 8.dp, 20.dp)) {
            assertDock(inset, bottom = 20.dp, miniBottom = 72.dp, listBottom = 164.dp)
        }
    }

    @Test
    fun threeButtonNavigationCountsSystemBarOnce() {
        assertDock(48.dp, bottom = 48.dp, miniBottom = 100.dp, listBottom = 192.dp)
    }

    @Test
    fun highDensity2kGestureNavigationUsesDp() {
        with(Density(4f)) {
            val inset = 32.toDp()
            assertDock(inset, bottom = 20.dp, miniBottom = 72.dp, listBottom = 164.dp)
            assertEquals(80, dockBottom(inset).roundToPx())
        }
    }

    private fun assertDock(inset: Dp, bottom: Dp, miniBottom: Dp, listBottom: Dp) {
        val clearance = dockBottom(inset)
        assertEquals(bottom, clearance)
        assertEquals(miniBottom, clearance + ElymsInsets.navigation + ElymsInsets.dockGap)
        assertEquals(listBottom, primaryListBottom(inset))
        assertEquals(32.dp, primaryListBottom(inset) - clearance - ElymsInsets.dockHeight)
    }
}
