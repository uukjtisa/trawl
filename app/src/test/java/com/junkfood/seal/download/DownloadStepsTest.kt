package com.junkfood.seal.download

// NEW FILE (Trawl project, 2026-12-23). Not inherited from upstream.

import com.junkfood.seal.download.DownloadStep.At
import com.junkfood.seal.download.DownloadStep.Id
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class DownloadStepsTest {
    @After fun clean() = StepLog.forget("t")

    private fun List<DownloadStep>.said() = map { "${it.id}${if (it.name.isEmpty()) "" else ":" + it.name} ${it.at}" }

    @Test fun `moving on ends what was running and says how long it took`() {
        var s = DownloadSteps.on(emptyList(), Id.DIRECT, "", 100)
        s = DownloadSteps.on(s, Id.DOWNLOAD, "", 400)
        assertEquals(listOf("DIRECT OK", "DOWNLOAD NOW"), s.said())
        assertEquals(300L, s[0].took)
    }

    @Test fun `a method that found nothing stays listed above the next one`() {
        var s = DownloadSteps.on(emptyList(), Id.DIRECT, "", 0)
        s = DownloadSteps.failed(s, 10, "No route")
        s = DownloadSteps.on(s, Id.YT_DLP, "", 20)
        assertEquals(listOf("DIRECT BAD", "YT_DLP NOW"), s.said())
        assertEquals("No route", s[0].why)
    }

    @Test fun `joining that was never needed says so`() {
        var s = DownloadSteps.plan(emptyList(), listOf(Id.DOWNLOAD, Id.JOIN, Id.SAVE))
        s = DownloadSteps.on(s, Id.DOWNLOAD, "", 0)
        s = DownloadSteps.skipped(s, Id.JOIN)
        s = DownloadSteps.on(s, Id.SAVE, "", 5)
        assertEquals(listOf("DOWNLOAD OK", "JOIN SKIPPED", "SAVE NOW"), s.said())
    }

    @Test fun `a second try keeps how it was found and lists the download once`() {
        var s = DownloadSteps.on(emptyList(), Id.YT_DLP, "", 0)
        s = DownloadSteps.on(s, Id.DOWNLOAD, "", 1)
        s = DownloadSteps.failed(s, 2, "HTTP 403")
        s = DownloadSteps.on(DownloadSteps.again(s), Id.DOWNLOAD, "", 3)
        assertEquals(listOf("YT_DLP OK", "DOWNLOAD NOW"), s.said())
    }

    @Test fun `the method is the one that is working or that worked`() {
        assertNull(DownloadSteps.methodOf(emptyList()))
        var s = DownloadSteps.failed(DownloadSteps.on(emptyList(), Id.DIRECT, "", 0), 1, "")
        assertEquals(DownloadMethod.DIRECT, DownloadSteps.methodOf(s))
        s = DownloadSteps.failed(DownloadSteps.on(s, Id.YT_DLP, "", 2), 3, "")
        s = DownloadSteps.on(s, Id.OPEN_PAGE, "", 4)
        assertEquals(DownloadMethod.REDDOT, DownloadSteps.methodOf(s))
        s = DownloadSteps.on(s, Id.DOWNLOAD, "", 5)
        assertEquals(DownloadMethod.REDDOT, DownloadSteps.methodOf(s))
    }

    @Test fun `a video picked in the browser is RedDot's, whoever reads its playlist`() {
        StepLog.during("t") {
            StepLog.caught()
            StepLog.on(Id.CHECK)
            StepLog.on(Id.DOWNLOAD)
        }
        assertEquals(listOf("CATCH OK", "CHECK OK", "DOWNLOAD NOW"), StepLog.of("t").said())
        assertEquals(DownloadMethod.REDDOT, DownloadSteps.methodOf(StepLog.of("t")))
    }

    @Test fun `a page Trawl opened itself is not said to be picked by hand`() {
        StepLog.during("t") {
            StepLog.on(Id.OPEN_PAGE)
            StepLog.on(Id.FOUND)
            StepLog.caught()
        }
        assertEquals(listOf("OPEN_PAGE OK", "FOUND NOW"), StepLog.of("t").said())
    }

    @Test fun `checking what a site's own route found leaves it Trawl Direct`() {
        val s = DownloadSteps.on(DownloadSteps.on(emptyList(), Id.DIRECT, "", 0), Id.CHECK, "", 1)
        assertEquals(DownloadMethod.DIRECT, DownloadSteps.methodOf(s))
    }

    @Test fun `a playlist's size is a guess and a file's is not`() {
        assertEquals(384.94 * 1024 * 1024 to true, DownloadSteps.sizeIn("[download] 37.0% of ~ 384.94MiB at 2.33MiB/s ETA 01:45 (frag 40/108)"))
        assertEquals(10.0 * 1024 * 1024 to false, DownloadSteps.sizeIn("[download]  45.3% of   10.00MiB at 2.50MiB/s ETA 00:03"))
        assertNull(DownloadSteps.sizeIn("[download] Destination: a.mp4"))
    }

    @Test fun `a site's routes take the place of its one step`() {
        StepLog.during("t") {
            StepLog.on(Id.DIRECT)
            assertNull(StepLog.route<String>("X") { null })
            assertEquals("a", StepLog.route("vxTwitter") { "a" })
        }
        assertEquals(listOf("DIRECT:X BAD", "DIRECT:vxTwitter OK"), StepLog.of("t").said())
    }

    @Test fun `outside a download nothing is noted`() {
        StepLog.on(Id.DIRECT)
        assertEquals("a", StepLog.route("X") { "a" })
        assertEquals(emptyList<DownloadStep>(), StepLog.of("t"))
    }

    @Test fun `a reason is one plain line`() {
        assertEquals("Video unavailable", DownloadSteps.short("\nERROR: [youtube] abc123: Video unavailable\nmore"))
        assertEquals(At.WAIT, DownloadStep(Id.SAVE).at)
    }
}
