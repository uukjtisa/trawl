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

import androidx.compose.runtime.snapshotFlow
import com.junkfood.seal.download.Task
import kotlinx.coroutines.flow.combine
import androidx.compose.material3.CircularProgressIndicator
import com.junkfood.seal.download.DownloaderV2
import org.koin.compose.koinInject
import androidx.compose.material.icons.outlined.Link
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material3.IconButton
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import com.junkfood.seal.ui.component.OpenLinkMenuItem
import com.junkfood.seal.util.makeToast
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.lazy.items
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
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
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.em
import com.junkfood.seal.ui.common.AsyncImageImpl
import com.junkfood.seal.ui.component.wasDirect
import com.junkfood.seal.ui.component.ToolBadge
import com.junkfood.seal.ui.component.PlatformBadge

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
    onRedownload: (String) -> Unit,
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

    Scaffold(
        modifier = Modifier.fillMaxSize().nestedScroll(scrollBehavior.nestedScrollConnection),
        topBar = {
            LargeTopAppBar(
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
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    grouped.forEach { (day, rows) ->
                        if (day.isNotEmpty()) item(key = "h-$day") { DayHeader(day) }
                        items(rows, key = { it.info.id }) { entry ->
                            LinkRow(entry, downloader, onPick) { onRedownload(entry.info.videoUrl) }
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
 * `.lrow` -- thumbnail, title, source badge, URL and status, with a re-download action.
 *
 * The thumbnail prefers the LOCAL FILE over the remote URL: for a saved download the video is
 * already on disk, so Coil can pull a frame from it without a network round trip, and it still
 * works offline. A missing file falls back to the stored thumbnail URL, and only if both are
 * absent does the mark stand in -- an empty grey square says "broken", the mark says "no
 * preview".
 */
@Composable
private fun LinkRow(
    entry: LinkEntry,
    downloader: DownloaderV2,
    onPick: (Task) -> Unit,
    onRedownload: () -> Unit,
) {
    val live by rememberLiveDownload(entry.info.videoUrl, downloader)
    val tokens = LocalTrawlTokens.current
    val scheme = MaterialTheme.colorScheme
    // Stored thumbnail FIRST. It is a small image the format sheet has usually already cached,
    // where the file path means decoding a frame out of a video that may be hundreds of
    // megabytes. The original order preferred the file and so never reached this at all.
    val model =
        remember(entry) {
            when {
                entry.info.thumbnailUrl.isNotBlank() -> entry.info.thumbnailUrl
                entry.status == LinkStatus.SAVED && entry.info.videoPath.isNotBlank() ->
                    File(entry.info.videoPath)
                else -> null
            }
        }
    Row(
        modifier =
            Modifier.fillMaxWidth()
                .clip(RoundedCornerShape(18.dp))
                .background(scheme.surface)
                .border(1.dp, scheme.outline, RoundedCornerShape(18.dp))
                .padding(11.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Box(
            Modifier.size(64.dp)
                .clip(RoundedCornerShape(13.dp))
                .background(scheme.surfaceVariant),
            contentAlignment = Alignment.Center,
        ) {
            if (model != null) {
                AsyncImageImpl(
                    model = model,
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize(),
                )
            } else {
                Icon(
                    painter = painterResource(R.drawable.trawl_mark),
                    contentDescription = null,
                    tint = scheme.primary.copy(alpha = 0.35f),
                    modifier = Modifier.size(26.dp),
                )
            }
            // A missing file still shows its thumbnail, dimmed, so the row stays recognisable
            // instead of becoming an anonymous grey block the moment you free up space.
            if (entry.status == LinkStatus.MISSING) {
                Box(Modifier.fillMaxSize().background(scheme.surface.copy(alpha = 0.55f)))
            }
        }

        Column(Modifier.weight(1f)) {
            Text(
                text = entry.info.videoTitle,
                fontSize = 13.5.sp,
                fontWeight = FontWeight(550),
                lineHeight = 17.5.sp,
                color = scheme.onSurface,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                modifier = Modifier.padding(top = 5.dp),
            ) {
                PlatformBadge(url = entry.info.videoUrl)
                ToolBadge(direct = wasDirect(entry.info.extractor))
                when (val now = live) {
                    null -> StatusPill(entry.status, tokens.ok, tokens.warn)
                    else -> LivePill(now)
                }
            }
        }

        // .lact -- one tap re-runs the link at the remembered quality. While it is on its way the
        // button is a spinner instead, so a second tap cannot queue it twice.
        Box(
            Modifier.size(38.dp)
                .clip(RoundedCornerShape(11.dp))
                .background(tokens.surfaceHigh)
                .clickable(enabled = live?.underway != true) {
                    val now = live
                    when {
                        now == null -> onRedownload()
                        now.pick -> onPick(now.task)
                        else -> now.again(downloader)
                    }
                },
            contentAlignment = Alignment.Center,
        ) {
            if (live?.underway == true) {
                CircularProgressIndicator(
                    modifier = Modifier.size(18.dp),
                    color = scheme.primary,
                    strokeWidth = 2.dp,
                )
            } else {
                Icon(
                    imageVector = Icons.Outlined.Refresh,
                    contentDescription =
                        stringResource(if (live == null) R.string.redownload else R.string.retry),
                    tint = scheme.primary,
                    modifier = Modifier.size(19.dp),
                )
            }
        }
        LinkMenu(entry.info.videoUrl)
    }
}


/** The row's three dots: where the link leads, and the link itself. */
@Composable
private fun LinkMenu(url: String) {
    var open by remember { mutableStateOf(false) }
    val clipboard = LocalClipboardManager.current
    val context = LocalContext.current
    Box {
        IconButton(onClick = { open = true }, modifier = Modifier.size(28.dp)) {
            Icon(
                imageVector = Icons.Outlined.MoreVert,
                contentDescription = stringResource(R.string.show_more_actions),
                tint = MaterialTheme.colorScheme.secondary,
                modifier = Modifier.size(20.dp),
            )
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            OpenLinkMenuItem(url) { open = false }
            DropdownMenuItem(
                text = { Text(stringResource(R.string.copy_link)) },
                onClick = {
                    clipboard.setText(AnnotatedString(url))
                    context.makeToast(R.string.link_copied)
                    open = false
                },
                leadingIcon = {
                    Icon(
                        imageVector = Icons.Outlined.Link,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.tertiary,
                    )
                },
            )
        }
    }
}

@Composable
private fun StatusPill(status: LinkStatus, ok: Color, warn: Color) {
    val (label, color) =
        when (status) {
            LinkStatus.SAVED -> stringResource(R.string.filter_saved) to ok
            LinkStatus.MISSING -> stringResource(R.string.filter_missing) to warn
        }
    Pill(label, color)
}

/** What the queue is doing with this link, in the place of Saved or Missing. */
@Composable
private fun LivePill(live: LiveDownload) {
    val tokens = LocalTrawlTokens.current
    val scheme = MaterialTheme.colorScheme
    when (live.phase) {
        LiveDownload.Phase.QUEUED ->
            Pill(
                if (live.attempt > 0) stringResource(R.string.retrying_count, live.attempt)
                else stringResource(R.string.bubble_queued),
                scheme.secondary,
            )
        LiveDownload.Phase.DOWNLOADING ->
            Pill(live.percent?.let { "$it%" } ?: stringResource(R.string.status_downloading), scheme.primary)
        LiveDownload.Phase.PAUSED -> Pill(stringResource(R.string.status_paused), scheme.secondary)
        LiveDownload.Phase.FAILED -> Pill(stringResource(R.string.bubble_failed), tokens.bad)
    }
}

@Composable
private fun Pill(label: String, color: Color) {
    Text(
        text = label.uppercase(),
        fontSize = 9.sp,
        fontWeight = FontWeight.W700,
        color = color,
        modifier =
            Modifier.clip(RoundedCornerShape(50))
                .background(color.copy(alpha = 0.12f))
                .padding(horizontal = 8.dp, vertical = 3.dp),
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
