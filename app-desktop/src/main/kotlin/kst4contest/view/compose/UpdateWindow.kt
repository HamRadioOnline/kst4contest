package kst4contest.view.compose

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import kst4contest.service.update.model.PackageType
import kst4contest.service.update.model.UpdateCheckResult
import kst4contest.service.update.model.UpdateCheckState
import kst4contest.service.update.model.UpdateError
import kst4contest.view.i18n.LocalStrings
import kst4contest.view.i18n.Strings
import java.util.Locale

/**
 * What the update window's buttons do. Every action returns at once; the work runs off the
 * event thread and comes back through `UiDispatcher`.
 */
interface UpdateWindowActions {
    fun download()
    fun cancelDownload()
    fun exitAndUpdate()
    fun openReleasePage()
}

/**
 * The update window.
 *
 * Opened by the status bar indicator and by Info -> "Check for updates...", never on its own
 * at startup, and not always on top. Showing it while it is open replaces what it shows and
 * raises it, so a new check updates an open window instead of being ignored.
 */
object UpdateWindow {

    private val host = ComposeWindowHost("update-window")

    private var shown by mutableStateOf<Shown?>(null)

    private class Shown(
        val state: UpdateWindowState,
        val installedVersion: String,
        val actions: UpdateWindowActions,
    )

    @JvmStatic
    val isOpen: Boolean
        get() = host.isOpen

    @JvmStatic
    fun applyDarkMode(darkMode: Boolean) = host.applyDarkMode(darkMode)

    @JvmStatic
    fun close() = host.close()

    /**
     * Opens the window, or replaces the content of the open one and raises it.
     *
     * @param installedVersion the running version, e.g. "1.50.0"
     */
    @JvmStatic
    fun show(
        state: UpdateWindowState,
        installedVersion: String,
        actions: UpdateWindowActions,
        darkMode: Boolean,
        baseFontSizeSp: Float,
        /** The palette of the active profile; null draws the shipped palette. */
        paletteStore: PaletteStore?,
        /** The interface language of the active profile; null draws the base language. */
        languageStore: kst4contest.view.i18n.LanguageStore?,
        widthDp: Float,
        heightDp: Float,
        onResized: (Float, Float) -> Unit,
    ) {
        shown = Shown(state, installedVersion, actions)
        host.show(
            title = { kst4contest.view.i18n.CurrentStrings.get().updateTitle },
            darkMode = darkMode,
            baseFontSizeSp = baseFontSizeSp,
            paletteStore = paletteStore,
            languageStore = languageStore,
            widthDp = widthDp,
            heightDp = heightDp,
            onResized = onResized,
        ) { close ->
            shown?.let { UpdateContent(it.state, it.installedVersion, it.actions, close) }
        }
    }
}

/** The Flatpak command is a command line, not interface text, so it is not translated. */
private const val FLATPAK_UPDATE_COMMAND = "flatpak update de.x08.KST4Contest"

@Composable
internal fun UpdateContent(
    state: UpdateWindowState,
    installedVersion: String,
    actions: UpdateWindowActions,
    close: () -> Unit,
) {
    val strings = LocalStrings.current
    val check = state.check
    Surface(modifier = Modifier.fillMaxSize()) {
        Column(
            modifier = Modifier.padding(10.dp).verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(Density.FIELD_GAP),
        ) {
            val offer = state.offer
            when (check?.state()) {
                null, UpdateCheckState.CHECKING -> Text(strings.updateChecking)
                UpdateCheckState.UP_TO_DATE -> Text(strings.updateUpToDate)
                UpdateCheckState.FAILED -> {
                    Text(strings.updateCheckFailed)
                    check.error().orElse(null)?.let { Text(errorText(strings, it)) }
                }
                UpdateCheckState.UPDATE_AVAILABLE, UpdateCheckState.HINT_ONLY -> Unit
            }
            // A running or failed check keeps the last offer and its download on screen.
            if (offer != null && check?.state() != UpdateCheckState.UP_TO_DATE) {
                AvailableContent(state, offer, installedVersion, actions)
            }

            Row(horizontalArrangement = Arrangement.spacedBy(Density.BUTTON_GAP)) {
                // Follows the offer like the status bar indicator it hides.
                if (offer != null && updateIndicatorVisible(offer, false, null)) {
                    Form.button(strings.updateHideForSession) {
                        state.dismissedForSession = true
                        close()
                    }
                }
                Form.button(strings.updateLater, onClick = close)
            }
        }
    }
}

@Composable
private fun AvailableContent(
    state: UpdateWindowState,
    check: UpdateCheckResult,
    installedVersion: String,
    actions: UpdateWindowActions,
) {
    val strings = LocalStrings.current
    val information = check.information()

    Text(strings.updateAvailable, style = MaterialTheme.typography.titleMedium)

    Form.section(strings.updateVersions) {
        Form.labelledRow(strings.updateInstalledVersion) {
            Text(UpdateWindowState.DISPLAY_NAME + " " + installedVersion)
        }
        Form.labelledRow(strings.updateLatestVersion) {
            Text(UpdateWindowState.DISPLAY_NAME + " " + check.latestVersion())
        }
    }

    information?.majorChanges?.takeIf { it.isNotBlank() }?.let {
        Form.section(strings.updateMainChanges) { Text(it) }
    }
    information?.adminMessage?.takeIf { it.isNotBlank() }?.let {
        Form.section(strings.updateAdditionalInformation) { Text(it) }
    }

    Form.section(strings.updateDownload) {
        Column(verticalArrangement = Arrangement.spacedBy(Density.FIELD_GAP)) {
            if (check.state() == UpdateCheckState.HINT_ONLY) {
                hintFor(strings, check.installedType())?.let { Text(it) }
            } else {
                DownloadArea(state, check, actions)
            }
            Text(
                strings.updateOpenReleasePage,
                color = MaterialTheme.colorScheme.primary,
                textDecoration = TextDecoration.Underline,
                modifier = Modifier.clickable { actions.openReleasePage() },
            )
        }
    }

    UpdateBranch(strings.updateChangeLog, state.changeLog)
    UpdateBranch(strings.updateKnownBugs, state.knownBugs)
}

/** Package, download progress, verification and the launch, for an offered package. */
@Composable
private fun DownloadArea(state: UpdateWindowState, check: UpdateCheckResult, actions: UpdateWindowActions) {
    val strings = LocalStrings.current
    val pkg = check.selectedPackage().orElse(null) ?: return

    Form.labelledRow(strings.updatePackage) {
        Text(pkg.fileName() + " (" + megabytes(pkg.fileSizeBytes()) + ")")
    }

    if (!state.actionsEnabled) {
        Text(strings.updateBlockedWhileConnected, color = MaterialTheme.colorScheme.error)
    }

    when (state.download) {
        DownloadUiState.IDLE, DownloadUiState.CANCELLED, DownloadUiState.FAILED -> {
            if (state.download == DownloadUiState.CANCELLED) {
                Text(errorText(strings, UpdateError.CANCELLED))
            }
            Form.button(strings.updateDownloadButton, enabled = state.actionsEnabled) { actions.download() }
        }
        DownloadUiState.DOWNLOADING -> {
            val progress = state.progress
            val total = progress?.total() ?: pkg.fileSizeBytes()
            val received = progress?.received() ?: 0L
            LinearProgressIndicator(
                progress = { if (total > 0) (received.toFloat() / total).coerceIn(0f, 1f) else 0f },
                modifier = Modifier.fillMaxWidth(),
            )
            Text(megabytes(received) + " / " + megabytes(total))
            if (total > 0 && received >= total) {
                Text(strings.updateVerifying)
            }
            Form.button(strings.updateCancel) { actions.cancelDownload() }
        }
        DownloadUiState.READY -> {
            if (check.installedType() == PackageType.LINUX_APPIMAGE) {
                Text(strings.updateAppImageReplaced)
            }
            if (state.preparing) {
                Text(strings.updateVerifying)
            }
            Form.button(
                strings.updateExitAndUpdate,
                enabled = state.actionsEnabled && !state.preparing,
                accented = true,
            ) { actions.exitAndUpdate() }
        }
    }

    when (state.launchNotice) {
        UpdateLaunchNotice.MSI_MANUAL -> Text(strings.updateManualHintMsi)
        UpdateLaunchNotice.APPIMAGE_MANUAL -> Text(strings.updateAppImageManual(state.launchFileName.orEmpty()))
        null -> Unit
    }
    state.launchFolder?.let { Text(strings.updateFolderPath(it)) }
    state.error?.let { Text(errorText(strings, it), color = MaterialTheme.colorScheme.error) }
}

/** The hint for installations that cannot download, or null when the release page is all there is. */
private fun hintFor(strings: Strings, type: PackageType): String? = when (type) {
    PackageType.FLATPAK -> strings.updateHintFlatpak(FLATPAK_UPDATE_COMMAND)
    PackageType.LINUX_DEB, PackageType.LINUX_RPM, PackageType.LINUX_ARCH -> strings.updateHintPackageManager
    else -> null
}

/** One text per error, so a new error kind fails the build here until it has words. */
internal fun errorText(strings: Strings, error: UpdateError): String = when (error) {
    UpdateError.NETWORK -> strings.updateErrorNETWORK
    UpdateError.HTTP_STATUS -> strings.updateErrorHTTPSTATUS
    UpdateError.TOO_LARGE -> strings.updateErrorTOOLARGE
    UpdateError.TIMEOUT -> strings.updateErrorTIMEOUT
    UpdateError.POLICY -> strings.updateErrorPOLICY
    UpdateError.SIGNATURE -> strings.updateErrorSIGNATURE
    UpdateError.CHECKSUM_MISSING -> strings.updateErrorCHECKSUMMISSING
    UpdateError.CHECKSUM_MISMATCH -> strings.updateErrorCHECKSUMMISMATCH
    UpdateError.FEED_INVALID -> strings.updateErrorFEEDINVALID
    UpdateError.DISK_SPACE -> strings.updateErrorDISKSPACE
    UpdateError.BUSY -> strings.updateErrorBUSY
    UpdateError.CANCELLED -> strings.updateErrorCANCELLED
    UpdateError.AUTHENTICODE -> strings.updateErrorAUTHENTICODE
    UpdateError.IO -> strings.updateErrorIO
    UpdateError.NOT_CONFIGURED -> strings.updateErrorNOTCONFIGURED
}

private fun megabytes(bytes: Long): String =
    String.format(Locale.ROOT, "%.1f MB", bytes / (1024.0 * 1024.0))

/** One branch of the change log or bug list: a heading, and sections that fold open. */
@Composable
private fun UpdateBranch(title: String, sections: List<UpdateSection>) {
    if (sections.isEmpty()) {
        return
    }

    Form.section(title) {
        sections.forEach { section ->
            var expanded by remember(section.title) { mutableStateOf(false) }

            Column(modifier = Modifier.fillMaxWidth()) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { expanded = !expanded }
                        .padding(vertical = 2.dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Text(if (expanded) "▾" else "▸")
                    Text(section.title, fontWeight = FontWeight.Bold)
                }

                if (expanded) {
                    section.entries.forEach { entry ->
                        Text(
                            entry,
                            style = MaterialTheme.typography.bodySmall,
                            modifier = Modifier.padding(start = 20.dp, bottom = 1.dp),
                        )
                    }
                }

                HorizontalDivider(thickness = Density.HAIRLINE)
            }
        }
    }
}
