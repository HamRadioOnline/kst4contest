package kst4contest.service.update;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.Base64;

/** The fixed PowerShell scripts, loaded from resources and encoded for {@code -EncodedCommand}. */
final class WindowsScripts {

    static final String VERIFY = "/kst4contest/update/verify-authenticode.ps1";
    static final String INSTALL_MSI = "/kst4contest/update/install-msi-after-exit.ps1";

    private WindowsScripts() {
    }

    /** Base64 of the UTF-16LE script text, as {@code powershell -EncodedCommand} expects. */
    static String encoded(String resource) {
        return Base64.getEncoder().encodeToString(load(resource).getBytes(StandardCharsets.UTF_16LE));
    }

    static String load(String resource) {
        try (InputStream in = WindowsScripts.class.getResourceAsStream(resource)) {
            if (in == null) {
                throw new IllegalStateException("Missing resource " + resource);
            }
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
