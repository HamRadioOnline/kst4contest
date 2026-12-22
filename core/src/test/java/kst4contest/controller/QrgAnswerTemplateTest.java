package kst4contest.controller;

import kst4contest.model.ChatPreferences;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.OptionalDouble;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

/** The configurable QRG reply (#84) and the antenna heading in it (#167). */
class QrgAnswerTemplateTest {

    @TempDir
    Path directory;

    private ChatPreferences prefs;

    @BeforeEach
    void setUp() {
        prefs = new ChatPreferences(directory.resolve("preferences.xml"));
        prefs.setMYQRGFirstCat("144.300");
        prefs.setMYQRGSecondCat("");
        prefs.setStn_loginLocatorMainCat("JO50LL");
        prefs.getActualQTF().set(270.0);
    }

    private String resolve(String template, String qrg, OptionalDouble heading) {
        return QrgAnswerTemplate.resolve(template, qrg, heading, prefs);
    }

    @Test
    void theDefaultTextGivesTheHeadingOnlyWhileARotatorReportsOne() {
        String shipped = prefs.getMessageHandling_qrgAnswerText();

        assertEquals("QRG is: 144.300 QTF 135", resolve(shipped, "144.300", OptionalDouble.of(134.6)));
        assertEquals("QRG is: 144.300", resolve(shipped, "144.300", OptionalDouble.empty()));
    }

    @Test
    void aHeadingRoundedToAFullCircleIsNorth() {
        assertEquals("QTF 0", resolve("REPLYQTF", "144.300", OptionalDouble.of(359.7)));
    }

    @Test
    void theCategoryQrgAndTheGlobalVariablesAreIndependent() {
        assertEquals("1296.200 / 144.300 in JO50LL beam 270",
                resolve("REPLYQRG / MYQRG in MYLOCATOR beam MYQTF", " 1296.200 ", OptionalDouble.empty()));
    }

    @Test
    void aMissingQrgOrAnEmptyTextYieldsNoReply() {
        assertNull(resolve("QRG is: REPLYQRG", " ", OptionalDouble.empty()));
        assertNull(resolve("QRG is: REPLYQRG", null, OptionalDouble.empty()));
        assertNull(resolve("  ", "144.300", OptionalDouble.empty()));
        assertNull(resolve("also on SECONDQRG", "144.300", OptionalDouble.empty()));
        assertNull(resolve("REPLYQTF", "144.300", OptionalDouble.empty()));
    }
}
