package kst4contest.service.update;

import kst4contest.service.update.model.UpdateError;

import java.io.IOException;
import java.nio.file.Path;
import java.util.Optional;

/**
 * What the application does for an update once {@link UpdateLauncher#prepare} has run: either a plan that can
 * proceed (possibly with a process to start after shutdown) or a failure that the UI reports.
 */
public final class UpdateLaunchPlan {

    /** The step that runs after the application has shut down. */
    interface Launch {
        void run() throws IOException;
    }

    private final boolean ok;
    private final boolean exitsApplication;
    private final UpdateError error;
    private final Path folderToOpen;
    private final String newFileName;
    private final Launch launch;

    private UpdateLaunchPlan(boolean ok, boolean exitsApplication, UpdateError error, Path folderToOpen,
                             String newFileName, Launch launch) {
        this.ok = ok;
        this.exitsApplication = exitsApplication;
        this.error = error;
        this.folderToOpen = folderToOpen;
        this.newFileName = newFileName;
        this.launch = launch;
    }

    static UpdateLaunchPlan failed(UpdateError error, Path folderToOpen) {
        return new UpdateLaunchPlan(false, false, error, folderToOpen, null, null);
    }

    /** A plan that ends the application; {@code launch} may be {@code null} when nothing starts afterwards. */
    static UpdateLaunchPlan exiting(Launch launch) {
        return new UpdateLaunchPlan(true, true, null, null, null, launch);
    }

    /** A plan that keeps the application running and only points the user at a folder. */
    static UpdateLaunchPlan manual(Path folderToOpen, String newFileName) {
        return new UpdateLaunchPlan(true, false, null, folderToOpen, newFileName, null);
    }

    /** A plan for installations that only show a hint; no file is touched and no process exists. */
    static UpdateLaunchPlan hintOnly() {
        return new UpdateLaunchPlan(true, false, null, null, null, null);
    }

    public boolean ok() {
        return ok;
    }

    /** Whether the application shuts down for this update. */
    public boolean exitsApplication() {
        return exitsApplication;
    }

    public Optional<UpdateError> error() {
        return Optional.ofNullable(error);
    }

    public Optional<Path> folderToOpen() {
        return Optional.ofNullable(folderToOpen);
    }

    /** Name of the new file when it stays in the updates folder. */
    public Optional<String> newFileName() {
        return Optional.ofNullable(newFileName);
    }

    /** Starts the follow-up process, if the plan has one. Call only after the shutdown has finished. */
    public void launchAfterShutdown() throws IOException {
        if (launch != null) {
            launch.run();
        }
    }
}
