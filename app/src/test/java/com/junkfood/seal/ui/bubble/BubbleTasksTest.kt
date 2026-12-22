package com.junkfood.seal.ui.bubble

// NEW FILE (Trawl project, 2026-12-22). Not inherited from upstream.

import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test

class BubbleTasksTest {
    private fun row(id: String, state: BubbleTaskState, progress: Float = 0f) =
        BubbleTask(id, id, progress, state, url = "https://x/$id")

    private val shown
        get() = BubbleTasks.tasks.value.map { it.id to it.state }

    @Before fun empty() = BubbleTasks.clear()

    @Test
    fun `a row at 100 percent becomes done`() {
        BubbleTasks.publish(listOf(row("a", BubbleTaskState.RUNNING, 1f)))
        BubbleTasks.publish(listOf(row("a", BubbleTaskState.DONE, 1f)))
        assertEquals(listOf("a" to BubbleTaskState.DONE), shown)
        // The queue lets go of it later; the finished row stays until it ages out.
        BubbleTasks.publish(emptyList())
        assertEquals(listOf("a" to BubbleTaskState.DONE), shown)
    }

    @Test
    fun `a running row whose task is gone goes too`() {
        BubbleTasks.publish(listOf(row("a", BubbleTaskState.RUNNING)))
        BubbleTasks.publish(emptyList())
        assertEquals(emptyList<Any>(), shown)
    }

    @Test
    fun `an aged out row does not come back while the queue still has the task`() {
        BubbleTasks.publish(listOf(row("a", BubbleTaskState.RUNNING)))
        val done = listOf(row("a", BubbleTaskState.DONE))
        BubbleTasks.publish(done)
        BubbleTasks.ageOut(System.currentTimeMillis() + BubbleTasks.AGE_OUT_MS + 1)
        BubbleTasks.publish(done)
        assertEquals(emptyList<Any>(), shown)
    }

    @Test
    fun `a cleared failure returns only when it is tried again`() {
        BubbleTasks.publish(listOf(row("a", BubbleTaskState.ERROR)))
        BubbleTasks.forgetSettled()
        BubbleTasks.publish(listOf(row("a", BubbleTaskState.ERROR)))
        assertEquals(emptyList<Any>(), shown)
        BubbleTasks.publish(listOf(row("a", BubbleTaskState.QUEUED)))
        assertEquals(listOf("a" to BubbleTaskState.QUEUED), shown)
    }
}
