package com.junkfood.seal

// Modified by the Trawl project on 2026-12-22 (GPL-3.0 section 5(a)).
// Changes: holds the download service through DownloadKeepAlive while the sheet is open.

import android.os.Handler
import android.os.Looper
import kotlinx.coroutines.flow.combine
import android.content.Intent
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.material3.windowsizeclass.ExperimentalMaterial3WindowSizeClassApi
import androidx.compose.material3.windowsizeclass.calculateWindowSizeClass
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.junkfood.seal.download.DownloadKeepAlive
import com.junkfood.seal.ui.page.downloadv2.configure.BeforeDownload
import com.junkfood.seal.ui.common.LocalDarkTheme
import com.junkfood.seal.ui.common.SettingsProvider
import com.junkfood.seal.ui.common.ThemedToastHost
import com.junkfood.seal.ui.page.downloadv2.configure.Config
import com.junkfood.seal.ui.page.downloadv2.configure.DownloadDialog
import com.junkfood.seal.ui.page.downloadv2.configure.DownloadDialogViewModel
import com.junkfood.seal.ui.page.downloadv2.configure.DownloadDialogViewModel.Action
import com.junkfood.seal.ui.page.downloadv2.configure.DownloadDialogViewModel.SelectionState
import com.junkfood.seal.ui.page.downloadv2.configure.FormatPage
import com.junkfood.seal.ui.page.downloadv2.configure.DirectFormatSheet
import com.junkfood.seal.ui.page.downloadv2.configure.PlaylistSelectionPage
import com.junkfood.seal.ui.theme.SealTheme
import com.junkfood.seal.util.DownloadUtil
import com.junkfood.seal.util.PreferenceUtil
import com.junkfood.seal.util.matchUrlFromSharedText
import com.junkfood.seal.util.setLanguage
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import org.koin.androidx.viewmodel.ext.android.getViewModel

private const val TAG = "QuickDownloadActivity"

class QuickDownloadActivity : ComponentActivity() {
    private var sharedUrlCached: String = ""

    private fun Intent.getSharedURL(): String? {
        val intent = this

        return when (intent.action) {
            Intent.ACTION_VIEW -> {
                intent.dataString
            }

            Intent.ACTION_SEND -> {
                intent.getStringExtra(Intent.EXTRA_TEXT)?.let { sharedContent ->
                    intent.removeExtra(Intent.EXTRA_TEXT)
                    matchUrlFromSharedText(sharedContent)
                }
            }

            else -> {
                null
            }
        }
    }

    companion object {
        private const val LEFT_OPEN_MS = 2 * 60 * 1000L

        /** The id of a download that stopped at a post with several items: open its picker. */
        const val EXTRA_PICK_FOR = "dev.niccc2007.trawl.PICK_FOR"
    }

    /** One per sheet: closing the first of two shares must not let go for the second. */
    private val keepAliveOwner = "${DownloadKeepAlive.QUICK_SHEET}:${System.identityHashCode(this)}"

    private val main = Handler(Looper.getMainLooper())
    private val letGo = Runnable { DownloadKeepAlive.release(keepAliveOwner) }
    private var dialog: DownloadDialogViewModel? = null
    private var left = false

    /**
     * The sheet closes itself with an animation, and animations stop when the person leaves. A
     * sheet that was already done then stayed behind and kept the phone awake for nothing.
     */
    private fun finishIfDone() {
        val d = dialog ?: return
        if (
            left &&
                d.sheetValueFlow.value == DownloadDialogViewModel.SheetValue.Hidden &&
                d.selectionStateFlow.value == SelectionState.Idle
        )
            finish()
    }

    override fun onStart() {
        super.onStart()
        left = false
        main.removeCallbacks(letGo)
        if (dialog != null) DownloadKeepAlive.hold(keepAliveOwner)
    }

    override fun onStop() {
        super.onStop()
        left = true
        // Still reading the link: that gets a little time, not the whole night.
        main.postDelayed(letGo, LEFT_OPEN_MS)
        finishIfDone()
    }

    override fun onDestroy() {
        main.removeCallbacks(letGo)
        DownloadKeepAlive.release(keepAliveOwner)
        super.onDestroy()
    }

    @OptIn(ExperimentalMaterial3WindowSizeClassApi::class, ExperimentalMaterial3Api::class)
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        intent.getSharedURL()?.let { sharedUrlCached = it }

        if (sharedUrlCached.isEmpty()) {
            finish()
            return
        }

        // Foreground promotion has to happen while this activity is still on screen. It
        // finishes as soon as the download is queued, and after that the promotion is refused.
        // The queue takes its own hold before this one's grace runs out; a sheet closed without
        // downloading lets the service go instead of leaving its notification up.
        DownloadKeepAlive.hold(keepAliveOwner)

        enableEdgeToEdge()

        if (Build.VERSION.SDK_INT < 33) {
            lifecycleScope.launch(Dispatchers.IO) {
                setLanguage(PreferenceUtil.getLocaleFromPreference())
            }
        }

        val viewModel: DownloadDialogViewModel = getViewModel()
        val pickFor = intent.getStringExtra(EXTRA_PICK_FOR)
        viewModel.postAction(
            if (pickFor != null) Action.PickItems(sharedUrlCached, pickFor)
            else Action.ShowSheet(listOf(sharedUrlCached))
        )
        dialog = viewModel
        lifecycleScope.launch {
            combine(viewModel.sheetValueFlow, viewModel.selectionStateFlow) { _, _ -> }
                .collect { finishIfDone() }
        }

        setContent {
            SettingsProvider(calculateWindowSizeClass(this).widthSizeClass) {
                SealTheme(
                    darkTheme = LocalDarkTheme.current.isDarkTheme(),
                    isHighContrastModeEnabled = LocalDarkTheme.current.isHighContrastModeEnabled,
                ) {
                    var preferences by remember {
                        mutableStateOf(DownloadUtil.DownloadPreferences.createFromPreferences())
                    }

                    val sheetValue = viewModel.sheetValueFlow.collectAsStateWithLifecycle().value

                    val state = viewModel.sheetStateFlow.collectAsStateWithLifecycle().value

                    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

                    val selectionState =
                        viewModel.selectionStateFlow.collectAsStateWithLifecycle().value

                    var showDialog by remember { mutableStateOf(false) }

                    LaunchedEffect(sheetValue, selectionState) {
                        if (sheetValue == DownloadDialogViewModel.SheetValue.Expanded) {
                            showDialog = true
                        } else if (sheetValue == DownloadDialogViewModel.SheetValue.Hidden) {
                            launch { sheetState.hide() }
                                .invokeOnCompletion {
                                    showDialog = false
                                    if (selectionState == SelectionState.Idle) {
                                        this@QuickDownloadActivity.finish()
                                    }
                                }
                        }
                    }

                    if (showDialog) {
                        DownloadDialog(
                            state = state,
                            sheetState = sheetState,
                            config = Config(),
                            preferences = preferences,
                            onPreferencesUpdate = { preferences = it },
                            onActionPost = { viewModel.postAction(it) },
                        )
                    }

                    when (selectionState) {
                        is SelectionState.FormatSelection ->
                            FormatPage(
                                state = selectionState,
                                onDismissRequest = {
                                    viewModel.postAction(Action.Reset)
                                    this.finish()
                                },
                            )

                        is SelectionState.DirectFormatSelection ->
                            DirectFormatSheet(
                                state = selectionState,
                                preferences = preferences,
                                onDismissRequest = {
                                    viewModel.postAction(Action.Reset)
                                    this.finish()
                                },
                                onActionPost = { viewModel.postAction(it) },
                            )

                        SelectionState.Idle -> {}
                        is SelectionState.PostSelection,
                        is SelectionState.PageSelection,
                        is SelectionState.AlreadyDownloaded ->
                            BeforeDownload(
                                state = selectionState,
                                onActionPost = { viewModel.postAction(it) },
                                onDone = { finish() },
                            )
                        is SelectionState.PlaylistSelection -> {
                            PlaylistSelectionPage(
                                state = selectionState,
                                onDismissRequest = {
                                    viewModel.postAction(Action.Reset)
                                    this.finish()
                                },
                            )
                        }
                    }

                    // Themed toast overlay for QuickDownloadActivity
                    ThemedToastHost()
                }
            }
        }
    }
}
