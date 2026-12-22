package com.junkfood.seal.util

// NEW FILE (Trawl project, 2026-12-22). Not inherited from upstream.

import android.graphics.Bitmap
import android.media.MediaMetadataRetriever
import com.junkfood.seal.App
import java.io.File
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/**
 * A picture for a file that comes without one: a frame from its first seconds, read over the
 * network. A bare file link has no page to take a thumbnail from, and showed a blank square.
 *
 * Android reads only the parts of the file it needs. It can still hang on a slow host, so it gets
 * a few seconds on its own thread and the download goes on without a picture after that.
 */
internal object RemoteFrame {
    private const val WAIT_SECONDS = 6L
    private const val WIDTH = 640
    private const val KEEP = 300

    private val worker = Executors.newCachedThreadPool { r -> Thread(r, "remote-frame").apply { isDaemon = true } }

    /** A path to a JPEG, or null. Kept in the app's files: the history shows it months later. */
    fun of(url: String, headers: Map<String, String>): String? =
        runCatching {
                val dir = File(App.context.filesDir, "frames").apply { mkdirs() }
                val out = File(dir, "${url.substringBefore('?').hashCode().toUInt()}.jpg")
                if (out.length() > 0) return out.absolutePath
                val job = worker.submit<Boolean> { grab(url, headers, out) }
                val done = runCatching { job.get(WAIT_SECONDS, TimeUnit.SECONDS) }.getOrDefault(false)
                if (!done) job.cancel(true)
                trim(dir)
                out.absolutePath.takeIf { done }
            }
            .getOrNull()

    private fun grab(url: String, headers: Map<String, String>, out: File): Boolean {
        val reader = MediaMetadataRetriever()
        return try {
            reader.setDataSource(url, headers)
            val length =
                reader.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
            // Not the very first frame, which is black as often as not.
            val at = (length / 10).coerceAtMost(3_000L) * 1_000L
            val frame =
                reader.getFrameAtTime(at, MediaMetadataRetriever.OPTION_CLOSEST_SYNC) ?: return false
            val height = (frame.height * WIDTH.toLong() / frame.width).toInt().coerceAtLeast(1)
            val small = if (frame.width > WIDTH) Bitmap.createScaledBitmap(frame, WIDTH, height, true) else frame
            // Written beside and renamed, so a cut-off write is never taken for a picture.
            val part = File(out.path + ".part")
            part.outputStream().use { small.compress(Bitmap.CompressFormat.JPEG, 82, it) }
            part.renameTo(out)
        } catch (e: Exception) {
            TrawlLog.i("RemoteFrame: no frame - ${e.message}")
            false
        } finally {
            runCatching { reader.release() }
        }
    }

    private fun trim(dir: File) {
        val files = dir.listFiles().orEmpty()
        if (files.size > KEEP) files.sortedBy { it.lastModified() }.take(files.size - KEEP).forEach { it.delete() }
    }
}
