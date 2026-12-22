package com.junkfood.seal

// Modified by the Trawl project on 2026-12-22 (GPL-3.0 section 5(a)).
// Changes: downloads are kept alive by DownloadKeepAlive; App knows whether it is on screen; low
// memory no longer drops the queue's network callback; a crash is noted for the next start.

import android.annotation.SuppressLint
import android.app.Activity
import android.app.Application
import android.content.ClipboardManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.net.ConnectivityManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.IBinder
import androidx.core.content.getSystemService
import coil3.ImageLoader
import coil3.PlatformContext
import coil3.SingletonImageLoader
import coil3.video.VideoFrameDecoder
import coil3.network.okhttp.OkHttpNetworkFetcherFactory
import coil3.request.crossfade
import com.google.android.material.color.DynamicColors
import com.junkfood.seal.download.DownloadKeepAlive
import com.junkfood.seal.download.DownloaderV2
import com.junkfood.seal.download.DownloaderV2Impl
import com.junkfood.seal.ui.page.download.HomePageViewModel
import com.junkfood.seal.ui.page.downloadv2.configure.DownloadDialogViewModel
import com.junkfood.seal.ui.page.settings.directory.Directory
import com.junkfood.seal.ui.page.settings.network.CookiesViewModel
import com.junkfood.seal.ui.page.hidden.HiddenContentViewModel
import com.junkfood.seal.ui.page.tools.CommentDownloadViewModel
import com.junkfood.seal.ui.page.tools.ThumbnailDownloadViewModel
import com.junkfood.seal.ui.page.tools.VideoInfoDownloadViewModel
import com.junkfood.seal.ui.page.videolist.VideoListViewModel
import com.junkfood.seal.util.AUDIO_DIRECTORY
import com.junkfood.seal.util.COMMAND_DIRECTORY
import com.junkfood.seal.util.DownloadUtil
import com.junkfood.seal.util.FileUtil
import com.junkfood.seal.util.FileUtil.createEmptyFile
import com.junkfood.seal.util.FileUtil.getCookiesFile
import com.junkfood.seal.util.FileUtil.getExternalDownloadDirectory
import com.junkfood.seal.util.FileUtil.getExternalPrivateDownloadDirectory
import com.junkfood.seal.ui.bubble.BubbleFeed
import com.junkfood.seal.util.LAST_EXIT_CRASHED
import com.junkfood.seal.util.NotificationUtil
import com.junkfood.seal.util.PreferenceUtil
import com.junkfood.seal.util.PreferenceUtil.getString
import com.junkfood.seal.util.PreferenceUtil.updateBoolean
import com.junkfood.seal.util.PreferenceUtil.updateString
import com.junkfood.seal.util.makeToast
import com.junkfood.seal.util.SDCARD_URI
import com.junkfood.seal.util.UpdateUtil
import com.junkfood.seal.util.VIDEO_DIRECTORY
import com.junkfood.seal.util.YT_DLP_VERSION
import com.tencent.mmkv.MMKV
import com.yausername.aria2c.Aria2c
import com.yausername.ffmpeg.FFmpeg
import com.yausername.youtubedl_android.YoutubeDL
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.Interceptor
import okhttp3.OkHttpClient
import org.koin.android.ext.koin.androidContext
import org.koin.core.context.GlobalContext
import org.koin.android.ext.koin.androidLogger
import org.koin.core.context.startKoin
import org.koin.core.module.dsl.viewModel
import org.koin.dsl.module
import com.junkfood.seal.util.DatabaseUtil

class App : Application(), SingletonImageLoader.Factory {

    /**
     * Coil 3 does NOT bundle a network fetcher by default — without an explicit network
     * component every remote image (e.g. video thumbnails) silently fails to load, leaving
     * blank poster areas in the format/configure screens. We register the OkHttp fetcher and
     * attach a desktop browser User-Agent so thumbnail CDNs that reject the default client
     * (returning 403) still serve the image.
     */
    override fun newImageLoader(context: PlatformContext): ImageLoader {
        val callFactory = {
            OkHttpClient.Builder()
                .addNetworkInterceptor(
                    Interceptor { chain ->
                        val request =
                            chain
                                .request()
                                .newBuilder()
                                .header(
                                    "User-Agent",
                                    "Mozilla/5.0 (Windows NT 10.0; Win64; x64) " +
                                        "AppleWebKit/537.36 (KHTML, like Gecko) " +
                                        "Chrome/124.0.0.0 Safari/537.36",
                                )
                                .build()
                        chain.proceed(request)
                    }
                )
                .build()
        }
        return ImageLoader.Builder(context)
            .components {
                add(OkHttpNetworkFetcherFactory(callFactory = callFactory))
                // Lets a downloaded video stand in as its own thumbnail. Coil ships no video
                // support by default, so without this a File(...mp4) model silently produces
                // nothing -- which is exactly how the Links history ended up blank.
                add(VideoFrameDecoder.Factory())
            }
            .crossfade(true)
            .build()
    }

    override fun onCreate() {
        super.onCreate()
        MMKV.initialize(this)
        registerActivityLifecycleCallbacks(visibility)

        startKoin {
            androidLogger()
            androidContext(this@App)
            modules(
                module {
                    single<DownloaderV2> {
                        DownloaderV2Impl(androidContext()).also(BubbleFeed::follow)
                    }
                    viewModel { DownloadDialogViewModel(downloader = get()) }
                    viewModel { HomePageViewModel() }
                    viewModel { CookiesViewModel() }
                    viewModel { VideoListViewModel() }
                    viewModel { HiddenContentViewModel() }
                    viewModel { VideoInfoDownloadViewModel() }
                    viewModel { ThumbnailDownloadViewModel() }
                    viewModel { CommentDownloadViewModel() }
                }
            )
        }

        context = applicationContext
        packageInfo =
            packageManager.run {
                if (Build.VERSION.SDK_INT >= 33)
                    getPackageInfo(packageName, PackageManager.PackageInfoFlags.of(0))
                else getPackageInfo(packageName, 0)
            }
        applicationScope = CoroutineScope(SupervisorJob())
        DynamicColors.applyToActivitiesIfAvailable(this)

        clipboard = getSystemService()!!
        connectivityManager = getSystemService()!!

        applicationScope.launch((Dispatchers.IO)) {
            // Before anything renders the history, and cheap enough to be unconditional: after
            // the first launch it reads one boolean and returns.
            runCatching { DatabaseUtil.backfillToolBadgeOnce() }
            try {
                YoutubeDL.init(this@App)
                FFmpeg.init(this@App)
                Aria2c.init(this@App)
                // Pre-build the Netscape cookie file so it exists before the first
                // download. Wrapped in runCatching so a disk-full IOException here
                // does NOT propagate into the catch(Throwable) block above and
                // accidentally show the crash-report screen on the first app launch.
                runCatching {
                    DownloadUtil.getCookiesContentFromDatabase().getOrNull()?.let {
                        FileUtil.writeContentToFile(it, getCookiesFile())
                    }
                }
                UpdateUtil.deleteOutdatedApk()
            } catch (th: Throwable) {
                withContext(Dispatchers.Main) { startCrashReportActivity(th) }
            }
        }

        videoDownloadDir = VIDEO_DIRECTORY.getString(getExternalDownloadDirectory().absolutePath)

        audioDownloadDir = AUDIO_DIRECTORY.getString(File(videoDownloadDir, "Audio").absolutePath)
        if (!PreferenceUtil.containsKey(COMMAND_DIRECTORY)) {
            COMMAND_DIRECTORY.updateString(videoDownloadDir)
        }
        if (Build.VERSION.SDK_INT >= 26) NotificationUtil.createNotificationChannel()

        Thread.setDefaultUncaughtExceptionHandler { _, e ->
            try {
                LAST_EXIT_CRASHED.updateBoolean(true)
                GlobalContext.getOrNull()?.get<DownloaderV2>()?.cleanup()
                startCrashReportActivity(e)
            } catch (secondary: Throwable) {
                secondary.printStackTrace()
            } finally {
                android.os.Process.killProcess(android.os.Process.myPid())
            }
        }
    }

    // No onLowMemory() cleanup: it unregistered the queue's network callback and dropped its wake
    // lock while downloads were still running, and nothing ever put either back.

    /** Counts started activities, quick download's included: a foreground start needs one. */
    private val visibility =
        object : ActivityLifecycleCallbacks {
            private var started = 0

            override fun onActivityStarted(activity: Activity) {
                started++
                isVisible = true
                DownloadKeepAlive.onVisible()
            }

            override fun onActivityStopped(activity: Activity) {
                started = (started - 1).coerceAtLeast(0)
                isVisible = started > 0
            }

            override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) {}

            override fun onActivityResumed(activity: Activity) {}

            override fun onActivityPaused(activity: Activity) {}

            override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) {}

            override fun onActivityDestroyed(activity: Activity) {}
        }

    private fun startCrashReportActivity(th: Throwable) {
        th.printStackTrace()
        startActivity(
            Intent(this, CrashReportActivity::class.java)
                .setAction("$packageName.error_report")
                .apply {
                    flags = Intent.FLAG_ACTIVITY_NEW_TASK
                    putExtra("error_report", getVersionReport() + "\n" + th.stackTraceToString())
                }
        )
    }

    companion object {
        lateinit var clipboard: ClipboardManager
        lateinit var videoDownloadDir: String
        lateinit var audioDownloadDir: String
        lateinit var applicationScope: CoroutineScope
        lateinit var connectivityManager: ConnectivityManager
        lateinit var packageInfo: PackageInfo

        /** At least one of Trawl's activities is started. */
        @Volatile
        var isVisible = false
            private set

        @Volatile var isServiceRunning = false
        @Volatile private var boundDownloadService: DownloadService? = null

        private val connection =
            object : ServiceConnection {
                override fun onServiceConnected(className: ComponentName, service: IBinder) {
                    val binder = service as DownloadService.DownloadServiceBinder
                    boundDownloadService = binder.getService()
                    isServiceRunning = true
                }

                override fun onServiceDisconnected(arg0: ComponentName) {
                    // OS killed the service unexpectedly — allow startService() to restart it.
                    boundDownloadService = null
                    isServiceRunning = false
                }
            }

        /**
         * Called when the app becomes visible again (e.g. MainActivity.onResume()). If a
         * download's foreground promotion was previously blocked by the Android 12+
         * background-start restriction (see DownloadService.attemptPromoteToForeground), the
         * app being visible now satisfies the exemption, so we retry immediately instead of
         * waiting for the next task-state change to trigger it.
         */
        fun retryForegroundPromotionIfNeeded() {
            boundDownloadService?.retryPromoteToForegroundIfNeeded()
        }

        fun startService() {
            if (isServiceRunning) return
            // bindService() itself is safe on all API levels — the foreground-service-start
            // restriction (API 31+) is handled defensively inside DownloadService.onBind()
            // instead, so a crash there can never propagate back to this call site. This
            // try/catch is a last-resort safety net for any other unexpected binding failure
            // (e.g. SecurityException on some OEM ROMs), so a download task is never able to
            // take down the whole app process over a service-binding issue.
            runCatching {
                Intent(context.applicationContext, DownloadService::class.java).also { intent ->
                    context.applicationContext.bindService(
                        intent,
                        connection,
                        Context.BIND_AUTO_CREATE,
                    )
                }
            }
        }

        /**
         * Start the download service from a caller that is on screen RIGHT NOW.
         *
         * [startService] only binds, and a bind is asynchronous. Called from
         * QuickDownloadActivity -- which finishes as soon as the download is queued -- the
         * promotion inside onBind() lands after the app has gone invisible, and API 31+ refuses
         * it. The download keeps running because that refusal is caught, but as an ordinary
         * background task, which an aggressive ROM then freezes until the app is reopened. That is
         * the "shared downloads sit at 0% until I open Trawl" bug.
         *
         * Calling startForegroundService() while an activity is still visible uses the
         * visible-app exemption, so the promotion is legal and survives the activity going away.
         * Only ever call this from a visible caller: from the background it throws the very
         * exception it exists to avoid.
         */
        fun startServiceFromForeground() {
            startService()
            runCatching {
                val intent = Intent(context.applicationContext, DownloadService::class.java)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    context.applicationContext.startForegroundService(intent)
                } else {
                    context.applicationContext.startService(intent)
                }
            }
        }

        /** Only [DownloadKeepAlive] calls this: it alone knows whether anyone still needs it. */
        fun stopService() {
            isServiceRunning = false
            boundDownloadService = null
            runCatching { context.applicationContext.unbindService(connection) }
            // Started as well as bound: a start whose bind never connected would otherwise leave
            // the service and its notification up for good.
            runCatching {
                context.applicationContext.stopService(
                    Intent(context.applicationContext, DownloadService::class.java)
                )
            }
        }

        val privateDownloadDir: String
            get() =
                getExternalPrivateDownloadDirectory().run {
                    createEmptyFile(".nomedia")
                    absolutePath
                }

        fun updateDownloadDir(uri: Uri, directoryType: Directory) {
            when (directoryType) {
                Directory.AUDIO -> {
                    if (!FileUtil.isPrimaryStorageUri(uri)) {
                        context.makeToast(R.string.directory_not_supported)
                        return
                    }
                    val path = FileUtil.getRealPath(uri)
                    audioDownloadDir = path
                    PreferenceUtil.encodeString(AUDIO_DIRECTORY, path)
                }

                Directory.VIDEO -> {
                    if (!FileUtil.isPrimaryStorageUri(uri)) {
                        context.makeToast(R.string.directory_not_supported)
                        return
                    }
                    val path = FileUtil.getRealPath(uri)
                    videoDownloadDir = path
                    PreferenceUtil.encodeString(VIDEO_DIRECTORY, path)
                }

                Directory.CUSTOM_COMMAND -> {
                    if (!FileUtil.isPrimaryStorageUri(uri)) {
                        context.makeToast(R.string.directory_not_supported)
                        return
                    }
                    val path = FileUtil.getRealPath(uri)
                    PreferenceUtil.encodeString(COMMAND_DIRECTORY, path)
                }

                Directory.SDCARD -> {
                    context.contentResolver?.takePersistableUriPermission(
                        uri,
                        Intent.FLAG_GRANT_READ_URI_PERMISSION or
                            Intent.FLAG_GRANT_WRITE_URI_PERMISSION,
                    )
                    PreferenceUtil.encodeString(SDCARD_URI, uri.toString())
                }
            }
        }

        fun getVersionReport(): String {
            val versionName = packageInfo.versionName
            val page = packageInfo
            val versionCode =
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                    packageInfo.longVersionCode
                } else {
                    packageInfo.versionCode.toLong()
                }
            val release =
                if (Build.VERSION.SDK_INT >= 30) {
                    Build.VERSION.RELEASE_OR_CODENAME
                } else {
                    Build.VERSION.RELEASE
                }
            return StringBuilder()
                .append("App version: $versionName ($versionCode)\n")
                .append("Device information: Android $release (API ${Build.VERSION.SDK_INT})\n")
                .append("Supported ABIs: ${Build.SUPPORTED_ABIS.contentToString()}\n")
                .append("Yt-dlp version: ${YT_DLP_VERSION.getString()}\n")
                .toString()
        }

        fun isFDroidBuild(): Boolean = BuildConfig.FLAVOR == "fdroid"

        fun isDebugBuild(): Boolean = BuildConfig.DEBUG

        @SuppressLint("StaticFieldLeak") lateinit var context: Context
    }
}
