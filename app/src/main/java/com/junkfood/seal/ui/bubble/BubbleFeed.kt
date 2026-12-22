package com.junkfood.seal.ui.bubble

// NEW FILE (Trawl project, 2026-12-22). Not inherited from upstream.

import androidx.compose.runtime.snapshotFlow
import com.junkfood.seal.download.DownloaderV2
import com.junkfood.seal.download.Task
import com.junkfood.seal.util.shortReason
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.launch

/**
 * Tells the floating window what the download queue is doing, for as long as the process lives.
 *
 * The home screen used to do this, and Android stops a screen's work the moment it is left. The
 * window then kept the last thing it had heard: a row at 100% that never became "Completed" until
 * Trawl was opened again, which is exactly when nobody is looking at the window.
 */
internal object BubbleFeed {
    private const val EVERY_MS = 250L
    private const val AGE_CHECK_MS = 30_000L

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    /** Called once, when the queue is created. */
    fun follow(downloader: DownloaderV2) {
        val tasks = downloader.getTaskStateMap()
        scope.launch {
            snapshotFlow { tasks.toMap() }
                .conflate()
                .collect { map ->
                    BubbleTasks.publish(map.map { (task, state) -> row(task, state) })
                    delay(EVERY_MS)
                }
        }
        scope.launch {
            while (true) {
                delay(AGE_CHECK_MS)
                BubbleTasks.ageOut()
            }
        }
    }

    internal fun row(task: Task, state: Task.State): BubbleTask {
        val ds = state.downloadState
        return BubbleTask(
            id = task.id,
            url = task.url,
            // The link stands in until the page has been read and there is a title.
            title = state.viewState.title.ifBlank { task.url },
            progress =
                when (ds) {
                    is Task.DownloadState.Running -> ds.progress
                    is Task.DownloadState.Paused -> ds.progress ?: 0f
                    is Task.DownloadState.Completed -> 1f
                    else -> 0f
                },
            state =
                when (ds) {
                    is Task.DownloadState.Running -> BubbleTaskState.RUNNING
                    // Canceled offers the same verb as paused on the app's own card.
                    is Task.DownloadState.Paused,
                    is Task.DownloadState.Canceled -> BubbleTaskState.PAUSED
                    is Task.DownloadState.Error -> BubbleTaskState.ERROR
                    is Task.DownloadState.Completed -> BubbleTaskState.DONE
                    else -> BubbleTaskState.QUEUED
                },
            detail = (ds as? Task.DownloadState.Running)?.progressText?.let(::detail).orEmpty(),
            // Only a finished file can be opened; the row uses this to decide if it is tappable.
            filePath = (ds as? Task.DownloadState.Completed)?.filePath,
            reason =
                (ds as? Task.DownloadState.Error)
                    ?.let { shortReason(it.message) }
                    ?.replaceFirstChar { it.uppercase() }
                    .orEmpty(),
            pick = (ds as? Task.DownloadState.Error)?.pick == true,
        )
    }

    /**
     * The part of yt-dlp's "45.3% of 10.00MiB at 2.50MiB/s ETA 00:03" worth a second line: the
     * speed, else the size, else nothing. The percentage is already the bar.
     */
    private fun detail(progressText: String): String =
        Regex("""at\s+([\d.]+\s*\S+/s)""").find(progressText)?.groupValues?.get(1)
            ?: Regex("""of\s+([\d.]+\s*\S+)""").find(progressText)?.groupValues?.get(1)
            ?: ""
}
