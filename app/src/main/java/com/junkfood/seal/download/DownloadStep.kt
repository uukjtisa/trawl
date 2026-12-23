package com.junkfood.seal.download

// NEW FILE (Trawl project, 2026-12-23). Not inherited from upstream.

import kotlinx.serialization.Serializable

/**
 * One thing a download did, with how it went, how long it took and why it stopped. Saved with the
 * download, so the list under a card doubles as its log. The shape is Filet's `AppSteps`, by the
 * same author, with two changes it asked for: a step is found by [id] and never by its words, and
 * one that was not needed says so.
 */
@Serializable
data class DownloadStep(
    val id: Id,
    val at: At = At.WAIT,
    /** Which one, where there are several: a site's own route, or a mirror. */
    val name: String = "",
    val since: Long = 0,
    val took: Long? = null,
    /** What it came to: "1080p, 24:10". */
    val note: String = "",
    val why: String = "",
) {
    @Serializable
    enum class At { WAIT, NOW, OK, BAD, SKIPPED }

    @Serializable
    enum class Id {
        /** Trawl's own route to the site. [name] when the site has more than one. */
        DIRECT,
        YT_DLP,
        OPEN_PAGE,
        CLEAR_PAGE,
        PRESS_PLAY,
        FOUND,
        CHECK,
        /** Taken from a page a person had open, with RedDot. */
        CATCH,
        DOWNLOAD,
        JOIN,
        SAVE,
    }
}

/** Which method a download is on, for the line under its title. */
enum class DownloadMethod { DIRECT, YT_DLP, REDDOT }

/** The arithmetic of a list of steps. No phone, no clock of its own. */
internal object DownloadSteps {
    private const val MOST_WORDS = 200

    /** On to [id]: what was running is done, and what waited before it is dropped. */
    fun on(steps: List<DownloadStep>, id: DownloadStep.Id, name: String, now: Long): List<DownloadStep> {
        if (steps.any { it.at == DownloadStep.At.NOW && it.id == id && it.name == name }) return steps
        val begun = ended(steps, now).filter { it.at != DownloadStep.At.WAIT }
        val waiting = steps.filter { it.at == DownloadStep.At.WAIT }
        val at = waiting.indexOfFirst { it.id == id }
        val rest = if (at >= 0) waiting.drop(at + 1) else waiting
        return begun + DownloadStep(id, DownloadStep.At.NOW, name, since = now) + rest
    }

    fun ended(steps: List<DownloadStep>, now: Long, note: String = ""): List<DownloadStep> =
        steps.map {
            if (it.at != DownloadStep.At.NOW) it
            else it.copy(at = DownloadStep.At.OK, took = now - it.since, note = note.ifEmpty { it.note })
        }

    fun failed(steps: List<DownloadStep>, now: Long, why: String): List<DownloadStep> =
        steps.map {
            if (it.at != DownloadStep.At.NOW) it
            else it.copy(at = DownloadStep.At.BAD, took = now - it.since, why = short(why))
        }

    fun skipped(steps: List<DownloadStep>, id: DownloadStep.Id): List<DownloadStep> =
        steps.map {
            if (it.id == id && it.at == DownloadStep.At.WAIT) it.copy(at = DownloadStep.At.SKIPPED) else it
        }

    fun plan(steps: List<DownloadStep>, ids: List<DownloadStep.Id>): List<DownloadStep> =
        steps.filter { it.at != DownloadStep.At.WAIT } + ids.map { DownloadStep(it) }

    /** The download is tried again: how it was found stays, the download itself starts anew. */
    fun again(steps: List<DownloadStep>): List<DownloadStep> =
        steps.takeWhile { it.id !in LATER }.filter { it.at == DownloadStep.At.OK || it.at == DownloadStep.At.BAD }

    /** The first line that says something, without yt-dlp's own dressing. */
    fun short(why: String): String =
        why.lineSequence().map { it.trim().removePrefix("ERROR:").trim() }.firstOrNull { it.isNotEmpty() }
            .orEmpty().replace(Regex("""^\[[\w:.]+]\s*(\S+:\s)?"""), "").take(MOST_WORDS)

    fun methodOf(steps: List<DownloadStep>): DownloadMethod? {
        // Checking is done for whichever method found it, so it names none.
        val ways = steps.filter { it.id !in LATER && it.id != DownloadStep.Id.CHECK }
        val last = ways.lastOrNull { it.at == DownloadStep.At.NOW || it.at == DownloadStep.At.OK }
            ?: ways.lastOrNull { it.at == DownloadStep.At.BAD }
        return when (last?.id) {
            null -> null
            DownloadStep.Id.DIRECT -> DownloadMethod.DIRECT
            DownloadStep.Id.YT_DLP -> DownloadMethod.YT_DLP
            else -> DownloadMethod.REDDOT
        }
    }

    /**
     * The size in yt-dlp's progress line, in bytes, and whether it is a guess ("of ~ 384.94MiB"): a
     * playlist doesn't say how big it is, so yt-dlp works it out from the pieces so far.
     */
    fun sizeIn(line: String): Pair<Double, Boolean>? {
        val m = Regex("""of\s+(~?)\s*([\d.]+)\s*([KMGT]?)i?B""").find(line) ?: return null
        val (guess, number, unit) = m.destructured
        val times = listOf("", "K", "M", "G", "T").indexOf(unit)
        val bytes = (number.toDoubleOrNull() ?: return null) * Math.pow(1024.0, times.toDouble())
        return bytes to guess.isNotEmpty()
    }

    private val LATER = setOf(DownloadStep.Id.DOWNLOAD, DownloadStep.Id.JOIN, DownloadStep.Id.SAVE)
}
