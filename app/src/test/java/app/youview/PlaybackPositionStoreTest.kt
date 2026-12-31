package app.youview

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PlaybackPositionStoreTest {
    @Test
    fun rejectsTinyAndNearEndPositions() {
        assertFalse(PlaybackPositionStore.isWorthSaving(2.0, 600.0))
        assertTrue(PlaybackPositionStore.isWorthSaving(30.0, 600.0))
        assertFalse(PlaybackPositionStore.isWorthSaving(590.0, 600.0))
        assertFalse(PlaybackPositionStore.isWorthSaving(560.0, 600.0))
        assertTrue(PlaybackPositionStore.isWorthSaving(40.0, Double.NaN))
    }
}
