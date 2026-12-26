package kst4contest.controller;

import kst4contest.model.Band;
import kst4contest.model.ChatMember;
import kst4contest.model.ChatPreferences;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.UUID;
import java.util.function.BooleanSupplier;

import static org.junit.jupiter.api.Assertions.*;

class LoggerUdpLifecycleTest {
    private static final InetAddress LOCAL = InetAddress.getLoopbackAddress();
    @TempDir Path temp;

    private static void waitFor(BooleanSupplier condition) throws Exception {
        long end = System.nanoTime() + 30_000_000_000L;
        while (!condition.getAsBoolean() && System.nanoTime() < end) Thread.sleep(10);
        assertTrue(condition.getAsBoolean());
    }

    private static void send(DatagramSocket tx, int port, String xml) throws Exception {
        byte[] bytes = xml.getBytes(StandardCharsets.UTF_8);
        tx.send(new DatagramPacket(bytes, bytes.length, LOCAL, port));
    }

    private static String qso(String call, String exchange) {
        String start = "<contactreplace><app>DXLog</app><band>144</band><call>" + call
                + "</call><rcvnr>" + exchange + "</rcvnr><comment>";
        String end = "</comment></contactreplace>";
        return start + "x".repeat(1100 - start.length() - end.length()) + end;
    }

    private ChatPreferences prefs() {
        ChatPreferences p = new ChatPreferences(temp.resolve("prefs.xml"));
        p.setLogsynch_ucxUDPWkdCallListenerEnabled(true);
        p.setTrxSynch_ucxLogUDPListenerEnabled(true);
        p.setLogSynch_storeWorkedCallSignsFileNameUDPMessageBackup(temp.resolve("backup.txt").toString());
        return p;
    }

    @Test
    void fullLogOfflineAndReopen() throws Exception {
        String path = "profiles/" + UUID.randomUUID() + "/test.db";
        DBController db = new DBController(path, false);
        ChatController c = new ChatController();
        ChatPreferences p = prefs();
        c.setChatPreferences(p);
        c.setDbHandler(db);
        c.setDisconnectionPerformedByUser(true);
        try (DatagramSocket rx = new DatagramSocket(0, LOCAL);
             DatagramSocket tx = new DatagramSocket(0, LOCAL)) {
            ReadUDPbyUCXMessageThread listener = new ReadUDPbyUCXMessageThread(rx, c, (key, msg) -> {});
            listener.setDaemon(true);
            listener.start();
            try {
                waitFor(listener::ready);
                String[] rows = rows();
                for (int pass = 1; pass <= 2; pass++) {
                    for (int i = 0; i < rows.length; i++) {
                        String[] fields = rows[i].split(",");
                        send(tx, rx.getLocalPort(), qso(fields[0], fields[1]));
                        if (rx.getReceiveBufferSize() < 524288 && i % 16 == 15) {
                            int count = (pass - 1) * rows.length + i + 1;
                            waitFor(() -> listener.savedCount() >= count);
                        }
                        if (i == 60) send(tx, rx.getLocalPort(),
                                "<RadioInfo><Freq>14430000</Freq><Mode>CW</Mode></RadioInfo>");
                    }
                    int expected = pass * (rows.length + 1);
                    waitFor(() -> listener.receivedCount() >= expected);
                    if (pass == 1) waitFor(() -> listener.savedCount() == rows.length);
                }
            } finally {
                listener.interrupt();
                listener.join(30000);
            }
            assertFalse(listener.isAlive());
            assertEquals(558, listener.savedCount(), listener.diagnostics());
            assertEquals(0, listener.dropCount());
            assertEquals(279, db.fetchChatMemberWkdDataFromDB().size());
            assertEquals("144.300.00", p.getMYQRGFirstCat().get());
            ChatMember manual = new ChatMember();
            manual.setCallSign("DL0TEST-2");
            assertTrue(c.markStationWorkedOnBand(manual, Band.B_432));
        } finally {
            db.closeDBConnection();
        }
        DBController reopened = new DBController(path, false);
        try {
            var stored = reopened.fetchChatMemberWkdDataFromDB();
            assertTrue(stored.get("9A4M").isWorked144());
            assertTrue(stored.get("9A4MZ").isWorked144());
            assertTrue(stored.get("DL0TEST").isWorked432());
        } finally {
            reopened.closeDBConnection();
        }
    }

    @Test
    void repeatedLargeLogKeepsAllDistinctContacts() throws Exception {
        DBController db = new DBController("profiles/" + UUID.randomUUID() + "/test.db", false);
        ChatController c = new ChatController();
        c.setChatPreferences(prefs());
        c.setDbHandler(db);
        try (DatagramSocket rx = new DatagramSocket(0, LOCAL);
             DatagramSocket tx = new DatagramSocket(0, LOCAL)) {
            var reader = new ReadUDPbyUCXMessageThread(rx, c, (key, msg) -> {});
            reader.setDaemon(true);
            reader.start();
            try {
                waitFor(reader::ready);
                for (int i = 1; i <= 6000; i++) {
                    send(tx, rx.getLocalPort(), qso("DL" + (i % 3000) + "XYZ", "012JN75ST"));
                    // Limit in-flight datagrams on hosts with small kernel buffers.
                    if (i % 32 == 0) {
                        int sent = i;
                        waitFor(() -> reader.receivedCount() >= sent);
                    }
                }
                waitFor(() -> reader.receivedCount() == 6000);
            } finally {
                reader.interrupt();
                reader.join(30000);
            }
            assertEquals(6000, reader.savedCount(), reader.diagnostics());
            assertEquals(0, reader.dropCount());
            assertEquals(3000, db.fetchChatMemberWkdDataFromDB().size());
        } finally {
            db.closeDBConnection();
        }
    }

    private static String[] rows() {
        String[] result = new String[279];
        for (int i = 0; i < result.length; i++) result[i] = "DL" + i + "XYZ,012JN75ST";
        result[36] = "9A4MZ,009JN85TE";
        result[172] = "9A4M,346JN85EI";
        return result;
    }

    @Test
    void retriesOccupiedPortAndRebindsOnlyOnConfigurationChange() throws Exception {
        ChatController c = new ChatController();
        ChatPreferences p = prefs();
        c.setChatPreferences(p);
        try {
            int port;
            try (DatagramSocket busy = new DatagramSocket(0)) {
                port = busy.getLocalPort();
                p.setLogsynch_ucxUDPWkdCallListenerPort(port);
                c.reconfigureLoggerUdp();
                waitFor(() -> !c.loggerListener().diagnostics().contains("restarts=0"));
            }
            var listener = c.loggerListener();
            waitFor(() -> listener.boundPort() == port);
            c.setDisconnectionPerformedByUser(true);
            c.reconfigureLoggerUdp();
            assertSame(listener, c.loggerListener());
            try (DatagramSocket next = new DatagramSocket(0)) {
                p.setLogsynch_ucxUDPWkdCallListenerPort(next.getLocalPort());
            }
            c.reconfigureLoggerUdp();
            assertFalse(listener.isAlive());
            waitFor(() -> c.loggerListener().boundPort() == p.getLogsynch_ucxUDPWkdCallListenerPort());
            p.setLogsynch_ucxUDPWkdCallListenerEnabled(false);
            c.reconfigureLoggerUdp();
            assertNotNull(c.loggerListener());
            p.setTrxSynch_ucxLogUDPListenerEnabled(false);
            c.reconfigureLoggerUdp();
            assertNull(c.loggerListener());
        } finally {
            c.stopLoggerUdp();
        }
    }
}
