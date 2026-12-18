package kst4contest.service.update;

import java.security.KeyFactory;
import java.security.PublicKey;
import java.security.Signature;
import java.security.spec.X509EncodedKeySpec;
import java.util.Base64;
import java.util.Optional;

/** Ed25519 key parsing and detached-signature verification for the in-app update. */
public final class UpdateSignatureVerifier {

    /** Length of a raw Ed25519 signature. */
    private static final int SIGNATURE_BYTES = 64;

    private UpdateSignatureVerifier() {
    }

    /** Parses a Base64 X.509 DER Ed25519 public key; empty if blank or invalid. */
    public static Optional<PublicKey> parsePublicKey(String base64) {
        if (base64 == null || base64.isBlank()) {
            return Optional.empty();
        }
        try {
            byte[] der = Base64.getDecoder().decode(base64.trim());
            return Optional.of(KeyFactory.getInstance("Ed25519")
                    .generatePublic(new X509EncodedKeySpec(der)));
        } catch (Exception e) {
            return Optional.empty();
        }
    }

    /**
     * Verifies a Base64 detached signature over {@code data}.
     *
     * @return {@code true} only for a valid 64-byte signature; {@code false} on any problem, never throws
     */
    public static boolean verify(PublicKey key, byte[] data, String base64Signature) {
        if (key == null || data == null || base64Signature == null) {
            return false;
        }
        try {
            String trimmed = base64Signature.trim();
            if (trimmed.length() > UpdateLimits.MAX_SIGNATURE_BYTES) {
                return false;
            }
            byte[] sig = Base64.getDecoder().decode(trimmed);
            if (sig.length != SIGNATURE_BYTES) {
                return false;
            }
            Signature s = Signature.getInstance("Ed25519");
            s.initVerify(key);
            s.update(data);
            return s.verify(sig);
        } catch (Exception e) {
            return false;
        }
    }
}
