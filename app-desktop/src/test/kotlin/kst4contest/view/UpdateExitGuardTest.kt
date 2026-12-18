package kst4contest.view

import kst4contest.controller.On4KstConnectionState
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * The last check before an update exit shuts the application down. It belongs to the runtime
 * that started the exit: after a profile switch the shutdown would hit the new runtime, whose
 * connection the old window state knows nothing about.
 */
class UpdateExitGuardTest {

    private val self = Any()

    @Test
    fun theSameRuntimeWithoutConnectionMayExit() {
        assertTrue(Kst4ContestApplication.updateExitStillAllowed(self, self, On4KstConnectionState.DISCONNECTED))
        assertTrue(Kst4ContestApplication.updateExitStillAllowed(self, self, null))
    }

    @Test
    fun aDifferentRuntimeMayNotBeShutDown() {
        assertFalse(Kst4ContestApplication.updateExitStillAllowed(self, Any(), On4KstConnectionState.DISCONNECTED))
        assertFalse(Kst4ContestApplication.updateExitStillAllowed(self, null, On4KstConnectionState.DISCONNECTED))
    }

    @Test
    fun aConnectionAttemptOnTheControllerBlocksTheExit() {
        for (state in On4KstConnectionState.values()) {
            assertTrue(
                Kst4ContestApplication.updateExitStillAllowed(self, self, state) == !state.isConnectionAttemptActive,
                state.name,
            )
        }
        assertFalse(Kst4ContestApplication.updateExitStillAllowed(self, self, On4KstConnectionState.RECONNECT_WAIT))
    }
}
