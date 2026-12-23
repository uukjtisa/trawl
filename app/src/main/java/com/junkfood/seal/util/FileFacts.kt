package com.junkfood.seal.util

// NEW FILE (Trawl project, 2026-12-22). Not inherited from upstream.

import android.content.Context
import android.media.MediaMetadataRetriever
import android.text.format.DateUtils
import android.text.format.Formatter
import com.junkfood.seal.R
import java.io.File
import java.util.concurrent.ConcurrentHashMap

enum class MediaKind {
    VIDEO,
    AUDIO,
    PICTURE;

    companion object {
        private val AUDIO_EXT = setOf("mp3", "m4a", "aac", "opus", "ogg", "oga", "flac", "wav", "wma")
        private val PICTURE_EXT = setOf("jpg", "jpeg", "png", "webp", "gif", "heic", "avif", "bmp")

        /** By extension, so it also answers for a file that is no longer there. */
        fun of(path: String): MediaKind =
            when (path.substringAfterLast('.', "").lowercase()) {
                in AUDIO_EXT -> AUDIO
                in PICTURE_EXT -> PICTURE
                else -> VIDEO
            }
    }
}

/**
 * What the file on disk says about itself. The history row stores none of this, and the file is
 * the better witness anyway: a height recorded at download time is a wish, not a measurement.
 */
data class FileFacts(val kind: MediaKind, val bytes: Long, val savedAt: Long, val height: Int) {

    /** "1080p · 24 MB · 2 hours ago", leaving out whatever is not known. */
    fun line(context: Context): String = short(context, size = true)

    fun short(context: Context, size: Boolean): String =
        listOfNotNull(
                when (kind) {
                    MediaKind.VIDEO -> height.takeIf { it > 0 }?.let { "${it}p" }
                    MediaKind.AUDIO -> context.getString(R.string.audio)
                    MediaKind.PICTURE -> context.getString(R.string.picture)
                },
                bytes.takeIf { it > 0 && size }?.let { Formatter.formatShortFileSize(context, it) },
                savedAt
                    .takeIf { it > 0 }
                    ?.let {
                        DateUtils.getRelativeTimeSpanString(
                                it,
                                System.currentTimeMillis(),
                                DateUtils.MINUTE_IN_MILLIS,
                                DateUtils.FORMAT_ABBREV_RELATIVE,
                            )
                            .toString()
                    },
            )
            .joinToString(" · ")

    companion object {
        private val cache = ConcurrentHashMap<String, FileFacts>()

        /** Reads the file, so call it off the main thread. Null when there is no file. */
        fun of(path: String): FileFacts? {
            val file = File(path)
            if (!file.isFile) return null
            val key = "$path ${file.lastModified()} ${file.length()}"
            cache[key]?.let { return it }
            val kind = MediaKind.of(path)
            // Downloads run with --no-mtime, so the modified time is when it was saved.
            val facts =
                FileFacts(
                    kind,
                    file.length(),
                    file.lastModified(),
                    if (kind == MediaKind.VIDEO) heightOf(path) else 0,
                )
            if (cache.size > 500) cache.clear()
            cache[key] = facts
            return facts
        }

        /** The short side, which is what "1080p" means for an upright phone video too. */
        private fun heightOf(path: String): Int {
            val reader = MediaMetadataRetriever()
            return try {
                reader.setDataSource(path)
                fun read(key: Int) = reader.extractMetadata(key)?.toIntOrNull() ?: 0
                minOf(
                    read(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH),
                    read(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT),
                )
            } catch (e: Exception) {
                0
            } finally {
                runCatching { reader.release() }
            }
        }
    }
}
