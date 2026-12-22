package com.junkfood.seal.util

// NEW FILE (Trawl project, 2026-12-22). Not inherited from upstream.

/**
 * A playlist file: M3U8, the format every player reads, so a playlist exported by Filet still opens
 * anywhere else.
 *
 * Another person's playlist names files on THEIR phone. What makes it importable is either
 * `#TRAWL-URL:` above the entry (where the song came from) or, without one, the artist and title in
 * `#EXTINF`, which are searched for.
 */
data class PlaylistFile(val name: String, val tracks: List<Track>) {
    data class Track(val title: String, val url: String?) {
        /** What the queue is given: the link, or the first search result for the title. */
        val target: String
            get() = url ?: "ytsearch1:$title"
    }

    companion object {
        private const val MAX_TRACKS = 1000

        fun parse(text: String, fileName: String): PlaylistFile {
            var name = fileName.substringBeforeLast('.').ifBlank { "Playlist" }
            var title = ""
            var url: String? = null
            val tracks = mutableListOf<Track>()
            for (raw in text.removePrefix("\uFEFF").lineSequence()) {
                val line = raw.trim()
                when {
                    line.isEmpty() -> {}
                    line.startsWith("#PLAYLIST:", true) ->
                        name = line.substringAfter(':').trim().ifBlank { name }
                    line.startsWith("#EXTINF:", true) -> title = line.substringAfter(',', "").trim()
                    line.startsWith("#TRAWL-URL:", true) ->
                        url = line.substringAfter(':').trim().takeIf(::isWeb)
                    line.startsWith("#") -> {}
                    else -> {
                        val link = url ?: line.takeIf(::isWeb)
                        val label =
                            title.ifBlank {
                                if (link != null) link
                                else line.replace('\\', '/').substringAfterLast('/').substringBeforeLast('.')
                            }
                        if (label.isNotBlank()) tracks += Track(label, link)
                        title = ""
                        url = null
                    }
                }
                if (tracks.size >= MAX_TRACKS) break
            }
            return PlaylistFile(name, tracks.distinctBy { it.target })
        }

        private fun isWeb(s: String) = s.startsWith("https://", true) || s.startsWith("http://", true)
    }
}
