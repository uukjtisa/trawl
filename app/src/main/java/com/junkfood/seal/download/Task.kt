package com.junkfood.seal.download

// Modified by the Trawl project on 2026-12-21 (GPL-3.0 section 5(a)).
// Changes: a failed task keeps its error message across a restart.

import com.junkfood.seal.database.objects.CommandTemplate
import com.junkfood.seal.download.Task.TypeInfo
import com.junkfood.seal.download.Task.ViewState
import com.junkfood.seal.util.DownloadUtil
import com.junkfood.seal.util.Format
import com.junkfood.seal.util.PostItem
import com.junkfood.seal.util.VideoInfo
import com.junkfood.seal.util.toHttpsUrl
import kotlinx.coroutines.Job
import kotlinx.serialization.Serializable
import kotlinx.serialization.Transient
import kotlin.math.roundToInt

private val TypeInfo.id: String
    get() =
        when (this) {
            is TypeInfo.CustomCommand -> "${template.id}_${template.name}"
            is TypeInfo.Playlist -> "$index"
            TypeInfo.URL -> ""
            is TypeInfo.Post -> "post"
            is TypeInfo.ExtractAudio -> "audio_$path"
        }

private fun makeId(url: String, type: TypeInfo, preferences: DownloadUtil.DownloadPreferences): String =
    "${url}_${type.id}_${preferences.hashCode()}_${System.currentTimeMillis()}"

@Serializable
data class Task(
    val url: String,
    val type: TypeInfo = TypeInfo.URL,
    val preferences: DownloadUtil.DownloadPreferences,
    val id: String = makeId(url, type, preferences),
    /** Started from the floating window on Video or Audio, with no sheet to ask in. */
    val fast: Boolean = false,
) : Comparable<Task> {

    val timeCreated: Long = System.currentTimeMillis()

    override fun compareTo(other: Task): Int {
        return timeCreated.compareTo(other.timeCreated)
    }

    @Serializable
    enum class PauseReason {
        User,
        Network,
    }

    @Serializable
    sealed interface TypeInfo {

        @Serializable data class Playlist(val index: Int = 0) : TypeInfo

        @Serializable data class CustomCommand(val template: CommandTemplate) : TypeInfo

        @Serializable data object URL : TypeInfo

        /** The picked pictures and clips of a post. Saved by PostSaver, not yt-dlp. */
        @Serializable
        data class Post(
            val postId: String,
            val title: String,
            val uploader: String,
            val thumbnail: String?,
            val headers: Map<String, String>,
            val items: List<PostItem>,
            val music: String? = null,
            /** One video of the pictures over the song, instead of the files. */
            val slideshow: Boolean = false,
        ) : TypeInfo

        /** The sound of a video that is already on the phone. */
        @Serializable
        data class ExtractAudio(
            val path: String,
            val title: String,
            val uploader: String,
            val thumbnail: String?,
            val format: Int,
            val bitrate: Int,
        ) : TypeInfo
    }

    @Serializable
    data class State(
        val downloadState: DownloadState,
        val videoInfo: VideoInfo?,
        val viewState: ViewState,
        /** What was tried and how it went, see [StepLog]. */
        val steps: List<DownloadStep> = emptyList(),
    )

    @Serializable
    sealed interface DownloadState : Comparable<DownloadState> {

        interface Cancelable {
            val job: Job
            val taskId: String
            val action: RestartableAction
        }

        interface Restartable {
            val action: RestartableAction
        }

        @Serializable data object Idle : DownloadState

        @Serializable
        data class FetchingInfo(
            @Transient override val job: Job = Job(),
            override val taskId: String,
        ) : DownloadState, Cancelable {
            override val action: RestartableAction = RestartableAction.FetchInfo
        }

        @Serializable data object ReadyWithInfo : DownloadState

        @Serializable
        data class Running(
            @Transient override val job: Job = Job(),
            override val taskId: String,
            val progress: Float = PROGRESS_INDETERMINATE,
            val progressText: String = "",
        ) : DownloadState, Cancelable {
            override val action: RestartableAction = RestartableAction.Download
        }

        @Serializable
        data class Paused(
            override val action: RestartableAction,
            val progress: Float? = null,
            val reason: PauseReason = PauseReason.User,
        ) :
            DownloadState, Restartable

        @Serializable
        data class Canceled(override val action: RestartableAction, val progress: Float? = null) :
            DownloadState, Restartable

        /**
         * The message is stored, not only the throwable: the throwable cannot be serialized, so
         * before 2026-12-21 a failed download restored after a restart had an empty Details sheet
         * and an empty "Copy error report". [throwable] stays for the callers that read it.
         */
        @Serializable
        data class Error(
            override val action: RestartableAction,
            val message: String = "",
            @Transient private val cause: Throwable? = null,
            /** Not broken, only undecided: the post has several items and one must be picked. */
            val pick: Boolean = false,
        ) : DownloadState, Restartable {
            constructor(
                throwable: Throwable,
                action: RestartableAction,
            ) : this(action, Task.shorten(throwable.message.orEmpty()), throwable)

            val throwable: Throwable
                get() = cause ?: Throwable(message)
        }

        @Serializable data class Completed(val filePath: String?) : DownloadState

        override fun compareTo(other: DownloadState): Int {
            return ordinal - other.ordinal
        }

        private val ordinal: Int
            get() =
                when (this) {
                    is Paused -> 4
                    is Canceled -> 5
                    is Error -> 6
                    is Completed -> 7
                    Idle -> 3
                    is FetchingInfo -> 2
                    ReadyWithInfo -> 1
                    is Running -> 0
                }
    }

    @Serializable
    sealed interface RestartableAction {
        @Serializable data object FetchInfo : RestartableAction

        @Serializable data object Download : RestartableAction
    }

    @Serializable
    data class ViewState(
        val url: String = "https://www.example.com",
        val title: String = "",
        val uploader: String = "",
        val extractorKey: String = "",
        val duration: Int = 0,
        val fileSizeApprox: Double = .0,
        val thumbnailUrl: String? = null,
        val videoFormats: List<Format>? = null,
        val audioOnlyFormats: List<Format>? = null,
    ) {
        companion object {
            fun fromVideoInfo(info: VideoInfo): ViewState {
                val formats =
                    info.requestedFormats
                        ?: info.requestedDownloads?.map { it.toFormat() }
                        ?: emptyList()

                val videoFormats = formats.filter { it.containsVideo() }
                val audioOnlyFormats = formats.filter { it.isAudioOnly() }

                return ViewState(
                    url = info.originalUrl.toString(),
                    title = info.title,
                    uploader = info.uploader ?: info.channel ?: info.uploaderId.toString(),
                    extractorKey = info.extractorKey,
                    duration = info.duration?.roundToInt() ?: 0,
                    thumbnailUrl = info.thumbnail.toHttpsUrl(),
                    fileSizeApprox = info.fileSize ?: info.fileSizeApprox ?: .0,
                    videoFormats = videoFormats,
                    audioOnlyFormats = audioOnlyFormats,
                )
            }
        }
    }

    companion object {
        private const val PROGRESS_INDETERMINATE = -1f
        // The task list backup is one MMKV value; a yt-dlp stderr dump can run to pages.
        private const val MAX_ERROR_CHARS = 4_000

        /** Keeps both ends: with verbose output on, the reason is the very last line. */
        internal fun shorten(message: String): String =
            if (message.length <= MAX_ERROR_CHARS) message
            else message.take(MAX_ERROR_CHARS / 4) + "\n...\n" + message.takeLast(MAX_ERROR_CHARS * 3 / 4)
    }
}
