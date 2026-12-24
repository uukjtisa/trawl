package com.junkfood.seal.download

// Modified by the Trawl project on 2026-08-25 (GPL-3.0 section 5(a)).
// Changes: wake lock tag renamed to Trawl (surfaces in battery diagnostics).
// Modified 2026-12-22: the service, wake and Wi-Fi locks moved to DownloadKeepAlive; queue
// decisions are serialised; a removed or stale task can no longer crash the app; tasks cut off
// by a kill resume on the next start; link lookups are capped; retryAllFailed.

import android.app.PendingIntent
import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.util.Log
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.runtime.snapshots.SnapshotStateMap
import com.junkfood.seal.App
import com.junkfood.seal.R
import com.junkfood.seal.download.Task.DownloadState
import com.junkfood.seal.download.Task.DownloadState.Canceled
import com.junkfood.seal.download.Task.DownloadState.Completed
import com.junkfood.seal.download.Task.DownloadState.Error
import com.junkfood.seal.download.Task.DownloadState.FetchingInfo
import com.junkfood.seal.download.Task.DownloadState.Idle
import com.junkfood.seal.download.Task.DownloadState.Paused
import com.junkfood.seal.download.Task.DownloadState.ReadyWithInfo
import com.junkfood.seal.download.Task.DownloadState.Running
import com.junkfood.seal.download.Task.RestartableAction.Download
import com.junkfood.seal.download.Task.RestartableAction.FetchInfo
import com.junkfood.seal.download.Task.TypeInfo
import com.junkfood.seal.download.Task.PauseReason
import com.junkfood.seal.util.AudioTools
import com.junkfood.seal.util.DownloadUtil
import com.junkfood.seal.util.PostSaver
import com.junkfood.seal.util.FileUtil
import com.junkfood.seal.util.AUTO_RETRIES
import com.junkfood.seal.util.DirectResolvers
import com.junkfood.seal.util.PageWatch
import com.junkfood.seal.util.withReason
import com.junkfood.seal.util.LAST_EXIT_CRASHED
import com.junkfood.seal.util.MAX_CONCURRENT_DOWNLOADS
import com.junkfood.seal.util.NotificationUtil
import com.junkfood.seal.util.PreferenceUtil
import com.junkfood.seal.util.PreferenceUtil.getBoolean
import com.junkfood.seal.util.PreferenceUtil.getInt
import com.junkfood.seal.util.PreferenceUtil.updateBoolean
import com.junkfood.seal.util.VideoInfo
import com.yausername.youtubedl_android.YoutubeDL
import kotlin.collections.set
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import org.koin.core.component.KoinComponent
import com.junkfood.seal.util.TrawlLog
import com.junkfood.seal.database.ExtrasDb

private const val TAG = "DownloaderV2"

interface DownloaderV2 {
    fun getTaskStateMap(): SnapshotStateMap<Task, Task.State>

    fun cancel(task: Task): Boolean

    fun cancel(taskId: String): Boolean {
        return getTaskStateMap().keys.find { it.id == taskId }?.let { cancel(it) } ?: false
    }

    fun pause(task: Task): Boolean

    fun pause(taskId: String): Boolean {
        return getTaskStateMap().keys.find { it.id == taskId }?.let { pause(it) } ?: false
    }

    fun resume(task: Task): Boolean

    fun resume(taskId: String): Boolean {
        return getTaskStateMap().keys.find { it.id == taskId }?.let { resume(it) } ?: false
    }

    fun restart(task: Task)

    /** Restarts every failed task and says how many. The one owner behind every "Retry all". */
    fun retryAllFailed(): Int {
        val failed =
            getTaskStateMap().toMap().filterValues { it.downloadState is Error }.keys
        failed.forEach { restart(it) }
        return failed.size
    }

    /** Enqueue a [Task] with an empty [Task.State] */
    fun enqueue(task: Task)

    fun enqueue(task: Task, state: Task.State)

    fun enqueue(taskWithState: TaskFactory.TaskWithState) {
        val (task, state) = taskWithState
        enqueue(task, state)
    }

    fun remove(task: Task): Boolean

    /** Which automatic retry a waiting task is on, 0 for none. Observable from a composable. */
    fun retryAttempt(task: Task): Int = 0

    fun cleanup() {}
}

internal object FakeDownloaderV2 : DownloaderV2 {
    override fun getTaskStateMap(): SnapshotStateMap<Task, Task.State> {
        return mutableStateMapOf()
    }

    override fun cancel(task: Task): Boolean {
        return false
    }

    override fun pause(task: Task): Boolean {
        return false
    }

    override fun resume(task: Task): Boolean {
        return false
    }

    override fun restart(task: Task) {}

    override fun enqueue(task: Task) {}

    override fun enqueue(task: Task, state: Task.State) {}

    override fun remove(task: Task): Boolean {
        return true
    }
}

/**
 * TODO:
 *     - Notification
 *     - Custom commands
 *     - States for ViewModels
 */
@OptIn(FlowPreview::class)
class DownloaderV2Impl(private val appContext: Context) : DownloaderV2, KoinComponent {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val taskStateMap = mutableStateMapOf<Task, Task.State>()
    private val resumedProgressMap = java.util.concurrent.ConcurrentHashMap<String, Float>()
    // Tracks how many auto-retries have been attempted for each task (keyed by task ID).
    // Cleared on success and when the tries set by the user are used up.
    // Snapshot state, so a card can say which try it is on.
    private val retryCountMap = mutableStateMapOf<String, Int>()

    /** When a failed task may be tried again. Until then it waits without taking up a slot. */
    private val notBefore = java.util.concurrent.ConcurrentHashMap<String, Long>()
    private val waitingForNetwork = java.util.concurrent.ConcurrentHashMap<String, Task.RestartableAction>()
    private var networkPauseJob: Job? = null
    @Volatile private var networkDegradedAtMs: Long = 0L

    // One decision at a time. doYourWork() is reached from the state collector and from the
    // network callbacks' binder threads; two at once could both pick the same waiting task, and
    // the second start used to throw and take the app down.
    private val workLock = Any()

    /** Done once the tasks saved by the last run are in the map. */
    private val restored = CompletableDeferred<Unit>()

    companion object {
        // yt-dlp emits a progress line on essentially every stdout flush, which on a fast
        // connection can fire many times per second, with no throttling from this app or the
        // underlying youtubedl-android callback. Writing Compose state (which the Home screen's
        // active-download list observes) and posting a notification (a Binder IPC into
        // system_server) on every single tick can flood the main thread with recomposition/
        // layout/draw work and IPC churn. On some heavily-customized OEM ROMs this is enough to
        // starve touch-input dispatch, making the navigation drawer appear unclickable for as
        // long as a download keeps ticking (see: menu items unresponsive while downloading).
        // Capping both to a bounded cadence keeps the UI/notification smooth while freeing up
        // the main thread to service input in between updates.
        private const val PROGRESS_UI_UPDATE_THROTTLE_MS = 200L
        private const val PROGRESS_NOTIFICATION_THROTTLE_MS = 750L

        // Each link lookup is its own Python process on top of the downloads' own; ten shared
        // links used to mean ten at once, which is what the memory killer took the app for.
        private const val MAX_CONCURRENT_INFO_LOOKUPS = 2

        private const val WAITING_RECHECK_MS = 3_000L

    }
    private val snapshotFlow = snapshotFlow { taskStateMap.toMap() }

    private val networkCallback = object : ConnectivityManager.NetworkCallback() {
        override fun onAvailable(network: Network) {
            clearNetworkDegraded()
            waitingForNetwork.clear()
            resumeNetworkPausedTasks()
            doYourWork()
        }

        override fun onLost(network: Network) {
            markNetworkDegraded()
        }

        override fun onCapabilitiesChanged(
            network: Network,
            networkCapabilities: NetworkCapabilities,
        ) {
            val validated =
                networkCapabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) &&
                    networkCapabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
            if (validated) {
                clearNetworkDegraded()
                waitingForNetwork.clear()
                resumeNetworkPausedTasks()
                doYourWork()
            } else {
                markNetworkDegraded()
            }
        }
    }

    init {
        StepLog.onChange = { id, steps ->
            taskStateMap.keys.firstOrNull { it.id == id }?.let { it.state = it.state.copy(steps = steps) }
        }
        // Re-trigger doYourWork() when suitable network becomes available
        // (e.g. WiFi reconnects after the restriction blocked queued tasks).
        App.connectivityManager.registerDefaultNetworkCallback(networkCallback)

        scope.launch(Dispatchers.Default) {
            // Not before the saved tasks are back. Changes made this early, before the first
            // screen exists, were not announced to a watcher already running: the restored
            // download was on screen, said "Queue", and nothing here knew it was there.
            restored.await()
            // Only trigger doYourWork() when a state TYPE changes (not on every progress tick).
            // Progress updates change Running.progress/progressText every ~200ms — filtering those
            // out prevents hundreds of redundant doYourWork() calls per second.
            snapshotFlow
                .map { map -> map.mapValues { (_, state) -> state.downloadState::class } }
                .distinctUntilChanged()
                .onEach { doYourWork() }
                .map { it.values.toSet() }
                .distinctUntilChanged()
                .collect { states ->
                    if (hasUnfinishedWork(states)) DownloadKeepAlive.hold(DownloadKeepAlive.QUEUE)
                    else DownloadKeepAlive.release(DownloadKeepAlive.QUEUE)
                }
        }

        // A second look that does not depend on the watcher above hearing about anything: a task
        // that is waiting while there is room gets started, whatever was missed.
        scope.launch(Dispatchers.Default) {
            restored.await()
            while (true) {
                delay(WAITING_RECHECK_MS)
                val states = taskStateMap.toMap().values
                if (states.any { it.downloadState == Idle || it.downloadState == ReadyWithInfo }) {
                    doYourWork()
                }
            }
        }

        scope.launch(Dispatchers.IO) {
            // don't write before we read
            try {
                enqueueFromBackup()
            } finally {
                restored.complete(Unit)
            }

            // Only write backup when a structurally important state changes.
            // Strip volatile Running.progress/progressText before comparing so that the constant
            // stream of progress callbacks (~5/sec) does NOT trigger a full MMKV serialization.
            snapshotFlow
                .map { map ->
                    map
                        .filter { (_, state) -> state.downloadState !is Completed }
                        .mapValues { (_, state) ->
                            state.copy(
                                downloadState = when (val ds = state.downloadState) {
                                    is Running -> ds.copy(progress = -1f, progressText = "")
                                    else -> ds
                                }
                            )
                        }
                }
                .distinctUntilChanged()
                .collect { snapshot ->
                    snapshot.forEach { (_, state) -> Log.d(TAG, state.viewState.title) }
                    // Write back original map (with real progress) so paused-on-kill tasks
                    // restore with the last known progress value.
                    val original = taskStateMap
                        .toMap()
                        .filter { (_, state) -> state.downloadState !is Completed }
                    PreferenceUtil.encodeTaskListBackup(original)
                }
        }
    }

    /**
     * Waiting tasks count as work, not only running ones: between "info fetched" and "download
     * started" there used to be nothing running, and the service was stopped in that gap. A task
     * waiting only for its network does not count; the network callback starts it.
     */
    private fun hasUnfinishedWork(states: Set<kotlin.reflect.KClass<out DownloadState>>): Boolean =
        Running::class in states ||
            FetchingInfo::class in states ||
            ((ReadyWithInfo::class in states || Idle::class in states) &&
                PreferenceUtil.isNetworkAvailableForDownload())

    /**
     * A task that was working when the process died goes on where it was. Unless the app crashed:
     * then it waits for a tap, so a download that crashes Trawl cannot crash it again on every
     * start.
     */
    private fun enqueueFromBackup() {
        val crashed = LAST_EXIT_CRASHED.getBoolean()
        if (crashed) LAST_EXIT_CRASHED.updateBoolean(false)
        val taskList =
            PreferenceUtil.decodeTaskListBackup()
                .filter { it.value.downloadState !is Completed }
                .mapValues { (task, state) ->
                    val preState = state.downloadState
                    val downloadState =
                        when (preState) {
                            is FetchingInfo,
                            Idle -> if (crashed) Canceled(action = FetchInfo) else Idle
                            is Running ->
                                if (crashed) {
                                    Paused(action = Download, progress = preState.progress)
                                } else {
                                    if (preState.progress >= 0f) {
                                        resumedProgressMap[task.id] = preState.progress
                                    }
                                    if (state.videoInfo != null) ReadyWithInfo else Idle
                                }

                            ReadyWithInfo ->
                                if (crashed) Paused(action = Download, progress = null)
                                else if (state.videoInfo != null) ReadyWithInfo
                                else Idle
                            is Paused -> {
                                // Keep paused state on restart
                                preState
                            }
                            else -> {
                                preState
                            }
                        }
                    state.copy(downloadState = downloadState)
                }
        taskList.forEach(::enqueue)
    }

    private fun Map<Task, Task.State>.countRunning(): Int = count { (_, state) ->
        state.downloadState is Running || state.downloadState is FetchingInfo
    }

    override fun getTaskStateMap(): SnapshotStateMap<Task, Task.State> {
        return taskStateMap
    }

    override fun enqueue(task: Task) {
        enqueue(task, Task.State(Idle, null, Task.ViewState(url = task.url, title = task.url)))
    }

    override fun enqueue(task: Task, state: Task.State) {
        PageWatch.tookPlaceOf(task.url)?.let { failed ->
            taskStateMap.toMap().forEach { (old, was) ->
                if (old.url == failed && (was.downloadState is Error || was.downloadState is Canceled)) remove(old)
            }
        }
        taskStateMap += task to state
        announce()
    }

    /**
     * Noted the caller is responsible for stopping the [task] before removing it
     *
     * @return true if the task was removed
     */
    override fun remove(task: Task): Boolean =
        synchronized(taskStateMap) { taskStateMap.remove(task) != null }.also { announce() }

    override fun cancel(task: Task): Boolean = task.cancelImpl()

    override fun pause(task: Task): Boolean = task.pauseImpl()

    override fun resume(task: Task): Boolean = task.resumeImpl()

    override fun restart(task: Task) {
        task.restartImpl()
    }

    override fun cleanup() {
        runCatching {
            App.connectivityManager.unregisterNetworkCallback(networkCallback)
        }
    }

    // A task can leave the map while its download is still writing: Home clears finished ones and
    // the person can remove any of them. Reading a gone task used to throw from inside the
    // download's coroutine, which took the whole app down ("it crashes when im downloading too
    // many things at once"). A gone task now reads as cancelled, and writing to it does nothing.
    private var Task.state: Task.State
        get() =
            taskStateMap[this]
                ?: Task.State(
                    Canceled(action = Download),
                    null,
                    Task.ViewState(url = url, title = url),
                )
        set(value) {
            synchronized(taskStateMap) {
                if (taskStateMap.containsKey(this)) taskStateMap[this] = value
            }
            announce()
        }

    /**
     * Tells the watchers about a change now. Compose does this on its own only while a screen is
     * up, and the queue also runs without one.
     */
    private fun announce() = Snapshot.sendApplyNotifications()

    private var Task.downloadState: DownloadState
        get() = state.downloadState
        set(value) {
            state = state.copy(downloadState = value)
        }

    private var Task.info: VideoInfo?
        get() = state.videoInfo
        set(value) {
            state = state.copy(videoInfo = value)
        }

    private var Task.viewState: Task.ViewState
        get() = state.viewState
        set(value) {
            state = state.copy(viewState = value)
        }

    private val Task.notificationId: Int
        get() = id.hashCode()

    /** Starts waiting tasks while there is room, downloads before link lookups. */
    private fun doYourWork() {
        synchronized(workLock) {
            // Respect WiFi-only / mobile-only restriction set in Network settings.
            if (!PreferenceUtil.isNetworkAvailableForDownload()) return
            val maxConcurrency = MAX_CONCURRENT_DOWNLOADS.getInt()
            val limit = if (maxConcurrency <= 0) Int.MAX_VALUE else maxConcurrency
            while (true) {
                val tasks = taskStateMap.toMap()
                if (tasks.countRunning() >= limit) return
                val lookups = tasks.count { it.value.downloadState is FetchingInfo }
                val (task, state) =
                    tasks.entries
                        .filter { (task, state) ->
                            (state.downloadState == ReadyWithInfo ||
                                state.downloadState == Idle &&
                                    lookups < MAX_CONCURRENT_INFO_LOOKUPS) &&
                                (notBefore[task.id] ?: 0L) <= System.currentTimeMillis()
                        }
                        .minWithOrNull(
                            compareBy<Map.Entry<Task, Task.State>> { it.value.downloadState }
                                .thenBy { it.key }
                        ) ?: return
                notBefore.remove(task.id)
                if (state.downloadState == Idle) task.prepare() else task.download()
                // Nothing moved: stop rather than spin.
                if (taskStateMap[task]?.downloadState == state.downloadState) return
            }
        }
    }

    private fun Task.prepare() {
        if (downloadState != Idle) return
        when (type) {
            is TypeInfo.CustomCommand -> execute()
            is TypeInfo.Post,
            is TypeInfo.ExtractAudio -> runLocal()
            else -> fetchInfo()
        }
    }

    /**
     * Puts a failed task back in the queue when it has tries left, and says whether it did.
     *
     * The waits double, from 3 seconds to a minute. It waits as a queued task, so the next download
     * gets its turn meanwhile.
     */
    private fun Task.tryAgainLater(throwable: Throwable, action: Task.RestartableAction): Boolean {
        val allowed = AUTO_RETRIES.getInt()
        val attempt = (retryCountMap[id] ?: 0) + 1
        if (attempt > allowed || RetryPolicy.isFinal(throwable.message)) {
            retryCountMap.remove(id)
            notBefore.remove(id)
            return false
        }
        PageWatch.forget(url)
        val wait = RetryPolicy.waitMs(attempt)
        TrawlLog.i("Try $attempt of $allowed in ${wait / 1000}s: ${throwable.message?.take(200)}")
        notBefore[id] = System.currentTimeMillis() + wait
        retryCountMap[id] = attempt
        downloadState = startStateFor(action)
        return true
    }

    override fun retryAttempt(task: Task): Int = retryCountMap[task.id] ?: 0

    private fun scheduleNetworkPause() {
        networkPauseJob?.cancel()
        val startAt = networkDegradedAtMs
        if (startAt == 0L) return
        val pauseDelayMs = PreferenceUtil.getNetworkPauseDelayMs()
        networkPauseJob =
            scope.launch {
                val elapsed = System.currentTimeMillis() - startAt
                val remaining = (pauseDelayMs - elapsed).coerceAtLeast(0L)
                delay(remaining)
                if (!PreferenceUtil.isNetworkAvailableForDownload() && networkDegradedAtMs == startAt) {
                    pauseRunningTasksForNetwork()
                }
            }
    }

    private fun markNetworkDegraded() {
        if (networkDegradedAtMs == 0L) {
            networkDegradedAtMs = System.currentTimeMillis()
        }
        scheduleNetworkPause()
    }

    private fun ensureNetworkDegradedStart() {
        if (networkDegradedAtMs == 0L) {
            networkDegradedAtMs = System.currentTimeMillis()
            scheduleNetworkPause()
        }
    }

    private fun clearNetworkDegraded() {
        networkDegradedAtMs = 0L
        networkPauseJob?.cancel()
    }

    private fun isWithinNetworkGracePeriod(): Boolean {
        val startAt = networkDegradedAtMs
        if (startAt == 0L) return false
        return System.currentTimeMillis() - startAt < PreferenceUtil.getNetworkPauseDelayMs()
    }

    private fun pauseRunningTasksForNetwork() {
        taskStateMap.entries.forEach { (task, state) ->
            val downloadState = state.downloadState
            if (downloadState is DownloadState.Cancelable) {
                task.pauseForReason(downloadState, PauseReason.Network)
            } else {
                if (downloadState is ReadyWithInfo || downloadState is Idle) {
                    val action =
                        when (downloadState) {
                            is ReadyWithInfo -> Download
                            is Idle -> FetchInfo
                            else -> null
                        }
                    if (action != null) {
                        task.downloadState =
                            Paused(action = action, progress = null, reason = PauseReason.Network)
                    }
                }
            }
        }
    }

    private fun resumeNetworkPausedTasks() {
        if (!PreferenceUtil.isNetworkAvailableForDownload()) return
        taskStateMap.entries.forEach { (task, state) ->
            val downloadState = state.downloadState
            if (downloadState is DownloadState.Paused && downloadState.reason == PauseReason.Network) {
                waitingForNetwork.remove(task.id)
                task.downloadState =
                    when (downloadState.action) {
                        Download -> ReadyWithInfo
                        FetchInfo -> Idle
                    }
            }
        }
    }

    /**
     * A post with several items cannot be downloaded without knowing which. The sheet used to find
     * that out before it queued anything, so every X link waited behind a spinner for the sake of
     * the few that need the question. Now it is queued first, and only those few stop here.
     */
    private fun Task.stoppedToAsk(): Boolean {
        if (type != TypeInfo.URL || preferences.formatIdString.isNotBlank()) return false
        if (DirectResolvers.of(url)?.post == null) return false
        val post = DownloadUtil.resolvePost(url) ?: return false
        val choice =
            PostChoice.of(post.items, post.music != null, preferences.extractAudio, fast)
        if (choice == PostChoice.DOWNLOAD) return false
        // Paused or cancelled meanwhile: that state is the answer, not this one.
        if (downloadState !is FetchingInfo) return true
        val reason =
            if (choice == PostChoice.NOTHING_TO_PLAY) appContext.getString(R.string.post_only_pictures)
            else
                appContext.resources.getQuantityString(
                    R.plurals.post_has_items, post.items.size, post.items.size,
                )
        viewState =
            Task.ViewState(
                url = url,
                title = post.title,
                uploader = post.uploader,
                thumbnailUrl = post.thumbnail ?: post.items.first().thumbnail,
            )
        downloadState =
            Error(
                action = FetchInfo,
                message = withReason(reason),
                // The picker saves files. It has nothing to offer somebody who wants the sound.
                pick = !preferences.extractAudio,
            )
        NotificationUtil.notifyError(
            title = viewState.title,
            notificationId = notificationId,
            report = reason,
        )
        return true
    }

    private fun Task.fetchInfo() {
        if (downloadState != Idle) return
        val task = this
        val taskInfo = task.type
        val playlistIndex = if (taskInfo is TypeInfo.Playlist) taskInfo.index else null
        // LAZY, so the state says "fetching" before the lookup can finish: a lookup that failed at
        // once used to have its Error overwritten with FetchingInfo, a card that never moves.
        scope
            .launch(Dispatchers.Default, start = CoroutineStart.LAZY) {
                if (stoppedToAsk()) return@launch
                StepLog.begin(id)
                StepLog.during(id) {
                        DownloadUtil.fetchVideoInfoFromUrl(
                            url = url,
                            playlistIndex = playlistIndex,
                            preferences = preferences,
                            taskKey = id,
                            needsFormats = false,
                        )
                    }
                    .onSuccess {
                        // Cancelled while a page was being watched, which nothing can interrupt.
                        if (task.downloadState !is FetchingInfo) return@onSuccess
                        retryCountMap.remove(id)
                        info = it
                        downloadState = ReadyWithInfo
                        viewState = Task.ViewState.fromVideoInfo(it)
                    }
                    .onFailure { throwable ->
                        if (throwable is YoutubeDL.CanceledException) {
                            return@onFailure
                        }
                        val networkUnavailable = !PreferenceUtil.isNetworkAvailableForDownload()
                        if (networkUnavailable) {
                            ensureNetworkDegradedStart()
                            if (isWithinNetworkGracePeriod()) {
                                waitingForNetwork[id] = FetchInfo
                                delay(2_000L)
                                // Waiting again either way. Left as "fetching" when the network
                                // had come back in the meantime, it never moved again.
                                if (task.downloadState is FetchingInfo) task.downloadState = Idle
                                return@onFailure
                            }
                            when (val preState = downloadState) {
                                is FetchingInfo -> {
                                    downloadState =
                                        Paused(action = FetchInfo, progress = null, reason = PauseReason.Network)
                                    NotificationUtil.updateNotification(
                                        notificationId = notificationId,
                                        title = viewState.title,
                                        text = appContext.getString(R.string.status_paused),
                                    )
                                }
                                else -> {}
                            }
                            return@onFailure
                        }
                        // Paused or cancelled meanwhile: that state is the answer, not this one.
                        if (task.downloadState !is FetchingInfo) return@onFailure
                        val videos = PageWatch.choicesOf(url)
                        if (videos.size > 1) {
                            val reason =
                                appContext.resources.getQuantityString(
                                    R.plurals.page_has_videos, videos.size, videos.size,
                                )
                            retryCountMap.remove(id)
                            task.viewState = task.viewState.copy(title = videos.first().title.ifBlank { url })
                            task.downloadState =
                                Error(action = FetchInfo, message = withReason(reason), pick = true)
                            NotificationUtil.notifyError(
                                title = viewState.title,
                                notificationId = notificationId,
                                report = reason,
                            )
                            return@onFailure
                        }
                        // A moment's trouble while the app was away used to become a failed card
                        // that worked on the first tap of Retry.
                        if (task.tryAgainLater(throwable, FetchInfo)) return@onFailure
                        val report = "${throwable.message}\n\n${DownloadKeepAlive.describe()}"
                        TrawlLog.e("Lookup failed for good: ${report.takeLast(600)}")
                        task.downloadState = Error(throwable = Exception(report, throwable), action = FetchInfo)
                        NotificationUtil.notifyError(
                            title = viewState.title,
                            textId = R.string.fetch_info_error_msg,
                            notificationId = notificationId,
                            report = report,
                        )
                    }
            }
            .also { job ->
                downloadState = FetchingInfo(job = job, taskId = id)
                job.start()
            }
    }

    private fun Task.download() {
        if (downloadState != ReadyWithInfo) return
        if (type is TypeInfo.CustomCommand) {
            execute()
            return
        }
        if (info == null) {
            // Restored without its details: look the link up again instead of failing.
            downloadState = Idle
            return
        }
        scope
            .launch(Dispatchers.Default, start = CoroutineStart.LAZY) {
                // Per-download throttling state for the progress callback below. These are
                // local to this download attempt (a fresh closure is created each time
                // Task.download() runs, e.g. on resume/retry), so no cross-task interference.
                var lastUiUpdateAtMs = 0L
                var lastNotifiedAtMs = 0L
                var lastNotifiedProgress = -1
                StepLog.begin(id, DownloadSteps.again(state.steps))
                DownloadUtil.downloadVideo(
                        videoInfo = info,
                        taskId = id,
                        downloadPreferences = preferences,
                        progressCallback = { progressPercentage, _, text ->
                            val progress = progressPercentage / 100f
                            val progressInt = progressPercentage.toInt()
                            // Strip yt-dlp's "[download] " prefix so progressText stored
                            // in the Running state is clean for any UI that displays it.
                            val cleanText = text
                                .removePrefix("[download] ")
                                .removePrefix("[download]")
                                .trim()
                            val now = System.currentTimeMillis()
                            when (val preState = downloadState) {
                                is Running -> {
                                    // Throttle Compose state writes so the Home screen's
                                    // active-download list (which lives behind the nav
                                    // drawer) doesn't recompose/re-layout on every single
                                    // yt-dlp progress line — see PROGRESS_UI_UPDATE_THROTTLE_MS
                                    // comment above for why this matters. The final jump to
                                    // 100%/Completed is handled separately in onSuccess below,
                                    // so a throttled last tick here is harmless.
                                    if (now - lastUiUpdateAtMs >= PROGRESS_UI_UPDATE_THROTTLE_MS) {
                                        lastUiUpdateAtMs = now
                                        downloadState =
                                            preState.copy(progress = progress, progressText = cleanText)
                                    }
                                    // Throttle notification updates independently (and more
                                    // conservatively, since each is a Binder IPC into
                                    // system_server) and skip redundant calls when the
                                    // integer percentage hasn't actually changed.
                                    if (progressInt != lastNotifiedProgress &&
                                        now - lastNotifiedAtMs >= PROGRESS_NOTIFICATION_THROTTLE_MS
                                    ) {
                                        lastNotifiedAtMs = now
                                        lastNotifiedProgress = progressInt
                                        NotificationUtil.notifyProgress(
                                            notificationId = notificationId,
                                            progress = progressInt,
                                            text = cleanText,
                                            title = viewState.title,
                                            taskId = id,
                                        )
                                    }
                                }
                                else -> {}
                            }
                        },
                    )
                    .onSuccess { pathList ->
                        retryCountMap.remove(id)  // clear retry counter on success
                        StepLog.ended(task = id)
                        pathList.forEach { ExtrasDb.keepSteps(it, state.steps) }
                        downloadState = Completed(pathList.firstOrNull())

                        val text =
                            appContext.getString(
                                if (pathList.isEmpty()) R.string.status_completed
                                else R.string.download_finish_notification
                            )
                        FileUtil.createIntentForOpeningFile(pathList.firstOrNull()).run {
                            NotificationUtil.finishNotification(
                                notificationId,
                                title = viewState.title,
                                text = text,
                                intent =
                                    if (this != null)
                                        // Its own request code: two intents that differ only in
                                        // extras count as one, and every finished download would
                                        // open the first one's file.
                                        PendingIntent.getActivity(
                                            appContext,
                                            notificationId,
                                            this,
                                            PendingIntent.FLAG_IMMUTABLE or
                                                PendingIntent.FLAG_UPDATE_CURRENT,
                                        )
                                    else null,
                            )
                        }
                        // Write docs text file if enabled
                        if (preferences.downloadDocs) {
                            info?.let { DownloadUtil.writeDocsTextFile(it) }
                        }
                    }
                    .onFailure { throwable ->
                        if (throwable is YoutubeDL.CanceledException) {
                            return@onFailure
                        }
                        // The throwable otherwise lives only on the task, so a failed download is
                        // a red card on screen and nothing in logcat. Class included: an NPE and
                        // a yt-dlp "format not available" look identical on screen and are
                        // completely different bugs.
                        StepLog.failed(throwable.message.orEmpty(), id)
                        TrawlLog.e(
                            "Download failed [" +
                                throwable.javaClass.simpleName +
                                "]: " +
                                throwable.message.orEmpty().take(700),
                            throwable,
                        )
                        val networkUnavailable = !PreferenceUtil.isNetworkAvailableForDownload()
                        if (networkUnavailable) {
                            ensureNetworkDegradedStart()
                            retryCountMap.remove(id)
                            if (isWithinNetworkGracePeriod()) {
                                waitingForNetwork[id] = Download
                                when (val preState = downloadState) {
                                    is Running -> {
                                        downloadState =
                                            preState.copy(progressText = "Waiting for network...")
                                    }
                                    else -> {}
                                }
                                delay(2_000L)
                                // Waiting again either way. Left as "running" when the network had
                                // come back in the meantime, it never moved again.
                                if (downloadState is Running) downloadState = ReadyWithInfo
                                return@onFailure
                            }
                            when (val preState = downloadState) {
                                is Running -> {
                                    downloadState =
                                        Paused(
                                            action = Download,
                                            progress = preState.progress,
                                            reason = PauseReason.Network,
                                        )
                                    NotificationUtil.updateNotification(
                                        notificationId = notificationId,
                                        title = viewState.title,
                                        text = appContext.getString(R.string.status_paused),
                                    )
                                }
                                else -> {}
                            }
                        } else if (downloadState !is Running || tryAgainLater(throwable, Download)) {
                            // Paused, cancelled, or waiting for its next try.
                            return@onFailure
                        } else {
                            downloadState = Error(throwable = throwable, action = Download)
                            NotificationUtil.notifyError(
                                title = viewState.title,
                                textId = R.string.download_error_msg,
                                notificationId = notificationId,
                                report = throwable.message ?: "Unknown error",
                            )
                        }
                    }
            }
            .also { job -> 
                // Restore progress if this download was resumed from a paused state
                val initialProgress = resumedProgressMap.remove(id) ?: -1f
                downloadState = Running(job = job, taskId = id, progress = initialProgress)
                job.start()
            }
    }

    private fun Task.pauseImpl(): Boolean {
        return when (val preState = downloadState) {
            is DownloadState.Cancelable -> {
                pauseForReason(preState, PauseReason.User)
            }
            else -> {
                false
            }
        }
    }

    private fun Task.pauseForReason(
        preState: DownloadState.Cancelable,
        reason: PauseReason,
    ): Boolean {
        val res = YoutubeDL.destroyProcessById(preState.taskId)
        preState.job.cancel()
        val progress = if (preState is Running) preState.progress else null
        NotificationUtil.updateNotification(
            notificationId = notificationId,
            title = viewState.title,
            text = appContext.getString(R.string.status_paused),
        )
        downloadState =
            DownloadState.Paused(action = preState.action, progress = progress, reason = reason)
        return true
    }

    private fun Task.resumeImpl(): Boolean {
        when (val preState = downloadState) {
            is DownloadState.Paused -> {
                // Store the paused progress so it can be restored when download resumes
                preState.progress?.let { progress ->
                    resumedProgressMap[id] = progress
                }
                downloadState = startStateFor(preState.action)
                return true
            }
            else -> {
                return false
            }
        }
    }

    private fun Task.cancelImpl(): Boolean {
        when (val preState = downloadState) {
            is DownloadState.Cancelable -> {
                val res = YoutubeDL.destroyProcessById(preState.taskId)
                preState.job.cancel()
                val progress = if (preState is Running) preState.progress else null
                NotificationUtil.cancelNotification(notificationId)
                downloadState =
                    DownloadState.Canceled(action = preState.action, progress = progress)
                return true
            }
            Idle -> {
                downloadState = DownloadState.Canceled(action = FetchInfo)
            }
            ReadyWithInfo -> {
                downloadState = DownloadState.Canceled(action = Download)
            }
            is DownloadState.Paused -> {
                NotificationUtil.cancelNotification(notificationId)
                downloadState = DownloadState.Canceled(action = preState.action, progress = preState.progress)
                return true
            }

            else -> {
                return false
            }
        }
        return true
    }

    /** Anything not restartable (already running, finished, removed) is left as it is. */
    private fun Task.restartImpl() {
        val preState = downloadState
        if (preState !is DownloadState.Restartable) return
        PageWatch.lookAgain(url)
        retryCountMap.remove(id)
        notBefore.remove(id)
        downloadState = startStateFor(preState.action)
    }

    /** Only a link has details to go on with. Everything else always starts from the top. */
    private fun Task.startStateFor(action: Task.RestartableAction): DownloadState =
        if (action == Download && (type is TypeInfo.URL || type is TypeInfo.Playlist)) ReadyWithInfo
        else Idle

    /** The jobs that need no yt-dlp: the items of a post, and the sound of a saved video. */
    private fun Task.runLocal() {
        val task = this
        val work = type
        viewState =
            when (work) {
                is TypeInfo.Post ->
                    viewState.copy(title = work.title, uploader = work.uploader, thumbnailUrl = work.thumbnail)
                is TypeInfo.ExtractAudio ->
                    viewState.copy(title = work.title, uploader = work.uploader, thumbnailUrl = work.thumbnail)
                else -> return
            }
        scope
            .launch(Dispatchers.IO, start = CoroutineStart.LAZY) {
                var lastUpdate = 0L
                val result =
                    if (work is TypeInfo.Post) {
                        PostSaver.save(
                            url = url,
                            post = work,
                            privateDirectory = preferences.privateDirectory,
                            privateMode = preferences.privateMode,
                            keepGoing = { isActive },
                        ) { progress, text ->
                            val now = System.currentTimeMillis()
                            val state = downloadState
                            if (state is Running && now - lastUpdate >= PROGRESS_UI_UPDATE_THROTTLE_MS) {
                                lastUpdate = now
                                downloadState = state.copy(progress = progress, progressText = text)
                            }
                        }
                    } else AudioTools.extract(url, work as TypeInfo.ExtractAudio, preferences.privateMode)
                // Paused or cancelled meanwhile: that state is the answer, not this one.
                if (!isActive) return@launch
                result
                    .onSuccess { paths ->
                        retryCountMap.remove(id)
                        downloadState = Completed(paths.firstOrNull())
                        NotificationUtil.finishNotification(
                            notificationId,
                            title = viewState.title,
                            text = appContext.getString(R.string.download_finish_notification),
                            intent =
                                FileUtil.createIntentForOpeningFile(paths.firstOrNull())?.let {
                                    PendingIntent.getActivity(
                                        appContext,
                                        notificationId,
                                        it,
                                        PendingIntent.FLAG_IMMUTABLE or
                                            PendingIntent.FLAG_UPDATE_CURRENT,
                                    )
                                },
                        )
                    }
                    .onFailure { e ->
                        TrawlLog.e("${work::class.simpleName} failed: ${e.message}", e)
                        if (work is TypeInfo.Post && tryAgainLater(e, Download)) return@onFailure
                        downloadState = Error(throwable = e, action = Download)
                        NotificationUtil.notifyError(
                            title = viewState.title,
                            textId = R.string.download_error_msg,
                            notificationId = notificationId,
                            report = e.message ?: "Unknown error",
                        )
                    }
            }
            .also { job ->
                downloadState = Running(job = job, taskId = task.id)
                job.start()
            }
    }

    /**
     * Execute a custom command task
     *
     * @see Task.TypeInfo.CustomCommand
     */
    private fun Task.execute() {
        if (downloadState != Idle && downloadState != ReadyWithInfo) return
        val template = (type as? TypeInfo.CustomCommand)?.template ?: return
        scope
            .launch(start = CoroutineStart.LAZY) {
                // Same unthrottled-callback hazard as Task.download() (see
                // PROGRESS_UI_UPDATE_THROTTLE_MS/PROGRESS_NOTIFICATION_THROTTLE_MS comment
                // above): custom-command execution's yt-dlp process emits progress lines just
                // as frequently, so this closure needs its own local throttling state too —
                // otherwise the drawer-unresponsive-during-download bug reappears whenever a
                // Custom Command template task is running instead of a normal download.
                var lastUiUpdateAtMs = 0L
                var lastNotifiedAtMs = 0L
                var lastNotifiedProgress = -1
                DownloadUtil.executeCustomCommandTask(url, id, template, preferences) {
                        progressPercentage,
                        _,
                        text ->
                        val progress = progressPercentage / 100f
                        val progressInt = progressPercentage.toInt()
                        val now = System.currentTimeMillis()
                        when (val preState = downloadState) {
                            is Running -> {
                                if (now - lastUiUpdateAtMs >= PROGRESS_UI_UPDATE_THROTTLE_MS) {
                                    lastUiUpdateAtMs = now
                                    downloadState =
                                        preState.copy(progress = progress, progressText = text)
                                }
                                if (progressInt != lastNotifiedProgress &&
                                    now - lastNotifiedAtMs >= PROGRESS_NOTIFICATION_THROTTLE_MS
                                ) {
                                    lastNotifiedAtMs = now
                                    lastNotifiedProgress = progressInt
                                    NotificationUtil.makeNotificationForCustomCommand(
                                        notificationId = notificationId,
                                        taskId = id,
                                        progress = progressInt,
                                        templateName = template.name,
                                        taskUrl = url,
                                        text = text,
                                    )
                                }
                            }
                            else -> {}
                        }
                    }
                    .onFailure { throwable ->
                        if (throwable is YoutubeDL.CanceledException) {
                            return@onFailure
                        }
                        downloadState = Error(throwable = throwable, action = Download)
                        NotificationUtil.notifyError(
                            title = viewState.title,
                            textId = R.string.download_error_msg,
                            notificationId = notificationId,
                            report = throwable.message ?: "Unknown error",
                        )
                    }
                    .onSuccess {
                        downloadState = Completed(null)

                        val text = appContext.getString(R.string.status_completed)

                        NotificationUtil.finishNotification(
                            notificationId = notificationId,
                            title = viewState.title,
                            text = text,
                            intent = null,
                        )
                    }
            }
            .also { job ->
                downloadState = Running(job = job, taskId = id)
                job.start()
            }
    }
}
