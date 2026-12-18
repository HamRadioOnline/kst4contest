package kst4contest;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ApplicationConstantsTest {

    @Test
    void currentVersionHasNoSuffix() {
        assertTrue(ApplicationConstants.APPLICATION_CURRENT_VERSION.matches("^\\d+\\.\\d+\\.\\d+$"),
                ApplicationConstants.APPLICATION_CURRENT_VERSION);
    }

    @Test
    @SuppressWarnings("deprecation")
    void numericVersionMatchesProtocolVersion() {
        String[] parts = ApplicationConstants.APPLICATION_CURRENT_VERSION.split("\\.");
        double expected = Integer.parseInt(parts[0]) + Integer.parseInt(parts[1]) / 100.0
                + Integer.parseInt(parts[2]) / 1000.0;
        assertEquals(expected, ApplicationConstants.APPLICATION_CURRENTVERSIONNUMBER, 1e-9);
    }
}
