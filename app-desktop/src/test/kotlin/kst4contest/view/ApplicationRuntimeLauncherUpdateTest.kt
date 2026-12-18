package kst4contest.view

import kst4contest.service.update.UpdateLaunchPlan
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.mockito.Mockito.mock
import org.mockito.Mockito.`when`
import org.mockito.Mockito.doThrow
import java.io.IOException
import java.util.function.Consumer
import java.util.function.IntConsumer
import java.util.function.Supplier

class ApplicationRuntimeLauncherUpdateTest {

    private val events = mutableListOf<String>()

    private fun plan(ok: Boolean = true, exits: Boolean = true, launchFails: Boolean = false): UpdateLaunchPlan {
        val plan = mock(UpdateLaunchPlan::class.java)
        `when`(plan.ok()).thenReturn(ok)
        `when`(plan.exitsApplication()).thenReturn(exits)
        if (launchFails) {
            doThrow(IOException("no start")).`when`(plan).launchAfterShutdown()
        }
        return plan
    }

    private fun run(prepare: Supplier<UpdateLaunchPlan?>): Int =
        ApplicationRuntimeLauncher.runUpdateExit(
            { events += "prepare"; prepare.get() },
            Consumer { events += "noExit" },
            { events += "shutdown" },
            IntConsumer { events += "exit$it" },
        )

    @Test
    fun failureInPrepareDoesNotExit() {
        val code = run { throw IllegalStateException("boom") }
        assertEquals(listOf("prepare", "noExit"), events)
        assertEquals(ApplicationRuntimeLauncher.UPDATE_NOT_EXITED, code)
    }

    @Test
    fun failedPlanDoesNotExit() {
        run { plan(ok = false, exits = false) }
        assertEquals(listOf("prepare", "noExit"), events)
    }

    @Test
    fun okPlanThatDoesNotExitNeverShutsDown() {
        val code = run { plan(ok = true, exits = false) }
        assertEquals(listOf("prepare", "noExit"), events)
        assertEquals(ApplicationRuntimeLauncher.UPDATE_NOT_EXITED, code)
    }

    @Test
    fun orderIsPrepareShutdownLaunchExit() {
        val order = mutableListOf<String>()
        val plan = mock(UpdateLaunchPlan::class.java)
        `when`(plan.ok()).thenReturn(true)
        `when`(plan.exitsApplication()).thenReturn(true)
        org.mockito.Mockito.doAnswer { order += "launch"; null }.`when`(plan).launchAfterShutdown()

        val code = ApplicationRuntimeLauncher.runUpdateExit(
            { order += "prepare"; plan },
            Consumer { order += "noExit" },
            { order += "shutdown" },
            IntConsumer { order += "exit$it" },
        )

        assertEquals(listOf("prepare", "shutdown", "launch", "exit0"), order)
        assertEquals(0, code)
    }

    @Test
    fun launchFailureExitsNonZero() {
        val code = run { plan(launchFails = true) }
        assertEquals(listOf("prepare", "shutdown", "exit2"), events)
        assertEquals(2, code)
    }
}
