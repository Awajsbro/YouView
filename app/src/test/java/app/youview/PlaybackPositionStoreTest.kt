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

    @Test
    fun seekNearStartIsNotWorthSaving() {
        // Deliberate scrub-to-start must not keep a mid-roll backup.
        assertFalse(PlaybackPositionStore.isWorthSaving(0.0, 600.0))
        assertFalse(PlaybackPositionStore.isWorthSaving(1.5, 600.0))
        assertFalse(PlaybackPositionStore.isWorthSaving(4.9, 600.0))
        assertTrue(PlaybackPositionStore.isWorthSaving(5.0, 600.0))
    }
}
