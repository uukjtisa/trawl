package com.junkfood.seal.ui.page.downloadv2.configure

// NEW FILE (Trawl project, 2026-12-22). Not inherited from upstream.

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.PlayCircle
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.junkfood.seal.R
import com.junkfood.seal.download.Task
import com.junkfood.seal.ui.common.AsyncImageImpl
import com.junkfood.seal.ui.component.SealModalBottomSheet
import com.junkfood.seal.ui.component.TrawlSegmented
import com.junkfood.seal.util.PageMedia
import com.junkfood.seal.util.PostItem

/** Which pictures and clips of a post to keep, and what to make of them. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PostPickerSheet(
    post: PageMedia,
    onDismissRequest: () -> Unit,
    onSave: (Task.TypeInfo.Post) -> Unit,
) {
    var picked by remember(post) { mutableStateOf(post.items.indices.toSet()) }
    var withSong by remember(post) { mutableStateOf(post.music != null) }
    var slideshow by remember(post) { mutableStateOf(false) }
    // Only pictures make a slideshow. One picture needs the song: that is what gives it a length.
    val oneWithSong = picked.size == 1 && withSong && post.music != null
    val canSlideshow =
        (picked.size > 1 || oneWithSong) && picked.none { post.items[it].isVideo }
    val all = picked.size == post.items.size

    SealModalBottomSheet(
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        onDismissRequest = onDismissRequest,
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = stringResource(R.string.post_pick_title),
                    style = MaterialTheme.typography.titleLarge,
                )
                TextButton(onClick = { picked = if (all) emptySet() else post.items.indices.toSet() }) {
                    Text(stringResource(if (all) R.string.select_none else R.string.select_all))
                }
            }
            LazyVerticalGrid(
                columns = GridCells.Fixed(3),
                modifier = Modifier.fillMaxWidth().heightIn(max = 380.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                itemsIndexed(post.items) { i, item ->
                    Tile(item = item, selected = i in picked) {
                        picked = if (i in picked) picked - i else picked + i
                    }
                }
            }
            if (post.music != null) {
                Row(
                    modifier = Modifier.fillMaxWidth().clickable { withSong = !withSong },
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = stringResource(R.string.post_save_song),
                        style = MaterialTheme.typography.bodyLarge,
                    )
                    Switch(checked = withSong, onCheckedChange = { withSong = it })
                }
            }
            if (canSlideshow) {
                TrawlSegmented(
                    options =
                        listOf(
                            false to stringResource(R.string.post_as_files),
                            true to
                                stringResource(
                                    if (oneWithSong) R.string.post_as_song_video
                                    else R.string.post_as_slideshow
                                ),
                        ),
                    selected = slideshow,
                    onSelect = { slideshow = it },
                )
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                TextButton(onClick = onDismissRequest) { Text(stringResource(R.string.cancel)) }
                Button(
                    enabled = picked.isNotEmpty(),
                    onClick = {
                        onSave(
                            Task.TypeInfo.Post(
                                postId = post.id,
                                title = post.title,
                                uploader = post.uploader,
                                thumbnail = post.thumbnail,
                                headers = post.headers,
                                items =
                                    post.items
                                        .mapIndexed { i, item -> item.copy(number = i + 1) }
                                        .filterIndexed { i, _ -> i in picked },
                                music = post.music?.takeIf { withSong },
                                slideshow = slideshow && canSlideshow,
                            )
                        )
                    },
                ) {
                    Text(pluralStringResource(R.plurals.post_save_count, picked.size, picked.size))
                }
            }
        }
    }
}

@Composable
private fun Tile(item: PostItem, selected: Boolean, onToggle: () -> Unit) {
    val scheme = MaterialTheme.colorScheme
    Box(
        Modifier.aspectRatio(1f)
            .clip(MaterialTheme.shapes.small)
            .background(scheme.surfaceVariant)
            .then(
                if (selected) Modifier.border(2.dp, scheme.primary, MaterialTheme.shapes.small)
                else Modifier
            )
            .clickable(onClick = onToggle)
    ) {
        AsyncImageImpl(
            model = item.thumbnail ?: item.url,
            contentDescription = null,
            contentScale = ContentScale.Crop,
            modifier = Modifier.fillMaxSize(),
        )
        if (item.isVideo) {
            Icon(
                imageVector = Icons.Outlined.PlayCircle,
                contentDescription = stringResource(R.string.video),
                tint = scheme.onSurface,
                modifier = Modifier.align(Alignment.Center).size(32.dp),
            )
        }
        if (selected) {
            Icon(
                imageVector = Icons.Outlined.CheckCircle,
                contentDescription = stringResource(R.string.selected),
                tint = scheme.onPrimary,
                modifier =
                    Modifier.align(Alignment.TopEnd)
                        .padding(6.dp)
                        .background(scheme.primary, MaterialTheme.shapes.extraLarge)
                        .size(22.dp),
            )
        }
    }
}
