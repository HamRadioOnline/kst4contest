package kst4contest.service.dxcluster;

import org.junit.jupiter.api.Test;
import org.w3c.dom.Document;
import org.w3c.dom.Element;

import javax.xml.parsers.DocumentBuilderFactory;
import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.SocketTimeoutException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;

import static org.junit.jupiter.api.Assertions.*;

class ExternalDxClusterClientTest {
    private static final String SECRET = "separate-cluster-secret";
    private static final String SPOT = "DX de G1YBB:    432210.0  DO5AMF/P     SSB CQ UK AC     1215Z JO51";

    @Test
    void protocolPreservesOriginalSpotAndValidatesCommands() {
        assertEquals("DX 432210.0 DO5AMF/P CQ", DxClusterProtocol.spotCommand("432,210", "do5amf/p", "CQ"));
        assertEquals("DX 1296200.1 G1YBB", DxClusterProtocol.spotCommand("1296.2001", "G1YBB", ""));
        assertThrows(IllegalArgumentException.class, () -> DxClusterProtocol.spotCommand("432.2\r", "G1YBB\nDX", ""));
        assertThrows(IllegalArgumentException.class, () -> DxClusterProtocol.spotCommand("432.2", "G1YBB", "CQ\r\nquit"));
        assertThrows(IllegalArgumentException.class, () -> DxClusterProtocol.spotCommand("-1", "G1YBB", ""));
        assertNull(DxClusterProtocol.parseSpot("G1YBB de NODE>"));
        assertNull(DxClusterProtocol.parseSpot("DX de G1YBB: 432210.0 DO5AMF/P 9999Z"));
        DxClusterSpot incoming = DxClusterProtocol.parseSpot(SPOT + "\u0007\u0007");
        assertNotNull(incoming);
        assertEquals(SPOT, incoming.getLine());
        assertEquals("G1YBB", incoming.getSpotter());
        assertEquals("DO5AMF/P", incoming.getDxCallsign());
        assertEquals("144.321", DxClusterProtocol.explicitOwnQrgMhz("144.321.00"));
        assertEquals("1296.2001", DxClusterProtocol.explicitOwnQrgMhz("1296.200.1"));
        assertEquals("432.0882", DxClusterProtocol.explicitOwnQrgMhz("432088.2"));
        assertEquals("432.088", DxClusterProtocol.explicitOwnQrgMhz("432 088"));
        assertEquals("", DxClusterProtocol.explicitOwnQrgMhz(".205"));
        assertEquals("", DxClusterProtocol.explicitOwnQrgMhz("205"));
    }

    @Test
    void settingsXmlIsBackwardCompatibleAndOnlyStoresOptInSecrets() throws Exception {
        Document doc = DocumentBuilderFactory.newInstance().newDocumentBuilder().newDocument();
        Element root = doc.createElement("notifications");
        doc.appendChild(root);
        assertEquals(DxClusterSettings.defaults(), DxClusterSettingsXml.read(root));
        DxClusterProfile remembered = new DxClusterProfile("a", "Node A", "localhost", 7300, "G1YBB", SECRET, true);
        DxClusterProfile ephemeral = new DxClusterProfile("b", "Node B", "localhost", 7301, "G1YBB", "ephemeral", false);
        DxClusterSettings value = new DxClusterSettings(true, true, false, "a", List.of(remembered, ephemeral));
        DxClusterSettingsXml.append(doc, root, value);
        DxClusterSettings recovered = DxClusterSettingsXml.read(root);
        assertEquals(remembered, recovered.getActiveProfile());
        assertEquals("", recovered.getProfiles().get(1).getPassword());
        assertFalse(root.getTextContent().contains("ephemeral"));
        assertFalse(recovered.isReconnect());
        assertFalse(remembered.toString().contains(SECRET));
    }

    @Test
    void fragmentedLoginPasswordSpotEchoAndDisconnect() throws Exception {
        LinkedBlockingQueue<DxClusterSpot> received = new LinkedBlockingQueue<>();
        try (ServerSocket server = listener(); ExternalDxClusterClient client = new ExternalDxClusterClient(received::add)) {
            client.configure(false, settings(server, SECRET));
            assertEquals(ExternalDxClusterClient.State.WAITING_FOR_ON4KST, client.getSnapshot().getState());
            client.configure(true, settings(server, SECRET));
            try (Socket peer = server.accept()) {
                peer.setSoTimeout(3000);
                BufferedReader lines = reader(peer);
                send(peer, "lo");
                send(peer, "gin:");
                assertEquals("G1YBB", lines.readLine());
                send(peer, "Pass");
                send(peer, "word:");
                assertEquals(SECRET, lines.readLine());
                send(peer, SECRET + "\r\nG1YBB de TEST>\r\n");
                await(() -> client.getSnapshot().getState() == ExternalDxClusterClient.State.LOGGED_IN);
                assertEquals(ExternalDxClusterClient.PostingPermission.UNKNOWN, client.getSnapshot().getPostingPermission());
                assertTrue(client.submitSpot("432.210", "DO5AMF/P", "SSB CQ UK AC"));
                assertFalse(client.submitSpot("432.210", "DO5AMF/P", "SSB CQ UK AC"));
                assertEquals("DX 432210.0 DO5AMF/P SSB CQ UK AC", lines.readLine());
                send(peer, SPOT + "\u0007\u0007\r\n");
                DxClusterSpot spot = received.poll(3, TimeUnit.SECONDS);
                assertNotNull(spot);
                assertEquals(SPOT, spot.getLine());
                await(() -> client.getSnapshot().getPostState() == ExternalDxClusterClient.PostState.ACCEPTED);
                assertEquals(ExternalDxClusterClient.PostingPermission.CONFIRMED, client.getSnapshot().getPostingPermission());
                assertTrue(client.getTranscript().stream().noneMatch(entry -> entry.getText().contains(SECRET)));
                client.configure(false, settings(server, SECRET));
                assertEquals(ExternalDxClusterClient.State.WAITING_FOR_ON4KST, client.getSnapshot().getState());
                assertEquals(ExternalDxClusterClient.PostingPermission.UNKNOWN, client.getSnapshot().getPostingPermission());
                assertEquals(-1, peer.getInputStream().read());
                client.clearTranscript();
                assertTrue(client.getTranscript().isEmpty());
            }
        }
    }

    @Test
    void passwordRequiredWithoutConfiguredPassword() throws Exception {
        try (ServerSocket server = listener(); ExternalDxClusterClient client = new ExternalDxClusterClient(spot -> {})) {
            client.configure(true, settings(server, ""));
            try (Socket peer = server.accept()) {
                peer.setSoTimeout(3000);
                send(peer, "Callsign:");
                assertEquals("G1YBB", reader(peer).readLine());
                send(peer, "Password:");
                await(() -> client.getSnapshot().getState() == ExternalDxClusterClient.State.PASSWORD_REQUIRED);
                assertFalse(client.submitSpot("432.210", "DO5AMF/P", "CQ"));
                assertEquals(-1, peer.getInputStream().read());
            }
        }
    }

    @Test
    void loginWithoutPasswordAndPostingRestriction() throws Exception {
        LinkedBlockingQueue<DxClusterSpot> received = new LinkedBlockingQueue<>();
        try (ServerSocket server = listener(); ExternalDxClusterClient client = new ExternalDxClusterClient(received::add)) {
            client.configure(true, settings(server, ""));
            try (Socket peer = server.accept()) {
                peer.setSoTimeout(3000);
                send(peer, "login:");
                assertEquals("G1YBB", reader(peer).readLine());
                send(peer, "You are not registered to send spots.\r\n" + SPOT + "\r\n");
                await(() -> client.getSnapshot().getState() == ExternalDxClusterClient.State.RECEIVE_ONLY);
                assertEquals(ExternalDxClusterClient.PostingPermission.RESTRICTED, client.getSnapshot().getPostingPermission());
                assertFalse(client.submitSpot("432.210", "DO5AMF/P", "CQ"));
                assertNotNull(received.poll(3, TimeUnit.SECONDS));
            }
        }
    }

    @Test
    void explicitPostOnlyWithPasswordlessLoginAndRejection() throws Exception {
        try (ServerSocket server = listener(); ExternalDxClusterClient client = new ExternalDxClusterClient(spot -> {})) {
            client.configure(true, settings(server, ""));
            try (Socket peer = server.accept()) {
                peer.setSoTimeout(3000);
                BufferedReader lines = reader(peer);
                send(peer, "login:");
                assertEquals("G1YBB", lines.readLine());
                send(peer, "G1YBB de TEST 27-Dec-2026 1320Z >");
                await(() -> client.getSnapshot().getState() == ExternalDxClusterClient.State.LOGGED_IN);
                peer.setSoTimeout(400);
                assertThrows(SocketTimeoutException.class, () -> peer.getInputStream().read());
                peer.setSoTimeout(3000);
                assertTrue(client.submitSpot("432.210", "G1YBB", "CQ"));
                assertEquals("DX 432210.0 G1YBB CQ", lines.readLine());
                send(peer, "Spot rejected\r\n");
                await(() -> client.getSnapshot().getPostState() == ExternalDxClusterClient.PostState.REJECTED);
                assertEquals(ExternalDxClusterClient.PostingPermission.UNKNOWN, client.getSnapshot().getPostingPermission());
            }
        }
    }

    @Test
    void userTrafficDoesNotTriggerAuthenticationOrPostingRestriction() throws Exception {
        LinkedBlockingQueue<DxClusterSpot> received = new LinkedBlockingQueue<>();
        try (ServerSocket server = listener(); ExternalDxClusterClient client = new ExternalDxClusterClient(received::add)) {
            client.configure(true, settings(server, SECRET));
            try (Socket peer = server.accept()) {
                peer.setSoTimeout(3000);
                BufferedReader lines = reader(peer);
                send(peer, "Please enter your callsign:");
                assertEquals("G1YBB", lines.readLine());
                send(peer, "To ALL de DL1ABC: Password:\r\nDX de DL1ABC: malformed Password:\r\n");
                peer.setSoTimeout(400);
                assertThrows(SocketTimeoutException.class, () -> peer.getInputStream().read());
                peer.setSoTimeout(3000);
                send(peer, "Please enter your password:");
                assertEquals(SECRET, lines.readLine());
                send(peer, "G1YBB de TEST>\r\n");
                await(() -> client.getSnapshot().canSubmit());
                String commentSpot = "DX de DL1ABC: 432210.0 DO5AMF/P read-only, not registered, Password: 1215Z";
                send(peer, commentSpot + "\r\nTo ALL de DL1ABC: you are not registered\r\nPassword:\r\n");
                assertEquals(commentSpot, received.poll(3, TimeUnit.SECONDS).getLine());
                peer.setSoTimeout(400);
                assertThrows(SocketTimeoutException.class, () -> peer.getInputStream().read());
                assertEquals(ExternalDxClusterClient.State.LOGGED_IN, client.getSnapshot().getState());
                assertEquals(ExternalDxClusterClient.PostingPermission.UNKNOWN, client.getSnapshot().getPostingPermission());
                assertTrue(client.getSnapshot().canSubmit());
            }
        }
    }

    @Test
    void genuineRestrictionAfterSubmissionDisablesPostingButKeepsReceiving() throws Exception {
        LinkedBlockingQueue<DxClusterSpot> received = new LinkedBlockingQueue<>();
        try (ServerSocket server = listener(); ExternalDxClusterClient client = new ExternalDxClusterClient(received::add)) {
            client.configure(true, settings(server, ""));
            try (Socket peer = server.accept()) {
                peer.setSoTimeout(3000);
                BufferedReader lines = reader(peer);
                send(peer, "login:");
                assertEquals("G1YBB", lines.readLine());
                send(peer, "G1YBB de TEST>\r\n");
                await(() -> client.getSnapshot().canSubmit());
                assertTrue(client.submitSpot("432.210", "DO5AMF/P", "CQ"));
                assertEquals("DX 432210.0 DO5AMF/P CQ", lines.readLine());
                send(peer, "You must register before sending spots.\r\n" + SPOT + "\r\n");
                await(() -> client.getSnapshot().getPostState() == ExternalDxClusterClient.PostState.REJECTED);
                assertEquals(ExternalDxClusterClient.PostingPermission.RESTRICTED, client.getSnapshot().getPostingPermission());
                assertFalse(client.submitSpot("432.210", "DO5AMF/P", "CQ"));
                assertNotNull(received.poll(3, TimeUnit.SECONDS));
            }
        }
    }

    @Test
    void configuredPasswordIsNotSentAfterPasswordlessLogin() throws Exception {
        LinkedBlockingQueue<DxClusterSpot> received = new LinkedBlockingQueue<>();
        try (ServerSocket server = listener(); ExternalDxClusterClient client = new ExternalDxClusterClient(received::add)) {
            client.configure(true, settings(server, SECRET));
            try (Socket peer = server.accept()) {
                peer.setSoTimeout(3000);
                send(peer, "login:");
                assertEquals("G1YBB", reader(peer).readLine());
                send(peer, "G1YBB de TEST>\r\n");
                await(() -> client.getSnapshot().canSubmit());
                String commentSpot = "DX de DL1ABC: 432210.0 DO5AMF/P Password: 1215Z";
                send(peer, commentSpot + "\r\nPassword:\r\n");
                DxClusterSpot incoming = received.poll(3, TimeUnit.SECONDS);
                assertNotNull(incoming);
                assertEquals(commentSpot, incoming.getLine());
                peer.setSoTimeout(400);
                assertThrows(SocketTimeoutException.class, () -> peer.getInputStream().read());
                assertEquals(ExternalDxClusterClient.State.LOGGED_IN, client.getSnapshot().getState());
                assertTrue(client.getTranscript().stream().noneMatch(entry -> entry.getText().contains(SECRET)));
            }
        }
    }

    @Test
    @org.junit.jupiter.api.Timeout(20)
    void feedbackTimeoutDoesNotRetryAndKeepsPermissionUnknown() throws Exception {
        try (ServerSocket server = listener(); ExternalDxClusterClient client = new ExternalDxClusterClient(spot -> {})) {
            client.configure(true, settings(server, ""));
            try (Socket peer = server.accept()) {
                peer.setSoTimeout(3000);
                BufferedReader lines = reader(peer);
                send(peer, "login:");
                assertEquals("G1YBB", lines.readLine());
                send(peer, "G1YBB de TEST>\r\n");
                await(() -> client.getSnapshot().canSubmit());
                assertTrue(client.submitSpot("432.210", "DO5AMF/P", "CQ"));
                assertEquals("DX 432210.0 DO5AMF/P CQ", lines.readLine());
                assertFalse(client.submitSpot("432.210", "DO5AMF/P", "CQ"));
                peer.setSoTimeout(10_500);
                assertThrows(SocketTimeoutException.class, () -> peer.getInputStream().read());
                assertEquals(ExternalDxClusterClient.PostState.SENT_UNCONFIRMED, client.getSnapshot().getPostState());
                assertEquals(ExternalDxClusterClient.PostingPermission.UNKNOWN, client.getSnapshot().getPostingPermission());
                assertTrue(client.submitSpot("432.211", "DO5AMF/P", "CQ"));
                peer.setSoTimeout(3000);
                assertEquals("DX 432211.0 DO5AMF/P CQ", lines.readLine());
            }
        }
    }

    @Test
    void rejectedPasswordDoesNotReconnectAutomatically() throws Exception {
        try (ServerSocket server = listener(); ExternalDxClusterClient client = new ExternalDxClusterClient(spot -> {})) {
            DxClusterSettings initial = settings(server, SECRET);
            DxClusterSettings reconnect = new DxClusterSettings(true, true, true, initial.getActiveId(), initial.getProfiles());
            client.configure(true, reconnect);
            try (Socket peer = server.accept()) {
                peer.setSoTimeout(3000);
                BufferedReader lines = reader(peer);
                send(peer, "login:");
                assertEquals("G1YBB", lines.readLine());
                send(peer, "password:");
                assertEquals(SECRET, lines.readLine());
                send(peer, "Incorrect password\r\n");
                await(() -> client.getSnapshot().getState() == ExternalDxClusterClient.State.LOGIN_REJECTED);
            }
            server.setSoTimeout(1400);
            assertThrows(SocketTimeoutException.class, server::accept);
        }
    }

    @Test
    void on4kstInterruptionClosesAndReturnsWithoutReplayingSpot() throws Exception {
        try (ServerSocket server = listener(); ExternalDxClusterClient client = new ExternalDxClusterClient(spot -> {})) {
            DxClusterSettings settings = settings(server, "");
            client.configure(true, settings);
            try (Socket peer = server.accept()) {
                peer.setSoTimeout(3000);
                BufferedReader lines = reader(peer);
                send(peer, "login:");
                assertEquals("G1YBB", lines.readLine());
                send(peer, "G1YBB de TEST>\r\n");
                await(() -> client.getSnapshot().canSubmit());
                assertTrue(client.submitSpot("432.210", "G1YBB", "CQ"));
                assertEquals("DX 432210.0 G1YBB CQ", lines.readLine());
                client.configure(false, settings);
                assertEquals(-1, peer.getInputStream().read());
            }
            client.configure(true, settings);
            try (Socket peer = server.accept()) {
                peer.setSoTimeout(3000);
                send(peer, "login:");
                assertEquals("G1YBB", reader(peer).readLine());
                send(peer, "G1YBB de TEST>\r\n");
                await(() -> client.getSnapshot().canSubmit());
                peer.setSoTimeout(400);
                assertThrows(SocketTimeoutException.class, () -> peer.getInputStream().read());
            }
        }
    }

    @Test
    void telnetOptionsAndHighRateForwardingRemainBounded() throws Exception {
        LinkedBlockingQueue<DxClusterSpot> received = new LinkedBlockingQueue<>();
        try (ServerSocket server = listener(); ExternalDxClusterClient client = new ExternalDxClusterClient(received::add)) {
            DxClusterSettings config = settings(server, "");
            client.configure(true, config);
            try (Socket peer = server.accept()) {
                peer.setSoTimeout(3000);
                peer.getOutputStream().write(new byte[]{(byte) 255, (byte) 251, 1});
                assertArrayEquals(new byte[]{(byte) 255, (byte) 254, 1}, peer.getInputStream().readNBytes(3));
                send(peer, "login:");
                assertEquals("G1YBB", reader(peer).readLine());
                send(peer, "G1YBB de TEST>\r\n");
                await(() -> client.getSnapshot().canSubmit());
                send(peer, (SPOT + "\r\n").repeat(600));
                await(() -> received.size() == 600);
                assertEquals(500, client.getTranscript().size());
                received.clear();
                client.configure(true, new DxClusterSettings(true, false, false, config.getActiveId(), config.getProfiles()));
                send(peer, SPOT + "\r\n");
                assertNull(received.poll(400, TimeUnit.MILLISECONDS));
                assertEquals(ExternalDxClusterClient.State.LOGGED_IN, client.getSnapshot().getState());
            }
        }
    }

    @Test
    void networkInterruptionReconnectsWhileOn4kstRemainsOnline() throws Exception {
        try (ServerSocket server = listener(); ExternalDxClusterClient client = new ExternalDxClusterClient(spot -> {})) {
            DxClusterSettings initial = settings(server, "");
            client.configure(true, new DxClusterSettings(true, true, true, initial.getActiveId(), initial.getProfiles()));
            try (Socket peer = server.accept()) {
                peer.setSoTimeout(3000);
                send(peer, "login:");
                assertEquals("G1YBB", reader(peer).readLine());
                send(peer, "G1YBB de TEST>\r\n");
                await(() -> client.getSnapshot().canSubmit());
            }
            try (Socket peer = server.accept()) {
                peer.setSoTimeout(3000);
                send(peer, "login:");
                assertEquals("G1YBB", reader(peer).readLine());
                send(peer, "G1YBB de TEST>\r\n");
                await(() -> client.getSnapshot().canSubmit());
            }
        }
    }

    private static ServerSocket listener() throws Exception {
        ServerSocket server = new ServerSocket(0, 10, InetAddress.getByName("127.0.0.1"));
        server.setSoTimeout(3000);
        return server;
    }

    private static DxClusterSettings settings(ServerSocket server, String password) {
        DxClusterProfile profile = new DxClusterProfile("test", "Test", "127.0.0.1",
                server.getLocalPort(), "G1YBB", password, false);
        return new DxClusterSettings(true, true, false, "test", List.of(profile));
    }

    private static BufferedReader reader(Socket socket) throws Exception {
        return new BufferedReader(new InputStreamReader(socket.getInputStream(), StandardCharsets.US_ASCII));
    }

    private static void send(Socket socket, String text) throws Exception {
        socket.getOutputStream().write(text.getBytes(StandardCharsets.ISO_8859_1));
        socket.getOutputStream().flush();
    }

    private static void await(BooleanSupplier predicate) throws Exception {
        long end = System.nanoTime() + TimeUnit.SECONDS.toNanos(3);
        while (!predicate.getAsBoolean() && System.nanoTime() < end) Thread.sleep(10);
        assertTrue(predicate.getAsBoolean(), "Timed out waiting for expected state");
    }
}
