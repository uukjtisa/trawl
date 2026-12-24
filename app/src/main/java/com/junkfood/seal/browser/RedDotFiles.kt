package com.junkfood.seal.browser

// NEW FILE (Trawl project, 2026-12-23). Not inherited from upstream.

import com.junkfood.seal.App
import com.junkfood.seal.App.Companion.applicationScope
import com.junkfood.seal.R
import com.junkfood.seal.database.ExtrasDb
import com.junkfood.seal.database.objects.DownloadedVideoInfo
import com.junkfood.seal.download.DownloadStep
import com.junkfood.seal.download.DownloaderV2
import com.junkfood.seal.download.Task
import com.junkfood.seal.util.DatabaseUtil
import com.junkfood.seal.util.DownloadUtil
import com.junkfood.seal.util.FileUtil
import com.junkfood.seal.util.PageWatch
import com.junkfood.seal.util.PageWatchRules
import com.junkfood.seal.util.TRAWL_REDDOT
import com.junkfood.seal.util.TrawlLog
import com.junkfood.seal.util.get
import com.junkfood.seal.util.makeToast
import com.junkfood.seal.util.text
import java.io.File
import java.io.RandomAccessFile
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.koin.core.component.KoinComponent
import org.koin.core.component.get as koinGet

/** Where what RedDot makes ends up: recordings and pictures as files, direct copies as downloads. */
internal object RedDotFiles : KoinComponent {
    private class Part(val name: String, val file: File, val out: RandomAccessFile, val since: Long) {
        @Volatile var path: String? = null
    }

    private val parts = ConcurrentHashMap<Int, Part>()
    private val next = AtomicInteger(1)
    private val folder by lazy { File(App.context.cacheDir, "reddot").apply { mkdirs() } }

    fun open(name: String): Int {
        val id = next.getAndIncrement()
        if (id == 1) folder.listFiles().orEmpty().forEach { it.delete() } // left by a run that died
        val file = File(folder, "$id.part")
        parts[id] = Part(name.substringAfterLast('/'), file, RandomAccessFile(file, "rw").apply { setLength(0) }, System.currentTimeMillis())
        return id
    }

    fun write(id: Int, bytes: ByteArray, from: Int = 0, count: Int = bytes.size): Boolean =
        runCatching { parts.getValue(id).out.write(bytes, from, count) }
            .onFailure { TrawlLog.w("RedDot: could not write - ${it.message}") }
            .isSuccess

    /** Into the download folder, the gallery and the history. Returns where, or null. */
    fun finish(id: Int, page: String): String? {
        val part = parts[id] ?: return null
        return runCatching {
                part.out.close()
                val sound = part.name.substringAfterLast('.').lowercase() in SOUND
                val to = free(File(if (sound) App.audioDownloadDir else App.videoDownloadDir, clean(part.name)))
                to.parentFile?.mkdirs()
                if (!part.file.renameTo(to)) {
                    part.file.copyTo(to)
                    part.file.delete()
                }
                part.path = to.path
                FileUtil.scanFiles(listOf(to.path))
                record(to, page, part.since)
                to.path
            }
            .onFailure {
                TrawlLog.w("RedDot: could not keep the file - ${it.message}")
                drop(id)
            }
            .getOrNull()
    }

    private fun record(file: File, page: String, since: Long) {
        val now = System.currentTimeMillis()
        DatabaseUtil.insertInfo(
            DownloadedVideoInfo(
                id = 0,
                videoTitle = file.nameWithoutExtension,
                videoAuthor = PageWatchRules.unmarked(page).substringAfter("://").substringBefore('/').removePrefix("www."),
                videoUrl = page,
                thumbnailUrl = file.path,
                videoPath = file.path,
                extractor = TRAWL_REDDOT,
            )
        )
        ExtrasDb.keepSteps(
            file.path,
            listOf(
                DownloadStep(DownloadStep.Id.CATCH, DownloadStep.At.OK),
                DownloadStep(DownloadStep.Id.SAVE, DownloadStep.At.OK, since = since, took = now - since),
            ),
        )
    }

    fun drop(id: Int) {
        val part = parts.remove(id) ?: return
        runCatching { part.out.close() }
        part.file.delete()
    }

    fun show(id: Int) {
        val path = parts[id]?.path ?: return
        FileUtil.openFile(path) { App.context.makeToast(R.string.file_unavailable) }
    }

    fun info(id: Int): JsonObject? =
        parts[id]?.let { p ->
            buildJsonObject {
                put("id", id)
                put("filename", p.path ?: p.name)
                put("state", if (p.path != null) "complete" else "in_progress")
                put("exists", p.path?.let { File(it).exists() } ?: true)
                val size = p.path?.let { File(it).length() } ?: p.file.length()
                put("bytesReceived", size)
                put("totalBytes", size)
                put("fileSize", size)
            }
        }

    /**
     * "Download instantly". RedDot would hold the whole file in the page's memory, which a phone has
     * not got, so it goes to the queue like any other download: it can be paused, and goes on after
     * the browser is closed.
     */
    fun copy(asked: JsonObject, page: String, answer: (Boolean) -> Unit) {
        val url = asked["url"].text.orEmpty()
        val from = asked["referrer"].text?.takeIf { it.startsWith("http") } ?: page
        val list = asked["kind"].text.let { it == "hls" || it == "dash" }
        applicationScope.launch(Dispatchers.IO) {
            val kind = if (list) PageWatchRules.Kind.LIST else PageWatchRules.Kind.FILE
            val headers = PageWatch.headersFor(url, emptyMap(), BrowserTabs.agent, from)
            val found = runCatching { PageWatch.prove(PageWatch.Hint(url, kind, headers)) }.getOrNull()
            withContext(Dispatchers.Main) {
                if (found == null) {
                    App.context.makeToast(R.string.page_copy_refused)
                    return@withContext answer(false)
                }
                val seconds = asked["duration"].text?.toDoubleOrNull() ?: found.seconds
                val media = PageWatch.media(page, asked["title"].text.orEmpty(), asked["thumb"].text?.takeIf { it.startsWith("http") }, found, seconds)
                val link = PageWatch.keep(page, media)
                val sound = asked["sound"].text == "true"
                RedDotHost.onCopy?.invoke(link, sound)
                    ?: run {
                        // The browser was left meanwhile, so nobody is there to ask.
                        val prefs = DownloadUtil.DownloadPreferences.createFromPreferences().copy(extractAudio = sound)
                        koinGet<DownloaderV2>().enqueue(Task(url = link, preferences = prefs))
                        App.context.makeToast(R.string.page_queued)
                    }
                answer(true)
            }
        }
    }

    private fun clean(name: String) = name.replace(Regex("""[/\\:*?"<>|\r\n\t]"""), "_").trim('.', ' ').ifEmpty { "video.mp4" }

    private fun free(file: File): File {
        if (!file.exists()) return file
        return generateSequence(2) { it + 1 }
            .map { File(file.parentFile, "${file.nameWithoutExtension} ($it).${file.extension}") }
            .first { !it.exists() }
    }

    private val SOUND = setOf("m4a", "mp3", "opus", "ogg", "flac", "wav", "weba", "aac")
}
