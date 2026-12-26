package kst4contest.controller;

import kst4contest.model.Band;
import kst4contest.model.ChatPreferences;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

class LoggerLocatorTest {
    // Reduced DXLog 2.6.40 BCLOG samples, with unrelated station metadata removed.
    private static final String LINE =
            "QSO:   144 PH 2005-09-26 1603 DL0TST        59  173  JO51IJ 9A4M          59  346  JN85EI";
    private static final String NATIVE = "<logger>DXLog.net v2.6.40</logger>"
            + "<exch1>346</exch1><exch2>JN85EI</exch2><exch3/><exch4/>";

    private static LoggerLocator resolve(Map<String,String> values) {
        return LoggerLocator.resolve(key -> values.getOrDefault(key, ""), "9A4M");
    }

    private static LoggerLocator n1mm(String line) {
        return resolve(Map.of("app", "N1MM", "mycall", "DL0TST", "CabrilloString", line));
    }

    @Test
    void nativeFieldsAcceptOnlyCompleteLocatorsAndOnlyForDxLog() {
        for (int i = 1; i <= 4; i++) {
            String tag = "exch" + i;
            assertEquals("JN85EI", resolve(Map.of("logger", "DXLog.net v2.6.40", tag, "jn85ei")).value());
            assertNull(resolve(Map.of("app", "QARTest", tag, "JN85EI")).value());
            assertNull(resolve(Map.of("app", "DXLog", tag, "JN85EIZZ")).value());
        }
    }

    @Test
    void legacyExchangeAndMatchingFieldsRemainUsable() {
        assertEquals("JO41HK", resolve(Map.of("rcvnr", "001JO41HK")).value());
        LoggerLocator same = resolve(Map.of("app", "DXLog", "gridsquare", "jo41hk",
                "rcvnr", "123JO41HK", "exch2", "JO41HK"));
        assertFalse(same.hasConflict());
        assertEquals("JO41HK", same.value());
    }

    @Test
    void neverUseOwnGridOrGuessFromAnUnrelatedOrTruncatedRecord() {
        for (String line : new String[]{LINE.substring(0, LINE.indexOf("9A4M")),
                LINE.replace("9A4M", "9A4MZ"), LINE.replace("DL0TST", "DL0ABC"),
                LINE.replace("JN85EI", "JN85"), LINE.replace("JN85EI", "JN85ZZ"),
                LINE.replace("JN85EI", ""), LINE + " JO33AA", LINE + "\n" + LINE}) {
            assertNull(n1mm(line).value(), line);
        }
        assertEquals("JN85EI", n1mm(LINE).value());
        assertNull(resolve(Map.of("app", "UCXLog", "mycall", "DL0TST", "CabrilloString", LINE)).value());
    }

    @Test
    void conflictingSourcesDoNotSupplyAStationOrGridUpdate() {
        for (Map<String,String> fields : java.util.List.of(
                Map.of("app", "DXLog", "exch2", "JN85EI", "exch4", "JN85TE"),
                Map.of("app", "N1MM", "mycall", "DL0TST", "gridsquare", "JN85TE", "CabrilloString", LINE),
                Map.of("gridsquare", "JN85EI", "rcvnr", "012JN85TE"))) {
            LoggerLocator result = resolve(fields);
            assertTrue(result.hasConflict());
            assertNull(result.value());
        }
    }

    @Test
    void replayFillsMissingLocatorAndPreservesItOnConflict(@TempDir Path temp) throws Exception {
        ChatPreferences preferences = new ChatPreferences(temp.resolve("prefs.xml"));
        preferences.setLogsynch_ucxUDPWkdCallListenerEnabled(true);
        preferences.setLogSynch_storeWorkedCallSignsFileNameUDPMessageBackup(temp.resolve("backup.txt").toString());
        ChatController controller = new ChatController();
        controller.setChatPreferences(preferences);
        String path = "profiles/" + UUID.randomUUID() + "/test.db";
        DBController db = new DBController(path, false);
        controller.setDbHandler(db);
        ReadUDPbyUCXMessageThread listener = new ReadUDPbyUCXMessageThread(0, controller, (k, m) -> {});
        String start = "<contactreplace><band>144</band><mycall>DL0TST</mycall><call>9A4M</call>";
        try {
            listener.processUCXUDPMessage(start + "</contactreplace>");
            assertTrue(db.fetchWorkedGrossFieldsFromDB().isEmpty());
            listener.processUCXUDPMessage(start + "<app>N1MM</app><rcvnr/><gridsquare/><exchange1/>"
                    + "<CabrilloString>" + LINE + " \r\n</CabrilloString></contactreplace>");
            assertEquals("JN85EI", db.fetchChatMemberWkdDataFromDB().get("9A4M").getQra());
            listener.processUCXUDPMessage(start + NATIVE + "<gridsquare>JO99AA</gridsquare></contactreplace>");
            listener.processUCXUDPMessage("<contactinfo><band>144</band><call>DL9STR/P</call>"
                    + NATIVE.replace("JN85EI","JO62CC") + "</contactinfo>");
            assertEquals(4, listener.savedCount());
            assertTrue(listener.diagnostics().contains("withLocator=2 withoutLocator=2 locatorConflicts=1"),
                    listener.diagnostics());
        } finally {
            db.closeDBConnection();
        }
        DBController reopened = new DBController(path, false);
        try {
            var rows = reopened.fetchChatMemberWkdDataFromDB();
            assertTrue(rows.get("9A4M").isWorked144());
            assertEquals("JN85EI", rows.get("9A4M").getQra());
            assertEquals("JO62CC", rows.get("DL9STR").getQra());
            assertEquals(Set.of("JN85", "JO62"), reopened.fetchWorkedGrossFieldsFromDB().get(Band.B_144));
        } finally {
            reopened.closeDBConnection();
        }
    }
}
