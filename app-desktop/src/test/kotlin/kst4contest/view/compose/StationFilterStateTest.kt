package kst4contest.view.compose

import kst4contest.controller.RadioSlot
import kst4contest.view.compose.map.spatialOverlay
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue

/**
 * The filter bar's rules.
 *
 * Its 25 toggles are not 25 states. Eighteen switch a predicate in the controller on
 * or off, eight are one mutually exclusive group that only writes a bearing into the
 * QTF field, and one colours a cell without filtering anything. Getting that wrong
 * would put a station in front of the operator that their filter excludes — or hide
 * one it does not.
 */
class StationFilterStateTest {
    @Test
    fun `auto follows only the selected radio and preserves unrelated filters without feedback`() {
        val filters = StationFilterState()
        filters.minQrbKm = 200.0
        filters.minQrbEnabled = true
        filters.hideWorkedAny = true
        filters.toggleBearing(Bearing.W)
        filters.toggleAuto(RadioSlot.FIRST)
        assertNull(filters.bearing)
        assertTrue(filters.acceptsQtf(null))
        assertFalse(filters.spatialOverlay().hasSector)
        assertFalse(filters.acceptsQrb(199.0))
        assertTrue(filters.updateRotor(RadioSlot.FIRST, 355.0, 20.0))
        assertFalse(filters.updateRotor(RadioSlot.FIRST, 355.0, 20.0))
        assertTrue(filters.acceptsQtf(5.0))
        assertFalse(filters.acceptsQtf(5.1))
        assertTrue(filters.updateRotor(RadioSlot.FIRST, 355.0, 30.0))
        assertTrue(filters.acceptsQtf(5.1))
        filters.toggleAuto(RadioSlot.SECOND)
        assertNull(filters.sector)
        assertFalse(filters.updateRotor(RadioSlot.FIRST, 90.0, 30.0))
        assertTrue(filters.acceptsQtf(200.0))
        assertTrue(filters.updateRotor(RadioSlot.SECOND, 180.0, 20.0))
        assertFalse(filters.acceptsQtf(0.0))
        assertTrue(filters.spatialOverlay().accepts(301.0, 189.0))
        assertFalse(filters.spatialOverlay().accepts(301.0, 191.0))
        assertTrue(filters.updateRotor(RadioSlot.SECOND, null, 20.0))
        assertTrue(filters.acceptsQtf(0.0))
        assertFalse(filters.spatialOverlay().accepts(199.0, 0.0))
        assertTrue(filters.hideWorkedAny)
        assertFalse(filters.updateRotor(RadioSlot.SECOND, Double.NaN, 20.0))
        assertTrue(filters.updateRotor(RadioSlot.SECOND, 0.0, 20.0))
        assertFalse(filters.acceptsQtf(180.0))
        filters.toggleBearing(Bearing.E)
        assertNull(filters.autoRotor)
        assertFalse(filters.updateRotor(RadioSlot.SECOND, 230.0, 12.0))
        assertEquals(90.0, filters.sector?.centre)
        filters.toggleAuto(RadioSlot.FIRST)
        filters.reset()
        assertNull(filters.autoRotor)
        assertFalse(filters.qtfEnabled)
    }


    @Test
    fun `compass covers the entire circle even after using a narrow manual sector`() {
        val filters = StationFilterState()
        filters.setManualSectorWidth(8.0)
        val covered = BooleanArray(3600)
        for (bearing in Bearing.entries) {
            filters.toggleBearing(bearing)
            assertEquals(45.0, filters.sector?.width)
            for (i in covered.indices) {
                if (filters.acceptsQtf(i / 10.0)) covered[i] = true
            }
        }
        assertTrue(covered.all { it })
        filters.toggleBearing(Bearing.N)
        assertTrue(filters.acceptsQtf(337.5))
        assertTrue(filters.acceptsQtf(22.5))
        assertFalse(filters.acceptsQtf(22.6))
        assertFalse(filters.acceptsQtf(null))
        filters.toggleBearing(Bearing.NE)
        assertTrue(filters.acceptsQtf(22.5))
        assertTrue(filters.acceptsQtf(22.6))
    }

    @Test
    fun `manual width is the complete angle and never changes the compass step`() {
        val filters = StationFilterState()
        filters.toggleBearing(Bearing.W)
        filters.enterDirection(356.0)
        filters.setManualSectorWidth(12.0)
        assertNull(filters.bearing)
        assertTrue(filters.acceptsQtf(2.0))
        assertFalse(filters.acceptsQtf(2.1))
        listOf(-1.0, 0.0, 361.0, Double.NaN, Double.POSITIVE_INFINITY).forEach(filters::setManualSectorWidth)
        assertEquals(12.0, filters.manualWidth)
        filters.setManualSectorWidth(360.0)
        assertTrue(filters.acceptsQtf(0.0))
        assertTrue(filters.acceptsQtf(356.0))
        assertTrue(filters.acceptsQtf(176.0))
        filters.reset()
        assertTrue(filters.acceptsQtf(null))
        assertEquals(45.0, filters.manualWidth)
    }

    @Test
    fun `nothing is filtered to begin with`() {
        assertTrue(StationFilterState().activeFilters.isEmpty())
    }

    @Test
    fun `a toggle switches exactly its own filter`() {
        val filters = StationFilterState()

        filters.onlyNewGrids = true

        assertEquals(setOf(StationFilter.ONLY_NEW_GRIDS), filters.activeFilters)
    }

    @Test
    fun `grid colouring is not a filter`() {
        val filters = StationFilterState()

        filters.gridColouring = true

        assertTrue(filters.activeFilters.isEmpty(),
            "it colours the locator cell; a station must not vanish because of it")
        assertTrue(filters.gridColouring)
    }

    @Test
    fun `each band hides only stations worked on that band`() {
        val filters = StationFilterState()

        filters.setHideWorkedOn(WorkedBandFilter.B_144, true)

        assertEquals(setOf(StationFilter.HIDE_WORKED_144), filters.activeFilters)

        filters.setHideWorkedOn(WorkedBandFilter.B_432, true)

        assertEquals(
            setOf(StationFilter.HIDE_WORKED_144, StationFilter.HIDE_WORKED_432),
            filters.activeFilters,
        )
    }

    @Test
    fun `a bearing button picks one direction and its degrees`() {
        val filters = StationFilterState()

        filters.toggleBearing(Bearing.NE)

        assertEquals(Bearing.NE, filters.bearing)
        assertEquals(45.0, filters.qtfDegrees)
    }

    @Test
    fun `the bearings are mutually exclusive, as their toggle group was`() {
        val filters = StationFilterState()
        filters.toggleBearing(Bearing.N)

        filters.toggleBearing(Bearing.SW)

        assertEquals(Bearing.SW, filters.bearing)
        assertEquals(225.0, filters.qtfDegrees)
    }

    /**
     * Pressing a direction switches the QTF filter on.
     *
     * Verified against the JavaFX toggle group rather than assumed: its
     * selectedToggleProperty listener does
     * `chatMemberTableFilterQtfEnableChkbx.setSelected(true)` whenever a direction is
     * selected, and `false` when the selection is cleared
     * (`Kst4ContestApplication.java:8758-8767`). An earlier version of this test claimed
     * the opposite and had to be taken on faith; it is pinned to the source now.
     */
    @Test
    fun `picking a bearing switches the QTF filter on, as the toggle group did`() {
        val filters = StationFilterState()

        filters.toggleBearing(Bearing.E)

        assertEquals(setOf(StationFilter.QTF), filters.activeFilters)
        assertEquals(90.0, filters.qtfDegrees)
    }

    /** Pressing the selected direction again clears it, and the filter with it. */
    @Test
    fun `pressing the same bearing again switches the QTF filter off`() {
        val filters = StationFilterState()
        filters.toggleBearing(Bearing.E)

        filters.toggleBearing(Bearing.E)

        assertNull(filters.bearing)
        assertTrue(filters.activeFilters.isEmpty())
    }

    @Test
    fun `the QTF filter can also be switched on without a direction`() {
        val filters = StationFilterState()

        filters.qtfEnabled = true

        assertEquals(setOf(StationFilter.QTF), filters.activeFilters)
    }

    @Test
    fun `the maximum QRB filter needs its own switch`() {
        val filters = StationFilterState()

        filters.maxQrbKm = 300.0
        assertTrue(filters.activeFilters.isEmpty(), "a distance alone filters nothing")

        filters.maxQrbEnabled = true
        assertEquals(setOf(StationFilter.MAX_QRB), filters.activeFilters)
    }

    @Test
    fun `the minimum QRB filter needs its own switch`() {
        val filters = StationFilterState()

        filters.minQrbKm = 300.0
        assertTrue(filters.activeFilters.isEmpty(), "a distance alone filters nothing")

        filters.minQrbEnabled = true
        assertEquals(setOf(StationFilter.MIN_QRB), filters.activeFilters)
    }

    @Test
    fun `resetting switches both QRB filters off`() {
        val filters = StationFilterState()
        filters.maxQrbEnabled = true
        filters.minQrbEnabled = true

        filters.reset()

        assertTrue(filters.activeFilters.isEmpty())
        assertFalse(filters.minQrbEnabled)
        assertFalse(filters.maxQrbEnabled)
    }

    @Test
    fun `without a QRB filter every distance passes, an unknown one too`() {
        val filters = StationFilterState()
        filters.maxQrbKm = 100.0
        filters.minQrbKm = 500.0

        assertTrue(filters.acceptsQrb(50.0))
        assertTrue(filters.acceptsQrb(1000.0))
        assertTrue(filters.acceptsQrb(null))
    }

    /** The behaviour the controller predicate had before #21 moved it here. */
    @Test
    fun `the maximum QRB keeps stations up to and including the distance`() {
        val filters = StationFilterState()
        filters.maxQrbEnabled = true
        filters.maxQrbKm = 300.0

        assertTrue(filters.acceptsQrb(299.9))
        assertTrue(filters.acceptsQrb(300.0))
        assertFalse(filters.acceptsQrb(300.1))
        assertFalse(filters.acceptsQrb(null), "an unknown distance is not a short one")
    }

    @Test
    fun `the minimum QRB keeps only stations further away than the distance`() {
        val filters = StationFilterState()
        filters.minQrbEnabled = true
        filters.minQrbKm = 300.0

        assertFalse(filters.acceptsQrb(299.9))
        assertFalse(filters.acceptsQrb(300.0), "the issue asks for QRB > X, so X itself is out")
        assertTrue(filters.acceptsQrb(300.1))
        assertFalse(filters.acceptsQrb(null), "an unknown distance is not a long one")
    }

    @Test
    fun `both QRB filters together keep a distance range`() {
        val filters = StationFilterState()
        filters.minQrbEnabled = true
        filters.minQrbKm = 200.0
        filters.maxQrbEnabled = true
        filters.maxQrbKm = 500.0

        assertFalse(filters.acceptsQrb(200.0))
        assertTrue(filters.acceptsQrb(200.1))
        assertTrue(filters.acceptsQrb(500.0))
        assertFalse(filters.acceptsQrb(500.1))
        assertFalse(filters.acceptsQrb(null))
    }

    @Test
    fun `a range with the minimum above the maximum keeps nothing`() {
        val filters = StationFilterState()
        filters.minQrbEnabled = true
        filters.minQrbKm = 500.0
        filters.maxQrbEnabled = true
        filters.maxQrbKm = 200.0

        listOf(100.0, 300.0, 600.0).forEach {
            assertFalse(filters.acceptsQrb(it), "$it km passed an empty range")
        }
    }

    @Test
    fun `a QRB field reads plain distances`() {
        assertEquals(300.0, parseQrbKm("300"))
        assertEquals(12.5, parseQrbKm("12.5"))
        assertEquals(0.0, parseQrbKm("0"))
    }

    @Test
    fun `a QRB field refuses what is no distance`() {
        listOf("NaN", "Infinity", "-Infinity", "-5", "abc", "").forEach {
            assertNull(parseQrbKm(it), "\"$it\" was taken as a distance")
        }
    }

    @Test
    fun `a search text filters while it is there and stops when it is cleared`() {
        val filters = StationFilterState()

        filters.searchText = "DN9"
        assertEquals(setOf(StationFilter.SEARCH_TEXT), filters.activeFilters)

        filters.searchText = "   "
        assertTrue(filters.activeFilters.isEmpty(),
            "blank is not a search; leaving it would hide every station")
    }

    @Test
    fun `switching a filter off removes it again`() {
        val filters = StationFilterState()
        filters.hideInactive = true
        filters.onlyNewGrids = true

        filters.hideInactive = false

        assertEquals(setOf(StationFilter.ONLY_NEW_GRIDS), filters.activeFilters)
        assertFalse(filters.hideInactive)
    }
}
