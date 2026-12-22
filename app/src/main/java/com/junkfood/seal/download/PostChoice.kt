package com.junkfood.seal.download

// NEW FILE (Trawl project, 2026-12-22). Not inherited from upstream.

import com.junkfood.seal.util.PostItem

/** Whether a post can simply be downloaded, or somebody has to say which part of it they want. */
internal enum class PostChoice {
    /** One video, or not a post at all. */
    DOWNLOAD,

    /** Several things to pick from. */
    PICK,

    /** Pictures, where a video or a song was asked for. */
    NOTHING_TO_PLAY;

    companion object {
        /**
         * @param fast started without the sheet, so it was a video or a song that was wanted: one
         *   video among pictures is the answer, not a question.
         */
        fun of(items: List<PostItem>, hasSong: Boolean, audio: Boolean, fast: Boolean): PostChoice {
            val videos = items.count { it.isVideo }
            return when {
                items.isEmpty() -> DOWNLOAD
                audio -> if (videos > 0 || hasSong) DOWNLOAD else NOTHING_TO_PLAY
                videos == 1 && (fast || items.size == 1) -> DOWNLOAD
                videos == 0 && fast -> NOTHING_TO_PLAY
                else -> PICK
            }
        }
    }
}
