package kst4contest.controller;

import kst4contest.model.ChatMember;
import kst4contest.model.ThreadStateMessage;
import kst4contest.observe.SimpleValue;
import kst4contest.service.dxcluster.DxClusterSpot;

import java.io.IOException;
import java.io.OutputStream;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.logging.Level;
import java.util.logging.Logger;

public class DXClusterThreadPooledServer implements Runnable {
    private static final Logger LOGGER =
            Logger.getLogger(DXClusterThreadPooledServer.class.getName());
    private static final String THREAD_NICKNAME = "DXCluster-Server";
    private final List<ClientWriter> clientSockets =
            Collections.synchronizedList(new ArrayList<>());
    private final ChatController chatController;
    private final ThreadStatusCallback callBackToController;
    private final int serverPort;
    private final ScheduledExecutorService keepAliveExecutor =
            Executors.newSingleThreadScheduledExecutor();
    private volatile boolean stopped;
    /** Assigned by run() on the server thread and closed by stop() from another one. */
    private volatile ServerSocket serverSocket;

    public DXClusterThreadPooledServer(int port, ChatController chatController,
                                      ThreadStatusCallback callback) {
        this.serverPort = port;
        this.chatController = chatController;
        this.callBackToController = callback;
    }

    /** Creates a server on a pre-bound socket, including ephemeral test ports. */
    DXClusterThreadPooledServer(ServerSocket boundServerSocket, ChatController chatController,
                               ThreadStatusCallback callback) {
        this.serverSocket = boundServerSocket;
        this.serverPort = boundServerSocket.getLocalPort();
        this.chatController = chatController;
        this.callBackToController = callback;
    }

    @Override public void run() {
        Thread.currentThread().setName("DXCluster-thread-pooled-server");
        try {
            synchronized (this) {
                if (stopped) return;
                if (serverSocket == null || serverSocket.isClosed()) {
                    serverSocket = new ServerSocket(serverPort);
                }
                keepAliveExecutor.scheduleAtFixedRate(this::sendKeepAlive, 30, 30, TimeUnit.SECONDS);
            }
            callBackToController.onThreadStatus(THREAD_NICKNAME, new ThreadStateMessage(
                    THREAD_NICKNAME, true, "Listening on TCP port " + serverPort, false));
            while (!stopped) {
                try {
                    Socket clientSocket = serverSocket.accept();
                    synchronized (clientSockets) {
                        if (stopped) {
                            closeSocket(clientSocket);
                        } else {
                            ClientWriter writer = new ClientWriter(clientSocket);
                            clientSockets.add(writer);
                            writer.thread.start();
                        }
                    }
                } catch (IOException exception) {
                    if (!stopped) LOGGER.log(Level.SEVERE, "Error accepting DX Cluster client connection", exception);
                }
            }
        } catch (IOException exception) {
            if (!stopped) {
                LOGGER.log(Level.SEVERE, "Cannot open DX Cluster TCP port " + serverPort, exception);
                callBackToController.onThreadStatus(THREAD_NICKNAME, new ThreadStateMessage(
                        THREAD_NICKNAME, false,
                        "Cannot open TCP port " + serverPort + ": " + exception.getMessage(), true));
            }
        } finally {
            stopped = true;
            closeServerSocket();
            closeClientSockets();
            keepAliveExecutor.shutdownNow();
        }
    }

    public synchronized void stop() {
        stopped = true;
        closeServerSocket();
        closeClientSockets();
        keepAliveExecutor.shutdownNow();
    }

    public boolean hasConnectedClients() {
        synchronized (clientSockets) {
            removeClosedClients();
            return !clientSockets.isEmpty();
        }
    }

    /** Sends one locally generated spot; returns true if delivered to at least one client. */
    public boolean broadcastSingleDXClusterEntryToLoggers(ChatMember chatMember) {
        final byte[] clusterPayload;
        final String clusterMessage;
        try {
            String frequency = Utils4KST.normalizeFrequencyString(
                    chatMember.getFrequency().get(),
                    new SimpleValue<>(chatController.getChatPreferences().getNotify_optionalFrequencyPrefix().get())
            );
            clusterPayload = DXClusterSpotFormatter.formatPayload(
                    chatController.getChatPreferences().getNotify_DXCSrv_SpottersCallSign().get(),
                    frequency, chatMember.getCallSign(), chatMember.getQra(),
                    new Utils4KST().time_generateCurrenthhmmZTimeStringForClusterMessage());
            clusterMessage = new String(clusterPayload, StandardCharsets.US_ASCII);
        } catch (IllegalArgumentException exception) {
            LOGGER.log(Level.WARNING, "DX Cluster spot rejected: " + exception.getMessage());
            return false;
        } catch (Exception exception) {
            LOGGER.log(Level.SEVERE, "Cannot build DX Cluster message", exception);
            return false;
        }

        int deliveredClients = 0;
        // Preserve the local API's delivery result, with a single bounded wait
        // across all clients rather than a blocking socket write per client.
        List<CompletableFuture<Boolean>> writes = enqueue(clusterPayload);
        long deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(250);
        for (CompletableFuture<Boolean> write : writes) {
            try {
                if (write.isDone() ? write.getNow(false)
                        : write.get(Math.max(0, deadline - System.nanoTime()), TimeUnit.NANOSECONDS)) {
                    deliveredClients++;
                }
            } catch (TimeoutException | ExecutionException ignored) {
                // Other clients still receive independently of this slow connection.
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
                break;
            }
        }
        if (deliveredClients > 0) {
            callBackToController.onThreadStatus(THREAD_NICKNAME, new ThreadStateMessage(
                    THREAD_NICKNAME, true, "Last spot sent to " + deliveredClients
                    + " DX Cluster client(s):\n" + clusterMessage, false));
        }
        return deliveredClients > 0;
    }

    /** Forwards an already validated remote spot unchanged, apart from local framing. */
    public void broadcastExternalSpotToLoggers(DxClusterSpot spot) {
        if (spot == null || stopped) return;
        enqueue((spot.getLine() + "\u0007\u0007\r\n").getBytes(StandardCharsets.ISO_8859_1));
    }

    private List<CompletableFuture<Boolean>> enqueue(byte[] payload) {
        List<CompletableFuture<Boolean>> writes = new ArrayList<>();
        synchronized (clientSockets) {
            if (stopped) return writes;
            removeClosedClients();
            for (ClientWriter client : clientSockets) writes.add(client.enqueue(payload));
            removeClosedClients();
        }
        return writes;
    }

    private void sendKeepAlive() { enqueue("\r\n".getBytes(StandardCharsets.US_ASCII)); }

    private void removeClosedClients() { clientSockets.removeIf(ClientWriter::isClosed); }

    private synchronized void closeServerSocket() {
        if (serverSocket == null || serverSocket.isClosed()) return;
        try {
            serverSocket.close();
        } catch (IOException exception) {
            LOGGER.log(Level.WARNING, "Error closing DX Cluster server socket", exception);
        }
    }

    private void closeClientSockets() {
        synchronized (clientSockets) {
            for (ClientWriter client : clientSockets) client.close();
            clientSockets.clear();
        }
    }

    private static void closeSocket(Socket socket) {
        if (socket == null || socket.isClosed()) return;
        try { socket.close(); } catch (IOException ignored) { }
    }

    /** One bounded FIFO and writer per logger; no socket writes on the producer thread. */
    private static final class ClientWriter implements Runnable {
        private final Socket socket;
        private final Thread thread;
        private final ArrayBlockingQueue<Delivery> queue = new ArrayBlockingQueue<>(512);
        private volatile boolean closed;

        private ClientWriter(Socket socket) {
            this.socket = socket;
            this.thread = new Thread(this, "dxcluster-logger-writer");
            this.thread.setDaemon(true);
            enqueue("login: ".getBytes(StandardCharsets.US_ASCII));
        }

        private boolean isClosed() { return closed || socket.isClosed(); }

        private synchronized CompletableFuture<Boolean> enqueue(byte[] payload) {
            Delivery delivery = new Delivery(payload);
            if (isClosed() || !queue.offer(delivery)) {
                delivery.result.complete(false);
                close();
            }
            return delivery.result;
        }

        private synchronized void close() {
            if (closed) return;
            closed = true;
            closeSocket(socket);
            thread.interrupt();
            Delivery remaining;
            while ((remaining = queue.poll()) != null) remaining.result.complete(false);
        }

        @Override public void run() {
            Delivery current = null;
            try {
                OutputStream output = socket.getOutputStream();
                while (!isClosed()) {
                    current = queue.take();
                    output.write(current.payload);
                    output.flush();
                    current.result.complete(true);
                    current = null;
                }
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
            } catch (IOException ignored) {
                // Disconnect only the affected logger.
            } finally {
                if (current != null) current.result.complete(false);
                close();
            }
        }
    }

    private static final class Delivery {
        private final byte[] payload;
        private final CompletableFuture<Boolean> result = new CompletableFuture<>();
        private Delivery(byte[] payload) { this.payload = payload; }
    }
}
