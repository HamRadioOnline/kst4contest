package kst4contest.view.compose.map

import kst4contest.view.compose.Bearing
import kst4contest.view.compose.StationFilterState
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class SpatialFilterOverlayStateTest {

    @Test
    fun `maximum QRB is inclusive and minimum QRB is exclusive`() {
        val state = overlay(minEnabled = true, minKm = 200.0, maxEnabled = true, maxKm = 500.0)

        assertFalse(state.accepts(200.0, 90.0))
        assertTrue(state.accepts(200.1, 90.0))
        assertTrue(state.accepts(500.0, 90.0))
        assertFalse(state.accepts(500.1, 90.0))
    }

    @Test
    fun `QTF uses the same wrapped beamwidth semantics as the station filter`() {
        val state = overlay(qtf = true, direction = 0.0, beamWidth = 60.0)

        assertTrue(state.accepts(300.0, 350.0))
        assertTrue(state.accepts(300.0, 30.0))
        assertFalse(state.accepts(300.0, 31.0))
    }

    @Test
    fun `a full circle accepts every direction without drawing a false boundary`() {
        val filters = StationFilterState()
        filters.qtfEnabled = true
        filters.setManualSectorWidth(360.0)
        val state = filters.spatialOverlay()
        assertFalse(state.hasDrawableGeometry)
        for (direction in 0..359) assertTrue(state.accepts(300.0, direction.toDouble()))
        filters.minQrbEnabled = true
        filters.minQrbKm = 200.0
        val ring = filters.spatialOverlay()
        assertTrue(ring.hasDrawableGeometry)
        assertFalse(ring.hasSector)
        assertFalse(ring.accepts(200.0, 0.0))
        assertTrue(ring.accepts(201.0, 0.0))
    }

    @Test
    fun `map and list use the same manual and compass sectors`() {
        val filters = StationFilterState()
        filters.toggleBearing(Bearing.N)
        repeat(2) {
            val overlay = filters.spatialOverlay()
            for (i in 0..3599) {
                val angle = i / 10.0
                assertTrue(filters.acceptsQtf(angle) == overlay.accepts(100.0, angle))
            }
            filters.enterDirection(2.0)
            filters.setManualSectorWidth(14.5)
        }
    }

    @Test
    fun `minimum above maximum is an empty distance range`() {
        val state = overlay(minEnabled = true, minKm = 500.0, maxEnabled = true, maxKm = 200.0)

        assertTrue(state.hasEmptyDistanceRange)
        assertFalse(state.accepts(100.0, 0.0))
        assertFalse(state.accepts(300.0, 0.0))
        assertFalse(state.accepts(600.0, 0.0))
    }

    @Test
    fun `non-finite active values cannot be rendered as a misleading area`() {
        assertFalse(overlay(qtf = true, direction = Double.NaN).hasRenderableValues)
        assertFalse(overlay(minEnabled = true, minKm = Double.POSITIVE_INFINITY).hasRenderableValues)
        assertFalse(overlay(maxEnabled = true, maxKm = Double.NaN).hasRenderableValues)
    }

    @Test
    fun `zero distance boundaries report only actually drawable geometry`() {
        assertFalse(overlay(maxEnabled = true, maxKm = 0.0).hasDrawableGeometry)
        assertFalse(overlay(qtf = true, maxEnabled = true, maxKm = 0.0).hasDrawableGeometry)
        assertFalse(
            overlay(minEnabled = true, minKm = 0.0, maxEnabled = true, maxKm = 0.0).hasDrawableGeometry
        )
        assertTrue(overlay(minEnabled = true, minKm = 0.0).hasDrawableGeometry)
        assertTrue(overlay(qtf = true).hasDrawableGeometry)
        assertTrue(overlay(minEnabled = true, minKm = 100.0, maxEnabled = true, maxKm = 0.0).hasDrawableGeometry)
        assertTrue(overlay(maxEnabled = true, maxKm = 500.0).hasDrawableGeometry)
    }

    @Test
    fun `no spatial filter accepts finite positions`() {
        val state = overlay()

        assertFalse(state.isActive)
        assertTrue(state.accepts(1000.0, 275.0))
    }

    private fun overlay(
        qtf: Boolean = false,
        direction: Double = 0.0,
        beamWidth: Double = 60.0,
        minEnabled: Boolean = false,
        minKm: Double = 0.0,
        maxEnabled: Boolean = false,
        maxKm: Double = 0.0,
    ) = SpatialFilterOverlayState(
        qtfEnabled = qtf,
        qtfDegrees = direction,
        beamWidthDeg = beamWidth,
        minQrbEnabled = minEnabled,
        minQrbKm = minKm,
        maxQrbEnabled = maxEnabled,
        maxQrbKm = maxKm,
    )
}
