package kst4contest.view.compose

import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import kst4contest.controller.RadioSlot
import kst4contest.locatorUtils.DirectionUtils
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/**
 * The filters the station list can have switched on.
 *
 * One entry per predicate the JavaFX bar added to the controller. The controller does
 * the filtering — it has since Etappe 2 — so this names which predicates should be
 * attached, and nothing more.
 */
enum class StationFilter {
    ONLY_NEW_GRIDS,
    TROPO_REACHABLE,
    NEW_BANDS,
    AIRSCOUT_NEXT_5_MIN,
    MAX_QRB,
    MIN_QRB,
    QTF,
    SEARCH_TEXT,
    HIDE_INACTIVE,
    HIDE_WORKED_ANY,
    HIDE_WORKED_50,
    HIDE_WORKED_70,
    HIDE_WORKED_144,
    HIDE_WORKED_432,
    HIDE_WORKED_23,
    HIDE_WORKED_13,
    HIDE_WORKED_9,
    HIDE_WORKED_6,
    HIDE_WORKED_3,
    HIDE_WORKED_1_2,
}

/**
 * What a QRB field of the filter bar makes of the text typed into it: a distance in km, or
 * `null` when the text is none.
 *
 * `toDouble` alone also reads "NaN" and "Infinity", and a pasted "Infinity" as the minimum
 * hid every station while "NaN" let every one through. A negative distance means nothing
 * either. All of these are refused, so the field keeps its last valid value (#21).
 */
internal fun parseQrbKm(text: String): Double? =
    text.toDoubleOrNull()?.takeIf { it.isFinite() && it >= 0.0 }

/** A deliberate antenna/filter heading in the convention used by the QTF display. */
internal fun parseQtfDegrees(text: String): Double? =
    text.toDoubleOrNull()?.takeIf { it.isFinite() && it in 0.0..360.0 }

internal const val COMPASS_WIDTH = 45.0

/** Total sector width in degrees. A full circle has no direction boundary. */
internal data class QtfSector(val centre: Double, val width: Double) {
    fun accepts(degrees: Double?): Boolean =
        degrees != null && degrees.isFinite() &&
            (width == 360.0 || DirectionUtils.isAngleInRange(degrees, centre, width))
}

/** The bands the "hide worked" row offers, under the labels the bar shows. */
enum class WorkedBandFilter(val label: String, val filter: StationFilter, val modelBand: kst4contest.model.Band) {
    B_50("50", StationFilter.HIDE_WORKED_50, kst4contest.model.Band.B_50),
    B_70("70", StationFilter.HIDE_WORKED_70, kst4contest.model.Band.B_70),
    B_144("144", StationFilter.HIDE_WORKED_144, kst4contest.model.Band.B_144),
    B_432("432", StationFilter.HIDE_WORKED_432, kst4contest.model.Band.B_432),
    B_23("23", StationFilter.HIDE_WORKED_23, kst4contest.model.Band.B_1296),
    B_13("13", StationFilter.HIDE_WORKED_13, kst4contest.model.Band.B_2320),
    B_9("9", StationFilter.HIDE_WORKED_9, kst4contest.model.Band.B_3400),
    B_6("6", StationFilter.HIDE_WORKED_6, kst4contest.model.Band.B_5760),
    B_3("3", StationFilter.HIDE_WORKED_3, kst4contest.model.Band.B_10G),
    B_1_2("1.2", StationFilter.HIDE_WORKED_1_2, kst4contest.model.Band.B_24G),
}

/**
 * The eight bearing buttons, with the degrees each writes into the QTF field.
 * Eight adjacent sectors, independent of the antenna pattern. Their shared
 * boundaries are inclusive so that there are no gaps between compass buttons.
 */
enum class Bearing(val degrees: Double) {
    N(0.0), NE(45.0), E(90.0), SE(135.0), S(180.0), SW(225.0), W(270.0), NW(315.0)
}

/**
 * What the filter bar has switched on.
 *
 * Deliberately free of the drawing: its 25 toggles are not 25 states, and which of
 * them mean what is worth pinning where it can be tested. Getting it wrong puts a
 * station in front of the operator that their filter excludes, or hides one it does
 * not — and in a contest that is a missed contact either way.
 */
class StationFilterState {

    private val switched = mutableStateMapOf<StationFilter, Boolean>()

    var onlyNewGrids: Boolean
        get() = isOn(StationFilter.ONLY_NEW_GRIDS)
        set(value) = switch(StationFilter.ONLY_NEW_GRIDS, value)

    var tropoReachable: Boolean
        get() = isOn(StationFilter.TROPO_REACHABLE)
        set(value) = switch(StationFilter.TROPO_REACHABLE, value)

    var newBands: Boolean
        get() = isOn(StationFilter.NEW_BANDS)
        set(value) = switch(StationFilter.NEW_BANDS, value)

    var airScoutNext5Min: Boolean
        get() = isOn(StationFilter.AIRSCOUT_NEXT_5_MIN)
        set(value) = switch(StationFilter.AIRSCOUT_NEXT_5_MIN, value)

    var hideInactive: Boolean
        get() = isOn(StationFilter.HIDE_INACTIVE)
        set(value) = switch(StationFilter.HIDE_INACTIVE, value)

    var hideWorkedAny: Boolean
        get() = isOn(StationFilter.HIDE_WORKED_ANY)
        set(value) = switch(StationFilter.HIDE_WORKED_ANY, value)

    var maxQrbEnabled: Boolean
        get() = isOn(StationFilter.MAX_QRB)
        set(value) = switch(StationFilter.MAX_QRB, value)

    /** Only meaningful while [maxQrbEnabled]; a distance alone filters nothing. */
    var maxQrbKm: Double by mutableStateOf(0.0)

    var minQrbEnabled: Boolean
        get() = isOn(StationFilter.MIN_QRB)
        set(value) = switch(StationFilter.MIN_QRB, value)

    /**
     * Only meaningful while [minQrbEnabled]. Exclusive: a station exactly this far away is
     * hidden, so that "QRB > 300" and "QRB <= 300" split the list without overlap (#21).
     */
    var minQrbKm: Double by mutableStateOf(0.0)

    var qtfEnabled: Boolean
        get() = isOn(StationFilter.QTF)
        set(value) {
            switch(StationFilter.QTF, value)
            if (!value) {
                autoRotor = null
                bearing = null
                rotorSector = null
            }
        }

    var qtfDegrees: Double by mutableStateOf(0.0)
    var bearing: Bearing? by mutableStateOf(null)
    var manualWidth: Double by mutableStateOf(COMPASS_WIDTH)
        private set
    var autoRotor: RadioSlot? by mutableStateOf(null)
        private set
    private var rotorSector: QtfSector? by mutableStateOf(null)

    internal val sector: QtfSector? by derivedStateOf {
        when {
            !qtfEnabled -> null
            autoRotor != null -> rotorSector
            else -> QtfSector(qtfDegrees, if (bearing == null) manualWidth else COMPASS_WIDTH)
        }
    }

    fun acceptsQtf(degrees: Double?): Boolean = sector?.accepts(degrees) ?: true

    /** A lost report suspends only the direction predicate. Ignore late replies from a previous slot. */
    internal fun updateRotor(slot: RadioSlot, heading: Double?, beamWidth: Double): Boolean {
        if (slot != autoRotor) return false
        val next = if (heading != null && heading in 0.0..360.0 && beamWidth > 0.0 && beamWidth <= 360.0) {
            QtfSector(heading, beamWidth)
        } else null
        if (rotorSector == next) return false
        rotorSector = next
        return true
    }

    fun enterDirection(degrees: Double) {
        autoRotor = null
        rotorSector = null
        bearing = null
        qtfDegrees = degrees
    }

    fun setManualSectorWidth(width: Double) {
        if (width > 0.0 && width <= 360.0 && autoRotor == null) {
            bearing = null
            manualWidth = width
        }
    }

    /** Changing radios must never display the other antenna's last position. */
    fun toggleAuto(slot: RadioSlot) {
        val enable = autoRotor != slot
        bearing = null
        rotorSector = null
        autoRotor = if (enable) slot else null
        qtfEnabled = enable
    }

    /**
     * Colours the locator cell by grid status. **Not a filter** — the JavaFX toggle
     * sat among the filter buttons but only redrew the table, and a station must not
     * disappear because of it.
     */
    var gridColouring: Boolean by mutableStateOf(false)

    private var searchTextValue: String by mutableStateOf("")

    var searchText: String
        get() = searchTextValue
        set(value) {
            searchTextValue = value
            /* Blank is not a search: leaving it on would hide every station. */
            switch(StationFilter.SEARCH_TEXT, value.isNotBlank())
        }

    /** The filters that should be attached to the controller right now. */
    val activeFilters: Set<StationFilter>
        get() = switched.filterValues { it }.keys

    fun isOn(filter: StationFilter): Boolean = switched[filter] == true

    /**
     * How many filters hide stations beyond the search text, shown beside the folded
     * filter bar (#168). The search is left out because the folded bar still shows it.
     */
    val hiddenActiveFilterCount: Int
        get() = activeFilters.count { it != StationFilter.SEARCH_TEXT }

    /**
     * Whether a station [qrb] km away passes the distance filters that are switched on.
     *
     * Both on make a range: `min < qrb <= max`. A station without a known distance is
     * hidden as soon as either is on — `null` is unknown, not zero, and an unknown distance
     * can be in neither range.
     */
    fun acceptsQrb(qrb: Double?): Boolean {
        val max = isOn(StationFilter.MAX_QRB)
        val min = isOn(StationFilter.MIN_QRB)
        if (!max && !min) return true
        if (qrb == null) return false
        if (max && qrb > maxQrbKm) return false
        if (min && qrb <= minQrbKm) return false
        return true
    }

    fun setHideWorkedOn(band: WorkedBandFilter, hide: Boolean) = switch(band.filter, hide)

    fun isHideWorkedOn(band: WorkedBandFilter): Boolean = isOn(band.filter)

    /** Picks one bearing and writes its degrees, or deselects if already selected.
     * Mirrors JavaFX ToggleGroup behavior which also toggles the QTF filter checkbox. */
    fun toggleBearing(direction: Bearing) {
        autoRotor = null
        rotorSector = null
        if (bearing == direction) {
            bearing = null
            qtfEnabled = false
        } else {
            bearing = direction
            qtfDegrees = direction.degrees
            qtfEnabled = true
        }
    }

    private fun switch(filter: StationFilter, on: Boolean) {
        if (on) switched[filter] = true else switched.remove(filter)
    }

    fun reset() {
        qtfEnabled = false
        manualWidth = COMPASS_WIDTH
        switched.clear()
        searchText = ""
        qtfDegrees = 0.0
        bearing = null
        gridColouring = false
    }
}
