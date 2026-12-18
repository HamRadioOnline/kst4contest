package kst4contest.service.update;

import kst4contest.service.update.UpdateDownloadPolicy.PolicyViolation;
import kst4contest.service.update.model.UpdateError;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpConnectTimeoutException;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.Optional;

/**
 * GET requests for the update: redirects are followed here, one hop at a time, so that
 * {@link UpdateDownloadPolicy#checkRedirect} sees every target. The initial URL is validated by
 * the caller against the policy method that fits it.
 */
public final class UpdateHttp {

    private final HttpClient client;
    private final UpdateDownloadPolicy policy;
    private final String userAgent;

    /** @param client must not follow redirects itself */
    public UpdateHttp(HttpClient client, UpdateDownloadPolicy policy, String userAgent) {
        if (client.followRedirects() != HttpClient.Redirect.NEVER) {
            throw new IllegalArgumentException("HttpClient must use Redirect.NEVER");
        }
        this.client = client;
        this.policy = policy;
        this.userAgent = userAgent;
    }

    /**
     * Returns the final 2xx response with an unread body the caller must close.
     *
     * @throws UpdateHttpException on a policy violation, a non-2xx status or a network failure
     */
    public HttpResponse<InputStream> get(URI uri, Duration connectTimeout) throws IOException {
        Optional<PolicyViolation> initial = policy.checkInitialUri(uri);
        if (initial.isPresent()) {
            throw violation(initial.get(), uri);
        }
        URI current = uri;
        int redirects = 0;
        while (true) {
            HttpResponse<InputStream> response = send(current, connectTimeout);
            int status = response.statusCode();
            if (status >= 200 && status < 300) {
                return response;
            }
            closeQuietly(response.body());
            if (!isRedirect(status)) {
                throw new UpdateHttpException(UpdateError.HTTP_STATUS, "HTTP status " + status);
            }
            if (redirects >= UpdateLimits.MAX_REDIRECTS) {
                throw violation(PolicyViolation.TOO_MANY_REDIRECTS, current);
            }
            URI next = resolveLocation(current, response);
            Optional<PolicyViolation> violation = policy.checkRedirect(current, next);
            if (violation.isPresent()) {
                throw violation(violation.get(), next);
            }
            current = next;
            redirects++;
        }
    }

    /** Reads at most {@code maxBytes}; one more byte fails with {@link UpdateError#TOO_LARGE}. */
    public static byte[] readLimited(InputStream in, long maxBytes) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buffer = new byte[8192];
        long total = 0;
        int n;
        while ((n = in.read(buffer)) != -1) {
            total += n;
            if (total > maxBytes) {
                throw new UpdateHttpException(UpdateError.TOO_LARGE, "Response exceeds " + maxBytes + " bytes");
            }
            out.write(buffer, 0, n);
        }
        return out.toByteArray();
    }

    private HttpResponse<InputStream> send(URI uri, Duration connectTimeout) throws IOException {
        // The request timeout only bounds the wait for the response headers; the body is never covered by it.
        HttpRequest request = HttpRequest.newBuilder(uri)
                .GET()
                .timeout(connectTimeout)
                .header("User-Agent", userAgent)
                .build();
        try {
            return client.send(request, HttpResponse.BodyHandlers.ofInputStream());
        } catch (HttpConnectTimeoutException e) {
            throw new UpdateHttpException(UpdateError.TIMEOUT, "Connect timeout", e);
        } catch (IOException e) {
            throw new UpdateHttpException(UpdateError.NETWORK, "Network error: " + e.getMessage(), e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new UpdateHttpException(UpdateError.CANCELLED, "Interrupted", e);
        }
    }

    private static URI resolveLocation(URI current, HttpResponse<?> response) throws UpdateHttpException {
        String location = response.headers().firstValue("Location").orElse(null);
        if (location == null || location.isBlank()) {
            throw new UpdateHttpException(UpdateError.HTTP_STATUS, "Redirect without Location");
        }
        try {
            return current.resolve(location.trim());
        } catch (IllegalArgumentException e) {
            throw new UpdateHttpException(UpdateError.HTTP_STATUS, "Invalid redirect Location", e);
        }
    }

    private static boolean isRedirect(int status) {
        return status == 301 || status == 302 || status == 303 || status == 307 || status == 308;
    }

    private static UpdateHttpException violation(PolicyViolation violation, URI uri) {
        return new UpdateHttpException(UpdateError.POLICY, violation,
                "Policy violation " + violation + " for " + uri.getHost());
    }

    private static void closeQuietly(InputStream in) {
        try {
            in.close();
        } catch (IOException ignored) {
            // nothing useful left to do with a body we discard
        }
    }
}
