package kst4contest.view

import kst4contest.model.UpdateInformation
import kst4contest.observe.SimpleValue
import kst4contest.observe.UiDispatcher
import kst4contest.service.update.model.PackageType
import kst4contest.service.update.model.ResultSource
import kst4contest.service.update.model.UpdateCheckResult
import kst4contest.service.update.model.UpdateCheckState
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * The bridge from the check service's result to the event thread: no result is lost, whether it
 * was published before the bridge was attached or after, and nothing arrives once it is detached.
 */
class UpdateResultBridgeTest {

    /** Records the hand-overs and runs them only when told, like the real event queue. */
    private class QueuedUi : UiDispatcher {
        val queued = mutableListOf<Runnable>()
        override fun runOnUi(task: Runnable) { queued += task }
        override fun isUiThread() = false
        fun drain() { queued.toList().also { queued.clear() }.forEach { it.run() } }
    }

    private fun result(state: UpdateCheckState) = UpdateCheckResult(
        state, ResultSource.NETWORK, UpdateInformation(), null, PackageType.UNKNOWN, "1.51.0", null, true,
    )

    @Test
    fun aResultPublishedBeforeAttachingIsDelivered() {
        val source = SimpleValue<UpdateCheckResult>()
        val early = result(UpdateCheckState.UP_TO_DATE)
        source.set(early)
        val ui = QueuedUi()
        val delivered = mutableListOf<UpdateCheckResult>()

        UpdateResultBridge.attach(source, ui, {}, { delivered += it })
        ui.drain()

        assertSame(early, delivered.single())
    }

    @Test
    fun laterResultsArriveOnlyThroughTheDispatcher() {
        val source = SimpleValue<UpdateCheckResult>()
        val ui = QueuedUi()
        val delivered = mutableListOf<UpdateCheckResult>()
        val onWorker = mutableListOf<UpdateCheckResult>()

        UpdateResultBridge.attach(source, ui, { onWorker += it }, { delivered += it })
        val checking = result(UpdateCheckState.CHECKING)
        source.set(checking)

        assertTrue(delivered.isEmpty(), "the UI side must not run on the publishing thread")
        assertSame(checking, onWorker.single())
        ui.drain()
        assertSame(checking, delivered.single())
    }

    @Test
    fun aDetachedBridgeDeliversNothing() {
        val source = SimpleValue<UpdateCheckResult>()
        val ui = QueuedUi()
        val delivered = mutableListOf<UpdateCheckResult>()

        val listener = UpdateResultBridge.attach(source, ui, {}, { delivered += it })
        source.removeListener(listener)
        source.set(result(UpdateCheckState.UP_TO_DATE))
        ui.drain()

        assertEquals(0, delivered.size)
    }
}
