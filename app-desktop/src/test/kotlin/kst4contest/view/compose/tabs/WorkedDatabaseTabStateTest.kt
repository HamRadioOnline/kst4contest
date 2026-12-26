package kst4contest.view.compose.tabs

import kst4contest.model.ChatMember
import kst4contest.observe.SimpleRoster
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue

class WorkedDatabaseTabStateTest {

    private class Recorder(private val resetResult: Int) {
        var resetCalls = 0
        var guiRefreshed = false
        var refreshCalls = 0
        val state = WorkedDatabaseTabState(
            resetInDatabase = { resetCalls++; resetResult },
            refreshGuiLists = { guiRefreshed = true },
            refreshView = { refreshCalls++ },
        )
    }

    @Test
    fun `a reset asks before it touches anything`() {
        val r = Recorder(resetResult = 5)

        r.state.requestReset()

        assertTrue(r.state.confirmationPending,
            "the JavaFX button showed a confirmation dialog first")
        assertEquals(0, r.resetCalls, "nothing may be reset before the operator confirms")
    }

    @Test
    fun `cancelling a reset changes nothing`() {
        val r = Recorder(resetResult = 5)
        r.state.requestReset()

        r.state.cancelReset()

        assertFalse(r.state.confirmationPending)
        assertEquals(0, r.resetCalls)
        assertFalse(r.guiRefreshed)
    }

    @Test
    fun `confirming resets the database and then the lists, in that order`() {
        val r = Recorder(resetResult = 12)
        r.state.requestReset()

        r.state.confirmReset()

        assertEquals(1, r.resetCalls)
        assertTrue(r.guiRefreshed, "the runtime lists must follow the database")
        assertEquals(12, r.state.lastAffectedLines)
        assertFalse(r.state.confirmationPending)
    }

    @Test
    fun `a failed reset reports an error and leaves the lists alone`() {
        // resetWorkedDataInDB returns a negative number when it could not confirm a
        // reset. The JavaFX handler stopped there and did not touch the GUI lists.
        val r = Recorder(resetResult = -1)
        r.state.requestReset()

        r.state.confirmReset()

        assertTrue(r.state.resetFailed)
        assertFalse(r.guiRefreshed,
            "clearing the runtime lists after a failed database reset would show the "
                + "operator a state the database does not have")
    }

    private fun station(call: String, on432: Boolean = false) = ChatMember().apply {
        callSign = call
        isWorked432 = on432
    }

    @Test
    fun `sorting by a band lists the worked stations first`() {
        val roster = SimpleRoster<ChatMember>().apply {
            setAll(listOf(station("OK1XYZ", on432 = true), station("DL1ABC"), station("9A0BB", on432 = true)))
        }
        val state = WorkedDatabaseTabState({ 0 }, { }, { }, roster)
        assertEquals(listOf("9A0BB", "DL1ABC", "OK1XYZ"), state.table.visibleRows.map { it.callSign })

        state.table.toggleSort("worked-432")

        assertEquals(listOf("9A0BB", "OK1XYZ", "DL1ABC"), state.table.visibleRows.map { it.callSign })
    }

    @Test
    fun `the roster is followed only until the tab is gone`() {
        val roster = SimpleRoster<ChatMember>()
        val state = WorkedDatabaseTabState({ 0 }, { }, { }, roster)
        val stop = state.followRoster()

        roster.add(station("DL1ABC"))
        assertEquals(1, state.workedStations.size)

        stop()
        roster.add(station("OK1XYZ"))
        assertEquals(1, state.workedStations.size)
    }

    @Test
    fun `refreshing is a plain action`() {
        val r = Recorder(resetResult = 0)

        r.state.refresh()

        assertEquals(1, r.refreshCalls)
    }

    @Test
    fun `refresh reads SQLite before snapshotting the controller roster`() {
        val c = kst4contest.controller.ChatController()
        val db = kst4contest.controller.DBController("profiles/${java.util.UUID.randomUUID()}/test.db", false)
        try {
            c.setDbHandler(db)
            val state = WorkedDatabaseTabState(
                resetInDatabase = { 0 },
                refreshGuiLists = {},
                refreshView = c::refreshWorkedStateAndDatabaseListFromDatabase,
                workedRoster = c.getLst_DBBasedWkdCallSignList(),
            )
            val member = kst4contest.model.ChatMember().apply { setCallSign("9A4M") }
            assertTrue(c.markStationWorkedOnBand(member, kst4contest.model.Band.B_144))
            assertTrue(state.workedStations.isEmpty())
            state.refresh()
            assertTrue(state.workedStations.single().isWorked144())
        } finally {
            db.closeDBConnection()
        }
    }
}
