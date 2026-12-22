package com.junkfood.seal.util

// NEW FILE (Trawl project, 2026-12-22). Not inherited from upstream.

import com.junkfood.seal.database.objects.DownloadedVideoInfo
import java.io.File
import kotlinx.coroutines.flow.first

/**
 * Whether a link was downloaded before and its file is still here. It only ever asks: the old
 * download archive refused, invisibly, and that is what this replaced.
 */
object Duplicates {
    /** Query keys that say WHICH video. The rest say where the link was shared from. */
    private val IDENTITY = setOf("v", "id", "viewkey", "clip", "story_fbid", "fbid", "list")

    suspend fun of(urls: List<String>): List<DownloadedVideoInfo> {
        val wanted = urls.map(::keyOf).toSet()
        return DatabaseUtil.getDownloadHistoryFlow()
            .first()
            .filter { keyOf(it.videoUrl) in wanted && File(it.videoPath).isFile }
            .distinctBy { keyOf(it.videoUrl) }
    }

    internal fun keyOf(url: String): String {
        val bare = url.trim().substringAfter("://").substringBefore('#')
        val host = bare.substringBefore('/').substringBefore('?').lowercase().removePrefix("www.").removePrefix("m.")
        val path = bare.substringBefore('?').substringAfter('/', "").trimEnd('/')
        if (host == "youtu.be") return "youtube.com/watch?v=$path"
        val query =
            bare.substringAfter('?', "")
                .split('&')
                .filter { it.substringBefore('=') in IDENTITY && '=' in it }
                // A YouTube video opened from a playlist is still the same video.
                .let { q -> if (q.any { it.startsWith("v=") }) q.filter { it.startsWith("v=") } else q }
                .sorted()
        return "$host/$path" + if (query.isEmpty()) "" else "?" + query.joinToString("&")
    }
}
