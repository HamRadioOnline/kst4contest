package kst4contest.view

import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

/** A resized update window is remembered like every other window: stored, then saved. */
class UpdateWindowSizeMemoryTest {

    @Test
    fun resizingStoresTheSizeAndRequestsALayoutSave() {
        val size = doubleArrayOf(580.0, 480.0)
        var saves = 0

        Kst4ContestApplication.storeUpdateWindowSize(size, 700f, 520f) { saves++ }

        assertArrayEquals(doubleArrayOf(700.0, 520.0), size)
        assertEquals(1, saves)
    }
}
