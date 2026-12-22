package com.junkfood.seal.ui.page.downloadv2.configure

// NEW FILE (Trawl project, 2026-12-22). Not inherited from upstream.

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.DownloadDone
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.junkfood.seal.R
import com.junkfood.seal.ui.component.BottomButtonShape
import com.junkfood.seal.ui.component.MiddleButtonShape
import com.junkfood.seal.ui.component.SealDialogVariant
import com.junkfood.seal.ui.component.SealDialogButtonVariant
import com.junkfood.seal.ui.component.TopButtonShape
import com.junkfood.seal.ui.page.downloadv2.configure.DownloadDialogViewModel.Action
import com.junkfood.seal.ui.page.downloadv2.configure.DownloadDialogViewModel.SelectionState
import com.junkfood.seal.ui.page.showpage.PickVideoSheet
import com.junkfood.seal.util.FileFacts
import com.junkfood.seal.util.FileUtil
import com.junkfood.seal.util.makeToast
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** The two questions a download can raise. Shared by the app and the quick download sheet. */
@Composable
fun BeforeDownload(
    state: SelectionState,
    onActionPost: (Action) -> Unit,
    onDone: () -> Unit = {},
) {
    when (state) {
        is SelectionState.PostSelection ->
            PostPickerSheet(
                post = state.post,
                onDismissRequest = {
                    onActionPost(Action.Reset)
                    onDone()
                },
                onSave = {
                    onActionPost(Action.SavePost(state.url, it, state.preferences))
                    onDone()
                },
            )
        is SelectionState.AlreadyDownloaded -> AlreadyDownloadedDialog(state, onActionPost, onDone)
        is SelectionState.PageSelection ->
            PickVideoSheet(
                videos = state.videos,
                onDismissRequest = {
                    onActionPost(Action.Reset)
                    onDone()
                },
                onDownload = {
                    onActionPost(Action.SavePageVideo(it))
                    onDone()
                },
            )
        else -> {}
    }
}

@Composable
private fun AlreadyDownloadedDialog(
    state: SelectionState.AlreadyDownloaded,
    onActionPost: (Action) -> Unit,
    onDone: () -> Unit,
) {
    val context = LocalContext.current
    val first = state.found.first()
    val facts by
        produceState<FileFacts?>(null, first) {
            value = withContext(Dispatchers.IO) { FileFacts.of(first.videoPath) }
        }
    val dismiss = {
        onActionPost(Action.Reset)
        onDone()
    }
    SealDialogVariant(
        onDismissRequest = dismiss,
        icon = { Icon(Icons.Outlined.DownloadDone, contentDescription = null) },
        title = { Text(stringResource(R.string.already_downloaded)) },
        text = {
            Column(Modifier.fillMaxWidth().padding(horizontal = 24.dp)) {
                state.found.take(3).forEach {
                    Text(text = it.videoTitle, maxLines = 2, overflow = TextOverflow.Ellipsis)
                }
                val more = state.found.size - 3
                if (more > 0) Text(pluralStringResource(R.plurals.and_more, more, more))
                if (state.found.size == 1) {
                    facts?.let {
                        Text(
                            text = it.line(context),
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(top = 4.dp),
                        )
                    }
                }
            }
        },
        buttons = {
            SealDialogButtonVariant(
                text = stringResource(R.string.download_again),
                shape = TopButtonShape,
                containerColor = MaterialTheme.colorScheme.primary,
                contentColor = MaterialTheme.colorScheme.onPrimary,
                // Not onDone: the queue takes the link first, and that closes everything itself.
                onClick = { onActionPost(state.again.copy(confirmed = true)) },
            )
            if (state.found.size == 1) {
                SealDialogButtonVariant(
                    text = stringResource(R.string.open_saved),
                    shape = MiddleButtonShape,
                    containerColor = MaterialTheme.colorScheme.surfaceContainerHighest,
                    contentColor = MaterialTheme.colorScheme.onSurface,
                    onClick = {
                        FileUtil.openFile(first.videoPath) { context.makeToast(R.string.file_unavailable) }
                        dismiss()
                    },
                )
            }
            SealDialogButtonVariant(
                text = stringResource(R.string.cancel),
                shape = BottomButtonShape,
                containerColor = MaterialTheme.colorScheme.surfaceContainerHighest,
                contentColor = MaterialTheme.colorScheme.onSurface,
                onClick = dismiss,
            )
        },
    )
}
