package kst4contest.service.update;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.Properties;
import org.junit.jupiter.api.Test;

class UpdateSignatureVerifierTest {

    private static final byte[] DATA = "payload".getBytes(StandardCharsets.UTF_8);

    @Test
    void validSignatureVerifies() throws Exception {
        String sig = TestSigning.sign(DATA, TestSigning.RELEASE_KEY);
        assertTrue(UpdateSignatureVerifier.verify(TestSigning.releaseKey(), DATA, sig));
    }

    @Test
    void flippedByteFails() throws Exception {
        String sig = TestSigning.sign(DATA, TestSigning.RELEASE_KEY);
        byte[] tampered = DATA.clone();
        tampered[0] ^= 1;
        assertFalse(UpdateSignatureVerifier.verify(TestSigning.releaseKey(), tampered, sig));
    }

    @Test
    void wrongKeyFails() throws Exception {
        String sig = TestSigning.sign(DATA, TestSigning.RELEASE_KEY);
        assertFalse(UpdateSignatureVerifier.verify(TestSigning.feedKey(), DATA, sig));
    }

    @Test
    void emptySignatureFails() throws Exception {
        assertFalse(UpdateSignatureVerifier.verify(TestSigning.releaseKey(), DATA, ""));
    }

    @Test
    void tooLongSignatureFails() throws Exception {
        String sig = Base64.getEncoder().encodeToString(new byte[65]);
        assertFalse(UpdateSignatureVerifier.verify(TestSigning.releaseKey(), DATA, sig));
    }

    @Test
    void garbageBase64Fails() throws Exception {
        assertFalse(UpdateSignatureVerifier.verify(TestSigning.releaseKey(), DATA, "%%not base64%%"));
        assertTrue(UpdateSignatureVerifier.parsePublicKey("%%not base64%%").isEmpty());
        assertTrue(UpdateSignatureVerifier.parsePublicKey("").isEmpty());
    }

    @Test
    void signatureWithSurroundingWhitespaceVerifies() throws Exception {
        String sig = TestSigning.sign(DATA, TestSigning.RELEASE_KEY);
        assertTrue(UpdateSignatureVerifier.verify(TestSigning.releaseKey(), DATA, sig + "\n"));
    }

    @Test
    void buildInfoParsesValidKey() throws Exception {
        Properties p = new Properties();
        p.setProperty("updateReleaseKey", TestSigning.releasePublicKeyBase64());
        assertTrue(BuildInfo.fromProperties(p).releaseKey().isPresent());
    }

    @Test
    void opensslSignatureVerifies() throws Exception {
        byte[] sample = TestSigning.resourceBytes("sample.txt");
        String sig = TestSigning.resource("sample.txt.sig");
        assertTrue(UpdateSignatureVerifier.verify(TestSigning.releaseKey(), sample, sig));
        assertEquals(64, Base64.getDecoder().decode(sig.trim()).length);
    }
}
