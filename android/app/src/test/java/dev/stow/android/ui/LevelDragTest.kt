package dev.stow.android.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Dragging up and down on the full-screen video: what each part of it sets, and how far. */
class LevelDragTest {
    private fun zone(x: Float, y: Float = 500f) = DragZone.at(x, y, width = 2400f, height = 1000f, edge = 100f)

    @Test fun theLeftHalfSetsTheBrightnessAndTheRightPulls() {
        assertEquals(DragZone.BRIGHTNESS, zone(100f))
        assertEquals(DragZone.BRIGHTNESS, zone(1199f))
        assertEquals(DragZone.PULL, zone(1201f))
        assertEquals(DragZone.PULL, zone(2399f))
    }

    @Test fun theEdgesAreLeftToTheSystemAndTheSeekBar() {
        assertEquals(DragZone.NONE, zone(100f, y = 50f))
        assertEquals(DragZone.NONE, zone(100f, y = 950f))
        // Pulling down to leave full screen starts anywhere in the right half.
        assertEquals(DragZone.PULL, zone(2300f, y = 50f))
        assertEquals(DragZone.PULL, zone(2300f, y = 950f))
    }

    @Test fun threeQuartersOfTheScreenIsTheWholeRange() {
        assertEquals(1f, LevelDrag.moved(0f, dy = -750f, height = 1000f), 0.001f)
        assertEquals(0.5f, LevelDrag.moved(1f, dy = 375f, height = 1000f), 0.001f)
        assertEquals(0f, LevelDrag.moved(0.2f, dy = 900f, height = 1000f), 0.001f)
        assertEquals(1f, LevelDrag.moved(0.9f, dy = -900f, height = 1000f), 0.001f)
    }

    @Test fun brightnessGoesThereAndBackAndNeverGoesBlack() {
        assertEquals(0.6f, LevelDrag.fromScreen(LevelDrag.toScreen(0.6f)), 0.001f)
        assertEquals(1f, LevelDrag.toScreen(1f), 0.001f)
        assertTrue(LevelDrag.toScreen(0f) > 0f)
    }
}
