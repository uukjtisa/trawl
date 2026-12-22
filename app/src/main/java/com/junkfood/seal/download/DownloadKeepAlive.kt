package com.junkfood.seal.download

// Added by the Trawl project on 2026-12-21. GPL-3.0, like the rest of the app.

import android.content.Context
import android.net.wifi.WifiManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import com.junkfood.seal.App
import com.junkfood.seal.DownloadService
import com.junkfood.seal.ui.bubble.BubbleService
import com.junkfood.seal.util.PreferenceUtil

/**
 * Keeps downloads alive while Trawl is out of sight: the download service in the foreground, the
 * CPU awake and the Wi-Fi radio out of power save, for as long as anything holds it.
 *
 * Bugs fixed here (2026-12-21, "the download fails or gets hanged or pause not until i open trawl
 * first and stay there"):
 * - The queue only counted Running and FetchingInfo as work. The instant between "info fetched"
 *   and "download started" counted as idle, so the service was unbound and stopped, then started
 *   again a moment later from the background, which Android 12+ refuses. The download then ran as
 *   an ordinary background process that EMUI freezes.
 * - The legacy downloader (still loaded by a notification's Cancel and by the yt-dlp updater) ran
 *   its own idle check and stopped the same service under the queue's running downloads.
 * - Nothing held the Wi-Fi radio, so with the screen off a long download slowed to a crawl.
 *
 * The shape is Filet's TransferKeepAlive: one hold per owner, one set of locks for all of them,
 * and a short grace before letting go so a gap between two tasks is not a stop. The foreground
 * start happens while Trawl is on screen (the hold itself, or [onVisible] the next time an
 * activity starts), because from the background Android 12+ refuses it.
 */
object DownloadKeepAlive {
    /** DownloaderV2's queue: every download, quick download and bubble download. */
    const val QUEUE = "queue"

    /** The legacy [com.junkfood.seal.Downloader]: custom commands and the yt-dlp updater. */
    const val LEGACY = "legacy"

    /** The quick download sheet, from a share until it closes and the queue has the download. */
    const val QUICK_SHEET = "quick-sheet"

    /** A ceiling, so a hold that is never released cannot drain the battery for good. */
    private const val MAX_HOLD_MS = 6 * 60 * 60 * 1000L

    /** Long enough to bridge one task ending and the next starting; short enough to go unseen. */
    private const val STOP_GRACE_MS = 4_000L

    private val holders = HashSet<String>()
    private val main = Handler(Looper.getMainLooper())
    private var wake: PowerManager.WakeLock? = null
    private val wifi = ArrayList<WifiManager.WifiLock>()

    private val stopIfIdle = Runnable {
        synchronized(this) {
            if (holders.isNotEmpty()) return@Runnable
            letGoLocks()
            // Inside the lock, as the start is: a hold taken in between would be stopped.
            App.stopService()
        }
    }

    fun hold(owner: String) {
        synchronized(this) {
            main.removeCallbacks(stopIfIdle)
            if (holders.isEmpty() && wake == null) acquireLocks()
            holders += owner
            App.startService()
            promoteIfVisible()
        }
    }

    fun release(owner: String) {
        synchronized(this) {
            if (!holders.remove(owner)) return
            if (holders.isEmpty()) {
                main.removeCallbacks(stopIfIdle)
                main.postDelayed(stopIfIdle, STOP_GRACE_MS)
            }
        }
    }

    /** An activity just started: the one moment a refused foreground start can be made good. */
    fun onVisible() {
        synchronized(this) { if (holders.isNotEmpty()) promoteIfVisible() }
    }

    private fun promoteIfVisible() {
        // The floating window on screen counts too: it is how downloads start with Trawl closed.
        if ((App.isVisible || BubbleService.isRunning) && !DownloadService.isForeground) {
            App.startServiceFromForeground()
        }
    }

    /** One line on what Android allowed at this moment, for the error report. */
    fun describe(): String =
        "Trawl on screen: ${App.isVisible}, floating window: ${BubbleService.isRunning}, " +
            "foreground service: ${DownloadService.isForeground}, " +
            "network: ${PreferenceUtil.isNetworkAvailable()}"

    private fun acquireLocks() {
        val context = App.context
        runCatching {
            val pm = context.getSystemService(Context.POWER_SERVICE) as PowerManager
            wake =
                pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "Trawl::DownloadWakeLock").apply {
                    setReferenceCounted(false)
                    acquire(MAX_HOLD_MS)
                }
        }
        runCatching {
            val wm = context.applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager
            @Suppress("DEPRECATION")
            val modes = buildList {
                // Keeps the radio out of power save with the screen off.
                add(WifiManager.WIFI_MODE_FULL_HIGH_PERF)
                // Its successor; only takes effect with the screen on.
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    add(WifiManager.WIFI_MODE_FULL_LOW_LATENCY)
                }
            }
            for (mode in modes) {
                runCatching {
                    wifi +=
                        wm.createWifiLock(mode, "Trawl::DownloadWifi:$mode").apply {
                            setReferenceCounted(false)
                            acquire()
                        }
                }
            }
        }
    }

    private fun letGoLocks() {
        runCatching { wake?.takeIf { it.isHeld }?.release() }
        wake = null
        wifi.forEach { runCatching { if (it.isHeld) it.release() } }
        wifi.clear()
    }
}
