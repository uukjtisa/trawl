package com.junkfood.seal.ui.page.downloadv2.configure

// NEW FILE (Trawl project, 2026-12-22). Not inherited from upstream.

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.junkfood.seal.R
import com.junkfood.seal.database.objects.DownloadedVideoInfo
import com.junkfood.seal.download.DownloaderV2
import com.junkfood.seal.download.Task
import com.junkfood.seal.ui.component.SealModalBottomSheet
import com.junkfood.seal.ui.component.TrawlSegmented
import com.junkfood.seal.util.AUDIO_BITRATE
import com.junkfood.seal.util.AUDIO_BITRATE_CHOICES
import com.junkfood.seal.util.AudioTools
import com.junkfood.seal.util.CONVERT_M4A
import com.junkfood.seal.util.CONVERT_MP3
import com.junkfood.seal.util.CONVERT_OGG
import com.junkfood.seal.util.CONVERT_OPUS
import com.junkfood.seal.util.DownloadUtil
import com.junkfood.seal.util.PreferenceUtil.getInt
import com.junkfood.seal.util.PreferenceUtil.updateInt
import com.junkfood.seal.util.makeToast
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.koin.compose.koinInject

/** Bitrate for a format that is encoded. M4A is a copy, so it has none to choose. */
@Composable
fun AudioBitratePicker(format: Int, bitrate: Int, onSelect: (Int) -> Unit) {
    if (format == CONVERT_M4A) return
    Column {
        Text(
            text = stringResource(R.string.audio_bitrate),
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        TrawlSegmented(
            options = AUDIO_BITRATE_CHOICES.map { it to it.toString() },
            selected = bitrate,
            onSelect = {
                AUDIO_BITRATE.updateInt(it)
                onSelect(it)
            },
        )
    }
}

/** Turns a video that is already on the phone into a song, without downloading it again. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SaveAudioSheet(info: DownloadedVideoInfo, onDismissRequest: () -> Unit) {
    val downloader = koinInject<DownloaderV2>()
    val context = LocalContext.current
    var format by remember { mutableIntStateOf(CONVERT_M4A) }
    var bitrate by remember { mutableIntStateOf(AUDIO_BITRATE.getInt()) }
    val source by
        produceState(0, info.videoPath) {
            value = withContext(Dispatchers.IO) { AudioTools.sourceBitrate(info.videoPath) }
        }
    SealModalBottomSheet(
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        onDismissRequest = onDismissRequest,
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(
                text = stringResource(R.string.save_as_audio),
                style = MaterialTheme.typography.titleLarge,
            )
            TrawlSegmented(
                options =
                    listOf(
                        CONVERT_M4A to stringResource(R.string.audio_original),
                        CONVERT_MP3 to "MP3",
                        CONVERT_OPUS to "Opus",
                        CONVERT_OGG to "OGG",
                    ),
                selected = format,
                onSelect = { format = it },
            )
            AudioBitratePicker(format, bitrate) { bitrate = it }
            if (source > 0) {
                Text(
                    text = stringResource(R.string.audio_source_bitrate, source),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                TextButton(onClick = onDismissRequest) { Text(stringResource(R.string.cancel)) }
                Button(
                    onClick = {
                        downloader.enqueue(
                            Task(
                                url = info.videoUrl,
                                type =
                                    Task.TypeInfo.ExtractAudio(
                                        path = info.videoPath,
                                        title = info.videoTitle,
                                        uploader = info.videoAuthor,
                                        thumbnail = info.thumbnailUrl,
                                        format = format,
                                        bitrate = bitrate,
                                    ),
                                preferences = DownloadUtil.DownloadPreferences.createFromPreferences(),
                            )
                        )
                        context.makeToast(R.string.save_audio_started)
                        onDismissRequest()
                    }
                ) {
                    Text(stringResource(R.string.save_audio))
                }
            }
        }
    }
}
