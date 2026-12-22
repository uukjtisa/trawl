package com.junkfood.seal.ui.page.showpage

// NEW FILE (Trawl project, 2026-12-22). Not inherited from upstream.

import android.annotation.SuppressLint
import android.graphics.Bitmap
import android.os.Message
import android.os.SystemClock
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Link
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.RemoveModerator
import androidx.compose.material.icons.outlined.Shield
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.junkfood.seal.R
import com.junkfood.seal.download.DownloaderV2
import com.junkfood.seal.download.Task
import com.junkfood.seal.ui.component.OpenLinkMenuItem
import com.junkfood.seal.util.DownloadUtil
import com.junkfood.seal.util.PageCatch
import com.junkfood.seal.util.PageMedia
import com.junkfood.seal.util.PageShield
import com.junkfood.seal.util.PageWatch
import com.junkfood.seal.util.PageWatchRules
import com.junkfood.seal.util.ShieldRules
import com.junkfood.seal.util.makeToast
import org.koin.compose.koinInject

/**
 * A page the hidden browser could not get through, for the person to get through: past an intro, a
 * check for humans, an age gate. Playing the video is what catches it, and the bar below offers it.
 */
@SuppressLint("SetJavaScriptEnabled")
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ShowPage(url: String, onNavigateBack: () -> Unit, downloader: DownloaderV2 = koinInject()) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val start = remember(url) { PageWatchRules.unmarked(url) }
    val catch = remember(url) { PageCatch(scope) }
    var guard by remember { mutableStateOf<PageShield.Guard?>(null) }
    var shielded by remember { mutableStateOf(PageShield.isOn(start)) }
    var web by remember { mutableStateOf<WebView?>(null) }
    var address by remember { mutableStateOf(start) }
    var progress by remember { mutableIntStateOf(0) }
    var picking by remember { mutableStateOf(false) }
    var windowAt by remember { mutableLongStateOf(0L) }

    val download = { media: PageMedia ->
        // YouTube's own page goes to yt-dlp like any pasted link.
        val link =
            if (PageWatchRules.isYouTubePage(media.source) && !PageWatchRules.isYouTube(media.source)) media.source
            else PageWatch.keep(address, media)
        // The one that failed is what this page was opened for; this takes its place.
        downloader.getTaskStateMap().toMap().forEach { (task, state) ->
            if (task.url == url && state.downloadState is Task.DownloadState.Error) downloader.remove(task)
        }
        downloader.enqueue(
            Task(url = link, preferences = DownloadUtil.DownloadPreferences.createFromPreferences())
        )
        context.makeToast(R.string.page_queued)
    }

    BackHandler { if (web?.canGoBack() == true) web?.goBack() else onNavigateBack() }
    DisposableEffect(Unit) {
        onDispose {
            CookieManager.getInstance().flush()
            web?.stopLoading()
            web?.destroy()
        }
    }

    Scaffold(
        modifier = Modifier.fillMaxSize(),
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        text = hostOf(address),
                        style = MaterialTheme.typography.titleMedium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                },
                navigationIcon = {
                    IconButton(onClick = onNavigateBack) {
                        Icon(Icons.Outlined.Close, stringResource(R.string.close))
                    }
                },
                actions = {
                    ShieldMenu(hostOf(address), shielded) { on ->
                        PageShield.set(address, on)
                        guard?.top = address
                        shielded = PageShield.isOn(address)
                        web?.reload()
                    }
                    PageMenu(address) { web?.reload() }
                },
            )
        },
        bottomBar = {
            CatchBar(
                videos = catch.videos,
                onSeeAll = { picking = true },
                onDownload = { catch.videos.firstOrNull()?.let(download) },
            )
        },
    ) { padding ->
        Column(Modifier.padding(padding).fillMaxSize()) {
            if (progress in 1..99) {
                LinearProgressIndicator(progress = { progress / 100f }, modifier = Modifier.fillMaxWidth())
            }
            AndroidView(
                modifier = Modifier.fillMaxWidth().weight(1f),
                factory = {
                    WebView(it).apply {
                        // Else a page as tall as its view is asked for its height, and answers 0.
                        layoutParams =
                            ViewGroup.LayoutParams(
                                ViewGroup.LayoutParams.MATCH_PARENT,
                                ViewGroup.LayoutParams.MATCH_PARENT,
                            )
                        settings.apply {
                            javaScriptEnabled = true
                            domStorageEnabled = true
                            allowFileAccess = false
                            allowContentAccess = false
                            setSupportMultipleWindows(true)
                            javaScriptCanOpenWindowsAutomatically = false
                            userAgentString = PageWatch.browserAgent(userAgentString)
                        }
                        CookieManager.getInstance().setAcceptCookie(true)
                        val shield = PageShield.Guard(this).apply { attach() }
                        shield.top = start
                        guard = shield
                        catch.listenTo(this)
                        webViewClient =
                            object : WebViewClient() {
                                override fun shouldInterceptRequest(
                                    view: WebView,
                                    request: WebResourceRequest,
                                ): WebResourceResponse? {
                                    shield.judge(request)?.let { return it }
                                    catch.hear(request)
                                    return null
                                }

                                override fun shouldOverrideUrlLoading(
                                    view: WebView,
                                    request: WebResourceRequest,
                                ): Boolean {
                                    if (request.url.scheme != "http" && request.url.scheme != "https") return true
                                    val to = request.url.toString()
                                    if (!request.isForMainFrame || hostOf(to) == hostOf(address)) return false
                                    // The trick of opening the page anew and sending this one to an ad.
                                    val trap = SystemClock.elapsedRealtime() - windowAt < 2_000
                                    val stop = shield.on && !ShieldRules.isTrustedWindow(to) && (trap || shield.isAdPage(to))
                                    if (stop) context.makeToast(R.string.page_ad_stopped)
                                    return stop
                                }

                                override fun onPageStarted(view: WebView, started: String, favicon: Bitmap?) {
                                    address = started
                                    shield.top = started
                                    shielded = shield.on
                                    catch.opened(started)
                                }

                                override fun doUpdateVisitedHistory(view: WebView, now: String, reload: Boolean) {
                                    // A site that swaps the video without loading a new page.
                                    address = now
                                    shield.top = now
                                    catch.opened(now, rewrote = true)
                                }

                                override fun onPageFinished(view: WebView, finished: String) = catch.named(view)
                            }
                        webChromeClient =
                            object : WebChromeClient() {
                                override fun onProgressChanged(view: WebView, now: Int) {
                                    progress = now
                                }

                                // A site that swaps videos names the new one without loading a page.
                                override fun onReceivedTitle(view: WebView, name: String?) = catch.named(view)

                                override fun onCreateWindow(
                                    view: WebView,
                                    isDialog: Boolean,
                                    byTap: Boolean,
                                    result: Message,
                                ): Boolean {
                                    if (!byTap) return false
                                    windowAt = SystemClock.elapsedRealtime()
                                    // It only says where it wants to go once it has a window, so it
                                    // gets one nobody sees. The site itself may go on in this one.
                                    val probe = WebView(view.context)
                                    probe.webViewClient =
                                        object : WebViewClient() {
                                            override fun onPageStarted(v: WebView, to: String, icon: Bitmap?) {
                                                v.stopLoading()
                                                val wanted = !shield.on || hostOf(to) == hostOf(address) || ShieldRules.isTrustedWindow(to)
                                                if (wanted && to.startsWith("http")) view.loadUrl(to)
                                                v.post { v.destroy() }
                                            }
                                        }
                                    (result.obj as WebView.WebViewTransport).webView = probe
                                    result.sendToTarget()
                                    return true
                                }
                            }
                        web = this
                        loadUrl(start)
                    }
                },
            )
        }
    }

    if (picking) {
        PickVideoSheet(
            videos = catch.videos,
            onDismissRequest = { picking = false },
            onDownload = {
                picking = false
                download(it)
            },
        )
    }
}

private fun hostOf(url: String) = url.substringAfter("://").substringBefore('/').removePrefix("www.")

/** Strong or off, for this site. */
@Composable
private fun ShieldMenu(site: String, on: Boolean, onChange: (Boolean) -> Unit) {
    var open by remember { mutableStateOf(false) }
    TextButton(onClick = { open = true }) {
        Icon(if (on) Icons.Outlined.Shield else Icons.Outlined.RemoveModerator, null)
        Text(
            text = stringResource(if (on) R.string.page_shield_strong else R.string.page_shield_off),
            modifier = Modifier.padding(start = 4.dp),
        )
    }
    DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
        Text(
            text = stringResource(R.string.page_shield_title, site),
            style = MaterialTheme.typography.titleSmall,
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
        )
        listOf(true to R.string.page_shield_strong, false to R.string.page_shield_off).forEach { (value, name) ->
            DropdownMenuItem(
                text = { Text(stringResource(name)) },
                leadingIcon = { RadioButton(selected = on == value, onClick = null) },
                onClick = {
                    open = false
                    if (on != value) onChange(value)
                },
            )
        }
    }
}

@Composable
private fun PageMenu(address: String, onReload: () -> Unit) {
    var open by remember { mutableStateOf(false) }
    val clipboard = LocalClipboardManager.current
    val context = LocalContext.current
    IconButton(onClick = { open = true }) {
        Icon(Icons.Outlined.MoreVert, stringResource(R.string.show_more_actions))
    }
    DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
        DropdownMenuItem(
            text = { Text(stringResource(R.string.page_reload)) },
            leadingIcon = { Icon(Icons.Outlined.Refresh, null) },
            onClick = {
                open = false
                onReload()
            },
        )
        OpenLinkMenuItem(address) { open = false }
        DropdownMenuItem(
            text = { Text(stringResource(R.string.copy_link)) },
            leadingIcon = { Icon(Icons.Outlined.Link, null) },
            onClick = {
                open = false
                clipboard.setText(AnnotatedString(address))
                context.makeToast(R.string.link_copied)
            },
        )
    }
}

/** Says what to do until something plays, then offers it. */
@Composable
private fun CatchBar(videos: List<PageMedia>, onSeeAll: () -> Unit, onDownload: () -> Unit) {
    Surface(color = MaterialTheme.colorScheme.surfaceContainer) {
        Column(
            modifier =
                Modifier.fillMaxWidth().navigationBarsPadding().padding(horizontal = 16.dp, vertical = 8.dp)
        ) {
            val video = videos.firstOrNull()
            if (video == null) {
                Text(
                    text = stringResource(R.string.page_press_play),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(vertical = 12.dp),
                )
                return@Column
            }
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Column(Modifier.weight(1f)) {
                    Text(
                        text = video.title.ifBlank { stringResource(R.string.page_embedded) },
                        style = MaterialTheme.typography.titleSmall,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = video.facts(),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                if (videos.size > 1) {
                    TextButton(onClick = onSeeAll) {
                        Text(stringResource(R.string.page_see_all, videos.size))
                    }
                }
                Button(onClick = onDownload) { Text(stringResource(R.string.download)) }
            }
        }
    }
}
