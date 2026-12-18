package kst4contest.view.compose

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kst4contest.service.update.model.DownloadProgress
import kst4contest.service.update.model.PackageType
import kst4contest.service.update.model.UpdateCheckResult
import kst4contest.service.update.model.UpdateCheckState
import kst4contest.service.update.model.UpdateDownloadResult
import kst4contest.service.update.model.UpdateError
import java.nio.file.Path

/**
 * One branch of the update window's change log or bug list: a heading and the lines beneath it.
 *
 * The feed carries both as arrays whose first element is the heading and whose remaining
 * elements are the lines, so one type serves both.
 */
data class UpdateSection(val title: String, val entries: List<String>)

/** Where the download of the offered package stands. */
enum class DownloadUiState { IDLE, DOWNLOADING, CANCELLED, FAILED, READY }

/** What the window explains after "exit and update" kept the application running. */
enum class UpdateLaunchNotice {
    /** Windows: run the installer from the opened folder by hand. */
    MSI_MANUAL,

    /** AppImage in a read-only folder: the new file stays in the updates folder. */
    APPIMAGE_MANUAL,
}

/**
 * What the update window shows.
 *
 * Compose state, written only on the event thread: the application hands every core result
 * over through `UiDispatcher`. It compares no versions itself -- that is the check service's
 * job -- and only follows the check result and the download it is told about.
 */
class UpdateWindowState {

    /** The latest check result, or null before the first one. */
    var check: UpdateCheckResult? by mutableStateOf(null)
        private set

    /**
     * The last result that says what is on offer ([UpdateCheckState.UPDATE_AVAILABLE] or
     * [UpdateCheckState.HINT_ONLY]); null before one and after [UpdateCheckState.UP_TO_DATE].
     * A running ([UpdateCheckState.CHECKING]) or failed check leaves it as it is, so neither
     * hides the offered package nor a ready download. Download and launch act on this.
     */
    var offer: UpdateCheckResult? by mutableStateOf(null)
        private set

    var download: DownloadUiState by mutableStateOf(DownloadUiState.IDLE)
        private set

    var progress: DownloadProgress? by mutableStateOf(null)
        private set

    /** The last download or launch problem; a check problem stays inside [check]. */
    var error: UpdateError? by mutableStateOf(null)
        private set

    /** True while a chat connection is being made, held or re-established. */
    var connectionBusy: Boolean by mutableStateOf(false)

    /** "Hide for this session": the status bar indicator stays away until the next start. */
    var dismissedForSession: Boolean by mutableStateOf(false)

    /** True while the launch is being prepared off the event thread. */
    var preparing: Boolean by mutableStateOf(false)
        private set

    var launchNotice: UpdateLaunchNotice? by mutableStateOf(null)
        private set

    /** The folder the launch pointed the operator at, as text, or null. */
    var launchFolder: String? by mutableStateOf(null)
        private set

    /** The name of the new file when it stays in the updates folder. */
    var launchFileName: String? by mutableStateOf(null)
        private set

    /** The verified package, set once [download] is [DownloadUiState.READY]. */
    var downloadedFile: Path? by mutableStateOf(null)
        private set

    var downloadedSha256: String? by mutableStateOf(null)
        private set

    /** The file name and version the current download belongs to, to notice a different offer. */
    private var downloadFileName: String? = null
    private var downloadVersion: String? = null

    /** Download and update are locked while the chat connection is busy (contest rule). */
    val actionsEnabled: Boolean
        get() = !connectionBusy

    /**
     * Takes a new check result, replacing the old one.
     *
     * A running manual check ([UpdateCheckState.CHECKING]) and a failed one
     * ([UpdateCheckState.FAILED], which is no new offer) keep the download as it is. Any other
     * result that offers a different package, or none, drops a download that is not running:
     * a ready file of an older offer must not be installed for the newer one. A running
     * download is judged when it finishes, in [downloadFinished].
     */
    fun applyCheck(result: UpdateCheckResult) {
        check = result
        if (!isOffer(result)) {
            return
        }
        offer = if (result.state() == UpdateCheckState.UP_TO_DATE) null else result
        if (download == DownloadUiState.DOWNLOADING) {
            return
        }
        if (offeredFileName() != downloadFileName || offeredVersion() != downloadVersion) {
            resetDownload()
        }
    }

    /**
     * Follows the chat connection. A connection attempt locks download and update (contest
     * rule, spec 4a) and cancels a download that is still running; the service then reports
     * [UpdateError.CANCELLED], which [downloadFinished] shows.
     *
     * @param cancelDownload asks the download service to cancel; must not block, because
     *                       this runs on the event thread
     */
    fun connectionChanged(busy: Boolean, cancelDownload: Runnable) {
        connectionBusy = busy
        if (busy && download == DownloadUiState.DOWNLOADING) {
            cancelDownload.run()
        }
    }

    fun downloadStarted() {
        download = DownloadUiState.DOWNLOADING
        downloadFileName = offeredFileName()
        downloadVersion = offeredVersion()
        progress = null
        error = null
        launchNotice = null
        launchFolder = null
        launchFileName = null
        downloadedFile = null
        downloadedSha256 = null
    }

    fun downloadProgress(value: DownloadProgress) {
        if (download == DownloadUiState.DOWNLOADING) {
            progress = value
        }
    }

    /**
     * Takes the outcome of the download. It is matched against the last valid [offer], by
     * version and file name, not against the current check status: when the offer changed
     * while it ran, the result belongs to a package nobody offers any more and is dropped;
     * the clean-up after that check removes the file.
     */
    fun downloadFinished(result: UpdateDownloadResult) {
        val finishedName = result.file().map { it.fileName?.toString() }.orElse(null) ?: downloadFileName
        if (finishedName != offeredFileName() || downloadVersion != offeredVersion()) {
            resetDownload()
            return
        }
        val problem = result.error().orElse(null)
        when {
            problem == UpdateError.CANCELLED -> download = DownloadUiState.CANCELLED
            problem != null || result.file().isEmpty || result.sha256().isEmpty -> {
                download = DownloadUiState.FAILED
                error = problem ?: UpdateError.IO
            }
            else -> {
                download = DownloadUiState.READY
                downloadedFile = result.file().get()
                downloadedSha256 = result.sha256().get()
            }
        }
    }

    fun launchPreparing() {
        preparing = true
        error = null
        launchNotice = null
        launchFolder = null
        launchFileName = null
    }

    /**
     * The application keeps running after "exit and update": the preparation failed, or the
     * installation type only offers the manual path.
     *
     * @param problem why, or null when the manual path is the plan itself
     * @param folder the folder that was opened for the operator, or null
     * @param newFileName the new file's name when it stays in that folder
     */
    fun launchKeptRunning(problem: UpdateError?, folder: Path?, newFileName: String?) {
        preparing = false
        error = problem
        launchFolder = folder?.toString()
        launchFileName = newFileName
        launchNotice = if (folder == null) {
            null
        } else if ((offer ?: check)?.installedType() == PackageType.LINUX_APPIMAGE) {
            // Only the manual plan keeps the new file in the folder; a failed swap does not.
            if (problem == null && newFileName != null) UpdateLaunchNotice.APPIMAGE_MANUAL else null
        } else {
            UpdateLaunchNotice.MSI_MANUAL
        }
    }

    /** Whether a result says what is on offer, or that nothing is: not a running check, not a failed one. */
    private fun isOffer(result: UpdateCheckResult): Boolean =
        result.state() != UpdateCheckState.CHECKING && result.state() != UpdateCheckState.FAILED

    private fun offeredFileName(): String? = offer?.selectedPackage()?.map { it.fileName() }?.orElse(null)

    private fun offeredVersion(): String? = offer?.latestVersion()

    /** The change log of the offered release, one section per version. */
    val changeLog: List<UpdateSection>
        get() = sectionsOf((offer ?: check)?.information()?.changeLog)

    val knownBugs: List<UpdateSection>
        get() = sectionsOf((offer ?: check)?.information()?.bugList)

    private fun resetDownload() {
        download = DownloadUiState.IDLE
        downloadFileName = null
        downloadVersion = null
        launchNotice = null
        launchFolder = null
        launchFileName = null
        progress = null
        error = null
        downloadedFile = null
        downloadedSha256 = null
    }

    /**
     * A row with nothing but a heading yields a section without lines rather than being
     * dropped: the heading is the version, and a version without a listed change is still
     * worth showing as released.
     */
    private fun sectionsOf(rows: List<Array<String>>?): List<UpdateSection> =
        rows.orEmpty()
            .filter { it.isNotEmpty() }
            .map { row -> UpdateSection(row.first(), row.drop(1)) }

    companion object {
        /**
         * The window prints "KST4Contest", not `APPLICATION_NAME`. That constant is
         * "praktiKST" and names the application directory, not the product.
         */
        const val DISPLAY_NAME = "KST4Contest"
    }
}
