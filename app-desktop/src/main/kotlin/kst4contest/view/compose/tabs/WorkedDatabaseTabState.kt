package kst4contest.view.compose.tabs

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kst4contest.model.ChatMember
import kst4contest.observe.ObservableRoster
import kst4contest.view.compose.DataColumn
import kst4contest.view.compose.DataTableState
import kst4contest.view.compose.RowKeys
import kst4contest.view.i18n.CurrentStrings
import java.util.function.Consumer

/**
 * The Workedstn database tab. It holds no settings at all — the JavaFX tab offered
 * two actions, "Refresh worked database" and "Reset worked, NOT-QRV and grid data".
 *
 * Neither coverage net can see this tab: both check setter names, and an action is
 * not a setter. That is why its behaviour is pinned by the tests around this class
 * instead.
 *
 * The actions are passed in rather than taken from a ChatController so the order
 * they run in stays testable without opening a database.
 *
 * @param resetInDatabase clears the flags and returns the affected row count, or a
 *   negative number when no successful reset could be confirmed
 * @param refreshGuiLists drops the worked and NOT-QRV marks from the runtime lists
 * @param refreshView re-reads the worked database for display
 * @param workedRoster the callsigns read from the worked database; the JavaFX tab
 *   showed them in a table with one column per band, which is the only place the
 *   operator can see what the database actually holds
 */
class WorkedDatabaseTabState(
    private val resetInDatabase: () -> Int,
    private val refreshGuiLists: () -> Unit,
    private val refreshView: () -> Unit,
    private val workedRoster: ObservableRoster<ChatMember>? = null,
) {

    /**
     * The rows to show: the roster's content when the tab is built, after every refresh
     * and reset, and after every change while [followRoster] is active.
     */
    var workedStations: List<ChatMember> by mutableStateOf(emptyList())
        private set

    /** The sortable table over [workedStations], narrowed by [search]. */
    val table = DataTableState(
        columns = workedColumns(),
        rowKey = RowKeys.byValue<ChatMember> { it.callSignRaw ?: it.callSign ?: "" },
        initialSortColumnId = CALLSIGN_COLUMN,
    )

    /** Part of a callsign; blank shows every row. */
    var search: String by mutableStateOf("")
        private set

    fun searchFor(text: String) {
        search = text
        val wanted = text.trim()
        table.rowFilter =
            if (wanted.isEmpty()) null
            else { member -> member.callSign.orEmpty().contains(wanted, ignoreCase = true) }
    }

    init {
        readRoster()
    }

    private fun readRoster() {
        show(workedRoster?.snapshot() ?: emptyList())
    }

    private fun show(rows: List<ChatMember>) {
        workedStations = rows
        table.replaceRows(rows)
    }

    /**
     * Follows the roster until the returned action is run, so a QSO logged while the tab
     * is open appears without a refresh. Tied to the tab being drawn: the roster outlives
     * the settings window, and a listener left behind would keep the window alive.
     */
    fun followRoster(): () -> Unit {
        val roster = workedRoster ?: return {}
        val follower = Consumer<List<ChatMember>> { rows -> show(rows) }
        roster.addListener(follower)
        // Close the gap between the last read and the registration.
        readRoster()
        return { roster.removeListener(follower) }
    }

    var confirmationPending: Boolean by mutableStateOf(false)
        private set

    var resetFailed: Boolean by mutableStateOf(false)
        private set

    var lastAffectedLines: Int? by mutableStateOf(null)
        private set

    /** Opens the confirmation. Nothing is touched until [confirmReset]. */
    fun requestReset() {
        confirmationPending = true
        resetFailed = false
    }

    fun cancelReset() {
        confirmationPending = false
    }

    /**
     * Resets the database first and the runtime lists only afterwards. On failure the
     * lists are left alone: clearing them would show the operator a state the database
     * does not have.
     */
    fun confirmReset() {
        confirmationPending = false
        val affected = resetInDatabase()
        if (affected < 0) {
            resetFailed = true
            return
        }
        lastAffectedLines = affected
        refreshGuiLists()

        /*
         * The rows are re-read after a successful reset, or the table would keep
         * showing entries the database no longer has.
         */
        readRoster()
    }

    fun dismissError() {
        resetFailed = false
    }

    fun refresh() {
        refreshView()
        readRoster()
    }
}

private const val CALLSIGN_COLUMN = "callsign"

/**
 * The callsign, a cross for any band worked and one column per band.
 *
 * The bands are those the database stores, under the labels a microwave operator reads:
 * 23, 13, 9, 6, 3 and 1.2 are centimetres for 1240, 2300, 3400, 5600 MHz, 10 and 24 GHz.
 */
private fun workedColumns(): List<DataColumn<ChatMember>> = listOf(
    DataColumn<ChatMember>(
        id = CALLSIGN_COLUMN,
        title = { CurrentStrings.get().stationCallsign },
        value = { it.callSign.orEmpty() },
        weight = 2f,
    ),
    workedColumn("wkd") { it.isWorked },
    workedColumn("50") { it.isWorked50 },
    workedColumn("70") { it.isWorked70 },
    workedColumn("144") { it.isWorked144 },
    workedColumn("432") { it.isWorked432 },
    workedColumn("23") { it.isWorked1240 },
    workedColumn("13") { it.isWorked2300 },
    workedColumn("9") { it.isWorked3400 },
    workedColumn("6") { it.isWorked5600 },
    workedColumn("3") { it.isWorked10G },
    workedColumn("1.2") { it.isWorked24G },
)

/** Sorts worked stations first: the first click on a band is the question who was worked there. */
private fun workedColumn(label: String, isWorked: (ChatMember) -> Boolean) = DataColumn<ChatMember>(
    id = "worked-$label",
    title = label,
    value = { if (isWorked(it)) "X" else "" },
    comparator = compareByDescending<ChatMember> { isWorked(it) }.thenBy { it.callSign.orEmpty() },
)
