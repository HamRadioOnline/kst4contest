package kst4contest.controller;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.nio.file.Path;

import org.junit.jupiter.api.Test;

/**
 * Where the update check keeps its files. The feed cache keeps the name and place older
 * clients use (spec, compatibility rule 3), so a downgrade still finds it; everything
 * else lives in {@code updates/}.
 */
class ChatControllerUpdatePathsTest {

    private static final Path HOME = Path.of("home", "op");

    @Test
    void feedCacheKeepsTheLegacyNameAndPlace() {
        assertEquals(HOME.resolve(".praktiKST").resolve("kst4ContestVersionInfo.xml"),
                ChatController.updateFeedCacheFile(HOME));
    }

    @Test
    void lastCheckLivesInTheUpdatesFolder() {
        assertEquals(HOME.resolve(".praktiKST").resolve("updates").resolve("last-check"),
                ChatController.updateLastCheckFile(HOME));
    }
}
