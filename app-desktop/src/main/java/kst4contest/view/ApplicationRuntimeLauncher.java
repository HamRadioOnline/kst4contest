package kst4contest.view;

import kst4contest.controller.ActiveOperatorProfile;
import kst4contest.controller.OperatorProfilePaths;
import kst4contest.controller.OperatorProfileStore;
import kst4contest.model.OperatorProfile;
import kst4contest.model.OperatorProfileSelection;
import kst4contest.observe.UiDispatcher;
import kst4contest.service.update.UpdateLaunchPlan;
import kst4contest.view.compose.SettingsWindow;

import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.function.IntConsumer;
import java.util.function.Supplier;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * Owns the lifecycle of the running application.
 *
 * <p>Switching the operator profile tears the current runtime down completely and builds
 * a fresh one in the same process. Rebinding the existing windows is not an option: the
 * user interface is built from the chat controller outwards, with several hundred
 * references to the active preferences, and many controls are instance fields created
 * once. A new {@link Kst4ContestApplication} instance gets fresh controls, which is safe
 * here because the class keeps no mutable static state.</p>
 */
public final class ApplicationRuntimeLauncher {

    private static final Logger LOGGER = Logger.getLogger(ApplicationRuntimeLauncher.class.getName());

    private static Kst4ContestApplication currentRuntime;

    /**
     * Whether the next runtime start shows the setup wizard although the profile is set up.
     * Set by the menu entry and cleared by the start that honours it.
     */
    private static final java.util.concurrent.atomic.AtomicBoolean SETUP_WIZARD_REQUESTED =
            new java.util.concurrent.atomic.AtomicBoolean(false);

    /**
     * Guards {@link #switchProfile(OperatorProfile)} against re-entry while window teardown
     * inside {@link Kst4ContestApplication#shutdownRuntime()} is still pumping events.
     */
    private static final java.util.concurrent.atomic.AtomicBoolean SWITCH_IN_PROGRESS =
            new java.util.concurrent.atomic.AtomicBoolean(false);

    private ApplicationRuntimeLauncher() {
        // Utility class.
    }

    /**
     * Registers the runtime that is currently live.
     *
     * @param runtime the running application instance
     */
    public static void setCurrent(final Kst4ContestApplication runtime) {
        currentRuntime = runtime;
    }

    /**
     * Returns the runtime that is currently live.
     *
     * @return the running application instance, or null before the first startup
     */
    public static Kst4ContestApplication getCurrent() {
        return currentRuntime;
    }

    /**
     * Shuts the application down.
     *
     * <p>Releases the live runtime's resources explicitly: after a profile switch that is
     * no longer the instance the process started with.</p>
     */
    public static void exitApplication() {

        if (currentRuntime != null) {
            currentRuntime.shutdownRuntime();
        }

        System.exit(0);
    }

    /** Returned by {@link #runUpdateExit} when the application did not exit. */
    static final int UPDATE_NOT_EXITED = -1;

    /** Exit code when the follow-up process of an update could not be started. */
    static final int UPDATE_LAUNCH_FAILED_EXIT_CODE = 2;

    /** Guards against a second click while an update exit is already under way. */
    private static final AtomicBoolean UPDATE_EXIT_IN_PROGRESS = new AtomicBoolean(false);

    /**
     * Shuts the application down for an update and hands over to the installer.
     *
     * <p>Must be called on the event thread. Pending settings edits are settled first,
     * then the operator is asked once more when a chat connection exists (the same
     * question as the normal exit). {@code prepare} then runs on a worker thread, never
     * on the event thread, because it hashes and copies files. Only when it succeeded, the
     * plan exits the application and {@code stillAllowed} still holds does the shutdown
     * run, on the event thread like {@link #exitApplication()}.</p>
     *
     * <p>{@code stillAllowed} is asked again after the preparation, because that can take
     * half a minute or more: an operator who connected meanwhile must not lose the
     * contest session to an exit confirmed before the connection existed.</p>
     *
     * @param prepare prepares the launch; may block
     * @param onNoExit called on the event thread when the application keeps running: the
     *                 plan failed ({@code ok()} false), the plan is fine but does not exit
     *                 ({@code exitsApplication()} false, so the UI shows its hint),
     *                 {@code stillAllowed} said no, or {@code prepare} threw. In the last
     *                 case the argument is {@code null}.
     * @param stillAllowed evaluated on the event thread right before the shutdown; false
     *                     (or a throw) keeps the application running
     */
    public static void exitApplicationForUpdate(final Supplier<UpdateLaunchPlan> prepare,
                                                final Consumer<UpdateLaunchPlan> onNoExit,
                                                final BooleanSupplier stillAllowed) {

        exitApplicationForUpdate(prepare, onNoExit, SettingsWindow::settleThen,
                () -> {
                    Kst4ContestApplication runtime = currentRuntime;
                    return runtime == null || runtime.confirmQuitWhenConnected();
                },
                stillAllowed,
                new AwtUiDispatcher());
    }

    /**
     * The flow of {@link #exitApplicationForUpdate(Supplier, Consumer, BooleanSupplier)} with its collaborators
     * injected.
     *
     * <p>The re-entry guard is taken inside the settle callback, not before it: the settings
     * question may never call back (the operator chose "back", or a question is already
     * showing), and a guard set earlier would then stay set for the whole session.</p>
     */
    static void exitApplicationForUpdate(final Supplier<UpdateLaunchPlan> prepare,
                                         final Consumer<UpdateLaunchPlan> onNoExit,
                                         final Consumer<Runnable> settle,
                                         final BooleanSupplier confirm,
                                         final BooleanSupplier stillAllowed,
                                         final UiDispatcher ui) {

        final Consumer<UpdateLaunchPlan> release = plan -> {
            UPDATE_EXIT_IN_PROGRESS.set(false);
            onNoExit.accept(plan);
        };

        settle.accept(() -> {
            if (!UPDATE_EXIT_IN_PROGRESS.compareAndSet(false, true)) {
                return;
            }

            try {
                if (!confirm.getAsBoolean()) {
                    UPDATE_EXIT_IN_PROGRESS.set(false);
                    return;
                }

                startPrepareWorker(prepare, release, stillAllowed, ui);
            } catch (Throwable t) {
                UPDATE_EXIT_IN_PROGRESS.set(false);
                throw t;
            }
        });
    }

    /** Runs {@code prepare} off the event thread and continues on it. */
    private static void startPrepareWorker(final Supplier<UpdateLaunchPlan> prepare,
                                           final Consumer<UpdateLaunchPlan> onNoExit,
                                           final BooleanSupplier stillAllowed,
                                           final UiDispatcher ui) {

        Thread worker = new Thread(() -> {
            UpdateLaunchPlan prepared = null;
            Throwable problem = null;

            try {
                prepared = prepare.get();
            } catch (Throwable t) {
                problem = t;
            }

            final UpdateLaunchPlan plan = prepared;
            final Throwable failure = problem;

            ui.runOnUi(() -> runUpdateExit(
                    () -> {
                        if (failure instanceof RuntimeException re) {
                            throw re;
                        }
                        if (failure != null) {
                            throw new IllegalStateException(failure);
                        }
                        return plan;
                    },
                    onNoExit,
                    stillAllowed,
                    ApplicationRuntimeLauncher::shutdownCurrentRuntime,
                    System::exit));
        }, "update-prepare");
        worker.setDaemon(true);
        worker.start();
    }

    private static void shutdownCurrentRuntime() {
        if (currentRuntime != null) {
            currentRuntime.shutdownRuntime();
        }
    }

    /**
     * The ordered steps of an update exit, without threads or dialogs, so the order can be
     * tested: prepare, check {@code stillAllowed}, shut down, launch, exit.
     *
     * @param prepare  yields the plan; a throw or a null result counts as a failure
     * @param onNoExit called instead of exiting; gets {@code null} when {@code prepare} failed
     * @param stillAllowed asked only for a plan that would exit; false or a throw keeps the
     *                     application running and hands the plan to {@code onNoExit}
     * @param shutdown releases the runtime's resources
     * @param exit     terminates the process with the given code
     * @return the exit code passed to {@code exit}, or {@link #UPDATE_NOT_EXITED}
     */
    static int runUpdateExit(final Supplier<UpdateLaunchPlan> prepare,
                             final Consumer<UpdateLaunchPlan> onNoExit,
                             final BooleanSupplier stillAllowed,
                             final Runnable shutdown,
                             final IntConsumer exit) {

        UpdateLaunchPlan plan = null;

        try {
            plan = prepare.get();
        } catch (RuntimeException e) {
            LOGGER.log(Level.SEVERE, "Preparing the update failed", e);
        }

        if (plan == null || !plan.ok() || !plan.exitsApplication()) {
            onNoExit.accept(plan);
            return UPDATE_NOT_EXITED;
        }

        boolean allowed;

        try {
            allowed = stillAllowed.getAsBoolean();
        } catch (RuntimeException e) {
            LOGGER.log(Level.WARNING, "Could not re-check whether the update may exit", e);
            allowed = false;
        }

        if (!allowed) {
            LOGGER.info("Update exit dropped: a chat connection became active while preparing");
            onNoExit.accept(plan);
            return UPDATE_NOT_EXITED;
        }

        try {
            shutdown.run();
        } catch (Throwable e) {
            // The process ends anyway; the launch must not depend on a clean teardown.
            LOGGER.log(Level.WARNING, "Shutdown before the update was incomplete", e);
        }

        int code = 0;

        try {
            plan.launchAfterShutdown();
        } catch (java.io.IOException | RuntimeException e) {
            LOGGER.log(Level.SEVERE, "Could not start the update", e);
            System.err.println("KST4Contest could not start the update: " + e.getMessage());
            code = UPDATE_LAUNCH_FAILED_EXIT_CODE;
        }

        exit.accept(code);
        return code;
    }

    /** Asks the next runtime start to show the setup wizard. */
    static void requestSetupWizard() {
        SETUP_WIZARD_REQUESTED.set(true);
    }

    /**
     * Tells a starting runtime whether the wizard was asked for, and forgets the request.
     *
     * @return true exactly once per request
     */
    static boolean consumeSetupWizardRequest() {
        return SETUP_WIZARD_REQUESTED.getAndSet(false);
    }

    /**
     * Marks a profile switch as in progress if none is currently running.
     *
     * @return true if this call obtained the mark
     */
    static boolean beginSwitch() {
        return SWITCH_IN_PROGRESS.compareAndSet(false, true);
    }

    /** Clears the in-progress mark of a profile switch. */
    static void endSwitch() {
        SWITCH_IN_PROGRESS.set(false);
    }

    /**
     * Rebuilds the runtime of the active profile with the setup wizard in front of it.
     *
     * <p>The running runtime is torn down first and the wizard shown afterwards, not the
     * other way round: a runtime shutting down flushes its pending layout write, and that
     * must not land on the file the wizard has just written.</p>
     *
     * <p>The wizard is requested only once this call owns the switch. A call refused
     * because a switch is already under way therefore leaves that switch's request alone:
     * clearing it would let the running switch end the session and then start without the
     * wizard it was made for.</p>
     *
     * @return true if the new runtime was built
     */
    public static boolean rerunSetupWizard() {
        OperatorProfileSelection active = ActiveOperatorProfile.get();

        if (active == null) {
            return false;
        }

        if (!beginSwitch()) {
            return false;
        }

        try {
            requestSetupWizard();

            boolean switched = false;
            try {
                switched = performSwitch(active.getProfile());
            } finally {
                if (!switched) {
                    // The request is this call's own, and no start consumed it.
                    consumeSetupWizardRequest();
                }
            }
            return switched;
        } finally {
            endSwitch();
        }
    }

    /**
     * Replaces the running runtime with one bound to another operator profile.
     *
     * @param targetProfile profile to activate
     * @return true if the new runtime was built; false also when another switch is
     *         already under way
     */
    public static boolean switchProfile(final OperatorProfile targetProfile) {

        if (!beginSwitch()) {
            return false;
        }

        try {
            return performSwitch(targetProfile);
        } finally {
            endSwitch();
        }
    }

    /** The switch itself. The caller holds the switch-in-progress mark. */
    private static boolean performSwitch(final OperatorProfile targetProfile) {

        if (targetProfile == null) {
            return false;
        }

        new OperatorProfileStore().recordLastUsed(targetProfile.getProfileId());

        if (currentRuntime != null) {
            currentRuntime.shutdownRuntime();
        }

        ActiveOperatorProfile.set(OperatorProfilePaths.resolve(targetProfile));

        Kst4ContestApplication nextRuntime = new Kst4ContestApplication();

        try {
            nextRuntime.startRuntime();
        } catch (Exception e) {
            // The previous runtime is already gone, so there is nothing left to return to.
            LOGGER.log(Level.SEVERE, "Could not start the selected operator profile", e);
            Kst4ContestApplication.alertWindowEvent(
                    "The operator profile could not be started: " + e.getMessage()
                            + "\n\nKST4Contest has to be closed.");
            System.exit(1);
            return false;
        }

        setCurrent(nextRuntime);
        return true;
    }
}
