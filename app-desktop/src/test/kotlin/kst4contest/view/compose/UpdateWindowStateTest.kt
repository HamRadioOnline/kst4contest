package kst4contest.view.compose

import kst4contest.model.UpdateInformation
import kst4contest.service.update.model.DownloadProgress
import kst4contest.service.update.model.PackageType
import kst4contest.service.update.model.ResultSource
import kst4contest.service.update.model.UpdateCheckResult
import kst4contest.service.update.model.UpdateCheckState
import kst4contest.service.update.model.UpdateDownloadResult
import kst4contest.service.update.model.UpdateError
import kst4contest.service.update.model.UpdatePackageInfo
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.nio.file.Path

/**
 * What the update window shows: the check result as core reports it, and the download that
 * follows it. The state no longer compares versions itself; it only follows what it is told.
 */
class UpdateWindowStateTest {

    private val msi = UpdatePackageInfo(PackageType.WINDOWS_MSI, "x86_64", "KST4Contest-1.51.0.msi", 1234L)

    private fun result(
        state: UpdateCheckState,
        pkg: UpdatePackageInfo? = null,
        error: UpdateError? = null,
        version: String = "1.51.0",
    ) = UpdateCheckResult(
        state, ResultSource.NETWORK, UpdateInformation(), pkg, PackageType.WINDOWS_MSI, version, error, true,
    )

    private fun available() = result(UpdateCheckState.UPDATE_AVAILABLE, msi)

    @Test
    fun checkingThenUpToDate() {
        val state = UpdateWindowState()
        state.applyCheck(result(UpdateCheckState.CHECKING, version = ""))
        assertEquals(UpdateCheckState.CHECKING, state.check?.state())

        state.applyCheck(result(UpdateCheckState.UP_TO_DATE))
        assertEquals(UpdateCheckState.UP_TO_DATE, state.check?.state())
        assertNull(state.error)
    }

    @Test
    fun checkingThenUpdateAvailable() {
        val state = UpdateWindowState()
        state.applyCheck(result(UpdateCheckState.CHECKING, version = ""))
        state.applyCheck(available())

        assertEquals(UpdateCheckState.UPDATE_AVAILABLE, state.check?.state())
        assertEquals(DownloadUiState.IDLE, state.download)
    }

    @Test
    fun checkingThenFailedCarriesTheError() {
        val state = UpdateWindowState()
        state.applyCheck(result(UpdateCheckState.CHECKING, version = ""))
        state.applyCheck(result(UpdateCheckState.FAILED, error = UpdateError.NETWORK))

        assertEquals(UpdateCheckState.FAILED, state.check?.state())
        assertEquals(UpdateError.NETWORK, state.check?.error()?.orElse(null))
    }

    @Test
    fun downloadRunsToReady() {
        val state = UpdateWindowState()
        state.applyCheck(available())

        state.downloadStarted()
        assertEquals(DownloadUiState.DOWNLOADING, state.download)

        state.downloadProgress(DownloadProgress(10, 1234))
        assertEquals(DownloadProgress(10, 1234), state.progress)

        val file = Path.of("updates", "KST4Contest-1.51.0.msi")
        state.downloadFinished(UpdateDownloadResult.success(file, "ab".repeat(32)))
        assertEquals(DownloadUiState.READY, state.download)
        assertEquals(file, state.downloadedFile)
        assertEquals("ab".repeat(32), state.downloadedSha256)
        assertNull(state.error)
    }

    @Test
    fun downloadCancelled() {
        val state = UpdateWindowState()
        state.applyCheck(available())
        state.downloadStarted()

        state.downloadFinished(UpdateDownloadResult.failure(UpdateError.CANCELLED))

        assertEquals(DownloadUiState.CANCELLED, state.download)
        assertNull(state.downloadedFile)
    }

    @Test
    fun downloadFailedCarriesTheError() {
        val state = UpdateWindowState()
        state.applyCheck(available())
        state.downloadStarted()

        state.downloadFinished(UpdateDownloadResult.failure(UpdateError.CHECKSUM_MISMATCH))

        assertEquals(DownloadUiState.FAILED, state.download)
        assertEquals(UpdateError.CHECKSUM_MISMATCH, state.error)
        assertNull(state.downloadedFile)
    }

    @Test
    fun aNewDownloadClearsTheOldError() {
        val state = UpdateWindowState()
        state.applyCheck(available())
        state.downloadStarted()
        state.downloadFinished(UpdateDownloadResult.failure(UpdateError.NETWORK))

        state.downloadStarted()

        assertEquals(DownloadUiState.DOWNLOADING, state.download)
        assertNull(state.error)
        assertNull(state.progress)
    }

    @Test
    fun actionsDisabledWhileConnectionBusy() {
        val state = UpdateWindowState()
        assertTrue(state.actionsEnabled)

        state.connectionBusy = true
        assertFalse(state.actionsEnabled)

        state.connectionBusy = false
        assertTrue(state.actionsEnabled)
    }

    @Test
    fun newResultReplacesOld() {
        val state = UpdateWindowState()
        val first = available()
        state.applyCheck(first)
        assertSame(first, state.check)

        val second = result(UpdateCheckState.UP_TO_DATE)
        state.applyCheck(second)
        assertSame(second, state.check)
    }

    @Test
    fun aDifferentPackageResetsAReadyDownload() {
        val state = UpdateWindowState()
        state.applyCheck(available())
        state.downloadStarted()
        state.downloadFinished(UpdateDownloadResult.success(Path.of(msi.fileName()), "ab".repeat(32)))
        assertEquals(DownloadUiState.READY, state.download)

        state.applyCheck(result(UpdateCheckState.UPDATE_AVAILABLE, newer, version = "1.52.0"))

        assertEquals(DownloadUiState.IDLE, state.download)
        assertNull(state.downloadedFile)
    }

    @Test
    fun aRunningManualCheckKeepsTheDownload() {
        val state = UpdateWindowState()
        state.applyCheck(available())
        state.downloadStarted()

        state.applyCheck(result(UpdateCheckState.CHECKING, version = ""))
        assertEquals(DownloadUiState.DOWNLOADING, state.download)

        state.applyCheck(available())
        assertEquals(DownloadUiState.DOWNLOADING, state.download)
    }

    @Test
    fun aKeptRunningLaunchShowsTheManualPathForWindows() {
        val state = UpdateWindowState()
        state.applyCheck(available())
        state.launchPreparing()
        assertTrue(state.preparing)

        state.launchKeptRunning(UpdateError.AUTHENTICODE, Path.of("updates"), null)

        assertFalse(state.preparing)
        assertEquals(UpdateError.AUTHENTICODE, state.error)
        assertEquals(UpdateLaunchNotice.MSI_MANUAL, state.launchNotice)
        assertEquals(Path.of("updates").toString(), state.launchFolder)
    }

    @Test
    fun aLaunchWithoutPlanIsAGenericFailure() {
        val state = UpdateWindowState()
        state.applyCheck(available())
        state.launchPreparing()

        state.launchKeptRunning(UpdateError.IO, null, null)

        assertEquals(UpdateError.IO, state.error)
        assertNull(state.launchNotice)
        assertNull(state.launchFolder)
    }
    private val newer = UpdatePackageInfo(PackageType.WINDOWS_MSI, "x86_64", "KST4Contest-1.52.0.msi", 1L)

    private fun ready(name: String = msi.fileName()) =
        UpdateDownloadResult.success(Path.of("updates", name), "ab".repeat(32))

    @Test
    fun aDownloadThatFinishesAfterTheOfferChangedIsDropped() {
        val state = UpdateWindowState()
        state.applyCheck(available())
        state.downloadStarted()
        // The newer offer arrives while the old package is still downloading.
        state.applyCheck(result(UpdateCheckState.UPDATE_AVAILABLE, newer, version = "1.52.0"))
        assertEquals(DownloadUiState.DOWNLOADING, state.download)

        state.downloadFinished(ready())

        assertEquals(DownloadUiState.IDLE, state.download)
        assertNull(state.downloadedFile)
        assertNull(state.downloadedSha256)
    }

    @Test
    fun aDownloadThatFinishesAfterTheOfferWentAwayIsDropped() {
        val state = UpdateWindowState()
        state.applyCheck(available())
        state.downloadStarted()
        state.applyCheck(result(UpdateCheckState.UP_TO_DATE))

        state.downloadFinished(UpdateDownloadResult.failure(UpdateError.NETWORK))

        assertEquals(DownloadUiState.IDLE, state.download)
        assertNull(state.error)
    }

    @Test
    fun aFailedCheckKeepsAReadyDownload() {
        val state = UpdateWindowState()
        state.applyCheck(available())
        state.downloadStarted()
        state.downloadFinished(ready())

        state.applyCheck(result(UpdateCheckState.FAILED, error = UpdateError.NETWORK))

        assertEquals(DownloadUiState.READY, state.download)
        assertEquals(Path.of("updates", msi.fileName()), state.downloadedFile)
    }

    @Test
    fun aFailedCheckDuringTheDownloadKeepsItsResult() {
        val state = UpdateWindowState()
        state.applyCheck(available())
        state.downloadStarted()
        state.applyCheck(result(UpdateCheckState.FAILED, error = UpdateError.NETWORK))

        state.downloadFinished(ready())

        assertEquals(DownloadUiState.READY, state.download)
        assertEquals(Path.of("updates", msi.fileName()), state.downloadedFile)
    }

    @Test
    fun aDownloadFinishingDuringAManualCheckIsKeptForTheSameOffer() {
        val state = UpdateWindowState()
        state.applyCheck(available())
        state.downloadStarted()
        state.applyCheck(result(UpdateCheckState.CHECKING, version = ""))

        state.downloadFinished(ready())
        assertEquals(DownloadUiState.READY, state.download)

        state.applyCheck(available())
        assertEquals(DownloadUiState.READY, state.download)
    }

    private fun appImageCheck() = UpdateCheckResult(
        UpdateCheckState.UPDATE_AVAILABLE, ResultSource.NETWORK, UpdateInformation(),
        UpdatePackageInfo(PackageType.LINUX_APPIMAGE, "x86_64", "KST4Contest-1.51.0.AppImage", 1L),
        PackageType.LINUX_APPIMAGE, "1.51.0", null, true,
    )

    @Test
    fun appImageManualNoticeOnlyForTheManualPlan() {
        val state = UpdateWindowState()
        state.applyCheck(appImageCheck())

        state.launchKeptRunning(null, Path.of("updates"), "KST4Contest-1.51.0.AppImage")
        assertEquals(UpdateLaunchNotice.APPIMAGE_MANUAL, state.launchNotice)

        // A failed replacement opens the folder too, but the new file is not "kept" there by plan.
        state.launchKeptRunning(UpdateError.IO, Path.of("updates"), null)
        assertNull(state.launchNotice)
        assertEquals(UpdateError.IO, state.error)
        assertEquals(Path.of("updates").toString(), state.launchFolder)

        state.launchKeptRunning(null, Path.of("updates"), null)
        assertNull(state.launchNotice)
    }
    @Test
    fun aConnectionAttemptCancelsTheRunningDownload() {
        val state = UpdateWindowState()
        state.applyCheck(available())
        state.downloadStarted()
        var cancels = 0

        state.connectionChanged(false) { cancels++ }
        assertEquals(0, cancels)

        state.connectionChanged(true) { cancels++ }
        assertEquals(1, cancels)
        assertFalse(state.actionsEnabled)

        // The service answers the cancel with CANCELLED, which the window shows.
        state.downloadFinished(UpdateDownloadResult.failure(UpdateError.CANCELLED))
        assertEquals(DownloadUiState.CANCELLED, state.download)

        state.connectionChanged(true) { cancels++ }
        assertEquals(1, cancels, "nothing to cancel without a running download")
    }
    @Test
    fun aRunningOrFailedCheckKeepsTheLastOffer() {
        val state = UpdateWindowState()
        state.applyCheck(available())
        state.downloadStarted()
        state.downloadFinished(ready())

        state.applyCheck(result(UpdateCheckState.CHECKING, version = ""))
        assertEquals(UpdateCheckState.CHECKING, state.check?.state())
        assertEquals(msi, state.offer?.selectedPackage()?.orElse(null))
        assertEquals(DownloadUiState.READY, state.download)

        state.applyCheck(result(UpdateCheckState.FAILED, error = UpdateError.NETWORK))
        assertEquals(UpdateCheckState.FAILED, state.check?.state())
        assertEquals(msi, state.offer?.selectedPackage()?.orElse(null))
        assertEquals(DownloadUiState.READY, state.download)

        state.applyCheck(result(UpdateCheckState.UP_TO_DATE))
        assertNull(state.offer)
        assertEquals(DownloadUiState.IDLE, state.download)
    }

    @Test
    fun aFinishedDownloadMustMatchVersionAndFileOfTheOffer() {
        val state = UpdateWindowState()
        state.applyCheck(available())
        state.downloadStarted()
        // Same file name, other version: a re-published release must not inherit the old file.
        state.applyCheck(result(UpdateCheckState.UPDATE_AVAILABLE, msi, version = "1.51.1"))

        state.downloadFinished(ready())

        assertEquals(DownloadUiState.IDLE, state.download)
        assertNull(state.downloadedFile)
    }

    @Test
    fun aFinishedDownloadDuringAFailedCheckIsMatchedAgainstTheLastOffer() {
        val state = UpdateWindowState()
        state.applyCheck(available())
        state.downloadStarted()
        state.applyCheck(result(UpdateCheckState.UPDATE_AVAILABLE, newer, version = "1.52.0"))
        state.applyCheck(result(UpdateCheckState.FAILED, error = UpdateError.NETWORK))

        state.downloadFinished(ready())

        assertEquals(DownloadUiState.IDLE, state.download, "the last offer is 1.52.0, not the finished 1.51.0")
    }

    @Test
    fun droppingADownloadAlsoDropsTheLaunchNotice() {
        val state = UpdateWindowState()
        state.applyCheck(available())
        state.downloadStarted()
        state.downloadFinished(ready())
        state.launchKeptRunning(UpdateError.AUTHENTICODE, Path.of("updates"), "x.msi")
        assertEquals(UpdateLaunchNotice.MSI_MANUAL, state.launchNotice)

        state.applyCheck(result(UpdateCheckState.UPDATE_AVAILABLE, newer, version = "1.52.0"))

        assertNull(state.launchNotice)
        assertNull(state.launchFolder)
        assertNull(state.launchFileName)
    }
}
