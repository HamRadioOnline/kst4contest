package kst4contest.view.compose

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.runComposeUiTest
import kst4contest.controller.On4KstConnectionState
import kst4contest.model.UpdateInformation
import kst4contest.service.update.model.PackageType
import kst4contest.service.update.model.ResultSource
import kst4contest.service.update.model.UpdateCheckResult
import kst4contest.service.update.model.UpdateCheckState
import kst4contest.service.update.model.UpdatePackageInfo
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * The update indicator in the status bar: shown for an available update, but never while a
 * connection is being made, held or re-established -- mid contest it is a distraction.
 */
@OptIn(ExperimentalTestApi::class)
class StatusBarUpdateIndicatorTest {

    private val available = UpdateCheckResult(
        UpdateCheckState.UPDATE_AVAILABLE, ResultSource.NETWORK, UpdateInformation(),
        UpdatePackageInfo(PackageType.MACOS_DMG, "arm64", "KST4Contest-1.51.0-arm64.dmg", 1L),
        PackageType.MACOS_DMG, "1.51.0", null, false,
    )

    private val upToDate = UpdateCheckResult(
        UpdateCheckState.UP_TO_DATE, ResultSource.NETWORK, UpdateInformation(), null,
        PackageType.MACOS_DMG, "1.50.0", null, false,
    )

    @Test
    fun indicatorHiddenWhileConnecting() {
        assertFalse(updateIndicatorVisible(available, false, On4KstConnectionState.CONNECTING))
    }

    @Test
    fun indicatorHiddenWhileOnline() {
        assertFalse(updateIndicatorVisible(available, false, On4KstConnectionState.ONLINE))
    }

    @Test
    fun indicatorHiddenWhileReconnecting() {
        assertFalse(updateIndicatorVisible(available, false, On4KstConnectionState.RECONNECT_WAIT))
    }

    @Test
    fun indicatorVisibleWhenDisconnected() {
        assertTrue(updateIndicatorVisible(available, false, On4KstConnectionState.DISCONNECTED))
    }

    @Test
    fun indicatorVisibleWithNullState() {
        assertTrue(updateIndicatorVisible(available, false, null))
    }

    @Test
    fun indicatorHiddenWhenDismissed() {
        assertFalse(updateIndicatorVisible(available, true, On4KstConnectionState.DISCONNECTED))
    }

    @Test
    fun indicatorHiddenWithoutUpdate() {
        assertFalse(updateIndicatorVisible(null, false, On4KstConnectionState.DISCONNECTED))
        assertFalse(updateIndicatorVisible(upToDate, false, On4KstConnectionState.DISCONNECTED))
    }

    @Test
    fun clickingTheIndicatorRunsItsAction() = runComposeUiTest {
        var clicks = 0

        setContent {
            Kst4ContestTheme(darkMode = false, baseFontSizeSp = 12f) {
                StatusBar(
                    connectionState = null,
                    connectionDetail = null,
                    skedNotice = BlinkingNotice(),
                    bandUpgradeNotice = BlinkingNotice(),
                    threadButtons = ThreadStatusButtons(),
                    showConnectionBadge = false,
                    updateNotice = UpdateNotice("KST4Contest 1.51.0 available") { clicks++ },
                )
            }
        }
        waitForIdle()

        onNodeWithText("KST4Contest 1.51.0 available").performClick()
        waitForIdle()
        assertEquals(1, clicks)
    }
}
