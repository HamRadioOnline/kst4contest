package kst4contest.service.update;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.security.KeyFactory;
import java.security.PrivateKey;
import java.security.PublicKey;
import java.security.Signature;
import java.security.spec.PKCS8EncodedKeySpec;
import java.util.Base64;

/** Test helper: signs bytes with the test-only keys under {@code update/keys/}. */
final class TestSigning {

    static final String RELEASE_KEY = "test-release";
    static final String FEED_KEY = "test-feed";
    private static final String DIR = "/update/keys/";

    private TestSigning() {
    }

    /** Signs {@code data} with the private key {@code <keyName>.key.pem}; returns Base64. */
    static String sign(byte[] data, String keyName) throws Exception {
        String pem = resource(keyName + ".key.pem");
        String body = pem.replaceAll("-----[A-Z ]+-----", "").replaceAll("\\s", "");
        PrivateKey key = KeyFactory.getInstance("Ed25519")
                .generatePrivate(new PKCS8EncodedKeySpec(Base64.getDecoder().decode(body)));
        Signature s = Signature.getInstance("Ed25519");
        s.initSign(key);
        s.update(data);
        return Base64.getEncoder().encodeToString(s.sign());
    }

    static String releasePublicKeyBase64() throws IOException {
        return resource(RELEASE_KEY + ".pub.b64").trim();
    }

    static PublicKey releaseKey() throws IOException {
        return UpdateSignatureVerifier.parsePublicKey(releasePublicKeyBase64()).orElseThrow();
    }

    static PublicKey feedKey() throws IOException {
        return UpdateSignatureVerifier.parsePublicKey(resource(FEED_KEY + ".pub.b64").trim()).orElseThrow();
    }

    static String resource(String name) throws IOException {
        try (InputStream in = TestSigning.class.getResourceAsStream(DIR + name)) {
            if (in == null) {
                throw new IOException("missing test resource " + name);
            }
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
    }

    static byte[] resourceBytes(String name) throws IOException {
        return resource(name).getBytes(StandardCharsets.UTF_8);
    }
}
