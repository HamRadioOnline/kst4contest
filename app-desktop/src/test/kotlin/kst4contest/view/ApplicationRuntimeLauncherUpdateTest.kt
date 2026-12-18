package kst4contest.view

import kst4contest.service.update.UpdateLaunchPlan
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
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

    private fun run(stillAllowed: Boolean = true, prepare: Supplier<UpdateLaunchPlan?>): Int =
        ApplicationRuntimeLauncher.runUpdateExit(
            { events += "prepare"; prepare.get() },
            Consumer { events += "noExit" },
            { events += "guard"; stillAllowed },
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
            { order += "guard"; true },
            { order += "shutdown" },
            IntConsumer { order += "exit$it" },
        )

        assertEquals(listOf("prepare", "guard", "shutdown", "launch", "exit0"), order)
        assertEquals(0, code)
    }

    @Test
    fun launchFailureExitsNonZero() {
        val code = run { plan(launchFails = true) }
        assertEquals(listOf("prepare", "guard", "shutdown", "exit2"), events)
        assertEquals(2, code)
    }

    @Test
    fun shutdownThrowingAnErrorStillLaunchesAndExits() {
        val order = mutableListOf<String>()
        val plan = mock(UpdateLaunchPlan::class.java)
        `when`(plan.ok()).thenReturn(true)
        `when`(plan.exitsApplication()).thenReturn(true)
        org.mockito.Mockito.doAnswer { order += "launch"; null }.`when`(plan).launchAfterShutdown()

        val code = ApplicationRuntimeLauncher.runUpdateExit(
            { plan },
            Consumer { order += "noExit" },
            { true },
            { throw NoClassDefFoundError("gone") },
            IntConsumer { order += "exit$it" },
        )

        assertEquals(listOf("launch", "exit0"), order)
        assertEquals(0, code)
    }

    @Test
    fun settleThatNeverCallsBackDoesNotBlockALaterCall() {
        val noExit = java.util.concurrent.CountDownLatch(1)
        val ui = object : kst4contest.observe.UiDispatcher {
            override fun runOnUi(task: Runnable) = task.run()
            override fun isUiThread() = true
        }
        val nonExiting = plan(ok = true, exits = false)

        // First call: "back" in the settings question, the action is dropped.
        ApplicationRuntimeLauncher.exitApplicationForUpdate(
            { nonExiting }, Consumer { }, Consumer<Runnable> { }, { true }, { true }, ui)

        // Second call: settles at once and must get through.
        ApplicationRuntimeLauncher.exitApplicationForUpdate(
            { nonExiting }, Consumer { noExit.countDown() }, Consumer<Runnable> { it.run() }, { true }, { true }, ui)

        assertTrue(noExit.await(5, java.util.concurrent.TimeUnit.SECONDS))
    }

    @Test
    fun declinedConfirmationReleasesTheGuard() {
        val noExit = java.util.concurrent.CountDownLatch(1)
        val ui = object : kst4contest.observe.UiDispatcher {
            override fun runOnUi(task: Runnable) = task.run()
            override fun isUiThread() = true
        }
        val nonExiting = plan(ok = true, exits = false)

        ApplicationRuntimeLauncher.exitApplicationForUpdate(
            { nonExiting }, Consumer { }, Consumer<Runnable> { it.run() }, { false }, { true }, ui)
        ApplicationRuntimeLauncher.exitApplicationForUpdate(
            { nonExiting }, Consumer { noExit.countDown() }, Consumer<Runnable> { it.run() }, { true }, { true }, ui)

        assertTrue(noExit.await(5, java.util.concurrent.TimeUnit.SECONDS))
    }

    @Test
    fun connectionDuringPrepareKeepsTheApplicationRunning() {
        val exiting = plan()
        var received: UpdateLaunchPlan? = null
        val code = ApplicationRuntimeLauncher.runUpdateExit(
            { events += "prepare"; exiting },
            Consumer { received = it; events += "noExit" },
            { events += "guard"; false },
            { events += "shutdown" },
            IntConsumer { events += "exit$it" },
        )

        assertEquals(listOf("prepare", "guard", "noExit"), events)
        assertEquals(ApplicationRuntimeLauncher.UPDATE_NOT_EXITED, code)
        assertTrue(received === exiting)
        org.mockito.Mockito.verify(exiting, org.mockito.Mockito.never()).launchAfterShutdown()
    }

    @Test
    fun throwingGuardCountsAsNotAllowed() {
        val code = ApplicationRuntimeLauncher.runUpdateExit(
            { events += "prepare"; plan() },
            Consumer { events += "noExit" },
            { throw IllegalStateException("state gone") },
            { events += "shutdown" },
            IntConsumer { events += "exit$it" },
        )

        assertEquals(listOf("prepare", "noExit"), events)
        assertEquals(ApplicationRuntimeLauncher.UPDATE_NOT_EXITED, code)
    }

    @Test
    fun guardIsNotAskedWhenThePlanDoesNotExit() {
        run(stillAllowed = false) { plan(ok = true, exits = false) }
        assertEquals(listOf("prepare", "noExit"), events)
    }

    /**
     * The whole flow with an exiting plan and a connection made while preparing: the guard
     * is evaluated on the UI thread after prepare and the application keeps running. A
     * regression here would reach System.exit and fail the test worker loudly.
     */
    @Test
    fun exitFlowAsksTheGuardOnTheUiThreadAfterPrepare() {
        val noExit = java.util.concurrent.CountDownLatch(1)
        val guardOnUi = java.util.concurrent.atomic.AtomicBoolean(false)
        val prepared = java.util.concurrent.atomic.AtomicBoolean(false)
        val guardAfterPrepare = java.util.concurrent.atomic.AtomicBoolean(false)
        val uiThread = ThreadLocal.withInitial { false }
        val ui = object : kst4contest.observe.UiDispatcher {
            override fun runOnUi(task: Runnable) {
                uiThread.set(true)
                try { task.run() } finally { uiThread.set(false) }
            }
            override fun isUiThread() = uiThread.get()
        }
        val exiting = plan()

        ApplicationRuntimeLauncher.exitApplicationForUpdate(
            { prepared.set(true); exiting },
            Consumer { noExit.countDown() },
            Consumer<Runnable> { it.run() },
            { true },
            {
                guardOnUi.set(ui.isUiThread())
                guardAfterPrepare.set(prepared.get())
                false
            },
            ui)

        assertTrue(noExit.await(5, java.util.concurrent.TimeUnit.SECONDS))
        assertTrue(guardOnUi.get())
        assertTrue(guardAfterPrepare.get())
        org.mockito.Mockito.verify(exiting, org.mockito.Mockito.never()).launchAfterShutdown()
    }
}
