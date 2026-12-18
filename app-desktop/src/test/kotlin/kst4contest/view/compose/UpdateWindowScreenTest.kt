package kst4contest.view.compose

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.runComposeUiTest
import kst4contest.model.UpdateInformation
import kst4contest.service.update.model.PackageType
import kst4contest.service.update.model.ResultSource
import kst4contest.service.update.model.UpdateCheckResult
import kst4contest.service.update.model.UpdateCheckState
import kst4contest.service.update.model.UpdatePackageInfo
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

/**
 * The update window's content, headless: the download is locked while the chat connection is
 * busy, and a new check result replaces what an open window shows.
 */
@OptIn(ExperimentalTestApi::class)
class UpdateWindowScreenTest {

    private class RecordingActions : UpdateWindowActions {
        val calls = mutableListOf<String>()
        override fun download() { calls += "download" }
        override fun cancelDownload() { calls += "cancelDownload" }
        override fun exitAndUpdate() { calls += "exitAndUpdate" }
        override fun openReleasePage() { calls += "openReleasePage" }
    }

    private fun result(state: UpdateCheckState) = UpdateCheckResult(
        state, ResultSource.NETWORK, UpdateInformation(),
        if (state == UpdateCheckState.UPDATE_AVAILABLE) {
            UpdatePackageInfo(PackageType.MACOS_DMG, "arm64", "KST4Contest-1.51.0-arm64.dmg", 1L)
        } else {
            null
        },
        PackageType.MACOS_DMG, "1.51.0", null, false,
    )

    @Test
    fun downloadIsLockedWhileTheConnectionIsBusy() = runComposeUiTest {
        val state = UpdateWindowState()
        val actions = RecordingActions()
        state.applyCheck(result(UpdateCheckState.UPDATE_AVAILABLE))

        setContent {
            Kst4ContestTheme(darkMode = false, baseFontSizeSp = 12f) {
                UpdateContent(state, "1.50.0", actions) {}
            }
        }
        waitForIdle()
        onNodeWithText("Download").assertIsEnabled().performClick()
        waitForIdle()
        assertEquals(listOf("download"), actions.calls)

        state.connectionBusy = true
        waitForIdle()
        onNodeWithText("Download").assertIsNotEnabled()
    }

    @Test
    fun hideForThisSessionFollowsTheOffer() = runComposeUiTest {
        val state = UpdateWindowState()
        state.applyCheck(result(UpdateCheckState.UPDATE_AVAILABLE))

        setContent {
            Kst4ContestTheme(darkMode = false, baseFontSizeSp = 12f) {
                UpdateContent(state, "1.50.0", RecordingActions()) {}
            }
        }
        waitForIdle()
        onNodeWithText("Hide for this session").assertExists()

        // A running check keeps the offer on screen, and with it the way to hide it.
        state.applyCheck(result(UpdateCheckState.CHECKING))
        waitForIdle()
        onNodeWithText("Hide for this session").assertExists()

        state.applyCheck(result(UpdateCheckState.UP_TO_DATE))
        waitForIdle()
        onNodeWithText("Hide for this session").assertDoesNotExist()
    }

    @Test
    fun anOpenWindowShowsTheNewResult() = runComposeUiTest {
        val state = UpdateWindowState()
        state.applyCheck(result(UpdateCheckState.CHECKING))

        setContent {
            Kst4ContestTheme(darkMode = false, baseFontSizeSp = 12f) {
                UpdateContent(state, "1.50.0", RecordingActions()) {}
            }
        }
        waitForIdle()
        onNodeWithText("Checking for updates...").assertExists()

        state.applyCheck(result(UpdateCheckState.UP_TO_DATE))
        waitForIdle()
        onNodeWithText("KST4Contest is up to date.").assertExists()
    }
    @Test
    fun aManualCheckDoesNotHideTheOfferedDownload() = runComposeUiTest {
        val state = UpdateWindowState()
        state.applyCheck(result(UpdateCheckState.UPDATE_AVAILABLE))

        setContent {
            Kst4ContestTheme(darkMode = false, baseFontSizeSp = 12f) {
                UpdateContent(state, "1.50.0", RecordingActions()) {}
            }
        }
        state.applyCheck(result(UpdateCheckState.CHECKING))
        waitForIdle()
        onNodeWithText("Checking for updates...").assertExists()
        onNodeWithText("Download").assertExists()

        state.applyCheck(result(UpdateCheckState.FAILED))
        waitForIdle()
        onNodeWithText("Download").assertExists()
    }
}
