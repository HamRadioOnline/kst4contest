package kst4contest.service.dxcluster;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.net.SocketTimeoutException;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.function.Consumer;
import java.util.regex.Pattern;

/**
 * Optional, independent user-side Telnet client. The caller supplies the ON4KST
 * lifecycle and a non-blocking receiver; it never submits a spot automatically.
 */
public final class ExternalDxClusterClient implements AutoCloseable {
    public enum State {
        DISABLED, WAITING_FOR_ON4KST, NOT_CONFIGURED, CONNECTING, LOGGING_IN,
        LOGGED_IN, RECEIVE_ONLY, PASSWORD_REQUIRED, LOGIN_REJECTED, RECONNECTING, DISCONNECTED
    }

    public enum PostState { NONE, QUEUED, SENT_UNCONFIRMED, ACCEPTED, REJECTED, CANCELLED }
    public enum PostingPermission { UNKNOWN, RESTRICTED, CONFIRMED }
    public enum Direction { RX, TX, SYSTEM }

    public static final class Snapshot {
        private final State state;
        private final PostState postState;
        private final String detail;
        private final PostingPermission postingPermission;

        Snapshot(State state, PostState postState, String detail) {
            this(state, postState, detail, state == State.RECEIVE_ONLY
                    ? PostingPermission.RESTRICTED : PostingPermission.UNKNOWN);
        }

        private Snapshot(State state, PostState postState, String detail, PostingPermission postingPermission) {
            this.state = state;
            this.postState = postState;
            this.detail = detail;
            this.postingPermission = postingPermission;
        }

        public State getState() { return state; }
        public PostState getPostState() { return postState; }
        public String getDetail() { return detail; }
        public PostingPermission getPostingPermission() { return postingPermission; }
        public boolean canSubmit() { return state == State.LOGGED_IN && postState != PostState.QUEUED; }
    }

    public static final class TranscriptEntry {
        private final Instant timestamp = Instant.now();
        private final Direction direction;
        private final String text;

        TranscriptEntry(Direction direction, String text) {
            this.direction = direction;
            this.text = text;
        }

        public Instant getTimestamp() { return timestamp; }
        public Direction getDirection() { return direction; }
        public String getText() { return text; }
        @Override public String toString() { return timestamp + " " + direction + " " + text; }
    }

    private static final String PROMPT_PREFIX = "(?i)^\\s*(?:(?:please\\s+)?(?:enter\\s+)?(?:your\\s+)?)";
    private static final Pattern LOGIN = Pattern.compile(PROMPT_PREFIX
            + "(?:login|call(?:sign)?|user(?:name)?)\\s*[:?]\\s*$");
    private static final Pattern PASSWORD = Pattern.compile(PROMPT_PREFIX + "password\\s*[:?]\\s*$");
    private static final Pattern USER_TRAFFIC = Pattern.compile(
            "(?i)^\\s*(?:(?:DX|WWV|WCY|WX)\\s+de\\b|To\\s+.+?\\s+de\\b)");
    private static final int TRANSCRIPT_LIMIT = 500;
    private static final long FEEDBACK_WINDOW_MS = 10_000;
    private final Consumer<DxClusterSpot> receiver;
    private final ArrayDeque<TranscriptEntry> transcript = new ArrayDeque<>();
    private volatile Snapshot snapshot = new Snapshot(State.DISABLED, PostState.NONE, "");
    private DxClusterSettings settings = DxClusterSettings.defaults();
    private boolean online;
    private boolean closed;
    private Session session;

    public ExternalDxClusterClient(Consumer<DxClusterSpot> receiver) {
        this.receiver = Objects.requireNonNull(receiver);
    }

    public Snapshot getSnapshot() { return snapshot; }
    public synchronized List<TranscriptEntry> getTranscript() { return List.copyOf(transcript); }
    public synchronized void clearTranscript() { transcript.clear(); }

    /** Idempotent; disconnecting from ON4KST immediately closes the cluster socket. */
    public synchronized void configure(boolean on4KstOnline, DxClusterSettings configuration) {
        Objects.requireNonNull(configuration);
        if (closed) return;
        DxClusterProfile old = settings.getActiveProfile();
        boolean needsRestart = online != on4KstOnline || settings.isEnabled() != configuration.isEnabled()
                || settings.isReconnect() != configuration.isReconnect()
                || !Objects.equals(old, configuration.getActiveProfile());
        online = on4KstOnline;
        settings = configuration;
        if (!needsRestart) return;
        stopSession();
        PostState post = snapshot.getPostState() == PostState.QUEUED ? PostState.CANCELLED : snapshot.getPostState();
        if (!settings.isEnabled()) {
            snapshot = new Snapshot(State.DISABLED, post, "");
        } else if (!online) {
            snapshot = new Snapshot(State.WAITING_FOR_ON4KST, post, "");
        } else if (settings.getActiveProfile() == null || !settings.getActiveProfile().isConfigured()) {
            snapshot = new Snapshot(State.NOT_CONFIGURED, post, "");
        } else {
            snapshot = new Snapshot(State.CONNECTING, post, settings.getActiveProfile().getEndpoint());
            session = new Session(settings.getActiveProfile(), settings.isReconnect());
            session.thread.start();
        }
    }

    /** Validates and queues one explicit user submission, never retries a write. */
    public synchronized boolean submitSpot(String mhz, String dxCallsign, String comment) {
        String command = DxClusterProtocol.spotCommand(mhz, dxCallsign, comment);
        if (session == null || !snapshot.canSubmit() || session.pending != null
                || session.awaitingFeedback()) return false;
        session.pending = new PendingSpot(command, DxClusterProtocol.frequencyKhz(mhz),
                dxCallsign.trim().toUpperCase(Locale.ROOT));
        snapshot = new Snapshot(snapshot.state, PostState.QUEUED, snapshot.detail, snapshot.postingPermission);
        return true;
    }

    @Override public synchronized void close() {
        closed = true;
        stopSession();
        snapshot = new Snapshot(State.DISCONNECTED,
                snapshot.postState == PostState.QUEUED ? PostState.CANCELLED : snapshot.postState, "");
    }

    private void stopSession() {
        Session old = session;
        session = null;
        if (old != null) old.stop();
    }

    private synchronized boolean current(Session s) { return session == s && !closed && online; }

    private synchronized void status(Session s, State state, String detail) {
        if (!current(s)) return;
        PostingPermission permission = state == State.RECEIVE_ONLY ? PostingPermission.RESTRICTED
                : state == State.LOGGED_IN && snapshot.state == State.LOGGED_IN
                ? snapshot.postingPermission : PostingPermission.UNKNOWN;
        snapshot = new Snapshot(state, snapshot.postState, detail, permission);
    }

    private synchronized void postStatus(Session s, PostState state) {
        if (!current(s)) return;
        boolean confirmed = state == PostState.ACCEPTED && snapshot.state == State.LOGGED_IN;
        snapshot = new Snapshot(snapshot.state, state,
                confirmed ? "Spot accepted on the current connection" : snapshot.detail,
                confirmed ? PostingPermission.CONFIRMED : snapshot.postingPermission);
    }

    private synchronized void entry(Session s, Direction direction, String text) {
        if (!current(s)) return;
        String secret = s.profile.getPassword();
        String safe = secret.isEmpty() ? text : text.replace(secret, "[redacted]");
        safe = safe.replaceAll("[\\p{Cntrl}&&[^\\t]]", "");
        if (transcript.size() >= TRANSCRIPT_LIMIT) transcript.removeFirst();
        transcript.addLast(new TranscriptEntry(direction, safe));
    }

    private synchronized void deliver(Session s, DxClusterSpot spot) {
        if (current(s) && settings.isForwardToLoggers()) receiver.accept(spot);
    }

    private static final class PendingSpot {
        private final String command;
        private final java.math.BigDecimal frequency;
        private final String call;
        private long sentAt;

        PendingSpot(String command, java.math.BigDecimal frequency, String call) {
            this.command = command;
            this.frequency = frequency;
            this.call = call;
        }
    }

    private final class Session implements Runnable {
        private final DxClusterProfile profile;
        private final boolean reconnect;
        private final Thread thread;
        private volatile Socket socket;
        private volatile boolean stopped;
        private volatile PendingSpot pending;
        private volatile PendingSpot sent;
        private boolean callSent;
        private boolean passwordSent;
        private boolean terminal;
        private OutputStream out;
        private final StringBuilder line = new StringBuilder();
        private boolean overflow;
        private boolean previousCr;
        private int iac;
        private int negotiation;
        private long loginDeadline;

        Session(DxClusterProfile profile, boolean reconnect) {
            this.profile = profile;
            this.reconnect = reconnect;
            thread = new Thread(this, "external-dx-cluster");
            thread.setDaemon(true);
        }

        void stop() {
            stopped = true;
            closeSocket();
            thread.interrupt();
        }

        void closeSocket() {
            Socket s = socket;
            if (s != null) {
                try { s.close(); } catch (IOException ignored) { }
            }
        }

        boolean awaitingFeedback() {
            PendingSpot last = sent;
            return last != null && System.currentTimeMillis() - last.sentAt < FEEDBACK_WINDOW_MS;
        }

        @Override public void run() {
            long backoff = 1000;
            while (!stopped && current(this)) {
                resetParser();
                try (Socket connection = new Socket()) {
                    socket = connection;
                    if (stopped) return;
                    status(this, State.CONNECTING, profile.getEndpoint());
                    connection.connect(new InetSocketAddress(profile.getHost(), profile.getPort()), 5000);
                    connection.setSoTimeout(250);
                    connection.setTcpNoDelay(true);
                    out = connection.getOutputStream();
                    status(this, State.LOGGING_IN, profile.getEndpoint());
                    entry(this, Direction.SYSTEM, "Connected to " + profile.getEndpoint());
                    read(connection.getInputStream());
                } catch (IOException e) {
                    if (!stopped) entry(this, Direction.SYSTEM, "Connection closed (" + e.getClass().getSimpleName() + ")");
                } finally {
                    socket = null;
                    synchronized (ExternalDxClusterClient.this) {
                        if (!terminal) status(this, State.DISCONNECTED, profile.getEndpoint());
                        if (pending != null) {
                            pending = null;
                            postStatus(this, PostState.CANCELLED);
                        }
                        sent = null;
                    }
                }
                if (stopped || !current(this) || terminal) return;
                if (!reconnect) {
                    status(this, State.DISCONNECTED, profile.getEndpoint());
                    return;
                }
                status(this, State.RECONNECTING, profile.getEndpoint());
                try { Thread.sleep(backoff); } catch (InterruptedException e) { return; }
                backoff = Math.min(30_000, backoff * 2);
            }
        }

        private void resetParser() {
            callSent = false;
            passwordSent = false;
            terminal = false;
            line.setLength(0);
            overflow = false;
            previousCr = false;
            iac = 0;
            negotiation = 0;
        }

        private void read(InputStream input) throws IOException {
            loginDeadline = System.currentTimeMillis() + 30_000;
            while (!stopped && current(this) && !terminal) {
                transmitPending();
                if (!awaitingFeedback()) sent = null;
                if (snapshot.state == State.LOGGING_IN && System.currentTimeMillis() > loginDeadline) {
                    throw new SocketTimeoutException("Login timeout");
                }
                try {
                    int value = input.read();
                    if (value < 0) break;
                    acceptByte(value);
                } catch (SocketTimeoutException ignored) {
                    // Periodic wake-up for pending submissions and lifecycle changes.
                }
            }
        }

        private void transmitPending() throws IOException {
            PendingSpot request;
            synchronized (ExternalDxClusterClient.this) {
                request = pending;
                if (request == null || !current(this)) return;
                pending = null;
                if (snapshot.state != State.LOGGED_IN) {
                    postStatus(this, PostState.CANCELLED);
                    return;
                }
                request.sentAt = System.currentTimeMillis();
                sent = request;
                postStatus(this, PostState.SENT_UNCONFIRMED);
            }
            // A write failure is ambiguous. Do not retry or report a rejection.
            writeLine(request.command, false);
        }

        private void writeLine(String value, boolean secret) throws IOException {
            if (stopped || !current(this)) throw new IOException("Session closed");
            entry(this, Direction.TX, secret ? "[redacted]" : value);
            out.write((value + "\r\n").getBytes(StandardCharsets.US_ASCII));
            out.flush();
        }

        private void acceptByte(int value) throws IOException {
            // Refuse Telnet options; suppress Telnet control bytes and subnegotiation.
            if (iac == 1) {
                if (value >= 251 && value <= 254) { negotiation = value; iac = 2; }
                else if (value == 250) iac = 3;
                else { iac = 0; if (value == 255) appendCharacter(value); }
                return;
            }
            if (iac == 2) {
                if (negotiation == 251 || negotiation == 253) {
                    out.write(new byte[]{(byte) 255, (byte) (negotiation == 251 ? 254 : 252), (byte) value});
                    out.flush();
                }
                iac = 0;
                return;
            }
            if (iac == 3) { if (value == 255) iac = 4; return; }
            if (iac == 4) { iac = value == 240 ? 0 : 3; return; }
            if (value == 255) { iac = 1; return; }
            appendCharacter(value);
        }

        private void appendCharacter(int c) throws IOException {
            if (c == '\r' || c == '\n') {
                if (c == '\n' && previousCr) { previousCr = false; return; }
                previousCr = c == '\r';
                finishLine();
                return;
            }
            if (c == 0 && previousCr) { previousCr = false; return; }
            previousCr = false;
            if (overflow) return;
            if (line.length() >= DxClusterProtocol.MAX_LINE) {
                line.setLength(0);
                overflow = true;
                return;
            }
            line.append((char) c);
            if (c == ':' || c == '?') {
                String value = line.toString();
                if (snapshot.state == State.LOGGING_IN && (LOGIN.matcher(value).matches()
                        || (callSent && PASSWORD.matcher(value).matches()))) {
                    finishLine();
                }
            }
            if (c == '>' && callSent && snapshot.state == State.LOGGING_IN) {
                String value = line.toString().trim();
                if (isCommandPrompt(value)) finishLine();
            }
        }

        private void finishLine() throws IOException {
            String value = overflow ? "" : line.toString();
            line.setLength(0);
            overflow = false;
            if (value.isBlank()) return;
            entry(this, Direction.RX, value);
            if (!profile.getPassword().isEmpty() && value.trim().equals(profile.getPassword())) return;
            // User-supplied spot and announcement text must never drive authentication or permission changes.
            DxClusterSpot spot = DxClusterProtocol.parseSpot(value);
            if (spot != null) {
                if (callSent) {
                    if (snapshot.state == State.LOGGING_IN) {
                        status(this, State.LOGGED_IN, "Posting permission not yet verified");
                    }
                    PendingSpot previous = sent;
                    if (previous != null && previous.frequency.compareTo(spot.getFrequencyKhz()) == 0
                            && previous.call.equalsIgnoreCase(spot.getDxCallsign())
                            && sameSpotter(profile.getLogin(), spot.getSpotter())) {
                        sent = null;
                        postStatus(this, PostState.ACCEPTED);
                    }
                    deliver(this, spot);
                }
                return;
            }
            if (USER_TRAFFIC.matcher(value).find()) return;

            String lower = value.trim().toLowerCase(Locale.ROOT).replaceFirst("^[*!#\\- ]+", "");
            if (snapshot.state == State.LOGGING_IN) {
                if (callSent && PASSWORD.matcher(value).matches()) {
                    if (passwordSent) {
                        status(this, State.LOGIN_REJECTED, "Password requested again");
                        terminal = true;
                    } else if (profile.getPassword().isEmpty()) {
                        status(this, State.PASSWORD_REQUIRED, "Configure the external cluster password");
                        terminal = true;
                    } else {
                        passwordSent = true;
                        writeLine(profile.getPassword(), true);
                    }
                    return;
                }
                if (LOGIN.matcher(value).matches()) {
                    if (callSent) {
                        status(this, State.LOGIN_REJECTED, "Callsign requested again");
                        terminal = true;
                    } else {
                        callSent = true;
                        writeLine(profile.getLogin(), false);
                    }
                    return;
                }
                if (lower.contains("invalid password") || lower.contains("incorrect password")
                        || lower.contains("login failed") || lower.contains("authentication failed")
                        || lower.contains("access denied")) {
                    status(this, State.LOGIN_REJECTED, "Cluster rejected login");
                    terminal = true;
                    return;
                }
            }
            boolean registrationRequired = lower.startsWith("read-only") || lower.startsWith("read only")
                    || lower.startsWith("receive-only") || lower.startsWith("receive only")
                    || lower.startsWith("you are not registered") || lower.startsWith("you are unregistered")
                    || lower.startsWith("you are not allowed to spot")
                    || (lower.startsWith("you must register") && lower.contains("spot"))
                    || (lower.startsWith("registration required") && lower.contains("spot"))
                    || (lower.startsWith("you have read-only") || lower.startsWith("you have read only"));
            if (callSent && registrationRequired) {
                status(this, State.RECEIVE_ONLY, "Cluster indicates posting restrictions");
                if (sent != null) {
                    sent = null;
                    postStatus(this, PostState.REJECTED);
                }
            }
            if (callSent && snapshot.state == State.LOGGING_IN
                    && (isCommandPrompt(value)
                    || lower.contains("logged in") || lower.contains("login successful"))) {
                status(this, State.LOGGED_IN, "Posting permission not yet verified");
            }
            if (sent != null && (lower.contains("spot rejected") || lower.contains("invalid frequency")
                    || lower.contains("not allowed to spot") || lower.contains("spot not accepted"))) {
                sent = null;
                postStatus(this, PostState.REJECTED);
            }
        }

        private boolean isCommandPrompt(String value) {
            String prompt = value.trim().toUpperCase(Locale.ROOT);
            String login = profile.getLogin();
            return prompt.equals(login + ">") || prompt.equals(login + " >")
                    || (prompt.startsWith(login + " DE ") && prompt.endsWith(">"));
        }
    }

    private static boolean sameSpotter(String call, String spotter) {
        return call.replaceFirst("-[0-9]+$", "").equalsIgnoreCase(
                spotter.replaceFirst("#$", "").replaceFirst("-[0-9]+$", ""));
    }
}
