package com.junkfood.seal

// NEW FILE (Trawl project, 2026-12-22). Not inherited from upstream.

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.OpenableColumns
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.LibraryMusic
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.windowsizeclass.ExperimentalMaterial3WindowSizeClassApi
import androidx.compose.material3.windowsizeclass.calculateWindowSizeClass
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.IntentCompat
import androidx.lifecycle.lifecycleScope
import com.junkfood.seal.download.DownloaderV2
import com.junkfood.seal.download.Task
import com.junkfood.seal.ui.common.LocalDarkTheme
import com.junkfood.seal.ui.common.SettingsProvider
import com.junkfood.seal.ui.component.ConfirmButton
import com.junkfood.seal.ui.component.DismissButton
import com.junkfood.seal.ui.component.SealDialog
import com.junkfood.seal.ui.theme.SealTheme
import com.junkfood.seal.util.DownloadUtil
import com.junkfood.seal.util.PlaylistFile
import com.junkfood.seal.util.makeToast
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.koin.android.ext.android.inject

/** Opens a playlist file from Filet or any other app, and downloads its songs as audio. */
class PlaylistImportActivity : ComponentActivity() {
    private val downloader: DownloaderV2 by inject()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val uri = intent.data ?: IntentCompat.getParcelableExtra(intent, Intent.EXTRA_STREAM, Uri::class.java)
        if (uri == null) {
            finish()
            return
        }
        lifecycleScope.launch {
            val playlist = withContext(Dispatchers.IO) { runCatching { read(uri) }.getOrNull() }
            if (playlist == null || playlist.tracks.isEmpty()) {
                makeToast(R.string.playlist_import_empty)
                finish()
            } else show(playlist)
        }
    }

    private fun read(uri: Uri): PlaylistFile {
        val name =
            contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use {
                if (it.moveToFirst()) it.getString(0) else null
            } ?: uri.lastPathSegment.orEmpty()
        val bytes =
            contentResolver.openInputStream(uri)?.use { input ->
                // A playlist is text. Anything past this is some other file with the wrong name.
                val buffer = ByteArray(MAX_BYTES + 1)
                var n = 0
                while (n < buffer.size) {
                    val read = input.read(buffer, n, buffer.size - n)
                    if (read < 0) break
                    n += read
                }
                require(n <= MAX_BYTES) { "too big for a playlist" }
                buffer.copyOf(n)
            } ?: ByteArray(0)
        return PlaylistFile.parse(bytes.decodeToString(), name)
    }

    @OptIn(ExperimentalMaterial3WindowSizeClassApi::class)
    private fun show(playlist: PlaylistFile) = setContent {
        SettingsProvider(calculateWindowSizeClass(this).widthSizeClass) {
            SealTheme(
                darkTheme = LocalDarkTheme.current.isDarkTheme(),
                isHighContrastModeEnabled = LocalDarkTheme.current.isHighContrastModeEnabled,
            ) {
                val count = playlist.tracks.size
                val searched = playlist.tracks.count { it.url == null }
                SealDialog(
                    onDismissRequest = { finish() },
                    icon = { Icon(Icons.Outlined.LibraryMusic, contentDescription = null) },
                    title = {
                        Text(playlist.name, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    },
                    text = {
                        Column(Modifier.fillMaxWidth().padding(horizontal = 24.dp)) {
                            playlist.tracks.take(5).forEach {
                                Text(it.title, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                            if (count > 5) Text(pluralStringResource(R.plurals.and_more, count - 5, count - 5))
                            if (searched > 0) {
                                Text(
                                    text = pluralStringResource(R.plurals.playlist_searched, searched, searched),
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.padding(top = 8.dp),
                                )
                            }
                        }
                    },
                    confirmButton = {
                        ConfirmButton(pluralStringResource(R.plurals.download_songs, count, count)) {
                            enqueue(playlist)
                            finish()
                        }
                    },
                    dismissButton = { DismissButton { finish() } },
                )
            }
        }
    }

    private fun enqueue(playlist: PlaylistFile) {
        val preferences =
            DownloadUtil.DownloadPreferences.createFromPreferences().copy(extractAudio = true)
        playlist.tracks.forEach { track ->
            downloader.enqueue(
                Task(
                    url = track.target,
                    // A search answers with a list; its first entry is the song.
                    type = if (track.url == null) Task.TypeInfo.Playlist(1) else Task.TypeInfo.URL,
                    preferences = preferences,
                )
            )
        }
    }

    private companion object {
        const val MAX_BYTES = 4 * 1024 * 1024
    }
}
