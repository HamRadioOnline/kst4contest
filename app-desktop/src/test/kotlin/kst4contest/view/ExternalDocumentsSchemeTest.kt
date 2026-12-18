package kst4contest.view

import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.net.URI

class ExternalDocumentsSchemeTest {

    @Test
    fun webAndMailSchemesAreAccepted() {
        assertTrue(ExternalDocuments.isAllowed(URI.create("https://github.com/x/y/releases")))
        assertTrue(ExternalDocuments.isAllowed(URI.create("http://example.org/")))
        assertTrue(ExternalDocuments.isAllowed(URI.create("mailto:someone@example.org")))
        assertTrue(ExternalDocuments.isAllowed(URI.create("HTTPS://github.com/")))
    }

    @Test
    fun everythingElseIsRefused() {
        listOf(
            "file:///etc/passwd",
            "smb://host/share",
            "ms-msdt:/id%20PCWDiagnostic",
            "javascript:alert(1)",
            "ftp://host/x",
            "relative/path",
        ).forEach { assertFalse(ExternalDocuments.isAllowed(URI.create(it)), it) }
        assertFalse(ExternalDocuments.isAllowed(null))
    }
}
