package kst4contest.view;

import kst4contest.observe.ObservableValue;
import kst4contest.observe.UiDispatcher;
import kst4contest.service.update.model.UpdateCheckResult;

import java.util.function.Consumer;

/**
 * Carries the update check result from the check service's thread to the event thread.
 *
 * <p>A result published before the bridge is attached is delivered too, so a check that some
 * early action started is never lost. A value can then arrive twice; the receivers take the
 * same result twice without harm.</p>
 */
final class UpdateResultBridge {

    private UpdateResultBridge() {
    }

    /**
     * Attaches the bridge.
     *
     * @param source   the check result, published on the check service's thread
     * @param ui       the hand-over to the event thread; never blocks
     * @param onWorker runs on the publishing thread and must not block or touch UI state
     * @param onUi     runs on the event thread
     * @return the listener, for {@link ObservableValue#removeListener}
     */
    static Consumer<UpdateCheckResult> attach(ObservableValue<UpdateCheckResult> source, UiDispatcher ui,
                                              Consumer<UpdateCheckResult> onWorker,
                                              Consumer<UpdateCheckResult> onUi) {
        Consumer<UpdateCheckResult> listener = result -> {
            if (result == null) {
                return;
            }
            onWorker.accept(result);
            ui.runOnUi(() -> onUi.accept(result));
        };
        source.addListener(listener);
        UpdateCheckResult current = source.get();
        if (current != null) {
            listener.accept(current);
        }
        return listener;
    }
}
