package kst4contest.view

import kst4contest.model.UpdateInformation
import kst4contest.service.update.UpdateStorage
import kst4contest.service.update.model.PackageType
import kst4contest.service.update.model.ResultSource
import kst4contest.service.update.model.UpdateCheckResult
import kst4contest.service.update.model.UpdateCheckState
import kst4contest.service.update.model.UpdatePackageInfo
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.attribute.FileTime
import java.time.Duration
import java.time.Instant
import java.time.Clock
import java.util.Optional

/**
 * An update exit is bound to the offer chosen at the click: a newer check must neither swap the
 * package under it nor have its clean-up delete the planned file before the launch.
 */
class UpdateExitPlanTest {

    @TempDir
    lateinit var dir: Path

    private fun offer(version: String, fileName: String) = UpdateCheckResult(
        UpdateCheckState.UPDATE_AVAILABLE, ResultSource.NETWORK, UpdateInformation(),
        UpdatePackageInfo(PackageType.MACOS_DMG, "arm64", fileName, 1L),
        PackageType.MACOS_DMG, version, null, false,
    )

    @Test
    fun theExitNeedsTheSameOfferAsAtTheClick() {
        val plan = UpdateExitPlan()
        plan.begin("1.51.0", "KST4Contest-1.51.0-arm64.dmg")
        assertTrue(plan.stillOffered(offer("1.51.0", "KST4Contest-1.51.0-arm64.dmg")))
        assertFalse(plan.stillOffered(offer("1.52.0", "KST4Contest-1.52.0-arm64.dmg")), "a newer offer overtook")
        assertFalse(plan.stillOffered(offer("1.51.0", "KST4Contest-1.51.0-x64.dmg")), "another package")
        assertFalse(plan.stillOffered(null), "the offer is gone")
    }

    @Test
    fun withoutAPlanNothingIsOffered() {
        assertFalse(UpdateExitPlan().stillOffered(offer("1.51.0", "KST4Contest-1.51.0-arm64.dmg")))
    }

    @Test
    fun theCleanUpLeavesThePlannedPackageAlone() {
        val updates = Files.createDirectories(dir.resolve("updates"))
        val storage = UpdateStorage(updates, Clock.systemUTC())
        val planned = Files.writeString(updates.resolve("KST4Contest-1.51.0-arm64.dmg"), "x")
        // Older than the grace time for just-prepared packages, so only the plan protects it here.
        Files.setLastModifiedTime(planned, FileTime.from(Instant.now().minus(Duration.ofHours(2))))
        val plan = UpdateExitPlan()
        plan.begin("1.51.0", "KST4Contest-1.51.0-arm64.dmg")

        // A newer check wants only its own package kept; the planned launch must survive it.
        assertFalse(plan.cleanUpUnlessPlanned(storage, Optional.of("KST4Contest-1.52.0-arm64.dmg")))
        assertTrue(Files.exists(planned))

        plan.end()
        assertTrue(plan.cleanUpUnlessPlanned(storage, Optional.of("KST4Contest-1.52.0-arm64.dmg")))
        assertFalse(Files.exists(planned))
    }
}
