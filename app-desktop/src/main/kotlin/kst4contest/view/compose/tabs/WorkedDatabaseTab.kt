package kst4contest.view.compose.tabs

import kst4contest.view.i18n.LocalStrings
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.material3.AlertDialog
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.unit.dp
import kst4contest.view.compose.CompactTextField
import kst4contest.view.compose.DataTableView
import kst4contest.view.compose.Form

internal const val WORKED_SEARCH_TAG = "worked-search"

/**
 * The Workedstn database tab: refresh, and a confirmed reset of the contest flags.
 *
 * The warning text is the one the JavaFX dialog carried, including the note that a
 * reset before every contest is normally unnecessary — these data expire on their own.
 */
@Composable
fun WorkedDatabaseTab(state: WorkedDatabaseTabState) {
    val strings = LocalStrings.current

    var revision by remember { mutableStateOf(0) }

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        @Suppress("UNUSED_EXPRESSION") revision

        Form.section(strings.workedSection) {
            Text(
                strings.workedExpiryHint
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Form.button(strings.workedRefresh) { state.refresh(); revision++ }
                Form.button(strings.workedReset) {
                    state.requestReset(); revision++
                }
            }
            state.lastAffectedLines?.let { Text(strings.workedLastResetAffected(it)) }

            WorkedStationsTable(state)
        }
    }

    if (state.confirmationPending) {
        AlertDialog(
            onDismissRequest = { state.cancelReset(); revision++ },
            title = { Text(strings.workedResetDialogTitle) },
            text = {
                Text(
                    strings.workedResetDialogBody
                )
            },
            confirmButton = {
                TextButton(onClick = { state.confirmReset(); revision++ }) { Text(strings.workedResetConfirm) }
            },
            dismissButton = {
                TextButton(onClick = { state.cancelReset(); revision++ }) { Text(strings.dialogCancel) }
            },
        )
    }

    if (state.resetFailed) {
        AlertDialog(
            onDismissRequest = { state.dismissError(); revision++ },
            title = { Text(strings.workedResetDialogTitle) },
            text = {
                Text(
                    strings.workedResetFailed
                )
            },
            confirmButton = {
                TextButton(onClick = { state.dismissError(); revision++ }) { Text(strings.dialogOk) }
            },
        )
    }
}

/**
 * The worked-stations table: one row per callsign in the database, with a search field.
 *
 * Read-only. Sorting and the scrollbar come with the shared table; the fixed height is
 * needed because the settings window scrolls the whole tab.
 */
@Composable
private fun WorkedStationsTable(state: WorkedDatabaseTabState) {
    val strings = LocalStrings.current

    DisposableEffect(state) {
        val stopFollowing = state.followRoster()
        onDispose { stopFollowing() }
    }

    if (state.workedStations.isEmpty()) {
        Text(strings.workedEmpty)
        return
    }

    CompactTextField(
        value = state.search,
        onValueChange = state::searchFor,
        placeholder = strings.filterFind,
        modifier = Modifier.width(180.dp).testTag(WORKED_SEARCH_TAG),
    )
    DataTableView(state.table, modifier = Modifier.height(260.dp).fillMaxWidth())
}
