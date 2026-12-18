package kst4contest.view

import kst4contest.model.UpdateInformation
import kst4contest.service.update.BuildInfo
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

/**
 * "Open release page" never opens an address that came from the feed: the feed may name a
 * version, and the address is built from the repository of the build.
 */
class UpdateReleasePageAddressTest {

    private val build = BuildInfo.current()
    private val repository = "https://github.com/" + build.repository()

    @Test
    fun validSemanticVersionOpensItsReleasePage() {
        val info = UpdateInformation().apply { latestSemanticVersionOnServer = "1.51.0" }
        assertEquals(
            "$repository/releases/tag/v1.51.0",
            Kst4ContestApplication.updateReleasePageAddress(info, build),
        )
    }

    @Test
    fun withoutSemanticVersionTheReleaseListOpensNotTheFeedAddress() {
        val info = UpdateInformation().apply {
            latestVersionNumberOnServer = 1.51
            latestVersionPathOnWebserver = "https://attacker.example/evil"
        }
        assertEquals(
            "$repository/releases",
            Kst4ContestApplication.updateReleasePageAddress(info, build),
        )
    }

    @Test
    fun invalidSemanticVersionOpensTheReleaseList() {
        // UpdateInformation itself accepts any text; the parser filters, this is the second line.
        val info = UpdateInformation().apply { latestSemanticVersionOnServer = "9.9.9-../../../../attacker/evil" }
        assertEquals(
            "$repository/releases",
            Kst4ContestApplication.updateReleasePageAddress(info, build),
        )
    }
}
