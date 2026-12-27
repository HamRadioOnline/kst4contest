package kst4contest.view.compose

import kst4contest.model.Band
import kst4contest.model.ChatMember
import kst4contest.service.dxcluster.ExternalDxClusterClient.State
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class ExternalDxClusterSpotDraftTest {
    @Test
    fun currentQrgTakesPrecedenceAndKnownFrequenciesAreDeduplicated() {
        val station = ChatMember().apply {
            callSign = "EA5/G1YBB/P-2"
            frequency.set("432.210.00")
            addKnownFrequency(Band.B_432, 432.210)
            addKnownFrequency(Band.B_144, 144.321)
            addKnownFrequency(Band.B_1296, 1296.2001)
            knownActiveBands.getValue(Band.B_144).timestampEpoch = 100
            knownActiveBands.getValue(Band.B_1296).timestampEpoch = 200
        }
        val draft = ExternalDxClusterSpotDraft.forStation(station)
        assertEquals("EA5/G1YBB/P", draft.callsign)
        assertEquals("432.21", draft.initialFrequencyMhz)
        assertEquals(listOf("432.21", "1296.2001", "144.321"), draft.frequenciesMhz)
    }

    @Test
    fun lastKnownQrgIsUsedWhenCurrentFrequencyIsRelative() {
        val station = ChatMember().apply {
            callSign = "OZ2M"
            frequency.set(".205")
            addKnownFrequency(Band.B_144, 144.205)
            addKnownFrequency(Band.B_432, 432.321)
            knownActiveBands.getValue(Band.B_144).timestampEpoch = 200
            knownActiveBands.getValue(Band.B_432).timestampEpoch = 100
            addKnownFrequency(Band.B_70, Double.NaN)
            addKnownFrequency(Band.B_50, 432.5)
        }
        val draft = ExternalDxClusterSpotDraft.forStation(station)
        assertEquals("144.205", draft.initialFrequencyMhz)
        assertEquals(listOf("144.205", "432.321"), draft.frequenciesMhz)
    }

    @Test
    fun noFrequenciesAreInventedForAStationWithOnlyBandHints() {
        val station = ChatMember().apply {
            callSign = "OZ2M"
            frequency.set("205")
            name = "144 432"
        }
        val draft = ExternalDxClusterSpotDraft.forStation(station)
        assertEquals("OZ2M", draft.callsign)
        assertEquals("", draft.initialFrequencyMhz)
        assertEquals(emptyList<String>(), draft.frequenciesMhz)
    }

    @Test
    fun selfSpotWithTwoDifferentQrgChoicesDoesNotSilentlyChooseOne() {
        val draft = ExternalDxClusterSpotDraft.forOwnStation("DO5AMF-2", "144.321.00", "432088.2", true)
        assertEquals("DO5AMF", draft.callsign)
        assertEquals(listOf("144.321", "432.0882"), draft.frequenciesMhz)
        assertEquals("", draft.initialFrequencyMhz)
    }

    @Test
    fun selfSpotUsesAUniqueExplicitOwnQrg() {
        val single = ExternalDxClusterSpotDraft.forOwnStation("DO5AMF/P", "144.321", "432.088", false)
        assertEquals("DO5AMF/P", single.callsign)
        assertEquals(listOf("144.321"), single.frequenciesMhz)
        assertEquals("144.321", single.initialFrequencyMhz)
        val equal = ExternalDxClusterSpotDraft.forOwnStation("DO5AMF", "144.321", "144321.00", true)
        assertEquals("144.321", equal.initialFrequencyMhz)
        val invalid = ExternalDxClusterSpotDraft.forOwnStation("DO5AMF", ".321", "088", true)
        assertEquals(emptyList<String>(), invalid.frequenciesMhz)
        assertEquals("", invalid.initialFrequencyMhz)
    }

    @Test
    fun freeSpotRequiresManualCallAndFrequency() {
        assertEquals("", ExternalDxClusterSpotDraft().callsign)
        assertEquals("", ExternalDxClusterSpotDraft().initialFrequencyMhz)
        assertEquals(emptyList<String>(), ExternalDxClusterSpotDraft().frequenciesMhz)
    }

    @Test
    fun onlyLoggedInHasGreenStatusAndReceiveOnlyHasAmberStatus() {
        assertEquals(ConnectionBadge.ONLINE, externalDxClusterBadge(State.LOGGED_IN))
        assertEquals(ConnectionBadge.BUSY, externalDxClusterBadge(State.RECEIVE_ONLY))
        assertEquals(ConnectionBadge.BUSY, externalDxClusterBadge(State.RECONNECTING))
        assertEquals(ConnectionBadge.OFFLINE, externalDxClusterBadge(State.LOGIN_REJECTED))
        assertEquals(ConnectionBadge.OFFLINE, externalDxClusterBadge(State.DISCONNECTED))
    }
}
