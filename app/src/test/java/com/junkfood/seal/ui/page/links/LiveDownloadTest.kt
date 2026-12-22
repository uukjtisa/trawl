package com.junkfood.seal.ui.page.links

// NEW FILE (Trawl project, 2026-12-22). Not inherited from upstream.

import com.junkfood.seal.download.Task
import com.junkfood.seal.download.Task.DownloadState
import com.junkfood.seal.util.DownloadUtil
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LiveDownloadTest {
    private fun task(url: String, id: String) =
        Task(url = url, preferences = DownloadUtil.DownloadPreferences.EMPTY, id = id)

    private fun state(ds: DownloadState) = Task.State(ds, null, Task.ViewState())

    @Test
    fun `a row follows only its own link`() {
        val tasks = mapOf(task("https://a", "1") to state(DownloadState.Running(taskId = "1", progress = 0.42f)))
        val live = LiveDownload.of("https://a", tasks)!!
        assertEquals(LiveDownload.Phase.DOWNLOADING, live.phase)
        assertEquals(42, live.percent)
        assertTrue(live.underway)
        assertNull(LiveDownload.of("https://b", tasks))
    }

    @Test
    fun `waiting is underway, failed can be tapped, finished shows the file again`() {
        val t = task("https://a", "1")
        assertTrue(LiveDownload.of("https://a", mapOf(t to state(DownloadState.Idle)))!!.underway)
        val failed = LiveDownload.of("https://a", mapOf(t to state(DownloadState.Error(message = "x", action = Task.RestartableAction.Download))))!!
        assertEquals(LiveDownload.Phase.FAILED, failed.phase)
        assertFalse(failed.underway)
        assertNull(LiveDownload.of("https://a", mapOf(t to state(DownloadState.Completed("/f.mp4")))))
    }
}
