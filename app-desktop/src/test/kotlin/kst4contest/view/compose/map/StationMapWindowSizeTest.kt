package kst4contest.view.compose.map

import kst4contest.model.ChatPreferences
import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Path

/**
 * The map window opens at the size stored in the profile and writes resizes back
 * (issue #160).
 */
class StationMapWindowSizeTest {

    @TempDir
    lateinit var tempDir: Path

    @Test
    fun `stored size is used width first`() {
        val size = StationMapWindow.startupSize(doubleArrayOf(1280.0, 900.0))

        assertEquals(1280f, size.width)
        assertEquals(900f, size.height)
    }

    @Test
    fun `profile default opens at 1000 by 800`() {
        val size = StationMapWindow.startupSize(ChatPreferences(tempDir.resolve("preferences.xml")).getGUIstationMapStageSceneSizeHW())

        assertEquals(1000f, size.width)
        assertEquals(800f, size.height)
    }

    @Test
    fun `unusable entries fall back to the default per side`() {
        val size = StationMapWindow.startupSize(doubleArrayOf(Double.NaN, -5.0))

        assertEquals(1000f, size.width)
        assertEquals(800f, size.height)
    }

    @Test
    fun `missing array falls back to the default`() {
        val size = StationMapWindow.startupSize(null)

        assertEquals(1000f, size.width)
        assertEquals(800f, size.height)
    }

    @Test
    fun `resize is written into the profile array and read back`() {
        val stored = doubleArrayOf(1000.0, 800.0)

        StationMapWindow.storeSize(stored, 1400f, 950f)

        assertArrayEquals(doubleArrayOf(1400.0, 950.0), stored)
        val reopened = StationMapWindow.startupSize(stored)
        assertEquals(1400f, reopened.width)
        assertEquals(950f, reopened.height)
    }
}
