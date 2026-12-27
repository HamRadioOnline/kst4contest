package kst4contest.view.compose

import androidx.compose.foundation.HorizontalScrollbar
import androidx.compose.foundation.VerticalScrollbar
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.rememberScrollbarAdapter
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogWindow
import androidx.compose.ui.window.rememberDialogState
import kst4contest.model.ChatMember
import kst4contest.service.dxcluster.ExternalDxClusterClient
import kst4contest.view.i18n.LocalStrings
import kotlinx.coroutines.delay
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter

/** One UI session for the status chip and all three entry points into the same spot editor. */
internal class ExternalDxClusterUiState(
    val client: ExternalDxClusterClient,
    private val window: MainWindowState,
) {
    var snapshot by mutableStateOf(client.snapshot)
        private set
    var enabled by mutableStateOf(window.prefs.externalDxClusterSettings.isEnabled)
        private set
    var monitorOpen by mutableStateOf(false)
        private set
    var draft by mutableStateOf<ExternalDxClusterSpotDraft?>(null)
        private set

    val canSubmit: Boolean
        get() = enabled && snapshot.canSubmit()
    val spotter: String
        get() = window.prefs.externalDxClusterSettings.activeProfile?.login.orEmpty()
    val profileDescription: String
        get() = window.prefs.externalDxClusterSettings.activeProfile?.let {
            "${it.name} (${it.host}:${it.port})"
        }.orEmpty()

    fun refresh() {
        snapshot = client.snapshot
        enabled = window.prefs.externalDxClusterSettings.isEnabled
        if (!enabled) draft = null
    }

    fun openMonitor() {
        if (enabled) monitorOpen = true
    }

    fun closeMonitor() {
        draft = null
        monitorOpen = false
    }

    fun openFreeSpot() {
        if (canSubmit) draft = ExternalDxClusterSpotDraft()
    }

    fun openSelfSpot() {
        if (!canSubmit) return
        draft = ExternalDxClusterSpotDraft.forOwnStation(
            call = window.prefs.getStn_loginCallSign(),
            mainQrg = window.ownQrgMain.value,
            secondaryQrg = window.ownQrgSecond.value,
            so2rEnabled = window.surroundings.so2rEnabled,
        )
    }

    fun openStationSpot(member: ChatMember) {
        if (canSubmit) draft = ExternalDxClusterSpotDraft.forStation(member)
    }

    fun closeSpot() {
        draft = null
    }

    fun submitSpot(frequency: String, call: String, comment: String): Boolean {
        val submitted = client.submitSpot(frequency, call, comment)
        refresh()
        if (submitted) closeSpot()
        return submitted
    }
}

@Composable
internal fun rememberExternalDxClusterUi(window: MainWindowState): ExternalDxClusterUiState? {
    val client = window.externalDxClusterClient ?: return null
    val ui = remember(client, window) { ExternalDxClusterUiState(client, window) }
    LaunchedEffect(ui) {
        while (true) {
            ui.refresh()
            delay(250)
        }
    }
    return ui
}

@Composable
internal fun externalDxClusterStatusText(snapshot: ExternalDxClusterClient.Snapshot): String {
    val strings = LocalStrings.current
    return when (snapshot.state) {
        ExternalDxClusterClient.State.DISABLED -> strings.externalClusterDisabled
        ExternalDxClusterClient.State.WAITING_FOR_ON4KST -> strings.externalClusterWaiting
        ExternalDxClusterClient.State.NOT_CONFIGURED -> strings.externalClusterNotConfigured
        ExternalDxClusterClient.State.CONNECTING -> strings.externalClusterConnecting
        ExternalDxClusterClient.State.LOGGING_IN -> strings.externalClusterLoggingIn
        ExternalDxClusterClient.State.LOGGED_IN ->
            if (snapshot.postingPermission == ExternalDxClusterClient.PostingPermission.CONFIRMED)
                strings.externalClusterPostingConfirmed else strings.externalClusterLoggedIn
        ExternalDxClusterClient.State.RECEIVE_ONLY -> strings.externalClusterReceiveOnly
        ExternalDxClusterClient.State.PASSWORD_REQUIRED -> strings.externalClusterPasswordRequired
        ExternalDxClusterClient.State.LOGIN_REJECTED -> strings.externalClusterLoginRejected
        ExternalDxClusterClient.State.RECONNECTING -> strings.externalClusterReconnecting
        ExternalDxClusterClient.State.DISCONNECTED -> strings.externalClusterDisconnected
    }
}

@Composable
internal fun externalDxClusterPostText(state: ExternalDxClusterClient.PostState): String {
    val strings = LocalStrings.current
    return when (state) {
        ExternalDxClusterClient.PostState.NONE -> ""
        ExternalDxClusterClient.PostState.QUEUED -> strings.externalClusterQueued
        ExternalDxClusterClient.PostState.SENT_UNCONFIRMED -> strings.externalClusterUnconfirmed
        ExternalDxClusterClient.PostState.ACCEPTED -> strings.externalClusterAccepted
        ExternalDxClusterClient.PostState.REJECTED -> strings.externalClusterRejected
        ExternalDxClusterClient.PostState.CANCELLED -> strings.externalClusterCancelled
    }
}

@Composable
internal fun ExternalDxClusterDialogs(ui: ExternalDxClusterUiState) {
    // The editor is hosted by the monitor while that window is modal, never by its blocked parent.
    if (ui.monitorOpen) {
        TelnetMonitor(ui)
    } else {
        ui.draft?.let { SpotEditor(ui, it) }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SpotEditor(ui: ExternalDxClusterUiState, draft: ExternalDxClusterSpotDraft) {
    val strings = LocalStrings.current
    var call by remember(draft) { mutableStateOf(draft.callsign) }
    var frequency by remember(draft) { mutableStateOf(draft.initialFrequencyMhz) }
    var comment by remember(draft) { mutableStateOf("") }
    var error by remember(draft) { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = ui::closeSpot,
        title = { Text(strings.externalClusterPost) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
                Text(strings.externalClusterPublicWarning)
                Text(strings.externalClusterSpotter + ": " + ui.spotter)
                OutlinedTextField(call, { call = it }, label = { Text(strings.externalClusterDxCall) },
                    singleLine = true, modifier = Modifier.fillMaxWidth())
                if (draft.frequenciesMhz.isNotEmpty()) {
                    Text(strings.externalClusterKnownFrequencies)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                        draft.frequenciesMhz.forEach { qrg ->
                            FilterChip(
                                selected = frequency == qrg,
                                onClick = { frequency = qrg },
                                label = { Text(qrg) },
                            )
                        }
                    }
                }
                OutlinedTextField(frequency, { frequency = it }, label = { Text(strings.externalClusterFrequency) },
                    singleLine = true, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(comment, { comment = it }, label = { Text(strings.externalClusterComment) },
                    singleLine = true, modifier = Modifier.fillMaxWidth())
                if (error.isNotEmpty()) Text(error, color = MaterialTheme.colorScheme.error)
            }
        },
        confirmButton = {
            TextButton(enabled = ui.canSubmit, onClick = {
                try {
                    if (!ui.submitSpot(frequency, call, comment)) error = strings.externalClusterNotReady
                } catch (_: IllegalArgumentException) {
                    error = strings.externalClusterInvalidSpot
                }
            }) { Text(strings.externalClusterSend) }
        },
        dismissButton = { TextButton(onClick = ui::closeSpot) { Text(strings.dialogCancel) } },
    )
}

private val transcriptClock = DateTimeFormatter.ofPattern("HH:mm:ss").withZone(ZoneOffset.UTC)

/** The displayed transcript is compact; copying uses the full UTC timestamps from the client. */
internal fun formatExternalDxClusterTranscript(entries: List<ExternalDxClusterClient.TranscriptEntry>): String =
    entries.joinToString("\n") { "${transcriptClock.format(it.timestamp)} ${it.direction} ${it.text}" }

@Suppress("DEPRECATION")
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun TelnetMonitor(ui: ExternalDxClusterUiState) {
    val strings = LocalStrings.current
    var entries by remember(ui.client) { mutableStateOf(ui.client.transcript) }
    var follow by remember { mutableStateOf(true) }
    val vertical = rememberScrollState()
    val horizontal = rememberScrollState()
    val state = rememberDialogState(size = DpSize(1100.dp, 650.dp))
    LaunchedEffect(ui.client) {
        while (true) {
            entries = ui.client.transcript
            delay(250)
        }
    }
    LaunchedEffect(entries.lastOrNull(), follow, vertical.maxValue) {
        if (follow) vertical.scrollTo(vertical.maxValue)
    }
    val displayText = remember(entries) { formatExternalDxClusterTranscript(entries) }
    DialogWindow(
        onCloseRequest = ui::closeMonitor,
        title = strings.externalClusterTitle + " - " + strings.externalClusterMonitor,
        state = state,
        resizable = true,
    ) {
        val clipboard = LocalClipboardManager.current
        Surface(Modifier.fillMaxSize()) {
            Column(Modifier.fillMaxSize().padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (ui.profileDescription.isNotBlank()) {
                    Text(ui.profileDescription, style = MaterialTheme.typography.titleMedium)
                }
                Text(externalDxClusterStatusText(ui.snapshot))
                val detail = ui.snapshot.detail.orEmpty()
                if (detail.isNotBlank()) Text(detail, style = MaterialTheme.typography.bodySmall)
                val postText = externalDxClusterPostText(ui.snapshot.postState)
                if (postText.isNotBlank()) Text(postText, style = MaterialTheme.typography.bodySmall)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(checked = follow, onCheckedChange = { follow = it })
                        Text(strings.externalClusterFollow)
                    }
                    TextButton(onClick = { clipboard.setText(AnnotatedString(entries.joinToString("\n"))) }) {
                        Text(strings.externalClusterCopy)
                    }
                    TextButton(onClick = { ui.client.clearTranscript(); entries = emptyList() }) {
                        Text(strings.externalClusterClear)
                    }
                    TextButton(onClick = ui::openFreeSpot, enabled = ui.canSubmit) { Text(strings.externalClusterPost) }
                    TextButton(onClick = ui::openSelfSpot, enabled = ui.canSubmit) { Text(strings.externalClusterSelfSpot) }
                }
                HorizontalDivider()
                Text(strings.externalClusterUtc, style = MaterialTheme.typography.labelSmall)
                Box(Modifier.fillMaxWidth().weight(1f)) {
                    SelectionContainer {
                        Text(
                            text = displayText,
                            modifier = Modifier.fillMaxSize().padding(end = 14.dp, bottom = 14.dp)
                                .verticalScroll(vertical).horizontalScroll(horizontal).padding(4.dp),
                            fontFamily = FontFamily.Monospace,
                            softWrap = false,
                        )
                    }
                    VerticalScrollbar(
                        adapter = rememberScrollbarAdapter(vertical),
                        modifier = Modifier.align(Alignment.CenterEnd).fillMaxHeight().padding(bottom = 14.dp),
                    )
                    HorizontalScrollbar(
                        adapter = rememberScrollbarAdapter(horizontal),
                        modifier = Modifier.align(Alignment.BottomStart).fillMaxWidth().padding(end = 14.dp),
                    )
                }
                HorizontalDivider()
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                    TextButton(onClick = ui::closeMonitor) { Text(strings.externalClusterClose) }
                }
            }
        }
        ui.draft?.let { SpotEditor(ui, it) }
    }
}
