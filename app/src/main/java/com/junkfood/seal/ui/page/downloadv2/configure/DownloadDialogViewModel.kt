package com.junkfood.seal.ui.page.downloadv2.configure

import com.junkfood.seal.util.DownloadType
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.junkfood.seal.App
import com.junkfood.seal.R
import com.junkfood.seal.ui.bubble.BubbleTasks
import com.junkfood.seal.database.objects.CommandTemplate
import com.junkfood.seal.download.DownloaderV2
import com.junkfood.seal.download.Task
import com.junkfood.seal.util.DownloadUtil
import com.junkfood.seal.util.PlaylistResult
import com.junkfood.seal.util.PreferenceUtil
import com.junkfood.seal.util.VideoInfo
import com.junkfood.seal.util.makeToast
import com.yausername.youtubedl_android.YoutubeDL
import com.junkfood.seal.database.objects.DownloadedVideoInfo
import com.junkfood.seal.util.Duplicates
import com.junkfood.seal.util.PageMedia
import com.junkfood.seal.util.PageWatch
import com.junkfood.seal.util.ResolveTrace
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import com.junkfood.seal.util.DirectResolution
import kotlinx.coroutines.withContext

private const val TAG = "DownloadDialogViewModel"

class DownloadDialogViewModel(private val downloader: DownloaderV2) : ViewModel() {

    sealed interface SelectionState {
        data object Idle : SelectionState

        data class PlaylistSelection(val result: PlaylistResult) : SelectionState

        /** [audioOnly] null: as the download settings say. */
        data class FormatSelection(val info: VideoInfo, val audioOnly: Boolean? = null) : SelectionState

        /**
         * The format screen for a route one of Trawl's own resolvers claims.
         *
         * Separate from [FormatSelection] because the two describe different things. yt-dlp
         * publishes a ladder of streams to be combined; a resolver publishes whole files, one of
         * which you pick. Feeding the second through the first is what produced the audio dead
         * end -- a resolved progressive MP4 has no separate audio stream, so the audio list came
         * back empty with no way forward.
         */
        data class DirectFormatSelection(
            val url: String,
            val resolution: DirectResolution,
            val audio: Boolean,
        ) : SelectionState

        /** A post of several pictures or clips: which of them to keep. */
        data class PostSelection(
            val url: String,
            val post: PageMedia,
            val preferences: DownloadUtil.DownloadPreferences,
            /** The download that stopped to ask. The picked items take its place. */
            val replaces: Task? = null,
        ) : SelectionState

        /** Several videos on a page, none of them clearly the one. */
        data class PageSelection(
            val url: String,
            val videos: List<PageMedia>,
            val preferences: DownloadUtil.DownloadPreferences,
            val replaces: Task?,
        ) : SelectionState

        /** Some of these links are already on the phone. Asks; it never refuses. */
        data class AlreadyDownloaded(
            val found: List<DownloadedVideoInfo>,
            val again: Action.DownloadWithPreset,
        ) : SelectionState
    }

    sealed interface SheetState {
        data object InputUrl : SheetState

        data class Configure(val urlList: List<String>) : SheetState

        data class Loading(val taskKey: String, val job: Job) : SheetState

        data class Error(val action: Action, val throwable: Throwable) : SheetState
    }

    sealed interface SheetValue {
        data object Expanded : SheetValue

        data object Hidden : SheetValue
    }

    sealed interface Action {
        data object HideSheet : Action

        /**
         * [caught] is set by the browser: one video is in hand, and this is what it starts as. The last
         * choice made elsewhere has no say in it, and this one is not kept for elsewhere.
         */
        data class ShowSheet(val urlList: List<String>? = null, val caught: DownloadType? = null) : Action

        data class ProceedWithURLs(val urlList: List<String>) : Action

        data object Reset : Action

        data class FetchPlaylist(
            val url: String,
            val preferences: DownloadUtil.DownloadPreferences,
        ) : Action

        data class FetchFormats(
            val url: String,
            val audioOnly: Boolean,
            val preferences: DownloadUtil.DownloadPreferences,
        ) : Action

        /** Open the resolver's own format screen rather than yt-dlp's. */
        data class FetchDirectFormats(
            val url: String,
            val audioOnly: Boolean,
            val preferences: DownloadUtil.DownloadPreferences,
        ) : Action

        data class DownloadWithPreset(
            val urlList: List<String>,
            val preferences: DownloadUtil.DownloadPreferences,
            /** The person has answered the "already downloaded" question. */
            val confirmed: Boolean = false,
        ) : Action

        /** Open the picker for a download that stopped at a post with several items. */
        data class PickItems(val url: String, val taskId: String) : Action

        /** The picked video of a page. */
        data class SavePageVideo(val video: PageMedia) : Action

        /** The picked items of a post. */
        data class SavePost(
            val url: String,
            val post: Task.TypeInfo.Post,
            val preferences: DownloadUtil.DownloadPreferences,
        ) : Action

        data class RunCommand(
            val url: String,
            val template: CommandTemplate,
            val preferences: DownloadUtil.DownloadPreferences,
        ) : Action

        data object Cancel : Action
    }

    private val mSelectionStateFlow: MutableStateFlow<SelectionState> =
        MutableStateFlow(SelectionState.Idle)
    private val mSheetStateFlow: MutableStateFlow<SheetState> =
        MutableStateFlow(SheetState.InputUrl)
    private val mSheetValueFlow: MutableStateFlow<SheetValue> = MutableStateFlow(SheetValue.Hidden)
    private val mSharedUrlFlow: MutableStateFlow<String> = MutableStateFlow("")

    val selectionStateFlow = mSelectionStateFlow.asStateFlow()
    val sheetStateFlow = mSheetStateFlow.asStateFlow()
    val sheetValueFlow = mSheetValueFlow.asStateFlow()
    val sharedUrlFlow = mSharedUrlFlow.asStateFlow()

    fun setSharedUrl(url: String) {
        mSharedUrlFlow.update { url }
    }

    fun consumeSharedUrl() {
        mSharedUrlFlow.update { "" }
    }

    private val sheetState
        get() = sheetStateFlow.value

    fun postAction(action: Action) {
        with(action) {
            when (this) {
                is Action.ProceedWithURLs -> proceedWithUrls(this)
                is Action.FetchFormats -> fetchFormat(this)

                is Action.FetchDirectFormats -> fetchDirectFormat(this)
                is Action.FetchPlaylist -> fetchPlaylist(this)
                is Action.DownloadWithPreset -> downloadWithPreset(this)
                is Action.SavePost -> {
                    (mSelectionStateFlow.value as? SelectionState.PostSelection)?.replaces?.let {
                        downloader.remove(it)
                        BubbleTasks.dismiss(it.id)
                    }
                    downloader.enqueue(Task(url = url, type = post, preferences = preferences))
                    resetSelectionState()
                }
                is Action.PickItems -> pickItems(this)
                is Action.SavePageVideo -> {
                    (mSelectionStateFlow.value as? SelectionState.PageSelection)?.let {
                        it.replaces?.let { old ->
                            downloader.remove(old)
                            BubbleTasks.dismiss(old.id)
                        }
                        downloader.enqueue(Task(url = PageWatch.keep(it.url, video), preferences = it.preferences))
                    }
                    resetSelectionState()
                }
                is Action.RunCommand -> runCommand(url, template, preferences)
                Action.HideSheet -> hideDialog()
                is Action.ShowSheet -> showDialog(this)
                Action.Cancel -> cancel()
                Action.Reset -> resetSelectionState()
            }
        }
    }

    private fun proceedWithUrls(action: Action.ProceedWithURLs) {
        // Check network availability before proceeding
        if (!PreferenceUtil.isNetworkAvailableForDownload()) {
            val message = PreferenceUtil.getNetworkErrorMessage()
            App.context.makeToast(message)
            return
        }
        mSheetStateFlow.update { SheetState.Configure(action.urlList) }
    }

    private fun fetchPlaylist(action: Action.FetchPlaylist) {
        val (url, preferences) = action
        ResolveTrace.begin(url)

        // Check network availability before fetching
        if (!PreferenceUtil.isNetworkAvailableForDownload()) {
            val message = PreferenceUtil.getNetworkErrorMessage()
            App.context.makeToast(message)
            return
        }

        val job =
            viewModelScope.launch(Dispatchers.IO) {
                DownloadUtil.getPlaylistOrVideoInfo(
                        playlistURL = url,
                        downloadPreferences = preferences,
                    )
                    .onSuccess { info ->
                        withContext(Dispatchers.Main) {
                            when (info) {
                                is PlaylistResult -> {
                                    mSelectionStateFlow.update {
                                        SelectionState.PlaylistSelection(result = info)
                                    }
                                }

                                is VideoInfo -> {
                                    mSelectionStateFlow.update {
                                        SelectionState.FormatSelection(info = info)
                                    }
                                }
                            }
                            hideDialog()
                        }
                    }
                    .onFailure { th ->
                        mSheetStateFlow.update { SheetState.Error(action = action, throwable = th) }
                    }
            }
        mSheetStateFlow.update { SheetState.Loading(taskKey = "FetchPlaylist_$url", job = job) }
    }

    /**
     * Resolve the link with Trawl's own resolver and open its format screen.
     *
     * Falls through to the yt-dlp path when the resolver comes up empty, which keeps the promise
     * every resolver makes: no result means carry on, never an error.
     */
    private fun fetchDirectFormat(action: Action.FetchDirectFormats) {
        val (url, audioOnly, preferences) = action
        ResolveTrace.begin(url)

        if (!PreferenceUtil.isNetworkAvailableForDownload()) {
            App.context.makeToast(PreferenceUtil.getNetworkErrorMessage())
            return
        }

        val job =
            viewModelScope.launch(Dispatchers.IO) {
                val resolved = runCatching { DownloadUtil.resolveDirectFormats(url) }.getOrNull()
                withContext(Dispatchers.Main) {
                    if (resolved == null || resolved.formats.isEmpty()) {
                        // No result means carry on, so hand it to the path that always works.
                        postAction(
                            Action.FetchFormats(
                                url = url,
                                audioOnly = audioOnly,
                                preferences = preferences,
                            )
                        )
                    } else {
                        mSelectionStateFlow.update {
                            SelectionState.DirectFormatSelection(
                                url = url,
                                resolution = resolved,
                                audio = audioOnly,
                            )
                        }
                        hideDialog()
                    }
                }
            }

        mSheetStateFlow.update { SheetState.Loading(taskKey = "FetchDirect_$url", job = job) }
    }

    private fun fetchFormat(action: Action.FetchFormats) {
        val (url, audioOnly, preferences) = action
        ResolveTrace.begin(url)

        // Check network availability before fetching
        if (!PreferenceUtil.isNetworkAvailableForDownload()) {
            val message = PreferenceUtil.getNetworkErrorMessage()
            App.context.makeToast(message)
            return
        }

        val job =
            viewModelScope.launch(Dispatchers.IO) {
                DownloadUtil.fetchVideoInfoFromUrl(
                        url = url,
                        preferences = preferences.copy(extractAudio = audioOnly),
                        taskKey = "FetchFormat_$url",
                    )
                    .onSuccess { info ->
                        withContext(Dispatchers.Main) {
                            mSelectionStateFlow.update {
                                SelectionState.FormatSelection(info = info, audioOnly = audioOnly)
                            }
                            hideDialog()
                        }
                    }
                    .onFailure { th ->
                        withContext(Dispatchers.Main) {
                            mSheetStateFlow.update { SheetState.Error(action, throwable = th) }
                        }
                    }
            }

        mSheetStateFlow.update { SheetState.Loading(taskKey = "FetchFormat_$url", job = job) }
    }

    /**
     * One question comes before a download, and the phone answers it without the network: is it
     * already here. Whether a post has several items is the queue's to find out.
     */
    private fun downloadWithPreset(action: Action.DownloadWithPreset) {
        val (urlList, preferences, confirmed) = action
        // Check network availability based on user's network type restriction
        if (!PreferenceUtil.isNetworkAvailableForDownload()) {
            App.context.makeToast(PreferenceUtil.getNetworkErrorMessage())
            return
        }
        viewModelScope.launch {
            if (!confirmed) {
                val found = withContext(Dispatchers.IO) { Duplicates.of(urlList) }
                if (found.isNotEmpty()) {
                    mSelectionStateFlow.update { SelectionState.AlreadyDownloaded(found, action) }
                    closeSheet()
                    return@launch
                }
            }
            urlList.forEach { downloader.enqueue(Task(url = it, preferences = preferences)) }
            if (caught != null) App.context.makeToast(R.string.page_queued)
            resetSelectionState()
            closeSheet()
        }
    }

    /**
     * The picker of a post the queue stopped at. The queue has just read that post, so it normally
     * opens at once; only one left lying for a while is read again, with the spinner.
     */
    private fun pickItems(action: Action.PickItems) {
        val url = action.url
        val task = downloader.getTaskStateMap().keys.firstOrNull { it.id == action.taskId }
        val preferences =
            task?.preferences ?: DownloadUtil.DownloadPreferences.createFromPreferences()
        PageWatch.choicesOf(url).takeIf { it.size > 1 }?.let { videos ->
            mSelectionStateFlow.update { SelectionState.PageSelection(url, videos, preferences, task) }
            return
        }
        fun show(post: PageMedia) =
            mSelectionStateFlow.update {
                SelectionState.PostSelection(url, post, preferences, replaces = task)
            }
        DownloadUtil.knownPost(url)?.let {
            show(it)
            return
        }
        val job =
            viewModelScope.launch(start = CoroutineStart.LAZY) {
                val post = withContext(Dispatchers.IO) { DownloadUtil.resolvePost(url) }
                if (post == null) {
                    val why = App.context.getString(R.string.fetch_info_error_msg)
                    mSheetStateFlow.update { SheetState.Error(action, Exception(why)) }
                } else {
                    show(post)
                    closeSheet()
                }
            }
        ResolveTrace.begin(url)
        mSheetStateFlow.update { SheetState.Loading(taskKey = "FetchPost_$url", job = job) }
        mSheetValueFlow.update { SheetValue.Expanded }
        job.start()
    }

    /** Closes from inside the job itself, where [hideDialog] would cancel the job it runs in. */
    private fun closeSheet() {
        mSheetValueFlow.update { SheetValue.Hidden }
    }

    private fun runCommand(
        url: String,
        template: CommandTemplate,
        preferences: DownloadUtil.DownloadPreferences,
    ) {
        // Check network availability for custom commands too
        if (!PreferenceUtil.isNetworkAvailableForDownload()) {
            val message = PreferenceUtil.getNetworkErrorMessage()
            App.context.makeToast(message)
            return
        }
        
        val task =
            Task(
                url = url,
                type = Task.TypeInfo.CustomCommand(template = template),
                preferences = preferences,
            )
        downloader.enqueue(task)
    }

    private fun hideDialog() {
        mSheetValueFlow.update { SheetValue.Hidden }
        when (sheetState) {
            is SheetState.Loading -> {
                cancel()
            }

            else -> {}
        }
    }

    /** What the browser's video starts as, null for any other link. */
    var caught: DownloadType? = null
        private set

    private fun showDialog(action: Action.ShowSheet) {
        caught = action.caught
        val urlList = action.urlList
        if (!urlList.isNullOrEmpty()) {
            mSheetStateFlow.update { SheetState.Configure(urlList) }
        } else {
            mSheetStateFlow.update { SheetState.InputUrl }
        }
        mSheetValueFlow.update { SheetValue.Expanded }
    }

    private fun cancel(): Boolean {
        return when (val state = sheetState) {
            is SheetState.Loading -> {
                val res = YoutubeDL.destroyProcessById(id = state.taskKey)
                state.job.cancel()
                return res
            }
            else -> false
        }
    }

    private fun resetSelectionState() {
        mSelectionStateFlow.update { SelectionState.Idle }
    }
}
