package kst4contest.view;

import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicReference;

import kst4contest.service.update.UpdateStorage;
import kst4contest.service.update.model.UpdateCheckResult;
import kst4contest.service.update.model.UpdateCheckState;
import kst4contest.service.update.model.UpdatePackageInfo;

/**
 * The package an "exit and update" is about to launch, from the start of the preparation until
 * the application exits or keeps running. Binds the exit to the offer chosen at the click, and
 * keeps the clean-up after a check from deleting that package while the launch is prepared or
 * the shutdown runs -- the folder lock covers only the preparation itself.
 *
 * <p>Thread-safe: begun on the preparation thread, read on the event thread and on the update
 * executor.</p>
 */
final class UpdateExitPlan {

    private record Planned(String version, String fileName) { }

    private final AtomicReference<Planned> planned = new AtomicReference<>();

    /** Marks the package as planned for launch. */
    void begin(String version, String fileName) {
        planned.set(new Planned(version, fileName));
    }

    /** The launch is off: the application keeps running. */
    void end() {
        planned.set(null);
    }

    boolean isActive() {
        return planned.get() != null;
    }

    /** Whether {@code offer} is still the planned package: an available update with the same version and file name. */
    boolean stillOffered(UpdateCheckResult offer) {
        Planned plan = planned.get();
        if (plan == null || offer == null || offer.state() != UpdateCheckState.UPDATE_AVAILABLE) {
            return false;
        }
        String fileName = offer.selectedPackage().map(UpdatePackageInfo::fileName).orElse(null);
        return Objects.equals(plan.version(), offer.latestVersion()) && Objects.equals(plan.fileName(), fileName);
    }

    /**
     * Runs the clean-up after a check unless a launch is planned; returns whether it ran. The plan
     * is checked twice: early, to spare the lock, and again once the folder lock is held. The plan
     * begins before the preparation takes that lock, so a clean-up that stalled between the two
     * checks and got the lock only after the preparation released it still sees the plan and
     * deletes nothing.
     */
    boolean cleanUpUnlessPlanned(UpdateStorage storage, Optional<String> keep) {
        if (isActive()) {
            return false;
        }
        return storage.cleanUpIfIdle(keep, this::isActive);
    }
}
