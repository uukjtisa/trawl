package com.junkfood.seal.download

// NEW FILE (Trawl project, 2026-12-22). Not inherited from upstream.

import com.junkfood.seal.util.PostItem
import org.junit.Assert.assertEquals
import org.junit.Test

class PostChoiceTest {
    private val clip = PostItem("https://a/v.mp4", isVideo = true)
    private val picture = PostItem("https://a/p.jpg", isVideo = false)

    private fun of(vararg items: PostItem, song: Boolean = false, audio: Boolean = false, fast: Boolean = false) =
        PostChoice.of(items.toList(), song, audio, fast)

    @Test
    fun `one video never asks`() {
        assertEquals(PostChoice.DOWNLOAD, of())
        assertEquals(PostChoice.DOWNLOAD, of(clip))
        assertEquals(PostChoice.DOWNLOAD, of(clip, fast = true))
    }

    @Test
    fun `from the sheet, several items and pictures still get the picker`() {
        assertEquals(PostChoice.PICK, of(clip, clip))
        assertEquals(PostChoice.PICK, of(clip, picture))
        assertEquals(PostChoice.PICK, of(picture))
    }

    @Test
    fun `fast wants a video, so pictures around it do not matter`() {
        assertEquals(PostChoice.DOWNLOAD, of(picture, clip, picture, fast = true))
        assertEquals(PostChoice.PICK, of(clip, clip, fast = true))
        assertEquals(PostChoice.NOTHING_TO_PLAY, of(picture, picture, fast = true))
    }

    @Test
    fun `audio needs something that sounds`() {
        assertEquals(PostChoice.DOWNLOAD, of(clip, clip, audio = true))
        assertEquals(PostChoice.DOWNLOAD, of(picture, song = true, audio = true))
        assertEquals(PostChoice.NOTHING_TO_PLAY, of(picture, audio = true, fast = true))
    }
}
