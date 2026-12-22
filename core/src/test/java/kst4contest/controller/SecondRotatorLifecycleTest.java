package kst4contest.controller;

import kst4contest.model.ChatCategory;
import kst4contest.model.ChatPreferences;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.*;

class SecondRotatorLifecycleTest {

    @TempDir
    Path directory;

    @Test
    void rotatorTwoIsWantedOnlyWithSo2rAndItsOwnSwitch() {
        ChatPreferences prefs = new ChatPreferences(directory.resolve("p.xml"));
        assertFalse(ChatController.secondRotatorWanted(prefs));

        prefs.setStn_pstRotator2Enabled(true);
        assertFalse(ChatController.secondRotatorWanted(prefs), "rotator 2 without SO2R");

        prefs.setTrxSynch_so2rEnabled(true);
        assertTrue(ChatController.secondRotatorWanted(prefs));

        prefs.setStn_pstRotator2Enabled(false);
        assertFalse(ChatController.secondRotatorWanted(prefs));
    }

    /** The second category must never announce the heading of rotator 1's antenna (#167). */
    @Test
    void withSo2rTheSecondCategoryUsesTheHeadingOfRotatorTwo() {
        ChatController controller = new ChatController();
        ChatPreferences prefs = new ChatPreferences(directory.resolve("heading.xml"));
        controller.setChatPreferences(prefs);
        ChatCategory second = new ChatCategory(ChatCategory.MICROWAVE);
        controller.setChatCategorySecondChat(second);

        prefs.setTrxSynch_so2rEnabled(true);
        assertTrue(controller.reportedHeadingFor(second).isEmpty());

        controller.secondRotator().onAzimuthUpdate(90.0);
        assertEquals(90.0, controller.reportedHeadingFor(second).orElseThrow());
        assertTrue(controller.reportedHeadingFor(new ChatCategory(ChatCategory.VUHF)).isEmpty());

        prefs.setTrxSynch_so2rEnabled(false);
        assertTrue(controller.reportedHeadingFor(second).isEmpty(), "without SO2R only rotator 1 counts");
    }

    @Test
    void sessionRunsOnlyInStatesBetweenStartAndStop() {
        assertFalse(ChatController.sessionRunning(null));
        assertFalse(ChatController.sessionRunning(On4KstConnectionState.DISCONNECTED));
        assertFalse(ChatController.sessionRunning(On4KstConnectionState.STOPPING));
        assertTrue(ChatController.sessionRunning(On4KstConnectionState.CONNECTING));
        assertTrue(ChatController.sessionRunning(On4KstConnectionState.ONLINE));
        assertTrue(ChatController.sessionRunning(On4KstConnectionState.RECONNECT_WAIT));
    }
}
