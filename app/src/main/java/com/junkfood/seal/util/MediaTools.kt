package com.junkfood.seal.util

// NEW FILE (Trawl project, 2026-12-22). Not inherited from upstream.
//
// The two jobs that need no yt-dlp: saving the pictures and clips of a post, and turning a video
// that is already on the phone into audio. Both run as tasks in DownloaderV2's queue, so progress,
// cancel, retry and the floating window work for them as for any download.

import android.media.MediaMetadataRetriever
import android.util.Base64
import android.webkit.MimeTypeMap
import com.junkfood.seal.App
import com.junkfood.seal.database.objects.DownloadedVideoInfo
import com.junkfood.seal.download.Task
import java.io.File
import java.io.IOException
import okhttp3.Request

/** Written to history as the engine, and how a post's folder is recognised again for deletion. */
const val TRAWL_POST = "trawl-post"

private const val SLIDE_SECONDS = 3.0
private const val AUDIO_TIMEOUT_SECONDS = 1800L

object PostSaver {
    /**
     * Saves the picked [post] items into a folder of their own, or one clip or picture straight
     * into the download folder, and returns the files written.
     *
     * [keepGoing] is asked between chunks, so a cancel stops at once.
     */
    fun save(
        url: String,
        post: Task.TypeInfo.Post,
        privateDirectory: Boolean,
        privateMode: Boolean,
        keepGoing: () -> Boolean,
        progress: (Float, String) -> Unit,
    ): Result<List<String>> = runCatching {
        val root = File(if (privateDirectory) App.privateDownloadDir else App.videoDownloadDir)
        val name = "${post.title} [${post.postId}]"
        val single = post.items.size == 1 && post.music == null && !post.slideshow
        val folder =
            when {
                single -> root
                // The parts of a video are thrown away afterwards. In the post's own folder that
                // took the pictures somebody had saved from it before along with them.
                post.slideshow -> File(App.context.cacheDir, "post-${post.postId}")
                else -> File(root, name)
            }
        folder.mkdirs()
        if (!folder.isDirectory) throw IOException("Could not create $folder")

        val jobs = post.items.size + (if (post.music != null) 1 else 0)
        val written = mutableListOf<File>()
        val before = folder.list().orEmpty().toSet()
        try {
            post.items.forEachIndexed { i, item ->
                // Named by its place in the post, not among the picked: the third picture is 03
                // whether or not the first two were taken, so a later pick cannot replace it.
                val stem = if (single) name else "%02d".format(item.number.takeIf { it > 0 } ?: (i + 1))
                written +=
                    fetch(item.url, post.headers, folder, stem, if (item.isVideo) "mp4" else "jpg", keepGoing) {
                        progress((i + it) / jobs, "${i + 1}/$jobs")
                    }
            }
            val song =
                post.music?.let {
                    fetch(it, post.headers, folder, "song", "mp3", keepGoing) { part ->
                        progress((post.items.size + part) / jobs, "$jobs/$jobs")
                    }
                }
            if (post.slideshow) {
                val movie = File(root, "$name.mp4")
                // Made out of sight: half a video in the gallery looks like a broken one.
                val making = File(folder, "movie.mp4")
                val stills = written.filter { MediaKind.of(it.path) == MediaKind.PICTURE }
                // One picture is a still for the song, so the song says how long it lasts.
                val each =
                    if (stills.size == 1 && song != null)
                        secondsOf(song) ?: throw IOException("Could not read how long the song is")
                    else SLIDE_SECONDS
                if (!CoverArt.slideshow(App.context, stills, song, each, making)) {
                    throw IOException("ffmpeg could not make the slideshow video")
                }
                try {
                    making.copyTo(movie, overwrite = true)
                } catch (e: IOException) {
                    movie.delete()
                    throw e
                }
                folder.deleteRecursively()
                written.clear()
                written += movie
            } else song?.let { written += it }
        } catch (e: Throwable) {
            // Half a post is worse than none: it looks finished in the gallery.
            // Only this time's: what was saved from the post earlier stays.
            written.filter { it.name !in before }.forEach { it.delete() }
            if (post.slideshow) folder.deleteRecursively() else if (!single) folder.delete()
            throw e
        }
        val paths = written.map { it.absolutePath }
        FileUtil.scanFiles(paths)
        if (!privateMode) {
            DatabaseUtil.insertInfo(
                DownloadedVideoInfo(
                    id = 0,
                    videoTitle = post.title,
                    videoAuthor = post.uploader,
                    videoUrl = url,
                    thumbnailUrl = post.thumbnail.orEmpty(),
                    videoPath = paths.first(),
                    videoId = post.postId,
                    extractor = if (single || post.slideshow) TRAWL_DIRECT else TRAWL_POST,
                )
            )
        }
        paths
    }

    private fun secondsOf(file: File): Double? {
        val reader = MediaMetadataRetriever()
        return try {
            reader.setDataSource(file.absolutePath)
            reader
                .extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)
                ?.toLongOrNull()
                ?.takeIf { it > 0 }
                ?.let { it / 1000.0 }
        } catch (e: RuntimeException) {
            null
        } finally {
            runCatching { reader.release() }
        }
    }

    /** The same file again takes its old place. A different one never does. */
    internal fun freeName(folder: File, stem: String, ext: String, size: Long): File {
        var file = File(folder, "$stem.$ext")
        var n = 2
        while (file.exists() && file.length() != size) file = File(folder, "$stem (${n++}).$ext")
        return file
    }

    private fun fetch(
        url: String,
        headers: Map<String, String>,
        folder: File,
        stem: String,
        fallbackExt: String,
        keepGoing: () -> Boolean,
        progress: (Float) -> Unit,
    ): File {
        val request = Request.Builder().url(url).apply { headers.forEach { (k, v) -> header(k, v) } }
        PageHttp.client.newCall(request.build()).execute().use { r ->
            if (!r.isSuccessful) throw IOException("HTTP ${r.code} from ${r.request.url.host}")
            val body = r.body ?: throw IOException("Empty answer from ${r.request.url.host}")
            val type = body.contentType()?.let { "${it.type}/${it.subtype}" }
            // A login or error page comes back as a page, and must not be saved as a picture.
            if (type == "text/html") throw IOException("${r.request.url.host} sent a page, not a file")
            val ext = MimeTypeMap.getSingleton().getExtensionFromMimeType(type) ?: fallbackExt
            val part = File(folder, "$stem.$ext.part")
            val total = body.contentLength()
            try {
                part.outputStream().use { sink ->
                    val buffer = ByteArray(64 * 1024)
                    var done = 0L
                    body.byteStream().use { source ->
                        while (true) {
                            if (!keepGoing()) throw IOException("Canceled")
                            val n = source.read(buffer)
                            if (n < 0) break
                            sink.write(buffer, 0, n)
                            done += n
                            if (total > 0) progress(done.toFloat() / total)
                        }
                    }
                }
                val out = freeName(folder, stem, ext, part.length())
                if (!part.renameTo(out)) throw IOException("Could not write $out")
                return out
            } finally {
                part.delete()
            }
        }
    }
}

object AudioTools {
    /** Extension per CONVERT_* constant. */
    fun extensionOf(format: Int): String =
        when (format) {
            CONVERT_MP3 -> "mp3"
            CONVERT_OPUS -> "opus"
            CONVERT_OGG -> "ogg"
            else -> "m4a"
        }

    /** The sound's own bitrate in kbps, for the sheet to show. 0 when the file does not say. */
    fun sourceBitrate(path: String): Int {
        val x = android.media.MediaExtractor()
        return try {
            x.setDataSource(path)
            (0 until x.trackCount)
                .map { x.getTrackFormat(it) }
                .firstOrNull { it.getString(android.media.MediaFormat.KEY_MIME).orEmpty().startsWith("audio/") }
                ?.takeIf { it.containsKey(android.media.MediaFormat.KEY_BIT_RATE) }
                ?.let { it.getInteger(android.media.MediaFormat.KEY_BIT_RATE) / 1000 } ?: 0
        } catch (e: Exception) {
            0
        } finally {
            x.release()
        }
    }

    /** Takes the sound out of a saved video. The video itself is never touched. */
    fun extract(
        url: String,
        job: Task.TypeInfo.ExtractAudio,
        privateMode: Boolean,
    ): Result<List<String>> = runCatching {
        val source = File(job.path)
        if (!source.isFile) throw IOException("The video is no longer on the phone")
        val folder = File(App.audioDownloadDir).apply { mkdirs() }
        val out = File(folder, "${source.nameWithoutExtension}.${extensionOf(job.format)}")
        val part = File(folder, ".trawl-audio-${source.name.hashCode()}.${extensionOf(job.format)}")
        try {
            if (!CoverArt.takeAudio(App.context, source, part, job.format, job.bitrate, AUDIO_TIMEOUT_SECONDS)) {
                throw IOException("ffmpeg could not read the sound of this video")
            }
            CoverArt.embedFrameFrom(
                App.context, source.absolutePath, emptyMap(), part, title = job.title, artist = job.uploader,
            )
            if (out.exists()) out.delete()
            if (!part.renameTo(out)) throw IOException("Could not write $out")
        } finally {
            part.delete()
        }
        FileUtil.scanFiles(listOf(out.absolutePath))
        if (!privateMode) {
            DatabaseUtil.insertInfo(
                DownloadedVideoInfo(
                    id = 0,
                    videoTitle = job.title,
                    videoAuthor = job.uploader,
                    videoUrl = url,
                    thumbnailUrl = job.thumbnail.orEmpty(),
                    videoPath = out.absolutePath,
                    extractor = TRAWL_DIRECT,
                )
            )
        }
        listOf(out.absolutePath)
    }
}

/**
 * The picture tag Ogg and Opus use: a FLAC picture block, in base64, as an ordinary comment.
 *
 * Layout from the FLAC format's METADATA_BLOCK_PICTURE. Players read the size from the picture
 * itself, so width, height and depth may be zero.
 */
internal fun flacPicture(jpeg: ByteArray): ByteArray {
    val mime = "image/jpeg".toByteArray()
    val b = java.nio.ByteBuffer.allocate(32 + mime.size + jpeg.size)
    b.putInt(3) // front cover
    b.putInt(mime.size).put(mime)
    b.putInt(0) // no description
    b.putInt(0).putInt(0).putInt(0).putInt(0)
    b.putInt(jpeg.size).put(jpeg)
    return b.array()
}

internal fun pictureComment(jpeg: ByteArray): String =
    Base64.encodeToString(flacPicture(jpeg), Base64.NO_WRAP)
