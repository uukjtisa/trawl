package com.junkfood.seal.ui.page.links

// NEW FILE (Trawl project, 2026-12-22). Not inherited from upstream.

import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.remember
import com.junkfood.seal.download.DownloaderV2
import com.junkfood.seal.download.Task

/** A link of the history that the queue is working on again. */
internal data class LiveDownload(
    val task: Task,
    val phase: Phase,
    val percent: Int? = null,
    /** Which automatic retry it is waiting for, 0 when it is waiting for its turn. */
    val attempt: Int = 0,
    /** It stopped at a post with several items. Trying again would only ask again. */
    val pick: Boolean = false,
) {
    enum class Phase {
        QUEUED,
        DOWNLOADING,
        PAUSED,
        FAILED,
    }

    /** On its way without help: asking for it a second time would only make a second copy. */
    val underway: Boolean
        get() = phase == Phase.QUEUED || phase == Phase.DOWNLOADING

    fun again(downloader: DownloaderV2) {
        if (phase == Phase.PAUSED) downloader.resume(task) else downloader.restart(task)
    }

    companion object {
        /** The newest task for this link that has not finished, or null. */
        fun of(url: String, tasks: Map<Task, Task.State>): LiveDownload? {
            val (task, state) =
                tasks.entries
                    // Taking the sound out of a saved file is not a new download of the link.
                    .filter { it.key.url == url && it.key.type !is Task.TypeInfo.ExtractAudio }
                    .maxByOrNull { it.key.timeCreated } ?: return null
            return when (val ds = state.downloadState) {
                is Task.DownloadState.Completed,
                is Task.DownloadState.Canceled -> null
                Task.DownloadState.Idle,
                Task.DownloadState.ReadyWithInfo -> LiveDownload(task, Phase.QUEUED)
                is Task.DownloadState.FetchingInfo -> LiveDownload(task, Phase.DOWNLOADING)
                is Task.DownloadState.Running ->
                    LiveDownload(
                        task,
                        Phase.DOWNLOADING,
                        (ds.progress * 100).toInt().takeIf { ds.progress >= 0f }?.coerceAtMost(100),
                    )
                is Task.DownloadState.Paused -> LiveDownload(task, Phase.PAUSED)
                is Task.DownloadState.Error -> LiveDownload(task, Phase.FAILED, pick = ds.pick)
            }
        }
    }
}

/** Follows the queue for one row, and redraws it only when what it shows has changed. */
@Composable
internal fun rememberLiveDownload(url: String, downloader: DownloaderV2): State<LiveDownload?> =
    remember(url, downloader) {
        derivedStateOf {
            LiveDownload.of(url, downloader.getTaskStateMap())?.let {
                it.copy(attempt = downloader.retryAttempt(it.task))
            }
        }
    }
