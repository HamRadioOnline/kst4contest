package kst4contest.service.update;

import com.sun.net.httpserver.HttpServer;
import kst4contest.service.update.UpdateDownloadPolicy.PolicyViolation;
import kst4contest.service.update.model.UpdateError;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class UpdateHttpTest {

    private static final String REPO = "HamRadioOnline/kst4contest";
    private static final String BASE = "/" + REPO + "/releases/";
    private static final Duration CONNECT = Duration.ofSeconds(5);

    private HttpServer server;
    private UpdateHttp http;
    private final AtomicReference<String> userAgent = new AtomicReference<>();

    @BeforeEach
    void start() throws Exception {
        server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        int port = server.getAddress().getPort();
        server.createContext(BASE + "ok", ex -> {
            userAgent.set(ex.getRequestHeaders().getFirst("User-Agent"));
            byte[] body = "hello".getBytes(StandardCharsets.UTF_8);
            ex.sendResponseHeaders(200, body.length);
            ex.getResponseBody().write(body);
            ex.close();
        });
        server.createContext(BASE + "missing", ex -> {
            ex.sendResponseHeaders(404, -1);
            ex.close();
        });
        server.createContext(BASE + "rel/start", ex -> {
            ex.getResponseHeaders().add("Location", "../ok");
            ex.sendResponseHeaders(302, -1);
            ex.close();
        });
        server.createContext(BASE + "hop/", ex -> {
            String p = ex.getRequestURI().getPath();
            int n = Integer.parseInt(p.substring(p.lastIndexOf('/') + 1));
            ex.getResponseHeaders().add("Location", n == 0 ? BASE + "ok" : BASE + "hop/" + (n - 1));
            ex.sendResponseHeaders(302, -1);
            ex.close();
        });
        server.createContext(BASE + "foreign", ex -> {
            ex.getResponseHeaders().add("Location", "http://127.0.0.1:" + port + "/other/repo/releases/x");
            ex.sendResponseHeaders(302, -1);
            ex.close();
        });
        server.createContext(BASE + "nolocation", ex -> {
            ex.sendResponseHeaders(302, -1);
            ex.close();
        });
        server.createContext(BASE + "stall", ex -> {
            ex.sendResponseHeaders(200, 10);
            ex.getResponseBody().write('a');
            ex.getResponseBody().flush();
            try {
                Thread.sleep(5000);
            } catch (InterruptedException ignored) {
                // client gave up
            }
            ex.close();
        });
        server.start();
        HttpClient client = HttpClient.newBuilder().followRedirects(HttpClient.Redirect.NEVER).build();
        http = new UpdateHttp(client, UpdateDownloadPolicy.forTestHost(REPO, "127.0.0.1", port),
                "KST4Contest/1.50.0-test", Duration.ofMillis(400));
    }

    @AfterEach
    void stop() {
        server.stop(0);
    }

    private URI uri(String path) {
        return URI.create("http://127.0.0.1:" + server.getAddress().getPort() + path);
    }

    private static String read(HttpResponse<InputStream> r) throws Exception {
        try (InputStream in = r.body()) {
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
    }

    @Test
    void stalledBodyFailsWithTimeoutPromptly() throws Exception {
        long start = System.nanoTime();
        try (InputStream in = http.get(uri(BASE + "stall"), CONNECT).body()) {
            UpdateHttpException e = assertThrows(UpdateHttpException.class, () -> http.readBody(in, 1024));
            assertEquals(UpdateError.TIMEOUT, e.error());
        }
        assertTrue(Duration.ofNanos(System.nanoTime() - start).toMillis() < 3000);
    }

    @Test
    void readBodyReturnsCompleteBody() throws Exception {
        try (InputStream in = http.get(uri(BASE + "ok"), CONNECT).body()) {
            assertArrayEquals("hello".getBytes(StandardCharsets.UTF_8), http.readBody(in, 1024));
        }
    }

    @Test
    void sendsUserAgentAndReturnsBody() throws Exception {
        assertEquals("hello", read(http.get(uri(BASE + "ok"), CONNECT)));
        assertEquals("KST4Contest/1.50.0-test", userAgent.get());
    }

    @Test
    void resolvesRelativeLocation() throws Exception {
        assertEquals("hello", read(http.get(uri(BASE + "rel/start"), CONNECT)));
    }

    @Test
    void followsUpToFiveRedirects() throws Exception {
        assertEquals("hello", read(http.get(uri(BASE + "hop/4"), CONNECT)));
    }

    @Test
    void sixRedirectsAreTooMany() {
        UpdateHttpException e = assertThrows(UpdateHttpException.class, () -> http.get(uri(BASE + "hop/5"), CONNECT));
        assertEquals(UpdateError.POLICY, e.error());
        assertEquals(PolicyViolation.TOO_MANY_REDIRECTS, e.violation());
    }

    @Test
    void redirectToForeignRepositoryIsRefused() {
        UpdateHttpException e = assertThrows(UpdateHttpException.class, () -> http.get(uri(BASE + "foreign"), CONNECT));
        assertEquals(UpdateError.POLICY, e.error());
        assertEquals(PolicyViolation.REPOSITORY, e.violation());
    }

    @Test
    void redirectWithoutLocationIsAnHttpError() {
        UpdateHttpException e = assertThrows(UpdateHttpException.class, () -> http.get(uri(BASE + "nolocation"), CONNECT));
        assertEquals(UpdateError.HTTP_STATUS, e.error());
    }

    @Test
    void non2xxIsAnHttpStatusError() {
        UpdateHttpException e = assertThrows(UpdateHttpException.class, () -> http.get(uri(BASE + "missing"), CONNECT));
        assertEquals(UpdateError.HTTP_STATUS, e.error());
    }

    @Test
    void refusesInitialUrlWithWrongScheme() {
        UpdateHttpException e = assertThrows(UpdateHttpException.class,
                () -> http.get(URI.create("http://example.org/x"), CONNECT));
        assertEquals(UpdateError.POLICY, e.error());
        assertEquals(PolicyViolation.SCHEME, e.violation());
    }

    @Test
    void refusesClientThatFollowsRedirects() {
        HttpClient following = HttpClient.newBuilder().followRedirects(HttpClient.Redirect.ALWAYS).build();
        org.junit.jupiter.api.Assertions.assertThrows(IllegalArgumentException.class,
                () -> new UpdateHttp(following, UpdateDownloadPolicy.production(REPO), "x"));
    }

    @Test
    void readLimitedReturnsBytesUpToTheLimit() throws Exception {
        byte[] data = {1, 2, 3, 4};
        assertArrayEquals(data, UpdateHttp.readLimited(new ByteArrayInputStream(data), 4));
    }

    @Test
    void readLimitedThrowsTooLargeOnOverflow() {
        UpdateHttpException e = assertThrows(UpdateHttpException.class,
                () -> UpdateHttp.readLimited(new ByteArrayInputStream(new byte[5]), 4));
        assertEquals(UpdateError.TOO_LARGE, e.error());
    }
}
