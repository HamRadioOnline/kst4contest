package kst4contest.view.compose

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.runComposeUiTest
import kst4contest.model.Band
import kst4contest.model.ChatPreferences
import kst4contest.view.compose.tabs.showTab
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Path
import java.util.EnumSet

/**
 * The foldable station filter bar (#168): what stays visible when folded, the count of
 * the filters that are hidden with it, and the folded state surviving a restart.
 *
 * Headless: only a composition, no window.
 */
@OptIn(ExperimentalTestApi::class)
class StationFilterCollapseTest(@param:TempDir private val directory: Path) {

    private class Bar {
        val filters = StationFilterState()
        var collapsed by mutableStateOf(false)
        var resets = 0
    }

    private fun ComposeUiTest.showBar(collapsed: Boolean): Bar {
        val bar = Bar()
        bar.collapsed = collapsed
        showTab {
            StationFilterBar(
                filters = bar.filters,
                activeBands = EnumSet.of(Band.B_144),
                reachability = ReachabilityState(EnumSet.of(Band.B_144)),
                onChanged = {},
                onReset = { bar.resets++ },
                collapsed = bar.collapsed,
                onToggleCollapsed = { bar.collapsed = !bar.collapsed },
            )
        }
        return bar
    }

    @Test
    fun `the count leaves out the search and the grid colouring`() {
        val filters = StationFilterState()

        filters.searchText = "DN9"
        filters.gridColouring = true
        assertEquals(0, filters.hiddenActiveFilterCount)

        filters.hideInactive = true
        filters.maxQrbEnabled = true
        assertEquals(2, filters.hiddenActiveFilterCount)
    }

    @Test
    fun foldedBarKeepsSearchAndResetButNoFilterGroups() = runComposeUiTest {
        val bar = showBar(collapsed = true)

        onNodeWithTag(FILTER_TOGGLE_TAG).assertIsDisplayed()
        onNodeWithText("Find...").assertIsDisplayed()
        onNodeWithText("Reset filters").performClick()
        assertEquals(1, bar.resets)

        listOf(
            FILTER_DISTANCE_GROUP_TAG,
            FILTER_DIRECTION_GROUP_TAG,
            FILTER_STATION_GROUP_TAG,
            FILTER_WORKED_GROUP_TAG,
            FILTER_PROPAGATION_GROUP_TAG,
        ).forEach { onNodeWithTag(it).assertDoesNotExist() }
    }

    @Test
    fun foldedBarCountsTheHiddenActiveFilters() = runComposeUiTest {
        val bar = showBar(collapsed = true)

        onNodeWithTag(FILTER_ACTIVE_COUNT_TAG).assertDoesNotExist()

        bar.filters.hideInactive = true
        bar.filters.onlyNewGrids = true
        waitForIdle()

        onNodeWithTag(FILTER_ACTIVE_COUNT_TAG).assertTextEquals("2 active")
    }

    @Test
    fun toggleUnfoldsTheGroupsAgain() = runComposeUiTest {
        val bar = showBar(collapsed = true)

        onNodeWithTag(FILTER_TOGGLE_TAG).performClick()
        waitForIdle()

        assertFalse(bar.collapsed)
        onNodeWithTag(FILTER_DISTANCE_GROUP_TAG).assertIsDisplayed()
        onNodeWithTag(FILTER_ACTIVE_COUNT_TAG).assertDoesNotExist()
    }

    @Test
    fun `folded state survives the full save and reload`() {
        val file = directory.resolve("preferences.xml")
        val preferences = ChatPreferences(file)
        assertFalse(preferences.isGUI_stationFilterCollapsed, "unfolded by default")

        preferences.isGUI_stationFilterCollapsed = true
        assertTrue(preferences.writePreferencesToXmlFile())

        val restored = ChatPreferences(file)
        assertTrue(restored.readPreferencesFromXmlFile())
        assertTrue(restored.isGUI_stationFilterCollapsed)
    }

    @Test
    fun `folded state survives the layout save`() {
        val file = directory.resolve("preferences.xml")
        val preferences = ChatPreferences(file)
        assertTrue(preferences.writePreferencesToXmlFile())

        preferences.isGUI_stationFilterCollapsed = true
        assertTrue(preferences.writeLayoutPreferencesToXmlFile())

        val restored = ChatPreferences(file)
        assertTrue(restored.readPreferencesFromXmlFile())
        assertTrue(restored.isGUI_stationFilterCollapsed)
    }
}
