package com.junkfood.seal.util

// NEW FILE (Trawl project, 2026-12-22). Not inherited from upstream.

import com.junkfood.seal.download.StepLog
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/**
 * What is being tried for the link in the sheet, as it happens: Trawl's own route, then yt-dlp,
 * each with its answer. A spinner said none of that, and a failure showed only the last error.
 */
object ResolveTrace {
    enum class Outcome {
        TRYING,
        OK,
        FAILED,
    }

    data class Step(val label: String, val outcome: Outcome, val detail: String = "")

    private val _steps = MutableStateFlow<Pair<String, List<Step>>>("" to emptyList())
    val steps = _steps.asStateFlow()

    /** Only the link in the sheet is traced; the queue resolves others behind it. */
    fun begin(url: String) {
        _steps.value = url to emptyList()
    }

    fun step(url: String, label: String, outcome: Outcome, detail: String = "") {
        _steps.update { (current, list) ->
            if (current != url) return@update current to list
            val step = Step(label, outcome, detail)
            val at = list.indexOfFirst { it.label == label }
            // A settled answer read again from the cache must not flip back to "trying".
            if (at >= 0 && outcome == Outcome.TRYING) current to list
            else if (at >= 0) current to list.toMutableList().also { it[at] = step }
            else current to list + step
        }
    }

    /** Runs [block] as one step: null is a miss. The reason is what the site last answered. */
    fun <T> route(url: String, label: String, block: () -> T?): T? {
        step(url, label, Outcome.TRYING)
        PageHttp.lastFailure.remove()
        val result = runCatching(block).getOrNull()
        val why = if (result == null) PageHttp.lastFailure.get().orEmpty() else ""
        if (result == null) StepLog.failed(why) else StepLog.ended()
        step(url, label, if (result == null) Outcome.FAILED else Outcome.OK, why)
        return result
    }

    /** For the error report: both failures, not only the last. */
    fun report(url: String): String =
        steps.value
            .takeIf { it.first == url }
            ?.second
            .orEmpty()
            .filter { it.outcome == Outcome.FAILED && it.detail.isNotBlank() }
            .joinToString("\n") { "${it.label}: ${it.detail}" }
}
