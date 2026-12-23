package com.junkfood.seal.download

// NEW FILE (Trawl project, 2026-12-23). Not inherited from upstream.

import com.junkfood.seal.download.DownloadStep.Id
import java.util.concurrent.ConcurrentHashMap

/**
 * Where the code that does the work says what it is doing. It is deep inside a resolver or a hidden
 * page by then and knows a link, not a download, so the download is the one its thread is working
 * for ([during]). Outside of one, everything here does nothing.
 */
object StepLog {
    private val current = ThreadLocal<String?>()
    private val lists = ConcurrentHashMap<String, List<DownloadStep>>()

    /** The queue's: told of every change, to keep it with the download. */
    @Volatile var onChange: ((String, List<DownloadStep>) -> Unit)? = null

    val task: String?
        get() = current.get()

    fun <T> during(task: String?, block: () -> T): T {
        val before = current.get()
        current.set(task)
        return try {
            block()
        } finally {
            current.set(before)
        }
    }

    fun begin(task: String, steps: List<DownloadStep> = emptyList()) = put(task, steps)

    fun on(id: Id, name: String = "", task: String? = this.task) =
        change(task) { DownloadSteps.on(it, id, name, now()) }

    /** The video came from a page a person had open. A page Trawl opened itself has its own steps. */
    fun caught(task: String? = this.task) =
        change(task) { list ->
            if (list.any { it.id == Id.OPEN_PAGE || it.id == Id.CATCH }) list
            else DownloadSteps.ended(DownloadSteps.on(list, Id.CATCH, "", now()), now())
        }

    fun ended(note: String = "", task: String? = this.task) =
        change(task) { DownloadSteps.ended(it, now(), note) }

    fun failed(why: String, task: String? = this.task) =
        change(task) { DownloadSteps.failed(it, now(), why) }

    fun plan(vararg ids: Id, task: String? = this.task) =
        change(task) { DownloadSteps.plan(it, ids.toList()) }

    fun skipped(id: Id, task: String? = this.task) = change(task) { DownloadSteps.skipped(it, id) }

    fun of(task: String): List<DownloadStep> = lists[task].orEmpty()

    fun forget(task: String) {
        lists.remove(task)
    }

    /**
     * One of several ways to the same site. The site's own step stands for them until the first of
     * them is tried, and then they stand for themselves.
     */
    fun <T> route(name: String, block: () -> T?): T? {
        val task = task ?: return block()
        change(task) { list -> list.filterNot { it.id == Id.DIRECT && it.at == DownloadStep.At.NOW && it.name.isEmpty() } }
        on(Id.DIRECT, name, task)
        val got = block()
        if (got != null) ended(task = task) else failed("", task)
        return got
    }

    private fun change(task: String?, how: (List<DownloadStep>) -> List<DownloadStep>) {
        if (task == null) return
        val was = lists[task].orEmpty()
        val now = how(was)
        if (now != was) put(task, now)
    }

    private fun put(task: String, steps: List<DownloadStep>) {
        lists[task] = steps
        onChange?.invoke(task, steps)
    }

    private fun now() = System.currentTimeMillis()
}
