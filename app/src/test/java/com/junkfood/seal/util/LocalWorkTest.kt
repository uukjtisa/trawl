package com.junkfood.seal.util

// NEW FILE (Trawl project, 2026-12-22). Not inherited from upstream.

import com.junkfood.seal.download.Task
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test

class LocalWorkTest {
    @Test
    fun `the same video is the same however it was shared`() {
        val key = Duplicates.keyOf("https://www.youtube.com/watch?v=abc")
        listOf(
                "https://youtu.be/abc?si=tracking",
                "https://m.youtube.com/watch?v=abc&t=10s",
                "http://youtube.com/watch?feature=x&v=abc&list=PL1",
            )
            .forEach { assertEquals(it, key, Duplicates.keyOf(it)) }
        assertEquals(
            Duplicates.keyOf("https://www.instagram.com/reel/AbC/?igsh=zzz"),
            Duplicates.keyOf("https://instagram.com/reel/AbC"),
        )
        assertNotEquals(key, Duplicates.keyOf("https://youtu.be/abd"))
        // Ids are case-sensitive; only the host is not.
        assertNotEquals(Duplicates.keyOf("https://a.com/AbC"), Duplicates.keyOf("https://a.com/abc"))
    }

    @Test
    fun `a failed task keeps its message through the backup`() {
        val failed: Task.DownloadState =
            Task.DownloadState.Error(IllegalStateException("why"), Task.RestartableAction.Download)
        val back = Json.decodeFromString<Task.DownloadState>(Json.encodeToString(failed))
        assertEquals("why", (back as Task.DownloadState.Error).throwable.message)
    }

    @Test
    fun `a long error keeps its last line`() {
        val text = "start" + "x".repeat(20_000) + "ERROR: File name too long"
        val kept = Task.shorten(text)
        assertEquals(true, kept.startsWith("start") && kept.endsWith("ERROR: File name too long"))
        assertEquals(true, kept.length < 4_100)
    }

    @Test
    fun `the flac picture block has the layout players expect`() {
        val block = java.nio.ByteBuffer.wrap(flacPicture(byteArrayOf(1, 2, 3)))
        assertEquals(3, block.int)
        val mime = ByteArray(block.int).also(block::get)
        assertEquals("image/jpeg", String(mime))
        assertEquals(0, block.int)
        repeat(4) { assertEquals(0, block.int) }
        assertEquals(3, block.int)
        assertEquals(3, block.remaining())
    }

    @Test
    fun `kinds by extension`() {
        assertEquals(MediaKind.AUDIO, MediaKind.of("/a/b.OPUS"))
        assertEquals(MediaKind.PICTURE, MediaKind.of("/a/b.jpeg"))
        assertEquals(MediaKind.VIDEO, MediaKind.of("/a/b.mp4"))
    }
}

class PlaylistFileTest {
    @Test
    fun `links are used, and the rest are searched by name`() {
        val list =
            PlaylistFile.parse(
                """
                #EXTM3U
                #PLAYLIST:Night drive
                #EXTINF:210,Artist - One
                #TRAWL-URL:https://youtu.be/abc
                /storage/emulated/0/Music/one.mp3
                #EXTINF:180,Artist - Two
                /storage/emulated/0/Music/two.mp3
                C:\Music\Three.flac
                https://example.com/four
                #EXTINF:180,Artist - Two
                /elsewhere/two.mp3
                """
                    .trimIndent(),
                "x.m3u8",
            )
        assertEquals("Night drive", list.name)
        assertEquals(
            listOf("https://youtu.be/abc", "ytsearch1:Artist - Two", "ytsearch1:Three", "https://example.com/four"),
            list.tracks.map { it.target },
        )
        assertEquals("mix", PlaylistFile.parse("", "mix.m3u8").name)
    }

    @Test
    fun `saving from a post again never replaces a different picture`() {
        val folder = java.io.File.createTempFile("post", "").also { it.delete(); it.mkdirs() }
        try {
            assertEquals("01.jpg", PostSaver.freeName(folder, "01", "jpg", 5).name)
            java.io.File(folder, "01.jpg").writeText("12345")
            assertEquals("the same one", "01.jpg", PostSaver.freeName(folder, "01", "jpg", 5).name)
            assertEquals("another one", "01 (2).jpg", PostSaver.freeName(folder, "01", "jpg", 6).name)
        } finally {
            folder.deleteRecursively()
        }
    }
}
