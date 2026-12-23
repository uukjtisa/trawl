package com.junkfood.seal.ui.page.links

// NEW FILE (Trawl project, 2026-08-25). Not inherited from upstream.
//
// The links history screen, from design/v0.1.0-baseline-mockup-ui.html (.searchbar, .filters,
// .lrow / .lmeta / .lt / .lu / .lact, and the day grouping).
//
// WHY THIS SCREEN EXISTS. Upstream's history is a list of FILES: delete the file and the entry
// is gone with it. But the durable thing about a download is the LINK -- it is what you re-run,
// what you send someone, and what still means something after the file is deleted to save space.
// So this screen keeps the link and reports the file's status against it.

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.MusicNote
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material.icons.outlined.VisibilityOff
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.withStyle
import com.junkfood.seal.database.ExtrasDb
import com.junkfood.seal.download.DownloadStep
import com.junkfood.seal.download.DownloadSteps
import com.junkfood.seal.ui.component.DeleteRowsDialog
import com.junkfood.seal.ui.component.DownloadRow
import com.junkfood.seal.ui.component.RowAction
import com.junkfood.seal.ui.page.downloadv2.configure.SaveAudioSheet
import com.junkfood.seal.ui.component.SelectionAction
import com.junkfood.seal.ui.component.SelectionActions
import com.junkfood.seal.ui.component.SelectionTopBar
import com.junkfood.seal.ui.component.failedAt
import com.junkfood.seal.ui.component.methodName
import com.junkfood.seal.ui.component.methodOf
import com.junkfood.seal.ui.component.rowShape
import com.junkfood.seal.ui.component.shareFiles
import com.junkfood.seal.ui.page.home.RecentDownloadDetailsDialog
import com.junkfood.seal.util.FileUtil
import kotlinx.coroutines.launch
import androidx.compose.runtime.snapshotFlow
import com.junkfood.seal.download.Task
import kotlinx.coroutines.flow.combine
import androidx.compose.material3.CircularProgressIndicator
import com.junkfood.seal.download.DownloaderV2
import org.koin.compose.koinInject
import androidx.compose.material.icons.outlined.Link
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import com.junkfood.seal.ui.component.OpenInTrawlMenuItem
import com.junkfood.seal.ui.component.OpenLinkMenuItem
import com.junkfood.seal.util.makeToast
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.runtime.saveable.rememberSaveable
import com.junkfood.seal.ui.component.platformLabel
import com.junkfood.seal.util.MediaKind
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.LargeTopAppBar
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.junkfood.seal.R
import com.junkfood.seal.database.objects.DownloadedVideoInfo
import com.junkfood.seal.ui.common.LocalShowMascot
import com.junkfood.seal.ui.component.BackButton
import com.junkfood.seal.ui.page.home.QualityChip
import com.junkfood.seal.ui.theme.LocalTrawlTokens
import com.junkfood.seal.util.DatabaseUtil
import java.io.File
import java.text.DateFormat
import java.util.Calendar
import java.util.Date
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** What became of the file this link produced. */
enum class LinkStatus {
    /** The recorded path still resolves to a file on disk. */
    SAVED,

    /** Downloaded once; the file is no longer where it was recorded. */
    MISSING,
}

/** Bucket for rows with no usable timestamp. */
private const val EARLIER = "Earlier"

/**
 * A history row plus the two facts the database does not carry: whether the file is still there,
 * and when it was actually downloaded.
 *
 * [dateMillis] is the file's mtime, because the entity has no download-date column --
 * `downloadTimeMillis` is a DURATION, and using it as a date is what produced "1 January 1970".
 * Zero when the file is gone and the date is therefore unknowable.
 */
private data class LinkEntry(
    val info: DownloadedVideoInfo,
    val status: LinkStatus,
    val dateMillis: Long,
    val bytes: Long,
    val kind: MediaKind,
    val site: String,
)

/** The order of the list. Only the two date orders are grouped by day. */
enum class LinkSort(val labelRes: Int) {
    NEWEST(R.string.sort_newest),
    OLDEST(R.string.sort_oldest),
    LARGEST(R.string.sort_largest),
    NAME(R.string.sort_name),
}

private fun MediaKind.labelRes(): Int =
    when (this) {
        MediaKind.VIDEO -> R.string.video
        MediaKind.AUDIO -> R.string.audio
        MediaKind.PICTURE -> R.string.picture
    }

enum class LinkFilter(val labelRes: Int) {
    ALL(R.string.filter_all),
    SAVED(R.string.filter_saved),
    MISSING(R.string.filter_missing),
}

/**
 * Every link Trawl has downloaded, with what happened to the file.
 *
 * The status check is real filesystem I/O across the whole history, so it runs once on
 * [Dispatchers.IO] in a [produceState] rather than per row during composition -- `File.exists()`
 * inside a `LazyColumn` item would hit the disk on the main thread on every scroll frame.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LinksHistoryPage(
    onNavigateBack: () -> Unit,
    onPick: (Task) -> Unit,
    onRedownload: (List<String>) -> Unit,
) {
    val scrollBehavior = TopAppBarDefaults.exitUntilCollapsedScrollBehavior()
    var query by rememberSaveable { mutableStateOf("") }
    var filter by rememberSaveable { mutableStateOf(LinkFilter.ALL) }
    var site by rememberSaveable { mutableStateOf<String?>(null) }
    var kind by rememberSaveable { mutableStateOf<MediaKind?>(null) }
    var sort by rememberSaveable { mutableStateOf(LinkSort.NEWEST) }
    // Held here, not inside the list's own branch, so the place survives the list being rebuilt
    // when a re-download finishes. It goes only when the person leaves the screen.
    val listState = rememberLazyListState()

    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current
    val scope = rememberCoroutineScope()
    var picked by rememberSaveable { mutableStateOf(emptyList<Int>()) }
    var opened by rememberSaveable { mutableStateOf<Int?>(null) }
    var asked by remember { mutableStateOf(emptyList<LinkEntry>()) }
    var detailsOf by remember { mutableStateOf<DownloadedVideoInfo?>(null) }
    val keptSteps by ExtrasDb.dao.steps().collectAsState(emptyList())
    val stepsOf = remember(keptSteps) { keptSteps.associate { it.path to ExtrasDb.read(it) } }
    BackHandler(enabled = picked.isNotEmpty()) { picked = emptyList() }

    val downloader: DownloaderV2 = koinInject()
    val entries by
        produceState(initialValue = emptyList<LinkEntry>()) {
            // Followed, not read once: a finished re-download turns its row to Saved in place. The
            // history alone is not enough: a file that lands where it was before leaves its row
            // unchanged, so every download that lands is a reason to look at the files again.
            val landed = snapshotFlow {
                downloader.getTaskStateMap().values.mapNotNullTo(HashSet()) {
                    (it.downloadState as? Task.DownloadState.Completed)?.filePath
                }
            }
            combine(DatabaseUtil.getVisibleDownloadHistoryFlow(), landed) { history, _ -> history }
                .collect { history ->
              value =
                withContext(Dispatchers.IO) {
                    history.map { info ->
                        val file = info.videoPath.takeIf { it.isNotBlank() }?.let { File(it) }
                        val exists = runCatching { file?.exists() == true }.getOrDefault(false)
                        LinkEntry(
                            info = info,
                            status = if (exists) LinkStatus.SAVED else LinkStatus.MISSING,
                            // Already on an IO dispatcher and already stat-ing this file, so the
                            // mtime is free here and a main-thread hit anywhere else.
                            dateMillis =
                                if (exists) runCatching { file!!.lastModified() }.getOrDefault(0L)
                                else 0L,
                            bytes = if (exists) file!!.length() else 0L,
                            kind = MediaKind.of(info.videoPath),
                            site = platformLabel(info.videoUrl),
                        )
                    }
                }
            }
        }

    val visible =
        remember(entries, query, filter, site, kind) {
            entries.filter { e ->
                val matchesFilter =
                    when (filter) {
                        LinkFilter.ALL -> true
                        LinkFilter.SAVED -> e.status == LinkStatus.SAVED
                        LinkFilter.MISSING -> e.status == LinkStatus.MISSING
                    }
                val q = query.trim()
                val matchesQuery =
                    q.isEmpty() ||
                        e.info.videoTitle.contains(q, ignoreCase = true) ||
                        e.info.videoAuthor.contains(q, ignoreCase = true) ||
                        e.info.videoUrl.contains(q, ignoreCase = true)
                matchesFilter &&
                    matchesQuery &&
                    (site == null || e.site == site) &&
                    (kind == null || e.kind == kind)
            }
        }

    // Grouped by calendar day, newest first, so a long history reads as a timeline instead of an
    // undifferentiated wall.
    val grouped =
        remember(visible, sort) {
            visible
                // By row id: autoincrement, so it is insertion order, and it stays correct for
                // rows whose file has since been deleted. Sorting by a date derived from a
                // missing file cannot.
                .let { list ->
                    when (sort) {
                        LinkSort.NEWEST -> list.sortedByDescending { it.info.id }
                        LinkSort.OLDEST -> list.sortedBy { it.info.id }
                        LinkSort.LARGEST -> list.sortedByDescending { it.bytes }
                        LinkSort.NAME -> list.sortedBy { it.info.videoTitle.lowercase() }
                    }
                }
                .groupBy {
                    if (sort == LinkSort.NEWEST || sort == LinkSort.OLDEST) {
                        dayKey(it.dateMillis) ?: EARLIER
                    } else ""
                }
        }

    val chosen = visible.filter { it.info.id in picked }
    detailsOf?.let { RecentDownloadDetailsDialog(listOf(it), 0) { detailsOf = null } }
    if (asked.isNotEmpty()) {
        DeleteRowsDialog(
            count = asked.size,
            withFiles = asked.any { it.status == LinkStatus.SAVED },
            onDismiss = { asked = emptyList() },
            onDelete = { files ->
                val gone = asked.map { it.info }
                asked = emptyList()
                picked = emptyList()
                scope.launch(Dispatchers.IO) { DatabaseUtil.deleteInfoList(gone, deleteFile = files) }
            },
        )
    }

    Scaffold(
        modifier = Modifier.fillMaxSize().nestedScroll(scrollBehavior.nestedScrollConnection),
        bottomBar = {
            if (chosen.isNotEmpty()) {
                SelectionActions(
                    listOf(
                        SelectionAction(Icons.Outlined.Refresh, stringResource(R.string.redownload)) {
                            onRedownload(chosen.map { it.info.videoUrl }.distinct())
                            picked = emptyList()
                        },
                        SelectionAction(Icons.Outlined.Share, stringResource(R.string.share)) {
                            shareFiles(context, chosen.map { it.info.videoPath })
                            picked = emptyList()
                        },
                        SelectionAction(Icons.Outlined.Link, stringResource(R.string.copy_links)) {
                            clipboard.setText(AnnotatedString(chosen.map { it.info.videoUrl }.distinct().joinToString("\n")))
                            context.makeToast(R.string.link_copied)
                            picked = emptyList()
                        },
                        SelectionAction(Icons.Outlined.VisibilityOff, stringResource(R.string.hide)) {
                            val gone = chosen.map { it.info }
                            scope.launch(Dispatchers.IO) { gone.forEach { DatabaseUtil.hideItem(it) } }
                            picked = emptyList()
                        },
                        SelectionAction(Icons.Outlined.Delete, stringResource(R.string.delete), danger = true) { asked = chosen },
                    )
                )
            }
        },
        topBar = {
            if (chosen.isNotEmpty()) {
                SelectionTopBar(
                    count = chosen.size,
                    all = chosen.size == visible.size,
                    onClose = { picked = emptyList() },
                    onAll = { picked = if (chosen.size == visible.size) emptyList() else visible.map { it.info.id } },
                    modifier = Modifier.statusBarsPadding(),
                )
            } else LargeTopAppBar(
                title = { Text(stringResource(R.string.links_history)) },
                navigationIcon = { BackButton(onNavigateBack) },
                scrollBehavior = scrollBehavior,
            )
        },
    ) { padding ->
        Column(Modifier.fillMaxSize().padding(padding)) {
            SearchBar(query = query, onQueryChange = { query = it })
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 18.dp, vertical = 10.dp),
                horizontalArrangement = Arrangement.spacedBy(7.dp),
            ) {
                LinkFilter.entries.forEach { f ->
                    QualityChip(label = stringResource(f.labelRes), selected = f == filter) {
                        filter = f
                    }
                }
            }

            if (entries.isNotEmpty()) {
                val sites =
                    remember(entries) {
                        entries.groupingBy { it.site }.eachCount().entries.sortedByDescending { it.value }
                    }
                Row(
                    modifier =
                        Modifier.fillMaxWidth()
                            .horizontalScroll(rememberScrollState())
                            .padding(start = 18.dp, end = 18.dp, bottom = 10.dp),
                    horizontalArrangement = Arrangement.spacedBy(7.dp),
                ) {
                    FilterMenu(
                        label = site ?: stringResource(R.string.filter_site),
                        active = site != null,
                        options =
                            listOf<Pair<String?, String>>(null to stringResource(R.string.filter_all)) +
                                sites.map { it.key to "${it.key} (${it.value})" },
                        onPick = { site = it },
                    )
                    FilterMenu(
                        label = stringResource(kind?.labelRes() ?: R.string.filter_type),
                        active = kind != null,
                        options =
                            listOf<Pair<MediaKind?, String>>(null to stringResource(R.string.filter_all)) +
                                MediaKind.entries.map { it to stringResource(it.labelRes()) },
                        onPick = { kind = it },
                    )
                    FilterMenu(
                        label = stringResource(sort.labelRes),
                        active = sort != LinkSort.NEWEST,
                        options = LinkSort.entries.map { it to stringResource(it.labelRes) },
                        onPick = { sort = it },
                    )
                }
            }

            if (visible.isEmpty()) {
                EmptyLinks(hasHistory = entries.isNotEmpty())
            } else {
                LazyColumn(
                    state = listState,
                    contentPadding = PaddingValues(horizontal = 18.dp, vertical = 4.dp),
                ) {
                    grouped.forEach { (day, rows) ->
                        if (day.isNotEmpty()) item(key = "h-$day") { DayHeader(day) }
                        itemsIndexed(rows, key = { _, it -> it.info.id }) { i, entry ->
                            val id = entry.info.id
                            LinkRow(
                                entry = entry,
                                downloader = downloader,
                                shape = rowShape(i, rows.lastIndex),
                                kept = stepsOf[entry.info.videoPath].orEmpty(),
                                open = opened == id,
                                onOpen = { opened = if (opened == id) null else id },
                                selecting = picked.isNotEmpty(),
                                selected = id in picked,
                                onSelect = { picked = if (id in picked) picked - id else picked + id },
                                onPick = onPick,
                                onDetails = { detailsOf = entry.info },
                                onHide = { scope.launch(Dispatchers.IO) { DatabaseUtil.hideItem(entry.info) } },
                                onDelete = { asked = listOf(entry) },
                                onRedownload = { onRedownload(listOf(entry.info.videoUrl)) },
                            )
                        }
                    }
                }
            }
        }
    }
}

/** A chip that opens its choices. Same chip as the row above it, with an arrow. */
@Composable
private fun <T> FilterMenu(
    label: String,
    active: Boolean,
    options: List<Pair<T, String>>,
    onPick: (T) -> Unit,
) {
    var open by remember { mutableStateOf(false) }
    Box {
        QualityChip(label = "$label \u25BE", selected = active) { open = true }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            options.forEach { (value, text) ->
                DropdownMenuItem(
                    text = { Text(text) },
                    onClick = {
                        onPick(value)
                        open = false
                    },
                )
            }
        }
    }
}

/** `.searchbar` -- radius 16, outlined, with a leading magnifier. */
@Composable
private fun SearchBar(query: String, onQueryChange: (String) -> Unit) {
    Row(
        modifier =
            Modifier.fillMaxWidth()
                .padding(horizontal = 18.dp)
                .clip(RoundedCornerShape(16.dp))
                .background(MaterialTheme.colorScheme.surface)
                .border(1.dp, MaterialTheme.colorScheme.outline, RoundedCornerShape(16.dp))
                .padding(horizontal = 14.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Icon(
            imageVector = Icons.Outlined.Search,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(18.dp),
        )
        androidx.compose.foundation.text.BasicTextField(
            value = query,
            onValueChange = onQueryChange,
            singleLine = true,
            textStyle =
                MaterialTheme.typography.bodyMedium.copy(
                    color = MaterialTheme.colorScheme.onSurface
                ),
            cursorBrush =
                androidx.compose.ui.graphics.SolidColor(MaterialTheme.colorScheme.primary),
            modifier = Modifier.fillMaxWidth(),
            decorationBox = { inner ->
                if (query.isEmpty()) {
                    Text(
                        text = stringResource(R.string.search_links_hint),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                inner()
            },
        )
    }
}

@Composable
private fun DayHeader(day: String) {
    Text(
        text = day.uppercase(),
        fontSize = 10.5.sp,
        fontWeight = FontWeight.W700,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(top = 10.dp, bottom = 2.dp),
    )
}

/**
 * The same row as on the main screen, with what became of the file in front. The re-download is the
 * action a link has; while it is on its way the row says how far it is, by which method, and shows
 * the steps it is going through instead of the ones it went through the last time.
 */
@Composable
private fun LinkRow(
    entry: LinkEntry,
    downloader: DownloaderV2,
    shape: Shape,
    kept: List<DownloadStep>,
    open: Boolean,
    onOpen: () -> Unit,
    selecting: Boolean,
    selected: Boolean,
    onSelect: () -> Unit,
    onPick: (Task) -> Unit,
    onDetails: () -> Unit,
    onHide: () -> Unit,
    onDelete: () -> Unit,
    onRedownload: () -> Unit,
) {
    val live by rememberLiveDownload(entry.info.videoUrl, downloader)
    val now = live
    val state = now?.let { downloader.getTaskStateMap()[it.task] }
    val tokens = LocalTrawlTokens.current
    val scheme = MaterialTheme.colorScheme
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current
    val saved = entry.status == LinkStatus.SAVED
    var saveAudio by remember { mutableStateOf(false) }
    if (saveAudio) SaveAudioSheet(entry.info) { saveAudio = false }

    // Stored thumbnail FIRST. It is a small image the format sheet has usually already cached,
    // where the file path means decoding a frame out of a video that may be hundreds of megabytes.
    val picture: Any? =
        remember(entry) {
            entry.info.thumbnailUrl.ifBlank { null } ?: entry.info.videoPath.takeIf { saved && it.isNotBlank() }?.let(::File)
        }
    val (word, color) =
        when (now?.phase) {
            null -> if (saved) stringResource(R.string.filter_saved) to tokens.ok else stringResource(R.string.filter_missing) to tokens.warn
            LiveDownload.Phase.QUEUED ->
                (if (now.attempt > 0) stringResource(R.string.retrying_count, now.attempt) else stringResource(R.string.bubble_queued)) to scheme.secondary
            LiveDownload.Phase.DOWNLOADING -> stringResource(R.string.status_downloading) to scheme.primary
            LiveDownload.Phase.PAUSED -> stringResource(R.string.status_paused) to tokens.warn
            LiveDownload.Phase.FAILED -> (failedAt(state?.steps.orEmpty()) ?: stringResource(R.string.bubble_failed)) to tokens.bad
        }
    val method = methodName(DownloadSteps.methodOf(state?.steps.orEmpty()) ?: methodOf(entry.info.extractor))
    // The method first: a long site name may be cut off, and the filter above names it too.
    val line = buildAnnotatedString {
        withStyle(SpanStyle(color = color, fontWeight = FontWeight.SemiBold)) { append(word) }
        append(" \u00b7 $method \u00b7 ${entry.site}")
    }
    DownloadRow(
        title = entry.info.videoTitle,
        line = line,
        lineColor = scheme.onSurfaceVariant,
        picture = picture,
        // A missing file still shows its picture, dimmed, so the row stays recognisable.
        faded = !saved && now == null,
        shape = shape,
        onClick = {
            when {
                selecting -> onSelect()
                saved -> FileUtil.openFile(entry.info.videoPath) { context.makeToast(R.string.file_unavailable) }
            }
        },
        onLongClick = onSelect,
        selecting = selecting,
        selected = selected,
        progress =
            when (now?.phase) {
                LiveDownload.Phase.DOWNLOADING, LiveDownload.Phase.PAUSED -> now.percent?.let { it / 100f } ?: -1f
                else -> null
            },
        paused = now?.phase == LiveDownload.Phase.PAUSED,
        steps = state?.steps?.ifEmpty { null } ?: kept,
        open = open,
        onOpen = onOpen,
        action = {
            if (now?.underway == true) {
                Box(Modifier.size(width = 36.dp, height = 44.dp), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator(modifier = Modifier.size(18.dp), color = scheme.primary, strokeWidth = 2.dp)
                }
            } else {
                RowAction(
                    Icons.Outlined.Refresh,
                    stringResource(if (now == null) R.string.redownload else R.string.retry),
                    onClick = {
                        when {
                            now == null -> onRedownload()
                            now.pick -> onPick(now.task)
                            else -> now.again(downloader)
                        }
                    },
                )
            }
        },
        menu = { close ->
            @Composable
            fun item(name: Int, icon: ImageVector, act: () -> Unit) =
                DropdownMenuItem(
                    text = { Text(stringResource(name)) },
                    leadingIcon = { Icon(icon, null, tint = scheme.secondary) },
                    onClick = {
                        close()
                        act()
                    },
                )
            item(R.string.details, Icons.Outlined.Info, onDetails)
            if (saved && entry.kind == MediaKind.VIDEO) item(R.string.save_as_audio, Icons.Outlined.MusicNote) { saveAudio = true }
            if (saved) item(R.string.share, Icons.Outlined.Share) { shareFiles(context, listOf(entry.info.videoPath)) }
            item(R.string.copy_link, Icons.Outlined.Link) {
                clipboard.setText(AnnotatedString(entry.info.videoUrl))
                context.makeToast(R.string.link_copied)
            }
            OpenInTrawlMenuItem(entry.info.videoUrl) { close() }
            OpenLinkMenuItem(entry.info.videoUrl) { close() }
            item(R.string.hide, Icons.Outlined.VisibilityOff, onHide)
            item(R.string.delete, Icons.Outlined.Delete, onDelete)
        },
    )
}

/**
 * Two different empty states, because they mean different things: nothing downloaded yet, versus
 * a filter that excludes everything. Showing "no links yet" to someone with 200 links and the
 * Missing filter on would be a lie.
 */
@Composable
private fun EmptyLinks(hasHistory: Boolean) {
    Column(
        modifier = Modifier.fillMaxSize().padding(32.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        if (LocalShowMascot.current) {
            Icon(
                painter = painterResource(R.drawable.ic_fish),
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(56.dp).alpha(0.55f),
            )
        }
        Text(
            text =
                if (hasHistory) stringResource(R.string.links_no_matches)
                else stringResource(R.string.links_empty),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(top = 14.dp),
        )
    }
}

/**
 * Today / Yesterday / a date -- or nothing at all.
 *
 * Fed the file's mtime, not `downloadTimeMillis` -- that column is a DURATION, and handing a
 * duration to `Date(...)` puts every row in January 1970. Rows whose file is gone have no
 * knowable date and group under "Earlier" rather than claiming one.
 */
private fun dayKey(millis: Long): String? {
    if (millis <= 0L) return null
    val cal = Calendar.getInstance().apply { timeInMillis = millis }
    val today = Calendar.getInstance()
    val yesterday = Calendar.getInstance().apply { add(Calendar.DAY_OF_YEAR, -1) }
    fun sameDay(a: Calendar, b: Calendar) =
        a.get(Calendar.YEAR) == b.get(Calendar.YEAR) &&
            a.get(Calendar.DAY_OF_YEAR) == b.get(Calendar.DAY_OF_YEAR)
    return when {
        sameDay(cal, today) -> "Today"
        sameDay(cal, yesterday) -> "Yesterday"
        else -> DateFormat.getDateInstance(DateFormat.MEDIUM).format(Date(millis))
    }
}
