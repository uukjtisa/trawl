package com.junkfood.seal.ui.page.showpage

// NEW FILE (Trawl project, 2026-12-22). Not inherited from upstream.

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.junkfood.seal.R
import com.junkfood.seal.ui.component.SealModalBottomSheet
import com.junkfood.seal.util.PageMedia
import com.junkfood.seal.util.toDurationText
import com.junkfood.seal.util.toFileSizeText

/** "12:40 · 1080p", from whatever is known. */
@Composable
internal fun PageMedia.facts(): String =
    listOfNotNull(
            durationSeconds.takeIf { it > 0 }?.toDurationText(),
            best.height.takeIf { it > 0 }?.let { "${it}p" },
            best.sizeBytes.takeIf { it > 0 }?.toFileSizeText(),
        )
        .joinToString(" · ")
        .ifEmpty { source.substringAfter("://").substringBefore('/') }

/** Every video found on a page. The first is the best guess, so it starts out picked. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PickVideoSheet(
    videos: List<PageMedia>,
    onDismissRequest: () -> Unit,
    onDownload: (PageMedia) -> Unit,
) {
    // Kept by address: the list can grow while it is open, and must not move the choice.
    var picked by remember { mutableStateOf(videos.firstOrNull()?.source) }
    SealModalBottomSheet(
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        onDismissRequest = onDismissRequest,
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(stringResource(R.string.page_found), style = MaterialTheme.typography.titleLarge)
            LazyColumn(Modifier.fillMaxWidth().heightIn(max = 380.dp)) {
                itemsIndexed(videos, key = { _, v -> v.source }) { i, video ->
                    Row(
                        modifier =
                            Modifier.fillMaxWidth()
                                .clickable(role = Role.RadioButton) { picked = video.source }
                                .padding(vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        RadioButton(selected = picked == video.source, onClick = null)
                        Column(Modifier.weight(1f)) {
                            Text(
                                // The page has one name for all of them, so only the first bears it.
                                text =
                                    if (i == 0 && video.title.isNotBlank()) video.title
                                    else stringResource(R.string.page_video_number, i + 1),
                                style = MaterialTheme.typography.bodyLarge,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                text = video.facts(),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
            ) {
                TextButton(onClick = onDismissRequest) { Text(stringResource(R.string.cancel)) }
                Button(
                    enabled = videos.any { it.source == picked },
                    onClick = { videos.firstOrNull { it.source == picked }?.let(onDownload) },
                ) {
                    Text(stringResource(R.string.download))
                }
            }
        }
    }
}
