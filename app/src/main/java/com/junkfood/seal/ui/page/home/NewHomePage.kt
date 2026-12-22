package com.junkfood.seal.ui.page.home

// Modified by the Trawl project on 2026-08-25 (GPL-3.0 section 5(a)).
// Changes: the 'Seal+' wordmark (and its glowing plus) replaced with Trawl's name.
// Step 9 replaces this block outright with the mockup's brand header.

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.wrapContentSize
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.FileDownload
import androidx.compose.material.icons.outlined.BatteryChargingFull
import androidx.compose.material.icons.outlined.BrokenImage
import androidx.compose.material.icons.outlined.Cancel
import androidx.compose.material.icons.outlined.CalendarToday
import androidx.compose.material.icons.outlined.Chat
import androidx.compose.material.icons.outlined.ContentPaste
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.ExitToApp
import androidx.compose.material.icons.outlined.FileDownload
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material.icons.outlined.HighQuality
import androidx.compose.material.icons.outlined.Image
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.Language
import androidx.compose.material.icons.outlined.Link
import androidx.compose.material.icons.outlined.Menu
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material.icons.outlined.Notifications
import androidx.compose.material.icons.outlined.Pause
import androidx.compose.material.icons.outlined.Person
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material.icons.outlined.PlaylistAdd
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material.icons.outlined.Speed
import androidx.compose.material.icons.outlined.VisibilityOff
import androidx.compose.material.icons.outlined.Storage
import androidx.compose.material.icons.outlined.Timer
import androidx.compose.material.icons.outlined.VideoFile
import androidx.compose.material.icons.outlined.VideoLibrary
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SwipeToDismissBox
import androidx.compose.material3.SwipeToDismissBoxValue
import androidx.compose.material3.rememberSwipeToDismissBoxState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.foundation.layout.offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil3.compose.AsyncImage
import com.junkfood.seal.R
import com.junkfood.seal.database.objects.DownloadedVideoInfo
import com.junkfood.seal.download.DownloaderV2
import com.junkfood.seal.download.Task
import com.junkfood.seal.ui.common.HapticFeedback.slightHapticFeedback
import com.junkfood.seal.ui.common.LocalDarkTheme
import com.junkfood.seal.ui.common.LocalGradientDarkMode
import com.junkfood.seal.ui.common.ThemedIconColors
import com.junkfood.seal.ui.page.downloadv2.UiAction
import com.junkfood.seal.ui.page.downloadv2.configure.Config
import com.junkfood.seal.ui.page.downloadv2.configure.DownloadDialog
import com.junkfood.seal.ui.page.downloadv2.configure.DownloadDialogViewModel
import com.junkfood.seal.ui.page.downloadv2.configure.DirectFormatSheet
import com.junkfood.seal.ui.page.downloadv2.configure.DownloadDialogViewModel.Action
import com.junkfood.seal.ui.page.downloadv2.configure.FormatPage
import com.junkfood.seal.ui.page.downloadv2.configure.PlaylistSelectionPage
import com.junkfood.seal.ui.component.ConfirmButton
import com.junkfood.seal.ui.component.DismissButton
import com.junkfood.seal.ui.component.SealDialog
import com.junkfood.seal.ui.theme.GradientDarkColors
import com.junkfood.seal.util.DatabaseUtil
import com.junkfood.seal.util.DownloadUtil
import androidx.compose.material.icons.outlined.MusicNote
import com.junkfood.seal.ui.page.downloadv2.configure.SaveAudioSheet
import com.junkfood.seal.util.MediaKind
import com.junkfood.seal.util.FileFacts
import com.junkfood.seal.util.shortReason
import com.junkfood.seal.util.FileUtil
import java.io.File
import java.util.Calendar
import com.junkfood.seal.util.toFileSizeText
import com.junkfood.seal.util.getErrorReport
import com.junkfood.seal.util.makeToast
import com.junkfood.seal.util.matchUrlFromClipboard
import com.junkfood.seal.ui.component.SuggestionCard
import com.junkfood.seal.util.HIDE_REDDOT_CARD
import com.junkfood.seal.util.HIDE_KEEP_ALIVE_CARD
import com.junkfood.seal.util.PreferenceUtil.updateBoolean
import androidx.compose.material.icons.outlined.TravelExplore
import com.junkfood.seal.util.BatteryUtil
import com.junkfood.seal.util.PreferenceUtil.getInt
import com.junkfood.seal.util.PreferenceUtil.getLong
import com.junkfood.seal.util.PreferenceUtil.updateLong
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.text.TextStyle
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.spring
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.ExperimentalFoundationApi
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.koin.compose.koinInject
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import com.junkfood.seal.ui.common.LocalFastDownload
import com.junkfood.seal.ui.theme.HaulWash
import com.junkfood.seal.ui.theme.LocalTrawlTokens
import com.junkfood.seal.ui.theme.breathe
import com.junkfood.seal.ui.theme.progressSweep
import com.junkfood.seal.util.PreferenceUtil
import com.junkfood.seal.ui.common.LocalHeaderWordmark
import com.junkfood.seal.ui.common.LocalRememberedQuality
import com.junkfood.seal.ui.common.LocalShowMascot
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.History
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.ui.res.painterResource
import com.junkfood.seal.ui.common.LocalQuickGear
import com.junkfood.seal.ui.common.LocalQuickHistory
import com.junkfood.seal.ui.bubble.BubbleService
import com.junkfood.seal.ui.bubble.BubbleTask
import com.junkfood.seal.ui.bubble.BubbleTasks
import com.junkfood.seal.ui.common.LocalFloatingBubble
import com.junkfood.seal.ui.common.LocalShowRecentSection
import com.junkfood.seal.ui.theme.GlintIcon
import com.junkfood.seal.ui.bubble.BubbleTaskState
import androidx.lifecycle.compose.LifecycleEventEffect
import android.net.Uri
import com.junkfood.seal.ui.page.home.TrawlToolCell
import com.junkfood.seal.ui.component.wasDirect
import com.junkfood.seal.ui.component.ToolBadge
import com.junkfood.seal.ui.component.PlatformBadge
import com.junkfood.seal.util.PreferenceUtil.getBoolean
import com.junkfood.seal.util.DELETE_FILE_WITH_ENTRY
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilledTonalButton
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.sp

/**
 * The fast tray's one-tap options.
 *
 * Three, not five: the point of a fast path is that it is scanned, not read. Anything else
 * is one tap further away behind More, which opens the full configure sheet.
 */
private val TrawlFastQualities = listOf("1080p", "720p", "Audio")

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun NewHomePage(
    modifier: Modifier = Modifier,
    onMenuOpen: () -> Unit = {},
    onNavigateToDownloads: () -> Unit = {},
    onNavigateToLinks: () -> Unit = {},
    onNavigateToSettings: () -> Unit = {},
    onNavigateToBatchUrlImport: () -> Unit = {},
    onNavigateToVideoInfoDownload: () -> Unit = {},
    onNavigateToThumbnailDownload: () -> Unit = {},
    onNavigateToCommentDownload: () -> Unit = {},
    dialogViewModel: DownloadDialogViewModel,
    downloader: DownloaderV2 = koinInject(),
) {
    val view = LocalView.current
    val context = LocalContext.current
    val clipboardManager = LocalClipboardManager.current
    val uriHandler = LocalUriHandler.current
    val activity = context as? Activity
    val scope = rememberCoroutineScope()
    
    var showExitDialog by remember { mutableStateOf(false) }
    var urlText by remember { mutableStateOf("") }
    val keyboardController = LocalSoftwareKeyboardController.current

    // Pre-fill URL from share intent
    val sharedUrl by dialogViewModel.sharedUrlFlow.collectAsState()
    LaunchedEffect(sharedUrl) {
        if (sharedUrl.isNotBlank()) {
            urlText = sharedUrl
            dialogViewModel.consumeSharedUrl()
        }
    }
    
    // Get lifecycle owner
    val lifecycleOwner = androidx.lifecycle.compose.LocalLifecycleOwner.current
    
    // State to track lifecycle and force refresh
    var lifecycleRefreshTrigger by remember { mutableStateOf(0) }
    
    // Monitor lifecycle events to trigger refresh when screen resumes
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                lifecycleRefreshTrigger++
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
        }
    }
    
    // Permission states
    var showNotificationPermissionDialog by remember { mutableStateOf(false) }
    var showBatteryOptimizationDialog by remember { mutableStateOf(false) }
    var permissionsChecked by remember { mutableStateOf(false) }
    
    // Check notification permission
    val hasNotificationPermission = remember(lifecycleRefreshTrigger) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.POST_NOTIFICATIONS
            ) == android.content.pm.PackageManager.PERMISSION_GRANTED
        } else {
            true // Not needed below Android 13
        }
    }
    
    // Check battery optimization
    // NOTE: no cooldown/dismissal flag at all — this reminder should show every single time the
    // app is opened for as long as battery optimization is still not disabled, since disabling
    // it is required for reliable background downloads. There's nothing to remember between
    // launches: shouldPromptBatteryDialog() always reflects the live, real-time system state.
    //
    // This is a directly settable mutableStateOf (not a remember(key) derived value) because we
    // need to refresh it from TWO independent triggers: (1) lifecycleRefreshTrigger on every
    // ON_RESUME, and (2) the battery settings activity-result callback below. #2 exists because
    // on some OEM ROMs, the OS does not commit/propagate the new battery-optimization
    // whitelist state instantly — there can be a short delay between the user picking "No
    // restrictions" in the settings screen and PowerManager.isIgnoringBatteryOptimizations()
    // actually reflecting it. Reading it at the exact instant ON_RESUME fires (right as the
    // user presses back) can race that propagation and read the stale "still restricted" value,
    // which is exactly why the dialog kept reappearing even after the user had correctly fixed
    // the setting. Re-checking again after a short delay closes that race.
    var isBatteryOptimizationDisabled by remember {
        mutableStateOf(BatteryUtil.isIgnoringBatteryOptimizations(context))
    }
    val shouldPromptBatteryDialog = { !isBatteryOptimizationDisabled }

    LaunchedEffect(lifecycleRefreshTrigger) {
        isBatteryOptimizationDisabled = BatteryUtil.isIgnoringBatteryOptimizations(context)
    }

    // The dialog asks for one thing. The moment we have it, the dialog is answered -- no matter
    // which of the several places opened it, and whether the grant arrived through our launcher,
    // a system dialog, or the user going into Settings by themselves. Without this the visibility
    // flag outlived the condition and kept asking for a permission already held.
    LaunchedEffect(isBatteryOptimizationDisabled) {
        if (isBatteryOptimizationDisabled) showBatteryOptimizationDialog = false
    }
    
    // Notification permission launcher - tries system permission first
    // Notification settings launcher - opens app notification settings
    val notificationSettingsLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { /* Permission state will be checked on resume */ }
    
    // Battery optimization launcher. The activity-result callback fires right when the user
    // returns from the OS battery settings screen (whether via back press or completing a
    // system dialog) — we re-check immediately AND again after a short delay (see the NOTE
    // above the isBatteryOptimizationDisabled declaration) to avoid racing a delayed OS-side
    // whitelist update on some OEM ROMs.
    val batteryOptimizationLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) {
        isBatteryOptimizationDisabled = BatteryUtil.isIgnoringBatteryOptimizations(context)
        scope.launch {
            delay(500L)
            isBatteryOptimizationDisabled = BatteryUtil.isIgnoringBatteryOptimizations(context)
        }
    }

    
    // Check permissions on first load
    LaunchedEffect(Unit) {
        if (!permissionsChecked) {
            permissionsChecked = true
            if (!hasNotificationPermission) {
                showNotificationPermissionDialog = true
            } else if (shouldPromptBatteryDialog()) {
                showBatteryOptimizationDialog = true
            }
        }
    }
    
    // Monitor permission state changes to show next dialog when user returns from settings
    LaunchedEffect(hasNotificationPermission, isBatteryOptimizationDisabled) {
        if (permissionsChecked) {
            // If notification dialog was shown and is now dismissed
            if (!showNotificationPermissionDialog && hasNotificationPermission && shouldPromptBatteryDialog()) {
                // Show battery optimization dialog after notification permission is granted
                showBatteryOptimizationDialog = true
            }
        }
    }

    // Re-prompt on every app resume, even when isBatteryOptimizationDisabled's VALUE hasn't
    // changed. NOTE: the effect above only fires when hasNotificationPermission or
    // isBatteryOptimizationDisabled actually CHANGE VALUE — if battery optimization was already
    // restricted before this resume and is STILL restricted after it (the common case: the user
    // dismissed the dialog without touching the setting), the boolean is identical and that
    // effect does not re-run. That silently broke the requirement that this dialog show every
    // single time the app is opened/resumed for as long as the setting is wrong — it only
    // actually resurfaced after a full process restart (which resets permissionsChecked), not on
    // a simple background→foreground resume. Keying directly on lifecycleRefreshTrigger (which
    // increments on every ON_RESUME, regardless of whether the derived booleans changed) closes
    // that gap.
    LaunchedEffect(lifecycleRefreshTrigger) {
        if (permissionsChecked &&
            !showNotificationPermissionDialog &&
            hasNotificationPermission &&
            shouldPromptBatteryDialog()
        ) {
            showBatteryOptimizationDialog = true
        }
    }
    
    // Always-on collection: LaunchedEffect is tied to the composition lifetime (not Android
    // lifecycle), so Room emissions are NEVER missed — not when on the back stack, not when
    // the app is backgrounded, not during navigation transitions. This prevents the stale-card
    // bug where a deletion on VideoListPage wasn't reflected until the process was killed.
    var recentDownloads by remember { mutableStateOf(emptyList<DownloadedVideoInfo>()) }
    LaunchedEffect(Unit) {
        DatabaseUtil.getVisibleDownloadHistoryFlow().collect { list ->
            recentDownloads = list
        }
    }

    // Tracks IDs that have been hidden this session for instant optimistic UI removal
    var localHiddenIds by remember { mutableStateOf(setOf<Int>()) }

    // Purge stale IDs from localHiddenIds once the DB confirms their removal,
    // so a later re-insertion doesn't get incorrectly suppressed.
    LaunchedEffect(recentDownloads) {
        val currentIds = recentDownloads.map { it.id }.toSet()
        localHiddenIds = localHiddenIds.intersect(currentIds)
    }
    
    // Recent means TODAY, and only today.
    //
    // This was `takeLast(5)` over the whole visible history, so "Recent" actually meant "the
    // newest five rows that still exist". Delete or hide one and a row from last week slid up to
    // fill the gap -- which is why the section looked like it was refilling itself out of nowhere.
    // A section that repopulates from the past is not a recent list, it is a truncated history.
    //
    // Dated from the file's mtime, which is the same mechanism LinksHistoryPage uses and for the
    // same reason: the entity has no download-date column, and `downloadTimeMillis` is a DURATION,
    // not a timestamp. A row whose file is gone has no knowable date and is therefore not today's.
    //
    // Stat-ing files is real IO and this list sits on the home screen, so it runs on
    // Dispatchers.IO and only when the history itself changes -- never per recomposition.
    var recentToday by remember { mutableStateOf(emptyList<DownloadedVideoInfo>()) }
    LaunchedEffect(recentDownloads) {
        recentToday =
            withContext(Dispatchers.IO) {
                val startOfDay =
                    Calendar.getInstance()
                        .apply {
                            set(Calendar.HOUR_OF_DAY, 0)
                            set(Calendar.MINUTE, 0)
                            set(Calendar.SECOND, 0)
                            set(Calendar.MILLISECOND, 0)
                        }
                        .timeInMillis
                recentDownloads
                    // Both URL and path, to ensure uniqueness.
                    .distinctBy { it.videoUrl + it.videoPath }
                    .filter { info ->
                        val mtime =
                            runCatching {
                                    val f = File(info.videoPath)
                                    if (f.exists()) f.lastModified() else 0L
                                }
                                .getOrDefault(0L)
                        mtime >= startOfDay
                    }
                    .takeLast(5)
                    .reversed()
            }
    }
    
    // Get active downloads with proper state observation for real-time updates.
    // SnapshotStateMap is a stable reference; derivedStateOf tracks snapshot reads internally.
    val taskStateMap = downloader.getTaskStateMap()

    // Build the set of URLs that currently have an *active* (non-completed) task so we can
    // suppress those entries from the "completed" database section and avoid dual-listing.
    val activeTaskUrls by remember {
        derivedStateOf {
            taskStateMap
                .filter { (_, state) -> state.downloadState !is Task.DownloadState.Completed }
                .keys
                .map { it.url }
                .toSet()
        }
    }

    // Create a comprehensive set of identifiers from recent downloads to avoid duplicates
    val recentDownloadIdentifiers = remember(recentToday) {
        recentToday.flatMap { download ->
            listOf(
                download.videoUrl,
                download.videoPath,
                "${download.videoUrl}|${download.videoPath}"
            )
        }.toSet()
    }

    // Filter active downloads:
    //   • Always show non-completed tasks (running, queued, paused, canceled, error)
    //   • Show completed tasks only if they haven't yet appeared in the recent-downloads DB section
    // Sort order (strict, stable):
    //   1. Running / FetchingInfo   — actively working right now
    //   2. ReadyWithInfo            — info fetched, waiting for a download slot (more advanced than Idle)
    //   3. Idle                     — just queued, nothing started yet
    //   4. Paused                   — user paused
    //   5. Canceled / Error         — terminal but user-visible
    //   6. Completed                — transition state before DB write, shown below
    // Within each group: newer tasks (higher timeCreated) appear first.
    // IMPORTANT: recentDownloadIdentifiers is a plain Set (not snapshot state), so
    // derivedStateOf cannot track it. We pass it as a key to remember() so the
    // derivedStateOf object is recreated (and re-evaluated) whenever the DB-backed
    // identifiers set changes — e.g. when a completed task is flushed to the DB.
    val activeDownloads by remember(recentDownloadIdentifiers) {
        derivedStateOf {
            taskStateMap
                .filter { (task, state) ->
                    val ds = state.downloadState
                    when {
                        ds is Task.DownloadState.Completed -> {
                            val filePath = ds.filePath
                            val taskUrl  = task.url
                            val isInRecent =
                                recentDownloadIdentifiers.contains(taskUrl) ||
                                recentDownloadIdentifiers.contains(filePath) ||
                                recentDownloadIdentifiers.contains("$taskUrl|$filePath")
                            !isInRecent
                        }
                        else -> true
                    }
                }
                .toList()
                .sortedWith(
                    compareBy<Pair<Task, Task.State>> { (_, state) ->
                        downloadStateSortPriority(state.downloadState)
                    }.thenByDescending { (task, _) -> task.timeCreated }
                )
        }
    }

    // Exclude recent-DB entries whose URL still has a live (non-completed) active task so items
    // don't appear in both sections simultaneously during the Running → Completed transition.
    // Also exclude optimistically hidden items so the card vanishes before the DB Flow re-emits.
    val recentFiveDownloadsFiltered = remember(recentToday, activeTaskUrls, localHiddenIds) {
        recentToday.filter { it.videoUrl !in activeTaskUrls && it.id !in localHiddenIds }
    }

    // Prune Completed tasks from the in-memory taskStateMap as soon as their DB row is confirmed
    // present. taskStateMap lives inside the process-scoped DownloaderV2 singleton, so a
    // Completed task otherwise lingers there FOREVER (it's only ever removed via the Active
    // Downloads card's own delete button). If left unpruned and the user later deletes/hides
    // that same item from History or Recent Downloads, the DB row disappears but the stale
    // Completed task does not — so it silently satisfies the "not yet synced to DB" condition
    // in activeDownloads below and gets wrongly resurrected as a ghost card. This only became
    // visible after a fresh process start because enqueueFromBackup() never restores Completed
    // tasks, masking the leak on cold boot. Pruning here, right when we know the DB has taken
    // over as source of truth, closes that gap.
    // Checked against the FULL visible download list (not just the last-5 window used for the
    // Recent Downloads cards) so a task that ages out of the top 5 still gets pruned instead of
    // resurfacing indefinitely.
    val allVisibleIdentifiers = remember(recentDownloads) {
        recentDownloads.flatMap { download ->
            listOf(
                download.videoUrl,
                download.videoPath,
                "${download.videoUrl}|${download.videoPath}"
            )
        }.toSet()
    }
    LaunchedEffect(allVisibleIdentifiers) {
        taskStateMap.entries
            .filter { (task, state) ->
                val downloadState = state.downloadState
                downloadState is Task.DownloadState.Completed &&
                    (allVisibleIdentifiers.contains(task.url) ||
                        allVisibleIdentifiers.contains(downloadState.filePath) ||
                        allVisibleIdentifiers.contains("${task.url}|${downloadState.filePath}"))
            }
            .map { it.key }
            .forEach { task -> downloader.remove(task) }
    }

    // Tell the bubble what still exists.
    //
    // The bubble's list is process-scoped and merges rather than assigns, so it retains finished
    // rows on purpose -- but it had no way to hear that a download had been DELETED. Its publisher
    // only ever describes what is live, and "gone" is not a value that list can carry. So a row
    // the user had already deleted stayed in the panel, and the badge kept counting it, which is
    // the "it still says 5+ but I deleted those" complaint.
    //
    // Reconciling against the visible history plus every registered task closes that gap without
    // giving the bubble its own opinion about what a download is. The age-out is the same idea
    // applied to time rather than deletion: a finished row is worth reading for a few minutes and
    // is clutter after that. Errors survive both, because a failure nobody saw is the one row
    // that has to wait.
    LaunchedEffect(allVisibleIdentifiers, taskStateMap.size) {
        BubbleTasks.reconcile(allVisibleIdentifiers + taskStateMap.keys.map { it.url })
        BubbleTasks.ageOut()
    }

    // Hoisted state for the Spotify-style swipeable download-details sheet: holds the index
    // (within recentFiveDownloadsFiltered) of the card whose details are being viewed, or null
    // when the sheet is closed. Kept as an index (not the item itself) so left/right swipes
    // inside the sheet can move to adjacent list entries.
    var detailsDialogIndex by remember { mutableStateOf<Int?>(null) }
    
    // Handle back press to show exit confirmation
    BackHandler {
        showExitDialog = true
    }
    
    // Notification Permission Dialog
    if (showNotificationPermissionDialog) {
        AlertDialog(
            onDismissRequest = { 
                showNotificationPermissionDialog = false
                if (shouldPromptBatteryDialog()) {
                    showBatteryOptimizationDialog = true
                }
            },
            icon = { 
                Icon(
                    imageVector = Icons.Outlined.Notifications,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(32.dp)
                )
            },
            title = { 
                Text(
                    text = stringResource(R.string.notification_permission_required),
                    style = MaterialTheme.typography.headlineSmall,
                    fontWeight = FontWeight.Bold
                )
            },
            text = { 
                Text(
                    text = stringResource(R.string.notification_permission_desc),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        showNotificationPermissionDialog = false
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                            // Open notification settings directly
                            val intent = Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).apply {
                                putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
                            }
                            notificationSettingsLauncher.launch(intent)
                        }
                    }
                ) {
                    Text(
                        text = stringResource(R.string.grant_permission),
                        fontWeight = FontWeight.SemiBold
                    )
                }
            },
            dismissButton = {
                TextButton(
                    onClick = { 
                        showNotificationPermissionDialog = false
                        if (shouldPromptBatteryDialog()) {
                            showBatteryOptimizationDialog = true
                        }
                    }
                ) {
                    Text(
                        text = stringResource(R.string.skip),
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            },
            containerColor = MaterialTheme.colorScheme.surface,
            tonalElevation = 6.dp
        )
    }
    
    // Battery Optimization Dialog — no dismissal state is persisted, so this simply hides for
    // the current screen visit. It will show again on the next app open/resume as long as
    // battery optimization is still not disabled (see shouldPromptBatteryDialog above).
    if (showBatteryOptimizationDialog) {
        AlertDialog(
            onDismissRequest = {
                showBatteryOptimizationDialog = false
            },
            icon = { 
                Icon(
                    imageVector = Icons.Outlined.BatteryChargingFull,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(32.dp)
                )
            },
            title = { 
                Text(
                    text = stringResource(R.string.battery_configuration),
                    style = MaterialTheme.typography.headlineSmall,
                    fontWeight = FontWeight.Bold
                )
            },
            text = { 
                Column {
                    Text(
                        text = stringResource(R.string.battery_configuration_desc),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    val batteryDescResId = remember {
                        BatteryUtil.getBatterySettingsDescResId(BatteryUtil.getManufacturer())
                    }
                    Text(
                        text = stringResource(batteryDescResId),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.8f)
                    )
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        showBatteryOptimizationDialog = false
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                            // Try each candidate; the OEM screen may resolve and still refuse.
                            val opened =
                                BatteryUtil.launchBatterySettings(context) {
                                    batteryOptimizationLauncher.launch(it)
                                }
                            if (!opened) context.makeToast(R.string.battery_settings_unavailable)
                        }
                    }
                ) {
                    Text(
                        text = stringResource(R.string.open_settings),
                        fontWeight = FontWeight.SemiBold
                    )
                }
            },
            dismissButton = {
                TextButton(
                    onClick = {
                        showBatteryOptimizationDialog = false
                    }
                ) {
                    Text(
                        text = stringResource(R.string.skip),
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            },
            containerColor = MaterialTheme.colorScheme.surface,
            tonalElevation = 6.dp
        )
    }

    // Exit confirmation dialog
    if (showExitDialog) {
        AlertDialog(
            onDismissRequest = { showExitDialog = false },
            icon = { Icon(Icons.Outlined.ExitToApp, contentDescription = null, tint = MaterialTheme.colorScheme.tertiary) },
            title = { Text(stringResource(R.string.exit_app_title)) },
            text = { Text(stringResource(R.string.exit_app_message)) },
            confirmButton = {
                TextButton(
                    onClick = {
                        showExitDialog = false
                        activity?.finish()
                    }
                ) {
                    Text(stringResource(R.string.exit))
                }
            },
            dismissButton = {
                TextButton(onClick = { showExitDialog = false }) {
                    Text(stringResource(R.string.dismiss))
                }
            }
        )
    }
    
    Scaffold(
        // Transparent so the root's ambient wash is visible through this page. Scaffold defaults
        // to an opaque `background`, which is what was hiding it.
        containerColor = Color.Transparent,
        topBar = {
            TopAppBar(
                title = {
                    // The contract's `.appbar .brand`: the mark and the name, not a screen
                    // label. "Home" is what a navigation drawer calls this destination; the bar
                    // above it should say what APP you are in, which is the question someone
                    // arriving from a share sheet actually has.
                    // Only while the big wordmark below is switched off: two at once said the
                    // name twice on one screen.
                    if (!LocalHeaderWordmark.current) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            // Same press glint as the home wordmark. The bar's mark is the one
                            // piece of the app's identity that is on screen at every scroll
                            // position, so it is the one most worth making answer a finger.
                            GlintIcon(
                                painter = painterResource(R.drawable.trawl_mark),
                                contentDescription = null,
                                size = 22.dp,
                                tint = MaterialTheme.colorScheme.primary,
                            )
                            Text(
                                text = stringResource(R.string.app_name),
                                style = MaterialTheme.typography.titleLarge,
                            )
                        }
                    }
                },
                navigationIcon = {
                    IconButton(onClick = onMenuOpen) {
                        Icon(
                            painter = painterResource(R.drawable.ic_switcher),
                            contentDescription = stringResource(R.string.switch_window),
                            tint = MaterialTheme.colorScheme.primary,
                        )
                    }
                },
                actions = {
                    if (LocalQuickHistory.current) {
                        IconButton(onClick = onNavigateToLinks) {
                            Icon(
                                imageVector = Icons.Outlined.History,
                                contentDescription = stringResource(R.string.links_history),
                                tint = MaterialTheme.colorScheme.primary,
                            )
                        }
                    }
                    // Off by default: he asked for the gear gone from the bar, with an opt-in to
                    // put it back. Restored, it opens the switcher and moves to Settings so the
                    // shortcut still reads as the same navigation, just faster.
                    if (LocalQuickGear.current) {
                        IconButton(onClick = onNavigateToSettings) {
                            Icon(
                                imageVector = Icons.Outlined.Settings,
                                contentDescription = stringResource(R.string.settings),
                                tint = MaterialTheme.colorScheme.primary,
                            )
                        }
                    }
                    IconButton(onClick = onNavigateToDownloads) {
                        Icon(
                            imageVector = Icons.Outlined.FileDownload,
                            contentDescription = stringResource(R.string.downloads_history),
                            tint = MaterialTheme.colorScheme.primary,
                        )
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = Color.Transparent
                )
            )
        },
    ) { paddingValues ->
        // The bubble follows the downloads. Nothing started the service before, so it never
        // appeared during a download no matter what the setting said. Once started it is a
        // foreground service and survives the app going to the background, which is the point.
        val bubbleOn = LocalFloatingBubble.current
        LaunchedEffect(activeDownloads, bubbleOn) {
            val live =
                activeDownloads.map { (task, state) ->
                    val ds = state.downloadState
                    BubbleTask(
                        id = task.id,
                        // Carried so BubbleTasks.reconcile can ask whether this download still
                        // exists. Rows are keyed by task id; history is keyed by URL.
                        url = task.url,
                        // The URL is the fallback, not "Unknown": before yt-dlp has resolved the
                        // page there is no title yet, and the link is at least the thing the
                        // user just pasted.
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
                                // Canceled offers the same verb as paused in this app's own
                                // task card, so it reads as the same thing here.
                                is Task.DownloadState.Paused,
                                is Task.DownloadState.Canceled -> BubbleTaskState.PAUSED
                                is Task.DownloadState.Error -> BubbleTaskState.ERROR
                                is Task.DownloadState.Completed -> BubbleTaskState.DONE
                                else -> BubbleTaskState.QUEUED
                            },
                        detail =
                            (ds as? Task.DownloadState.Running)?.progressText?.let(
                                ::bubbleDetail
                            ) ?: "",
                        // Only a completed task has somewhere to go. Null for everything else,
                        // which is what the row uses to decide whether it is tappable.
                        filePath = (ds as? Task.DownloadState.Completed)?.filePath,
                    )
                }
            BubbleTasks.publish(live)
            if (bubbleOn && live.isNotEmpty()) BubbleService.start(context)
            // NOTHING STOPS THE BUBBLE HERE ANY MORE.
            //
            // It used to tear itself down as soon as `live` emptied, exempting only a bubble the
            // user had summoned by hand. But the queue drains the instant the last download
            // finishes, so the window vanished at exactly the moment it had something worth
            // reading -- the finished row, and the tap that opens the file. A downloader's
            // floating window that disappears when the download completes is backwards.
            //
            // Every bubble is now a tool: it lives until it is dragged to the dismiss target,
            // hidden from the panel, or turned off in Settings. Those three are the only exits,
            // and they are all deliberate.
        }

        // Read before entering LazyListScope: `item {}` bodies are composable but the builder
        // lambda around them is not, so a CompositionLocal cannot be read at that level.
        var hideRedDot by remember { mutableStateOf(HIDE_REDDOT_CARD.getBoolean()) }
        var hideKeepAlive by remember {
            mutableStateOf(
                HIDE_KEEP_ALIVE_CARD.getBoolean() || BatteryUtil.keepAliveSteps().isEmpty()
            )
        }
        val showWordmark = LocalHeaderWordmark.current
        val showRecentSection = LocalShowRecentSection.current
        val showMascot = LocalShowMascot.current
        val fastEnabled = LocalFastDownload.current
        val rememberedQuality = LocalRememberedQuality.current

        Box(Modifier.fillMaxSize()) {
            // Rises while a download is running; the wash is part of the download effects, not
            // the ambient set, so it obeys its own toggle.
            HaulWash(active = activeDownloads.isNotEmpty())
        }

        LazyColumn(
            modifier = modifier
                .fillMaxSize()
                .padding(paddingValues),
            contentPadding = PaddingValues(horizontal = 20.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            // Brand lockup. Default on, switchable off -- off hands the whole first screen to
            // the URL field, which is what someone who opens this app to paste a link wants.
            if (showWordmark) {
                item { TrawlBrandHead(showMascot = showMascot) }
            }

            
            // URL Input Field with Download Button
            item {
                val go: () -> Unit = {
                    // An empty field starts from the clipboard, which is what the plus button did.
                    val target =
                        urlText.ifBlank {
                            clipboardManager.getText()?.text?.let {
                                context.matchUrlFromClipboard(it)
                            }.orEmpty()
                        }
                    if (target.isNotBlank()) {
                        view.slightHapticFeedback()
                        dialogViewModel.postAction(Action.ShowSheet(listOf(target)))
                        urlText = ""
                        keyboardController?.hide()
                    } else {
                        context.makeToast(R.string.url_empty)
                    }
                }
                TrawlUrlSection(
                    value = urlText,
                    onValueChange = { urlText = it },
                    fastEnabled = fastEnabled,
                    onToggleFast = { PreferenceUtil.switchFastDownload() },
                    onPaste = {
                        val clipText = clipboardManager.getText()?.text
                        if (clipText != null) {
                            context.matchUrlFromClipboard(clipText)?.let { url ->
                                urlText = url
                                context.makeToast(R.string.paste_msg)
                            } ?: context.makeToast(R.string.paste_fail_msg)
                        }
                    },
                    onGo = go,
                    qualities = TrawlFastQualities,
                    rememberedQuality = rememberedQuality,
                    onQuickDownload = { quality ->
                        // A one-tap download still needs a link. Reading the clipboard here is
                        // the whole fast path: paste and quality in a single gesture.
                        PreferenceUtil.modifyRememberedQuality(quality)
                        val target =
                            urlText.ifBlank {
                                clipboardManager.getText()?.text?.let {
                                    context.matchUrlFromClipboard(it)
                                }.orEmpty()
                            }
                        if (target.isBlank()) {
                            context.makeToast(R.string.url_empty)
                        } else {
                            view.slightHapticFeedback()
                            dialogViewModel.postAction(Action.ShowSheet(listOf(target)))
                            urlText = ""
                        }
                    },
                    onMore = go,
                )
            }

            // The four tools as one labelled surface. The inherited row was icon-only, which
            // turned four distinct capabilities into four glyphs nobody could tell apart.
            item {
                // Re-checked on every resume: "Display over other apps" is granted in Settings,
                // in another app, so a one-time check would leave this dead immediately after the
                // user granted it.
                var overlayAllowed by remember {
                    mutableStateOf(BubbleService.canDrawOverlays(context))
                }
                LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
                    overlayAllowed = BubbleService.canDrawOverlays(context)
                }
                TrawlToolStrip(
                    cells =
                        listOf(
                            TrawlToolCell(
                                painter = rememberVectorPainter(Icons.Outlined.PlaylistAdd),
                                label = stringResource(R.string.tool_batch),
                                onClick = onNavigateToBatchUrlImport,
                            ),
                            TrawlToolCell(
                                painter = rememberVectorPainter(Icons.Outlined.Image),
                                label = stringResource(R.string.tool_thumbnail),
                                onClick = onNavigateToThumbnailDownload,
                            ),
                            TrawlToolCell(
                                painter = rememberVectorPainter(Icons.Outlined.Description),
                                label = stringResource(R.string.tool_info),
                                onClick = onNavigateToVideoInfoDownload,
                            ),
                            TrawlToolCell(
                                painter = rememberVectorPainter(Icons.Outlined.Chat),
                                label = stringResource(R.string.tool_comments),
                                onClick = onNavigateToCommentDownload,
                            ),
                            TrawlToolCell(
                                // The app's own mark, not a generic PiP glyph: this cell floats
                                // TRAWL over other apps, and the mark says which app that is.
                                painter = painterResource(R.drawable.trawl_mark),
                                label = stringResource(R.string.tool_float),
                                active = BubbleService.isRunning,
                                onClick = {
                                    view.slightHapticFeedback()
                                    when {
                                        !overlayAllowed ->
                                            runCatching {
                                                context.startActivity(
                                                    Intent(
                                                            Settings
                                                                .ACTION_MANAGE_OVERLAY_PERMISSION,
                                                            Uri.parse(
                                                                "package:${context.packageName}"
                                                            ),
                                                        )
                                                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                                                )
                                            }
                                        BubbleService.isRunning -> BubbleService.stop(context)
                                        // Summoned by hand, so it outlives the queue.
                                        else -> BubbleService.start(context, summoned = true)
                                    }
                                },
                            ),
                        )
                )
            }
            

            if (!hideKeepAlive) {
                item(key = "keep-alive") {
                    SuggestionCard(
                        icon = Icons.Outlined.BatteryChargingFull,
                        title = stringResource(R.string.keep_alive_title),
                        steps = BatteryUtil.keepAliveSteps().map { stringResource(it) },
                        action = stringResource(R.string.open_settings),
                        onAction = {
                            BatteryUtil.openKeepAliveSettings(context)
                            HIDE_KEEP_ALIVE_CARD.updateBoolean(true)
                            hideKeepAlive = true
                        },
                        dismiss = stringResource(R.string.not_now),
                        onDismiss = {
                            HIDE_KEEP_ALIVE_CARD.updateBoolean(true)
                            hideKeepAlive = true
                        },
                    )
                }
            }

            // Recent Downloads Section - combines both active and completed.
            // Use activeDownloads (not taskStateMap) so the header hides correctly when all
            // tasks are Completed and already present in the DB-backed section.
            // The completed half of this section obeys the Settings switch; a download that is
            // still RUNNING does not. Hiding work in progress would leave the app looking idle
            // while it was busy, which is a different bug from the one the switch is for.
            val showCompletedRecent = showRecentSection && recentFiveDownloadsFiltered.isNotEmpty()
            if (activeDownloads.isNotEmpty() || showCompletedRecent) {
                item {
                    val failed =
                        activeDownloads.count { (_, state) ->
                            state.downloadState is Task.DownloadState.Error
                        }
                    TrawlSectionHead(
                        title = stringResource(R.string.recent),
                        urgentActionLabel =
                            if (failed > 0) stringResource(R.string.retry_all_failed, failed)
                            else null,
                        onUrgentAction = {
                            view.slightHapticFeedback()
                            downloader.retryAllFailed()
                        },
                        actionLabel = stringResource(R.string.all_links),
                        onAction = onNavigateToLinks,
                        // Bulk version of the swipe-right verb. Session-local, exactly like the
                        // per-card hide -- it clears the section without touching a file or a
                        // history row, both of which remain in All links.
                        secondaryActionLabel =
                            if (showCompletedRecent) stringResource(R.string.hide_all) else null,
                        onSecondaryAction =
                            if (showCompletedRecent) {
                                {
                                    view.slightHapticFeedback()
                                    localHiddenIds =
                                        localHiddenIds +
                                            recentFiveDownloadsFiltered.map { it.id }.toSet()
                                }
                            } else null,
                    )
                }
            }
            
            // Show active downloads first
            if (activeDownloads.isNotEmpty()) {
                items(
                    items = activeDownloads,
                    key = { (task, _) -> task.id }
                ) { (task, state) ->
                    var showDetailsDialog by remember { mutableStateOf(false) }
                    var detailsTask by remember { mutableStateOf<Task?>(null) }
                    var detailsState by remember { mutableStateOf<Task.State?>(null) }
                    var showActiveDeleteDialog by remember { mutableStateOf(false) }
                    
                    ActiveDownloadCard(
                        task = task,
                        state = state,
                        onAction = { action ->
                            view.slightHapticFeedback()
                            when (action) {
                                UiAction.Pause -> downloader.pause(task)
                                UiAction.Cancel -> downloader.cancel(task)
                                UiAction.Delete -> showActiveDeleteDialog = true
                                UiAction.Resume -> downloader.resume(task)
                                UiAction.Retry -> downloader.restart(task)
                                is UiAction.CopyErrorReport -> {
                                    clipboardManager.setText(
                                        AnnotatedString(getErrorReport(action.throwable, task.url))
                                    )
                                    context.makeToast(R.string.error_copied)
                                }
                                is UiAction.CopyVideoURL -> {
                                    clipboardManager.setText(AnnotatedString(task.url))
                                    context.makeToast(R.string.link_copied)
                                }
                                UiAction.ShowDetails -> {
                                    detailsTask = task
                                    detailsState = state
                                    showDetailsDialog = true
                                }
                                is UiAction.OpenFile -> {
                                    action.filePath?.let {
                                        FileUtil.openFile(path = it) { 
                                            context.makeToast(R.string.file_unavailable) 
                                        }
                                    }
                                }
                                is UiAction.OpenThumbnailURL -> {
                                    uriHandler.openUri(action.url)
                                }
                                is UiAction.OpenVideoURL -> {
                                    uriHandler.openUri(action.url)
                                }
                                is UiAction.ShareFile -> {
                                    val shareTitle = context.getString(R.string.share)
                                    FileUtil.createIntentForSharingFile(action.filePath)?.let {
                                        context.startActivity(Intent.createChooser(it, shareTitle))
                                    }
                                }
                            }
                        }
                    )
                    
                    if (showDetailsDialog && detailsTask != null && detailsState != null) {
                        DownloadDetailsDialog(
                            task = detailsTask!!,
                            state = detailsState!!,
                            onDismiss = { showDetailsDialog = false }
                        )
                    }

                    if (showActiveDeleteDialog) {
                        val deleteTitle = state.viewState.title.ifBlank { task.url }
                        SealDialog(
                            onDismissRequest = { showActiveDeleteDialog = false },
                            title = { Text(text = stringResource(R.string.delete_info)) },
                            icon = {
                                Icon(
                                    Icons.Outlined.Delete,
                                    null,
                                    tint = MaterialTheme.colorScheme.tertiary
                                )
                            },
                            text = {
                                Text(
                                    modifier = Modifier.fillMaxWidth().padding(horizontal = 24.dp),
                                    text = stringResource(R.string.delete_info_msg).format(deleteTitle),
                                )
                            },
                            confirmButton = {
                                ConfirmButton {
                                    showActiveDeleteDialog = false
                                    scope.launch(Dispatchers.IO) {
                                        val videoId = state.videoInfo?.id
                                        val baseName =
                                            state.videoInfo?.title?.ifBlank { deleteTitle }
                                                ?: deleteTitle
                                        FileUtil.deleteTempFilesForTask(baseName, videoId)
                                        downloader.remove(task)
                                    }
                                }
                            },
                            dismissButton = { DismissButton { showActiveDeleteDialog = false } },
                        )
                    }
                }
            }
            
            // One card for the list, under the failures, never one per failure.
            if (!hideRedDot && activeDownloads.any { it.second.downloadState is Task.DownloadState.Error }) {
                item(key = "reddot") {
                    SuggestionCard(
                        icon = Icons.Outlined.TravelExplore,
                        title = stringResource(R.string.reddot_title),
                        text = stringResource(R.string.reddot_text),
                        action = stringResource(R.string.reddot_action),
                        onAction = { uriHandler.openUri(REDDOT_URL) },
                        dismiss = stringResource(R.string.dont_show_again),
                        onDismiss = {
                            HIDE_REDDOT_CARD.updateBoolean(true)
                            hideRedDot = true
                        },
                    )
                }
            }

            // Show recent completed downloads
            if (showCompletedRecent) {
                items(
                    items = recentFiveDownloadsFiltered,
                    key = { it.id }
                ) { downloadInfo ->
                    var showRecentDeleteDialog by remember { mutableStateOf(false) }
                    // Seeded from the preference so the last answer is the default, and kept in
                    // state so ticking it inside the dialog takes effect immediately.
                    var alsoDeleteFile by remember {
                        mutableStateOf(DELETE_FILE_WITH_ENTRY.getBoolean())
                    }

                    // Left deletes, right hides -- the two verbs the card already had behind a
                    // menu, promoted to gestures because clearing the section was the single most
                    // repeated thing here and it cost three taps a row.
                    val dismissState = rememberSwipeToDismissBoxState()
                    LaunchedEffect(dismissState.currentValue) {
                        when (dismissState.currentValue) {
                            SwipeToDismissBoxValue.EndToStart -> {
                                view.slightHapticFeedback()
                                showRecentDeleteDialog = true
                                // Delete asks first, and the answer can be no -- so the card is
                                // put back rather than left sitting off-screen awaiting a verdict.
                                dismissState.reset()
                            }
                            SwipeToDismissBoxValue.StartToEnd -> {
                                view.slightHapticFeedback()
                                localHiddenIds = localHiddenIds + downloadInfo.id
                                scope.launch(Dispatchers.IO) {
                                    DatabaseUtil.hideItem(downloadInfo)
                                }
                            }
                            else -> {}
                        }
                    }

                    SwipeToDismissBox(
                        state = dismissState,
                        enableDismissFromEndToStart = true,
                        enableDismissFromStartToEnd = true,
                        backgroundContent = {
                            RecentSwipeBackground(target = dismissState.targetValue)
                        },
                    ) {
                    RecentDownloadCard(
                        downloadInfo = downloadInfo,
                        refreshKey = lifecycleRefreshTrigger,
                        onClick = {
                            FileUtil.openFile(downloadInfo.videoPath) {
                                context.makeToast(R.string.file_unavailable)
                            }
                        },
                        onShare = {
                            view.slightHapticFeedback()
                            val shareTitle = context.getString(R.string.share)
                            FileUtil.createIntentForSharingFile(downloadInfo.videoPath)?.let {
                                context.startActivity(Intent.createChooser(it, shareTitle))
                            }
                        },
                        onCopyLink = {
                            view.slightHapticFeedback()
                            clipboardManager.setText(AnnotatedString(downloadInfo.videoUrl))
                            context.makeToast(R.string.link_copied)
                        },
                        onShowDetails = {
                            view.slightHapticFeedback()
                            val idx = recentFiveDownloadsFiltered.indexOfFirst { it.id == downloadInfo.id }
                            detailsDialogIndex = if (idx >= 0) idx else 0
                        },
                        onDelete = {
                            view.slightHapticFeedback()
                            showRecentDeleteDialog = true
                        },
                        onHide = {
                            view.slightHapticFeedback()
                            // Optimistically remove from UI immediately, then persist to DB
                            localHiddenIds = localHiddenIds + downloadInfo.id
                            scope.launch(Dispatchers.IO) {
                                DatabaseUtil.hideItem(downloadInfo)
                            }
                        }
                    )
                    }

                    if (showRecentDeleteDialog) {
                        SealDialog(
                            onDismissRequest = { showRecentDeleteDialog = false },
                            title = { Text(text = stringResource(R.string.delete_info)) },
                            icon = {
                                Icon(
                                    Icons.Outlined.Delete,
                                    null,
                                    tint = MaterialTheme.colorScheme.tertiary
                                )
                            },
                            text = {
                                Column(modifier = Modifier.fillMaxWidth()) {
                                    Text(
                                        modifier =
                                            Modifier.fillMaxWidth()
                                                .padding(horizontal = 24.dp),
                                        text =
                                            stringResource(R.string.delete_info_msg)
                                                .format(downloadInfo.videoTitle),
                                    )
                                    // The whole row toggles, not just the box -- a 20dp target
                                    // beside a full-width label is a hit test people lose.
                                    Row(
                                        modifier =
                                            Modifier.fillMaxWidth()
                                                .padding(top = 14.dp)
                                                .clip(RoundedCornerShape(12.dp))
                                                .clickable {
                                                    alsoDeleteFile = !alsoDeleteFile
                                                    PreferenceUtil.updateValue(
                                                        DELETE_FILE_WITH_ENTRY,
                                                        alsoDeleteFile,
                                                    )
                                                }
                                                .padding(
                                                    horizontal = 18.dp,
                                                    vertical = 4.dp,
                                                ),
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        Checkbox(
                                            checked = alsoDeleteFile,
                                            onCheckedChange = {
                                                alsoDeleteFile = it
                                                PreferenceUtil.updateValue(
                                                    DELETE_FILE_WITH_ENTRY,
                                                    it,
                                                )
                                            },
                                        )
                                        Text(
                                            text = stringResource(R.string.delete_file_too),
                                            style = MaterialTheme.typography.bodyMedium,
                                            modifier = Modifier.padding(start = 4.dp),
                                        )
                                    }
                                }
                            },
                            confirmButton = {
                                ConfirmButton {
                                    showRecentDeleteDialog = false
                                    localHiddenIds = localHiddenIds + downloadInfo.id
                                    scope.launch(Dispatchers.IO) {
                                        val baseName =
                                            File(downloadInfo.videoPath)
                                                .nameWithoutExtension
                                                .ifEmpty { downloadInfo.videoTitle }
                                        FileUtil.deleteTempFilesForTask(baseName, downloadInfo.videoId)
                                        DatabaseUtil.deleteInfoList(
                                            infoList = listOf(downloadInfo),
                                            deleteFile = alsoDeleteFile,
                                        )
                                    }
                                }
                            },
                            dismissButton = { DismissButton { showRecentDeleteDialog = false } },
                        )
                    }
                }
            }
            
            // Bottom spacing
            if (showMascot) {
                item { TrawlEndFish() }
            }

            item {
                Spacer(modifier = Modifier.height(16.dp))
            }
        }
    }

    // Spotify-style swipeable details sheet for recent downloads. A single sheet instance is
    // shared across all cards; detailsDialogIndex tracks which item (by position in
    // recentFiveDownloadsFiltered) is currently shown, so left/right swipes just move the index.
    detailsDialogIndex?.let { index ->
        // The underlying list is a live Flow and can shrink while the sheet is open (e.g. the
        // user deletes/hides the item they're viewing). Clamp to the last valid index, or close
        // the sheet entirely if nothing is left to show.
        if (recentFiveDownloadsFiltered.isEmpty()) {
            detailsDialogIndex = null
        } else {
            val safeIndex = index.coerceIn(0, recentFiveDownloadsFiltered.lastIndex)
            RecentDownloadDetailsDialog(
                downloadInfoList = recentFiveDownloadsFiltered,
                initialIndex = safeIndex,
                onDismiss = { detailsDialogIndex = null }
            )
        }
    }
}

private const val REDDOT_URL = "https://github.com/uukjtisa/reddot#installing-it"

/**
 * What sits behind a Recent card mid-swipe.
 *
 * Colour and icon both track the direction, so the gesture says which verb it is committing to
 * before it commits -- a swipe that looked identical either way would make "delete" and "hide"
 * a coin toss.
 */
@Composable
private fun RecentSwipeBackground(target: SwipeToDismissBoxValue) {
    val deleting = target == SwipeToDismissBoxValue.EndToStart
    val container by
        animateColorAsState(
            when (target) {
                SwipeToDismissBoxValue.EndToStart -> MaterialTheme.colorScheme.errorContainer
                SwipeToDismissBoxValue.StartToEnd -> MaterialTheme.colorScheme.secondaryContainer
                else -> MaterialTheme.colorScheme.surfaceContainer
            },
            label = "recentSwipeBg",
        )
    Box(
        Modifier.fillMaxSize().clip(RoundedCornerShape(16.dp)).background(container),
        contentAlignment = if (deleting) Alignment.CenterEnd else Alignment.CenterStart,
    ) {
        if (target != SwipeToDismissBoxValue.Settled) {
            Icon(
                imageVector = if (deleting) Icons.Outlined.Delete else Icons.Outlined.VisibilityOff,
                contentDescription =
                    stringResource(if (deleting) R.string.delete else R.string.hide),
                tint =
                    if (deleting) MaterialTheme.colorScheme.onErrorContainer
                    else MaterialTheme.colorScheme.onSecondaryContainer,
                modifier = Modifier.padding(horizontal = 22.dp).size(24.dp),
            )
        }
    }
}

@Composable
fun RecentDownloadCard(
    downloadInfo: DownloadedVideoInfo,
    onClick: () -> Unit,
    onShare: () -> Unit,
    onCopyLink: () -> Unit,
    onShowDetails: () -> Unit,
    onDelete: () -> Unit,
    onHide: () -> Unit = {},
    refreshKey: Int = 0,
    modifier: Modifier = Modifier
) {
    val isDarkTheme = LocalDarkTheme.current.isDarkTheme()
    val isGradientDark = LocalGradientDarkMode.current
    var showMenu by remember { mutableStateOf(false) }
    var showSaveAudio by remember { mutableStateOf(false) }
    if (showSaveAudio) SaveAudioSheet(downloadInfo) { showSaveAudio = false }
    // Use produceState so fileExists is re-checked on every recomposition trigger (refreshKey
    // changes on ON_RESUME), and also whenever the video path itself changes.
    val fileExists by produceState(initialValue = java.io.File(downloadInfo.videoPath).exists(), key1 = downloadInfo.videoPath, key2 = refreshKey) {
        value = java.io.File(downloadInfo.videoPath).exists()
    }
    val cardContext = LocalContext.current
    val facts by produceState<FileFacts?>(null, downloadInfo.videoPath, refreshKey) {
        value = withContext(Dispatchers.IO) { FileFacts.of(downloadInfo.videoPath) }
    }

    Card(
        modifier = modifier
            .fillMaxWidth()
            .alpha(if (fileExists) 1f else 0.55f)
            .clickable(onClick = onClick),
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(
            containerColor = if (isGradientDark && isDarkTheme) {
                MaterialTheme.colorScheme.surfaceVariant
            } else {
                MaterialTheme.colorScheme.surfaceVariant
            }
        )
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            // Thumbnail
            AsyncImage(
                model = downloadInfo.thumbnailUrl,
                contentDescription = null,
                modifier = Modifier
                    .size(60.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(MaterialTheme.colorScheme.surfaceVariant),
                contentScale = ContentScale.Crop
            )
            
            // Content
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Text(
                    text = downloadInfo.videoTitle,
                    style = MaterialTheme.typography.bodyLarge,
                    fontWeight = FontWeight.Medium,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
                
                // Where it came from, and how it was fetched. The second is the point of this
                // fork, so it should be visible on the card rather than only in the docs.
                Row(
                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    PlatformBadge(url = downloadInfo.videoUrl)
                    ToolBadge(direct = wasDirect(downloadInfo.extractor))
                }

                Row(
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    if (fileExists) {
                        Text(
                            text = facts?.line(cardContext)?.ifBlank { null }
                                ?: stringResource(R.string.completed),
                            style = MaterialTheme.typography.bodySmall,
                            color = if (isGradientDark && isDarkTheme) {
                                LocalTrawlTokens.current.ok
                            } else {
                                MaterialTheme.colorScheme.primary
                            },
                            fontWeight = FontWeight.Medium
                        )
                    } else {
                        Icon(
                            imageVector = Icons.Outlined.BrokenImage,
                            contentDescription = null,
                            modifier = Modifier.size(14.dp),
                            tint = MaterialTheme.colorScheme.error
                        )
                        Text(
                            text = stringResource(R.string.file_unavailable),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error,
                            fontWeight = FontWeight.Medium
                        )
                    }
                }
            }
            
            // More button with dropdown menu
            Box(modifier = Modifier.wrapContentSize(Alignment.TopEnd)) {
                IconButton(onClick = { showMenu = true }) {
                    Icon(
                        imageVector = Icons.Outlined.MoreVert,
                        contentDescription = "More options",
                        tint = MaterialTheme.colorScheme.secondary
                    )
                }
                
                DropdownMenu(
                    expanded = showMenu,
                    onDismissRequest = { showMenu = false }
                ) {
                    DropdownMenuItem(
                        text = { Text(stringResource(R.string.details)) },
                        onClick = {
                            onShowDetails()
                            showMenu = false
                        },
                        leadingIcon = {
                            Icon(
                                imageVector = Icons.Outlined.Info,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.secondary
                            )
                        }
                    )
                    if (fileExists && facts?.kind == MediaKind.VIDEO) {
                        DropdownMenuItem(
                            text = { Text(stringResource(R.string.save_as_audio)) },
                            onClick = {
                                showSaveAudio = true
                                showMenu = false
                            },
                            leadingIcon = {
                                Icon(
                                    imageVector = Icons.Outlined.MusicNote,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.secondary
                                )
                            }
                        )
                    }
                    DropdownMenuItem(
                        text = { Text(stringResource(R.string.share)) },
                        onClick = {
                            onShare()
                            showMenu = false
                        },
                        leadingIcon = {
                            Icon(
                                imageVector = Icons.Outlined.Share,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.secondary
                            )
                        }
                    )
                    DropdownMenuItem(
                        text = { Text(stringResource(R.string.copy_link)) },
                        onClick = {
                            onCopyLink()
                            showMenu = false
                        },
                        leadingIcon = {
                            Icon(
                                imageVector = Icons.Outlined.Link,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.tertiary
                            )
                        }
                    )
                    DropdownMenuItem(
                        text = { Text(stringResource(R.string.hide)) },
                        onClick = {
                            onHide()
                            showMenu = false
                        },
                        leadingIcon = {
                            Icon(
                                imageVector = Icons.Outlined.VisibilityOff,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    )
                    DropdownMenuItem(
                        text = { Text(stringResource(R.string.delete)) },
                        onClick = {
                            onDelete()
                            showMenu = false
                        },
                        leadingIcon = {
                            Icon(
                                imageVector = Icons.Outlined.Delete,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.tertiary
                            )
                        }
                    )
                }
            }
        }
    }
}


/**
 * The one useful fragment of a yt-dlp progress line, for a 300dp panel row.
 *
 * A line reads "45.3% of 10.00MiB at 2.50MiB/s ETA 00:03". The percentage is already the row's
 * progress bar and its own label, so repeating it wastes the space; the speed is the part that
 * answers "is this moving?". Falls back to the total size when there is no speed yet, and to
 * nothing at all rather than to a half-parsed string.
 */
private fun bubbleDetail(progressText: String): String {
    if (progressText.isBlank()) return ""
    Regex("""at\s+([\d.]+\s*\S+/s)""").find(progressText)?.let { return it.groupValues[1] }
    Regex("""of\s+([\d.]+\s*\S+)""").find(progressText)?.let { return it.groupValues[1] }
    return ""
}

@Composable
fun ActiveDownloadCard(
    task: Task,
    state: Task.State,
    onAction: (UiAction) -> Unit,
    modifier: Modifier = Modifier
) {
    val isDarkTheme = LocalDarkTheme.current.isDarkTheme()
    val isGradientDark = LocalGradientDarkMode.current
    var showMenu by remember { mutableStateOf(false) }
    
    val downloadState = state.downloadState
    val progress = when (downloadState) {
        is Task.DownloadState.Running -> downloadState.progress
        is Task.DownloadState.Paused -> downloadState.progress ?: -1f
        is Task.DownloadState.Canceled -> downloadState.progress ?: -1f
        else -> 0f
    }
    
    // Parse progress text to determine download phase
    val progressText = if (downloadState is Task.DownloadState.Running) downloadState.progressText else ""
    val context = androidx.compose.ui.platform.LocalContext.current
    
    // Track download state: format info -> video download -> audio download -> merging
    var hasSeenFormatInfo by remember { mutableStateOf(false) }
    var hasSeenVideoComplete by remember { mutableStateOf(false) }
    var currentPhase by remember { mutableStateOf("downloading") }
    
    // Determine phase based on progressText patterns
    // NOTE: DownloaderV2 strips the "[download] " prefix before storing progressText,
    // so download progress lines look like "45.3% of 10.00MiB at 2.50MiB/s ETA 00:03"
    // or "100% of 10.00MiB in 00:04". We detect them by looking for the % sign with digits.
    val downloadPhase = when {
        // Merging phase — [Merger] prefix is NOT stripped
        progressText.contains("[Merger]", ignoreCase = true) ||
        progressText.contains("Merging formats", ignoreCase = true) -> {
            currentPhase = "merging"
            hasSeenVideoComplete = false
            hasSeenFormatInfo = false
            "merging"
        }
        // Format info line — [info] prefix is NOT stripped
        progressText.contains("[info]", ignoreCase = true) && progressText.contains("format", ignoreCase = true) -> {
            hasSeenFormatInfo = true
            hasSeenVideoComplete = false
            currentPhase = "downloading"
            "downloading"
        }
        // Download progress lines — "[download]" prefix stripped; match % pattern instead
        progressText.matches(Regex("""^\d+(\.\d+)?%.*""")) || progressText.contains("% of ") -> {
            when {
                // 100% completion — video stream done, audio stream is next
                (progressText.startsWith("100%") || progressText.contains("100% of ")) && !hasSeenVideoComplete -> {
                    hasSeenVideoComplete = true
                    currentPhase = "video"
                    "video"
                }
                // After video complete, any download progress is the audio stream
                hasSeenVideoComplete -> {
                    currentPhase = "audio"
                    "audio"
                }
                // Before any 100% seen, first stream is always video
                hasSeenFormatInfo -> {
                    currentPhase = "video"
                    "video"
                }
                else -> {
                    currentPhase = "downloading"
                    "downloading"
                }
            }
        }
        // Post-download file operations — maintain current phase
        progressText.contains("Deleting original file", ignoreCase = true) ||
        progressText.contains("[Metadata]", ignoreCase = true) ||
        progressText.contains("[MoveFiles]", ignoreCase = true) -> {
            currentPhase
        }
        // yt-dlp re-outputs [youtube] / "Downloading webpage" lines between streams.
        // In Running state we are always downloading (FetchingInfo state handles the fetch phase).
        progressText.contains("[youtube]", ignoreCase = true) ||
        progressText.contains("Downloading webpage", ignoreCase = true) ||
        progressText.contains("Downloading player", ignoreCase = true) -> {
            if (hasSeenVideoComplete) {
                // yt-dlp is initializing the second (audio) stream
                currentPhase = "audio"
                "audio"
            } else {
                currentPhase  // Maintain current phase — never show "fetching" while running
            }
        }
        else -> currentPhase
    }
    
    val statusText = when (downloadState) {
        is Task.DownloadState.Running -> {
            val pct = if (progress >= 0) " ${(progress * 100).toInt()}%" else ""
            when (downloadPhase) {
                "merging" -> stringResource(R.string.status_merging)
                "video"   -> "Downloading video...$pct"
                "audio"   -> "Downloading audio...$pct"
                "fetching" -> stringResource(R.string.fetching_info)
                else -> if (progress >= 0) "Downloading... ${(progress * 100).toInt()}%"
                        else stringResource(R.string.status_downloading)
            }
        }
        is Task.DownloadState.Paused -> if (progress >= 0) stringResource(R.string.status_paused) + " ${(progress * 100).toInt()}%" else stringResource(R.string.status_paused)
        is Task.DownloadState.Canceled -> stringResource(R.string.status_canceled)
        is Task.DownloadState.Error ->
            shortReason(downloadState.message)?.replaceFirstChar { it.uppercase() }
                ?: stringResource(R.string.download_error)
        is Task.DownloadState.Completed -> stringResource(R.string.completed) + " 100%"
        is Task.DownloadState.FetchingInfo -> stringResource(R.string.fetching_info)
        // Idle = waiting for a download slot to open; ReadyWithInfo = info fetched, waiting to start
        Task.DownloadState.Idle,
        Task.DownloadState.ReadyWithInfo -> stringResource(R.string.queue_status)
        else -> ""
    }
    
    val statusColor = when (downloadState) {
        is Task.DownloadState.Running -> if (isGradientDark && isDarkTheme) {
            MaterialTheme.colorScheme.primaryContainer
        } else {
            MaterialTheme.colorScheme.primary
        }
        is Task.DownloadState.Paused -> LocalTrawlTokens.current.warn
        is Task.DownloadState.Canceled -> LocalTrawlTokens.current.bad
        is Task.DownloadState.Error -> LocalTrawlTokens.current.bad
        is Task.DownloadState.Completed -> LocalTrawlTokens.current.ok
        else -> MaterialTheme.colorScheme.onSurfaceVariant
    }

    // Parse speed and ETA from yt-dlp progressText.
    // Example line: "45.3% of 10.00MiB at 2.50MiB/s ETA 00:03"
    val speedEtaText = if (downloadState is Task.DownloadState.Running && progressText.isNotEmpty()) {
        val speed = Regex("""at\s+([\d.]+\s*\S+/s)""").find(progressText)?.groupValues?.get(1)
        val eta = Regex("""ETA\s+(\d+:\d+)""").find(progressText)?.groupValues?.get(1)
        when {
            speed != null && eta != null -> "$speed  •  ETA $eta"
            speed != null -> speed
            eta != null -> "ETA $eta"
            else -> null
        }
    } else null
    
    Card(
        // Slow glow while the task is actually running. Suppressed the moment it is not, so a
        // paused or failed card sits still and the motion means "this is working".
        modifier =
            modifier
                .breathe(
                    live = downloadState is Task.DownloadState.Running,
                    shape = RoundedCornerShape(16.dp),
                )
                .fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(
            containerColor = if (isGradientDark && isDarkTheme) {
                MaterialTheme.colorScheme.surfaceVariant
            } else {
                MaterialTheme.colorScheme.surfaceVariant
            }
        )
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                // Thumbnail
                state.videoInfo?.thumbnail?.let { thumbnailUrl ->
                    AsyncImage(
                        model = thumbnailUrl,
                        contentDescription = null,
                        modifier = Modifier
                            .size(60.dp)
                            .clip(RoundedCornerShape(12.dp))
                            .background(MaterialTheme.colorScheme.surfaceVariant),
                        contentScale = ContentScale.Crop
                    )
                } ?: Box(
                    modifier = Modifier
                        .size(60.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .background(MaterialTheme.colorScheme.surfaceVariant),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = Icons.Outlined.VideoLibrary,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary
                    )
                }
                
                // Content
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .padding(start = 12.dp, end = 4.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Text(
                        text = state.viewState.title,
                        style = MaterialTheme.typography.bodyLarge,
                        fontWeight = FontWeight.Medium,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                    
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = statusText,
                            style = MaterialTheme.typography.bodySmall,
                            color = statusColor,
                            fontWeight = FontWeight.Medium
                        )
                        
                        // Show Queue badge for Idle or ReadyWithInfo tasks
                        if (downloadState is Task.DownloadState.Idle || downloadState is Task.DownloadState.ReadyWithInfo) {
                            androidx.compose.material3.Surface(
                                shape = RoundedCornerShape(4.dp),
                                color = if (isGradientDark && isDarkTheme) {
                                    MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.3f)
                                } else {
                                    MaterialTheme.colorScheme.secondaryContainer
                                }
                            ) {
                                Text(
                                    text = stringResource(R.string.queue_status),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = if (isGradientDark && isDarkTheme) {
                                        MaterialTheme.colorScheme.secondary
                                    } else {
                                        MaterialTheme.colorScheme.onSecondaryContainer
                                    },
                                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                                    fontWeight = FontWeight.SemiBold
                                )
                            }
                        }
                    }

                    // Speed + ETA line — only shown during active download
                    if (speedEtaText != null) {
                        Text(
                            text = speedEtaText,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
                
                // Pause/Resume action button
                if (downloadState is Task.DownloadState.Running) {
                    IconButton(
                        onClick = { onAction(UiAction.Pause) },
                        modifier = Modifier.size(40.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.Pause,
                            contentDescription = stringResource(R.string.pause),
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                }
                
                if (downloadState is Task.DownloadState.Paused) {
                    IconButton(
                        onClick = { onAction(UiAction.Resume) },
                        modifier = Modifier.size(40.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.PlayArrow,
                            contentDescription = stringResource(R.string.resume),
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                }
                
                // More button with dropdown menu
                Box(modifier = Modifier.wrapContentSize(Alignment.TopEnd)) {
                    IconButton(onClick = { showMenu = true }) {
                        Icon(
                            imageVector = Icons.Outlined.MoreVert,
                            contentDescription = "More options",
                            tint = MaterialTheme.colorScheme.secondary
                        )
                    }
                    
                    DropdownMenu(
                        expanded = showMenu,
                        onDismissRequest = { showMenu = false }
                    ) {
                        val downloadState = state.downloadState
                        
                        // Pause option for running downloads
                        if (downloadState is Task.DownloadState.Running) {
                            DropdownMenuItem(
                                text = { Text(stringResource(R.string.pause)) },
                                onClick = {
                                    onAction(UiAction.Pause)
                                    showMenu = false
                                },
                                leadingIcon = {
                                    Icon(
                                        imageVector = Icons.Outlined.Pause,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.primary
                                    )
                                }
                            )
                        }
                        
                        // Resume option for paused downloads
                        if (downloadState is Task.DownloadState.Paused) {
                            DropdownMenuItem(
                                text = { Text(stringResource(R.string.resume)) },
                                onClick = {
                                    onAction(UiAction.Resume)
                                    showMenu = false
                                },
                                leadingIcon = {
                                    Icon(
                                        imageVector = Icons.Outlined.PlayArrow,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.primary
                                    )
                                }
                            )
                        }
                        
                        // Retry option for canceled or failed downloads
                        if (downloadState is Task.DownloadState.Canceled || downloadState is Task.DownloadState.Error) {
                            DropdownMenuItem(
                                text = { Text(stringResource(R.string.retry)) },
                                onClick = {
                                    onAction(UiAction.Retry)
                                    showMenu = false
                                },
                                leadingIcon = {
                                    Icon(
                                        imageVector = Icons.Outlined.PlayArrow,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.primary
                                    )
                                }
                            )
                        }
                        
                        // Cancel option for running/fetching/paused/queued downloads.
                        // Idle and ReadyWithInfo are queued states — DownloaderV2.cancelImpl()
                        // handles them correctly but the UI must expose the action.
                        if (downloadState is Task.DownloadState.Running ||
                            downloadState is Task.DownloadState.FetchingInfo ||
                            downloadState is Task.DownloadState.Paused ||
                            downloadState == Task.DownloadState.Idle ||
                            downloadState == Task.DownloadState.ReadyWithInfo) {
                            DropdownMenuItem(
                                text = { Text(stringResource(R.string.cancel)) },
                                onClick = {
                                    onAction(UiAction.Cancel)
                                    showMenu = false
                                },
                                leadingIcon = {
                                    Icon(
                                        imageVector = Icons.Outlined.Cancel,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.tertiary
                                    )
                                }
                            )
                        }
                        
                        // Copy link option
                        DropdownMenuItem(
                            text = { Text(stringResource(R.string.copy_link)) },
                            onClick = {
                                onAction(UiAction.CopyVideoURL)
                                showMenu = false
                            },
                            leadingIcon = {
                                Icon(
                                    imageVector = Icons.Outlined.Link,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.tertiary
                                )
                            }
                        )
                        
                        // Copy the report straight out of the menu. Reporting a failure
                        // should not require opening a sheet first and hunting for a button.
                        if (downloadState is Task.DownloadState.Error) {
                            DropdownMenuItem(
                                text = { Text(stringResource(R.string.copy_error_report)) },
                                onClick = {
                                    onAction(UiAction.CopyErrorReport(downloadState.throwable))
                                    showMenu = false
                                },
                                leadingIcon = {
                                    Icon(
                                        imageVector = Icons.Outlined.ErrorOutline,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.error
                                    )
                                }
                            )
                        }

                        // Details. Offered for failures too -- that is the state where somebody
                        // most wants to know what happened, and it was the one state without it.
                        if (downloadState is Task.DownloadState.Completed ||
                            downloadState is Task.DownloadState.Error ||
                            downloadState is Task.DownloadState.Canceled) {
                            DropdownMenuItem(
                                text = { Text(stringResource(R.string.details)) },
                                onClick = {
                                    onAction(UiAction.ShowDetails)
                                    showMenu = false
                                },
                                leadingIcon = {
                                    Icon(
                                        imageVector = Icons.Outlined.Info,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.secondary
                                    )
                                }
                            )
                        }
                        
                        // Delete option
                        if (downloadState is Task.DownloadState.Completed || downloadState is Task.DownloadState.Error || downloadState is Task.DownloadState.Canceled) {
                            DropdownMenuItem(
                                text = { Text(stringResource(R.string.delete)) },
                                onClick = {
                                    onAction(UiAction.Delete)
                                    showMenu = false
                                },
                                leadingIcon = {
                                    Icon(
                                        imageVector = Icons.Outlined.Delete,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.tertiary
                                    )
                                }
                            )
                        }
                    }
                }
            }
            
            // Progress bar for active and paused downloads
            if (downloadState is Task.DownloadState.Running || downloadState is Task.DownloadState.Paused) {
                val barColor = when (downloadState) {
                    is Task.DownloadState.Paused -> LocalTrawlTokens.current.warn
                    else -> if (isGradientDark && isDarkTheme) MaterialTheme.colorScheme.primaryContainer
                            else MaterialTheme.colorScheme.primary
                }
                if (progress >= 0) {
                    LinearProgressIndicator(
                        progress = { progress },
                        // The sweep goes on the determinate bar only: an indeterminate bar is
                        // already in constant motion, and a second moving highlight on top of it
                        // reads as two unrelated things happening.
                        modifier =
                            Modifier.fillMaxWidth()
                                .progressSweep(
                                    error = downloadState is Task.DownloadState.Error
                                ),
                        color = barColor,
                        trackColor = MaterialTheme.colorScheme.surfaceVariant,
                    )
                } else {
                    LinearProgressIndicator(
                        modifier = Modifier.fillMaxWidth(),
                        color = barColor,
                        trackColor = MaterialTheme.colorScheme.surfaceVariant,
                    )
                }
            }
        }
    }
}
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DownloadDetailsDialog(
    task: Task,
    state: Task.State,
    onDismiss: () -> Unit
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val context = LocalContext.current
    val clipboardManager = LocalClipboardManager.current
    var showFilePathDialog by remember { mutableStateOf(false) }
    
    BackHandler {
        onDismiss()
    }
    
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(bottom = 32.dp)
        ) {
            // Header with gradient background
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(
                        brush = Brush.verticalGradient(
                            colors = listOf(
                                MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.3f),
                                MaterialTheme.colorScheme.surface
                            )
                        )
                    )
                    .padding(24.dp)
            ) {
                Column {
                    Text(
                        text = stringResource(R.string.download_details),
                        style = MaterialTheme.typography.headlineMedium,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.primary
                    )
                    Text(
                        text = state.viewState.title,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(top = 8.dp)
                    )
                }
            }
            
            // What went wrong, first, when something did. A failed download has no thumbnail
            // and no media info -- it never got that far -- so leading with them shows an empty
            // sheet and answers nothing.
            (state.downloadState as? Task.DownloadState.Error)?.let { errorState ->
                val report = getErrorReport(errorState.throwable, task.url)
                Card(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 12.dp),
                    colors = CardDefaults.cardColors(
                        containerColor = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.35f)
                    )
                ) {
                    Column(modifier = Modifier.padding(16.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(
                                imageVector = Icons.Outlined.ErrorOutline,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.error,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(
                                text = stringResource(R.string.why_it_failed),
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.error
                            )
                        }
                        Spacer(modifier = Modifier.height(10.dp))
                        // Selectable as well as copyable: someone quoting one line into an issue
                        // should not have to paste the whole version banner with it.
                        SelectionContainer {
                            Text(
                                text = report,
                                fontFamily = FontFamily.Monospace,
                                fontSize = 11.5.sp,
                                lineHeight = 16.sp,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                        }
                        Spacer(modifier = Modifier.height(12.dp))
                        FilledTonalButton(
                            onClick = {
                                clipboardManager.setText(AnnotatedString(report))
                                context.makeToast(R.string.error_copied)
                            }
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.ContentCopy,
                                contentDescription = null,
                                modifier = Modifier.size(16.dp)
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(stringResource(R.string.copy_error_report))
                        }
                    }
                }
            }

            // Thumbnail Card
            state.videoInfo?.thumbnail?.let { thumbnailUrl ->
                Card(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 12.dp),
                    elevation = CardDefaults.cardElevation(defaultElevation = 4.dp),
                    colors = CardDefaults.cardColors(
                        containerColor = MaterialTheme.colorScheme.surfaceVariant
                    )
                ) {
                    AsyncImage(
                        model = thumbnailUrl,
                        contentDescription = null,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(200.dp),
                        contentScale = ContentScale.Crop
                    )
                }
            }
            
            // Media Information Section
            Text(
                text = stringResource(R.string.media_info),
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.padding(horizontal = 24.dp, vertical = 12.dp),
                color = MaterialTheme.colorScheme.primary
            )
            
            // Grid Layout for Details
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                // Row 1: File Format and File Size
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    state.viewState.videoFormats?.firstOrNull()?.ext?.let { ext ->
                        if (ext.isNotBlank()) {
                            DetailCard(
                                icon = Icons.Outlined.VideoFile,
                                label = stringResource(R.string.file_format),
                                value = ext.uppercase(),
                                modifier = Modifier.weight(1f)
                            )
                        }
                    }
                    
                    val fileSize = state.viewState.fileSizeApprox
                    if (fileSize > 0) {
                        DetailCard(
                            icon = Icons.Outlined.Storage,
                            label = stringResource(R.string.file_size),
                            value = fileSize.toFileSizeText(),
                            modifier = Modifier.weight(1f)
                        )
                    }
                }
                
                // Row 2: Creator and Platform
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    if (state.viewState.uploader.isNotBlank()) {
                        DetailCard(
                            icon = Icons.Outlined.Person,
                            label = stringResource(R.string.video_creator_label),
                            value = state.viewState.uploader,
                            modifier = Modifier.weight(1f)
                        )
                    }
                    
                    if (state.viewState.extractorKey.isNotBlank()) {
                        DetailCard(
                            icon = Icons.Outlined.Language,
                            label = stringResource(R.string.platform),
                            value = state.viewState.extractorKey,
                            modifier = Modifier.weight(1f)
                        )
                    }
                }
                
                // Row 3: File Path and Download Date
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    if (state.downloadState is Task.DownloadState.Completed) {
                        state.downloadState.filePath?.let { path ->
                            DetailCard(
                                icon = Icons.Outlined.Folder,
                                label = stringResource(R.string.file_path),
                                value = path,
                                modifier = Modifier.weight(1f),
                                onClick = { showFilePathDialog = true }
                            )
                        }
                    }
                    
                    DetailCard(
                        icon = Icons.Outlined.CalendarToday,
                        label = stringResource(R.string.download_date),
                        value = java.text.SimpleDateFormat("MMM dd, yyyy", java.util.Locale.getDefault())
                            .format(java.util.Date(task.timeCreated)),
                        modifier = Modifier.weight(1f)
                    )
                }
                
                // Source URL Card
                Card(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable {
                            clipboardManager.setText(AnnotatedString(state.viewState.url))
                            context.makeToast(R.string.link_copied)
                        },
                    colors = CardDefaults.cardColors(
                        containerColor = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.5f)
                    ),
                    shape = RoundedCornerShape(16.dp)
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(16.dp)
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.Link,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(20.dp)
                            )
                            Text(
                                text = stringResource(R.string.source_url),
                                style = MaterialTheme.typography.labelLarge,
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.primary
                            )
                        }
                        Spacer(modifier = Modifier.height(8.dp))
                        SelectionContainer {
                            Text(
                                text = state.viewState.url,
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 3,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }
            }
            
            Spacer(modifier = Modifier.height(16.dp))
        }
    }
    
    // File Path Dialog
    if (showFilePathDialog && state.downloadState is Task.DownloadState.Completed) {
        state.downloadState.filePath?.let { path ->
            AlertDialog(
                onDismissRequest = { showFilePathDialog = false },
                title = {
                    Text(
                        text = stringResource(R.string.file_path),
                        style = MaterialTheme.typography.titleLarge
                    )
                },
                text = {
                    SelectionContainer {
                        Text(
                            text = path,
                            style = MaterialTheme.typography.bodyMedium
                        )
                    }
                },
                confirmButton = {
                    TextButton(onClick = { showFilePathDialog = false }) {
                        Text(stringResource(android.R.string.ok))
                    }
                }
            )
        }
    }
}

/**
 * Spotify-style swipeable download-details sheet. Wraps a [HorizontalPager] over
 * [downloadInfoList] so the user can swipe left/right to move between the details of
 * adjacent recent-download cards without closing and reopening the sheet. When the list
 * has only one item, the pager still mounts but swiping is disabled (no-op, no crash).
 */
@OptIn(ExperimentalMaterial3Api::class, androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
fun RecentDownloadDetailsDialog(
    downloadInfoList: List<DownloadedVideoInfo>,
    initialIndex: Int,
    onDismiss: () -> Unit
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val safeInitialIndex = initialIndex.coerceIn(0, (downloadInfoList.size - 1).coerceAtLeast(0))
    val pagerState = androidx.compose.foundation.pager.rememberPagerState(
        initialPage = safeInitialIndex
    ) { downloadInfoList.size }
    val configuration = androidx.compose.ui.platform.LocalConfiguration.current

    // BUG FIX — continuous up/down flicker after releasing a swipe-up gesture:
    //
    // The sheet's own drag-to-expand/dismiss gesture and each page's inner verticalScroll
    // both live on the same vertical axis. Once a swipe-up reaches the top/bottom of the
    // scrollable content, any velocity/delta the inner scroll can't consume is normally
    // handed UP to the ModalBottomSheet's drag handler (that's how nested scroll works by
    // default: children consume first, parents get the "pre" pass and any leftovers).
    // Because the sheet height is a fixed 85% of the screen, its resting/expanded anchor sits
    // very close to the content's natural bounds on most devices — so that tiny leftover
    // delta/velocity is just enough to nudge the sheet, which nudges the scroll state back,
    // which nudges the sheet again... an unstable feedback loop that never settles. That is
    // the repeating up/down flicker: it does not stop on its own once triggered by a
    // swipe-and-release.
    //
    // Fix: swallow all scroll deltas AND fling velocity in a NestedScrollConnection placed
    // between the pager/content and the ModalBottomSheet, so nothing above this point ever
    // sees "leftover" scroll to react to. The sheet still drags normally from its own drag
    // handle / empty areas — this only isolates the content's internal scrolling.
    val swallowNestedScroll = remember {
        object : NestedScrollConnection {
            override fun onPostScroll(
                consumed: Offset,
                available: Offset,
                source: NestedScrollSource,
            ): Offset = available

            override suspend fun onPostFling(consumed: Velocity, available: Velocity): Velocity =
                available
        }
    }

    BackHandler {
        onDismiss()
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .nestedScroll(swallowNestedScroll),
        ) {
            // Page indicator dots — only shown when there's more than one item to swipe between.
            if (downloadInfoList.size > 1) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 8.dp, bottom = 4.dp),
                    horizontalArrangement = Arrangement.Center,
                ) {
                    repeat(downloadInfoList.size) { dotIndex ->
                        val isSelected = dotIndex == pagerState.currentPage
                        Box(
                            modifier = Modifier
                                .padding(horizontal = 3.dp)
                                .size(if (isSelected) 8.dp else 6.dp)
                                .clip(androidx.compose.foundation.shape.CircleShape)
                                .background(
                                    if (isSelected) MaterialTheme.colorScheme.primary
                                    else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.3f)
                                )
                        )
                    }
                }
            }

            // IMPORTANT: use a FIXED height here (not heightIn(max=...)). Each page's intrinsic
            // content height differs (some items have extra detail rows, longer URLs, etc.).
            // With only a max-height constraint, HorizontalPager re-measures its own height to
            // match whichever page is being settled on during a drag, and that continuous
            // height renegotiation while the inner verticalScroll is also tracking its own
            // bounds is what produced the up/down flicker when scrolling a page to its end.
            // Giving every page the exact same fixed height removes that feedback loop entirely.
            val pagerHeight = (configuration.screenHeightDp * 0.85f).dp
            androidx.compose.foundation.pager.HorizontalPager(
                state = pagerState,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(pagerHeight),
                // Disable swipe gestures entirely when there's nothing to swipe to — keeps a
                // single-item list on its one and only details page with no dead gesture area.
                userScrollEnabled = downloadInfoList.size > 1,
            ) { page ->
                RecentDownloadDetailsContent(
                    downloadInfo = downloadInfoList[page],
                    modifier = Modifier.fillMaxSize(),
                )
            }
        }
    }
}

@Composable
private fun RecentDownloadDetailsContent(
    downloadInfo: DownloadedVideoInfo,
    modifier: Modifier = Modifier,
) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val clipboardManager = LocalClipboardManager.current
    var showFilePathDialog by remember { mutableStateOf(false) }

    Column(
        modifier = modifier
            .verticalScroll(rememberScrollState())
            .padding(bottom = 32.dp)
    ) {
            // Header with gradient background
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(
                        brush = Brush.verticalGradient(
                            colors = listOf(
                                MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.3f),
                                MaterialTheme.colorScheme.surface
                            )
                        )
                    )
                    .padding(24.dp)
            ) {
                Column {
                    Text(
                        text = stringResource(R.string.download_details),
                        style = MaterialTheme.typography.headlineMedium,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.primary
                    )
                    Text(
                        text = downloadInfo.videoTitle,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(top = 8.dp)
                    )
                }
            }
            
            // Thumbnail Card
            Card(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 12.dp),
                elevation = CardDefaults.cardElevation(defaultElevation = 4.dp),
                colors = CardDefaults.cardColors(
                    containerColor = MaterialTheme.colorScheme.surfaceVariant
                )
            ) {
                AsyncImage(
                    model = downloadInfo.thumbnailUrl,
                    contentDescription = null,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(200.dp),
                    contentScale = ContentScale.Crop
                )
            }
            
            // Media Information Section
            Text(
                text = stringResource(R.string.media_info),
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.padding(horizontal = 24.dp, vertical = 12.dp),
                color = MaterialTheme.colorScheme.primary
            )
            
            // Grid Layout for Details
            val file = java.io.File(downloadInfo.videoPath)
            val fileExtension = downloadInfo.videoPath.substringAfterLast(".", "")
            
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                // Row 1: File Format and File Size
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    if (fileExtension.isNotEmpty()) {
                        DetailCard(
                            icon = Icons.Outlined.VideoFile,
                            label = stringResource(R.string.file_format),
                            value = fileExtension.uppercase(),
                            modifier = Modifier.weight(1f)
                        )
                    }
                    
                    if (file.exists()) {
                        val fileSize = file.length()
                        DetailCard(
                            icon = Icons.Outlined.Storage,
                            label = stringResource(R.string.file_size),
                            value = fileSize.toFileSizeText(),
                            modifier = Modifier.weight(1f)
                        )
                    }
                }
                
                // Row 2: Resolution and Platform
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    // Extract resolution from video file
                    val resolution = remember(downloadInfo.videoPath) {
                        try {
                            if (file.exists()) {
                                val retriever = android.media.MediaMetadataRetriever()
                                retriever.setDataSource(downloadInfo.videoPath)
                                val width = retriever.extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)
                                val height = retriever.extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)
                                retriever.release()
                                
                                if (width != null && height != null) {
                                    "${width}x${height}"
                                } else {
                                    "N/A"
                                }
                            } else {
                                "N/A"
                            }
                        } catch (e: Exception) {
                            "N/A"
                        }
                    }
                    
                    if (resolution != "N/A") {
                        DetailCard(
                            icon = Icons.Outlined.HighQuality,
                            label = stringResource(R.string.resolution),
                            value = resolution,
                            modifier = Modifier.weight(1f)
                        )
                    }
                    
                    DetailCard(
                        icon = Icons.Outlined.Language,
                        label = stringResource(R.string.platform),
                        value = downloadInfo.extractor,
                        modifier = Modifier.weight(1f)
                    )
                }
                
                // Row 3: File Path and Download Date
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    DetailCard(
                        icon = Icons.Outlined.Folder,
                        label = stringResource(R.string.file_path),
                        value = downloadInfo.videoPath,
                        modifier = Modifier.weight(1f),
                        onClick = { showFilePathDialog = true }
                    )
                    
                    val downloadDate = if (file.exists()) {
                        java.text.SimpleDateFormat("MMM dd, yyyy", java.util.Locale.getDefault())
                            .format(java.util.Date(file.lastModified()))
                    } else {
                        "N/A"
                    }
                    DetailCard(
                        icon = Icons.Outlined.CalendarToday,
                        label = stringResource(R.string.download_date),
                        value = downloadDate,
                        modifier = Modifier.weight(1f)
                    )
                }

                // Row 4: Download Time and Average Speed
                if (downloadInfo.downloadTimeMillis > 0L || downloadInfo.averageSpeedBytesPerSec > 0L) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        if (downloadInfo.downloadTimeMillis > 0L) {
                            DetailCard(
                                icon = Icons.Outlined.Timer,
                                label = stringResource(R.string.download_time),
                                value = formatDownloadTime(downloadInfo.downloadTimeMillis),
                                modifier = Modifier.weight(1f)
                            )
                        }

                        if (downloadInfo.averageSpeedBytesPerSec > 0L) {
                            DetailCard(
                                icon = Icons.Outlined.Speed,
                                label = stringResource(R.string.average_speed),
                                value = formatAverageSpeed(downloadInfo.averageSpeedBytesPerSec),
                                modifier = Modifier.weight(1f)
                            )
                        }
                    }
                }

                // Source URL Card
                Card(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable {
                            clipboardManager.setText(AnnotatedString(downloadInfo.videoUrl))
                            context.makeToast(R.string.link_copied)
                        },
                    colors = CardDefaults.cardColors(
                        containerColor = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.5f)
                    ),
                    shape = RoundedCornerShape(16.dp)
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(16.dp)
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.Link,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(20.dp)
                            )
                            Text(
                                text = stringResource(R.string.source_url),
                                style = MaterialTheme.typography.labelLarge,
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.primary
                            )
                        }
                        Spacer(modifier = Modifier.height(8.dp))
                        SelectionContainer {
                            Text(
                                text = downloadInfo.videoUrl,
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 3,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }
            }
            
            Spacer(modifier = Modifier.height(16.dp))
    }

    // File Path Dialog
    if (showFilePathDialog) {
        AlertDialog(
            onDismissRequest = { showFilePathDialog = false },
            title = {
                Text(
                    text = stringResource(R.string.file_path),
                    style = MaterialTheme.typography.titleLarge
                )
            },
            text = {
                SelectionContainer {
                    Text(
                        text = downloadInfo.videoPath,
                        style = MaterialTheme.typography.bodyMedium
                    )
                }
            },
            confirmButton = {
                TextButton(onClick = { showFilePathDialog = false }) {
                    Text(stringResource(android.R.string.ok))
                }
            }
        )
    }
}

private fun formatDownloadTime(millis: Long): String {
    val totalSeconds = millis / 1000L
    val hours = totalSeconds / 3600L
    val minutes = (totalSeconds % 3600L) / 60L
    val seconds = totalSeconds % 60L
    return when {
        hours > 0 -> "${hours}h ${minutes}m ${seconds}s"
        minutes > 0 -> "${minutes}m ${seconds}s"
        else -> "${seconds}s"
    }
}

private fun formatAverageSpeed(bytesPerSec: Long): String {
    val mb = 1024L * 1024L
    val kb = 1024L
    return when {
        bytesPerSec >= mb -> "%.1f MB/s".format(bytesPerSec.toDouble() / mb)
        bytesPerSec >= kb -> "${bytesPerSec / kb} KB/s"
        else -> "$bytesPerSec B/s"
    }
}

@Composable
private fun DetailCard(
    icon: ImageVector,
    label: String,
    value: String,
    modifier: Modifier = Modifier,
    onClick: (() -> Unit)? = null
) {
    Card(
        modifier = modifier.then(
            if (onClick != null) {
                Modifier.clickable { onClick() }
            } else Modifier
        ),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f)
        ),
        shape = RoundedCornerShape(16.dp)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(18.dp)
                )
                Text(
                    text = label,
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    fontWeight = FontWeight.Medium
                )
            }
            Spacer(modifier = Modifier.height(8.dp))
            Text(
                text = value,
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurface,
                fontWeight = FontWeight.SemiBold,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

/**
 * Returns a numeric sort priority for a [Task.DownloadState] so that the
 * Recent Downloads list always shows items in the order:
 *
 *   Running                (0)    →  actively downloading NOW
 *   FetchingInfo           (1)    →  actively fetching metadata NOW
 *   ReadyWithInfo          (2)    →  info fetched, waiting for a download slot
 *   Idle                   (3)    →  just queued, nothing started yet
 *   Paused                 (4)    →  user-paused
 *   Canceled               (5)    →  user-canceled
 *   Error                  (6)    →  failed
 *   Completed              (7)    →  transition state before DB flush
 *
 * Lower number = shown closer to the top of the list.
 */
private fun downloadStateSortPriority(state: Task.DownloadState): Int = when (state) {
    is Task.DownloadState.Running       -> 0  // actively downloading right now
    is Task.DownloadState.FetchingInfo  -> 1  // actively fetching metadata right now
    Task.DownloadState.ReadyWithInfo    -> 2  // info fetched, waiting for a download slot — more advanced than Idle
    Task.DownloadState.Idle             -> 3  // just queued, nothing started yet
    is Task.DownloadState.Paused        -> 4  // user-paused
    is Task.DownloadState.Canceled      -> 5  // user-canceled
    is Task.DownloadState.Error         -> 6  // failed
    is Task.DownloadState.Completed     -> 7  // done, transitioning to DB section
}


/**
 * Quick-access row for the 4 More Tools (Batch URL Import, Thumbnail Download, Video Info
 * Download, Comment Download), placed between the Trawl wordmark and the URL input field.
 *
 * Icon-only by design — no labels/section header — so it reads as a native strip of shortcuts
 * baked into the home screen rather than a bolted-on section. Colors reuse the same
 * primary/secondary/tertiary role-color language already used for icons in the nav drawer and
 * the More Tools page ([ThemedIconColors]), so the row feels like part of the existing UI
 * instead of a new visual style.
 */
private data class QuickTool(
    val icon: ImageVector,
    val labelRes: Int,
    val tint: @Composable () -> Color,
    val onClick: () -> Unit,
)


@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun QuickToolIcon(
    tool: QuickTool,
    visible: Boolean,
    animationDelayMs: Int,
) {
    val interactionSource = remember { MutableInteractionSource() }
    val isPressed by interactionSource.collectIsPressedAsState()
    val haptic = LocalHapticFeedback.current
    val view = LocalView.current

    val alpha by animateFloatAsState(
        targetValue = if (visible) 1f else 0f,
        animationSpec = tween(
            durationMillis = 380,
            delayMillis = animationDelayMs,
            easing = FastOutSlowInEasing,
        ),
        label = "quickTool_alpha",
    )
    val offsetY by animateDpAsState(
        targetValue = if (visible) 0.dp else 12.dp,
        animationSpec = tween(
            durationMillis = 380,
            delayMillis = animationDelayMs,
            easing = FastOutSlowInEasing,
        ),
        label = "quickTool_offset",
    )
    val scale by animateFloatAsState(
        targetValue = if (isPressed) 0.88f else 1f,
        animationSpec = spring(
            dampingRatio = Spring.DampingRatioMediumBouncy,
            stiffness = Spring.StiffnessMedium,
        ),
        label = "quickTool_scale",
    )

    val tint = tool.tint()

    Box(
        modifier = Modifier
            .graphicsLayer(alpha = alpha)
            .offset(y = offsetY)
            .scale(scale)
            // Sized to match the same icon-badge scale used for icons in the nav drawer /
            // More Tools page (44dp container / 22dp glyph) instead of the earlier oversized
            // 56dp/26dp, so this row reads proportionate on every screen size from small
            // phones to tablets rather than dominating the space between the title and search
            // bar.
            .size(44.dp)
            .clip(RoundedCornerShape(14.dp))
            .background(tint.copy(alpha = 0.12f))
            .combinedClickable(
                interactionSource = interactionSource,
                indication = null,
                onClick = {
                    view.slightHapticFeedback()
                    tool.onClick()
                },
                onLongClick = {
                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                },
            ),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = tool.icon,
            contentDescription = stringResource(tool.labelRes),
            tint = tint,
            modifier = Modifier.size(22.dp),
        )
    }
}
