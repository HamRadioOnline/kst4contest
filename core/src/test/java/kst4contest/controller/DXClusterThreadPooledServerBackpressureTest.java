package kst4contest.controller;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

import kst4contest.service.dxcluster.DxClusterProtocol;
import kst4contest.service.dxcluster.DxClusterSpot;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

class DXClusterThreadPooledServerBackpressureTest {

    @Test
    @Timeout(20)
    void stalledLoggerIsDisconnectedWithoutInterruptingHealthyLogger() throws Exception {
        // Model a permanently blocked socket write without depending on OS TCP buffer sizes.
        Socket stalled = mock(Socket.class);
        CountDownLatch blocked = new CountDownLatch(1);
        CountDownLatch disconnected = new CountDownLatch(1);
        AtomicBoolean closed = new AtomicBoolean();
        when(stalled.isClosed()).thenAnswer(invocation -> closed.get());
        doAnswer(invocation -> {
            closed.set(true);
            disconnected.countDown();
            return null;
        }).when(stalled).close();
        when(stalled.getOutputStream()).thenReturn(new OutputStream() {
            @Override public void write(int value) throws IOException {
                throw new IOException("Unexpected single-byte write");
            }

            @Override public void write(byte[] payload) throws IOException {
                if (new String(payload, StandardCharsets.US_ASCII).equals("login: ")) return;
                blocked.countDown();
                try {
                    if (!disconnected.await(15, TimeUnit.SECONDS)) throw new IOException("Test timed out");
                } catch (InterruptedException interrupted) {
                    Thread.currentThread().interrupt();
                }
                throw new IOException("Stalled socket closed");
            }
        });

        try (ServerSocket listener = new ServerSocket(0, 10, InetAddress.getLoopbackAddress())) {
            ServerSocket acceptor = mock(ServerSocket.class);
            when(acceptor.getLocalPort()).thenReturn(listener.getLocalPort());
            when(acceptor.isClosed()).thenAnswer(invocation -> listener.isClosed());
            doAnswer(invocation -> { listener.close(); return null; }).when(acceptor).close();
            when(acceptor.accept()).thenReturn(stalled).thenAnswer(invocation -> listener.accept());
            DXClusterThreadPooledServer server = new DXClusterThreadPooledServer(acceptor,
                    mock(ChatController.class), (name, status) -> {});
            Thread thread = new Thread(server, "dxcluster-backpressure-test");
            thread.setDaemon(true);
            thread.start();

            try (Socket healthy = new Socket(InetAddress.getLoopbackAddress(), listener.getLocalPort())) {
                healthy.setSoTimeout(3000);
                assertEquals("login: ", read(healthy, 7));
                String line = "DX de G1YBB:    432210.0  DO5AMF/P     CQ UK Activity Contest 1215Z JO51";
                DxClusterSpot spot = DxClusterProtocol.parseSpot(line);
                String framed = line + "\u0007\u0007\r\n";

                server.broadcastExternalSpotToLoggers(spot);
                assertTrue(blocked.await(3, TimeUnit.SECONDS), "Stalled writer did not enter the blocked write");
                assertEquals(framed, read(healthy, framed.length()));

                // Drain the healthy logger after each spot while the other writer stays blocked.
                for (int i = 0; i < 520; i++) {
                    server.broadcastExternalSpotToLoggers(spot);
                    assertEquals(framed, read(healthy, framed.length()));
                }
                assertTrue(disconnected.await(3, TimeUnit.SECONDS), "Full logger queue did not close the socket");
                assertTrue(server.hasConnectedClients(), "Healthy logger was disconnected too");
                server.broadcastExternalSpotToLoggers(spot);
                assertEquals(framed, read(healthy, framed.length()));
            } finally {
                server.stop();
                thread.join(3000);
                assertFalse(thread.isAlive());
            }
        }
    }

    private static String read(Socket socket, int length) throws IOException {
        byte[] bytes = socket.getInputStream().readNBytes(length);
        assertEquals(length, bytes.length);
        return new String(bytes, StandardCharsets.US_ASCII);
    }
}
