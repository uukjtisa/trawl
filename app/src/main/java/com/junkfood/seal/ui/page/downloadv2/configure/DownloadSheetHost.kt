package com.junkfood.seal.ui.page.downloadv2.configure

// NEW FILE (Trawl project, 2026-12-22). The body was the end of NewHomePage until then.

import com.junkfood.seal.util.DownloadType
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.junkfood.seal.ui.page.downloadv2.configure.DownloadDialogViewModel.Action
import com.junkfood.seal.util.DownloadUtil
import kotlinx.coroutines.launch

/**
 * The download sheet and the pickers it leads to, over whichever screen is open.
 *
 * They used to live inside Home, so opening one from anywhere else had to throw the person back to
 * Home first: a re-download from Links lost its place in the list every time.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DownloadSheetHost(dialogViewModel: DownloadDialogViewModel) {
    var preferences by remember {
        mutableStateOf(DownloadUtil.DownloadPreferences.createFromPreferences())
    }
    val sheetValue by dialogViewModel.sheetValueFlow.collectAsStateWithLifecycle()
    val dialogState by dialogViewModel.sheetStateFlow.collectAsStateWithLifecycle()
    val selectionState = dialogViewModel.selectionStateFlow.collectAsStateWithLifecycle().value
    
    var showDialog by remember { mutableStateOf(false) }
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    
    LaunchedEffect(sheetValue) {
        if (sheetValue == DownloadDialogViewModel.SheetValue.Expanded) {
            showDialog = true
        } else {
            launch { sheetState.hide() }.invokeOnCompletion { showDialog = false }
        }
    }
    
    if (showDialog) {
        DownloadDialog(
            state = dialogState,
            sheetState = sheetState,
            config =
                dialogViewModel.caught?.let {
                    Config(downloadType = it, typeEntries = listOf(DownloadType.Audio, DownloadType.Video), keeps = false)
                } ?: Config(),
            preferences = preferences,
            onPreferencesUpdate = { preferences = it },
            onActionPost = { dialogViewModel.postAction(it) },
        )
    }
    
    when (selectionState) {
        is DownloadDialogViewModel.SelectionState.DirectFormatSelection ->
            DirectFormatSheet(
                state = selectionState,
                preferences = preferences,
                onDismissRequest = { dialogViewModel.postAction(Action.Reset) },
                onActionPost = { dialogViewModel.postAction(it) },
            )

        is DownloadDialogViewModel.SelectionState.FormatSelection ->
            FormatPage(
                state = selectionState,
                onDismissRequest = { dialogViewModel.postAction(Action.Reset) },
            )
        
        is DownloadDialogViewModel.SelectionState.PlaylistSelection -> {
            PlaylistSelectionPage(
                state = selectionState,
                onDismissRequest = { dialogViewModel.postAction(Action.Reset) },
            )
        }
        
        else -> BeforeDownload(selectionState, onActionPost = { dialogViewModel.postAction(it) })
    }
}
