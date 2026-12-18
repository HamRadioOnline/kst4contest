package kst4contest.service.update;

import java.io.IOException;
import java.util.List;
import java.util.Map;

/**
 * Starts an external process. The command is an argument vector, never a shell line; values such as file paths
 * and hashes travel in {@code env}. Tests replace this to capture what would be started.
 */
public interface ProcessStarter {

    Process start(List<String> command, Map<String, String> env) throws IOException;

    /** The production starter: inherits the environment, adds {@code env}, discards all output. */
    static ProcessStarter system() {
        return (command, env) -> {
            ProcessBuilder builder = new ProcessBuilder(command);
            builder.environment().putAll(env);
            builder.redirectInput(ProcessBuilder.Redirect.from(nullDevice()));
            builder.redirectOutput(ProcessBuilder.Redirect.DISCARD);
            builder.redirectError(ProcessBuilder.Redirect.DISCARD);
            return builder.start();
        };
    }

    private static java.io.File nullDevice() {
        return new java.io.File(System.getProperty("os.name", "").toLowerCase().startsWith("win") ? "NUL" : "/dev/null");
    }
}
