package app.youview

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FullscreenDisplayCoveragePolicyTest {
    @Test
    fun coversFullDisplay() {
        assertTrue(
            FullscreenDisplayCoveragePolicy.coversDisplay(
                viewLeftOnScreen = 0,
                viewTopOnScreen = 0,
                viewWidth = 2340,
                viewHeight = 1080,
                displayWidth = 2340,
                displayHeight = 1080,
            ),
        )
        assertEquals(
            "cover",
            FullscreenDisplayCoveragePolicy.detail(
                0, 0, 2340, 1080, 2340, 1080,
            ),
        )
    }

    @Test
    fun allowsFewPxSlack() {
        assertTrue(
            FullscreenDisplayCoveragePolicy.coversDisplay(
                viewLeftOnScreen = 2,
                viewTopOnScreen = 1,
                viewWidth = 2336,
                viewHeight = 1076,
                displayWidth = 2340,
                displayHeight = 1080,
                slackPx = 8,
            ),
        )
    }

    @Test
    fun rejectsBottomNavBand() {
        // Typical cold-start: GeckoView laid out above a ~63–96px nav/inset band.
        assertFalse(
            FullscreenDisplayCoveragePolicy.coversDisplay(
                viewLeftOnScreen = 0,
                viewTopOnScreen = 0,
                viewWidth = 2340,
                viewHeight = 1008,
                displayWidth = 2340,
                displayHeight = 1080,
            ),
        )
        assertEquals(
            "short-height",
            FullscreenDisplayCoveragePolicy.detail(
                0, 0, 2340, 1008, 2340, 1080,
            ),
        )
    }

    @Test
    fun rejectsTopStatusInset() {
        assertEquals(
            "inset-top",
            FullscreenDisplayCoveragePolicy.detail(
                0, 48, 2340, 1032, 2340, 1080,
            ),
        )
    }

    @Test
    fun rejectsZeroView() {
        assertEquals(
            "view-zero",
            FullscreenDisplayCoveragePolicy.detail(
                0, 0, 0, 0, 2340, 1080,
            ),
        )
    }
}
