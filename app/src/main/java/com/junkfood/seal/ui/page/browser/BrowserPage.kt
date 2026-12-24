package com.junkfood.seal.ui.page.browser

// NEW FILE (Trawl project, 2026-12-23). Not inherited from upstream.

import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import com.junkfood.seal.ui.component.SealModalBottomSheet
import com.junkfood.seal.util.DatabaseUtil
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.material.icons.outlined.Cookie
import com.junkfood.seal.browser.CookieSites
import android.view.ViewGroup
import android.view.inputmethod.InputMethodManager
import android.webkit.WebView
import android.widget.FrameLayout
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.ArrowForward
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.DesktopWindows
import androidx.compose.material.icons.outlined.History
import androidx.compose.material.icons.outlined.KeyboardArrowDown
import androidx.compose.material.icons.outlined.KeyboardArrowUp
import androidx.compose.material.icons.outlined.Link
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.RemoveModerator
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.Shield
import androidx.compose.material.icons.outlined.StarBorder
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.junkfood.seal.R
import com.junkfood.seal.browser.BrowserTab
import com.junkfood.seal.browser.BrowserTabs
import com.junkfood.seal.browser.RedDotHost
import com.junkfood.seal.browser.WebAddress
import com.junkfood.seal.database.ExtrasDb
import com.junkfood.seal.database.PageBookmark
import com.junkfood.seal.ui.component.OpenLinkMenuItem
import com.junkfood.seal.ui.component.SealDialog
import com.junkfood.seal.ui.theme.TrawlShape
import com.junkfood.seal.util.PageMedia
import com.junkfood.seal.util.PageWatch
import com.junkfood.seal.util.PageWatchRules
import com.junkfood.seal.util.ShieldRules
import com.junkfood.seal.util.makeToast
import kotlinx.coroutines.launch

private enum class Sheet { TABS, SHIELD, CLEAR, COOKIES }

/**
 * Trawl's own browser: for getting to a video and taking it, and for nothing else. It has RedDot and
 * the shield built in, a few tabs, bookmarks and a history, and no settings.
 *
 * [url] opens a page in a tab of its own; empty goes on where the browser was left.
 */
@Composable
fun BrowserPage(
    url: String,
    onNavigateBack: () -> Unit,
    onOpenLibrary: () -> Unit,
    onOpenCookies: () -> Unit,
    /** Asks how a video is to be saved, sound first when true. */
    onDownload: (String, Boolean) -> Unit,
    /** Opened from the cookies page: to add a site, or to see one's. */
    forCookies: String = "",
) {
    val context = LocalContext.current
    var arrived by rememberSaveable { mutableStateOf(false) }
    var sheet by remember { mutableStateOf<Sheet?>(null) }
    var finding by remember { mutableStateOf(false) }
    val pull = rememberRedDotPull()
    var adding by rememberSaveable { mutableStateOf(forCookies == FOR_NEW) }
    val scope = rememberCoroutineScope()

    LaunchedEffect(url) {
        BrowserTabs.restore()
        // Coming back from the history page must not open the same page again.
        if (!arrived) {
            if (url.isNotEmpty()) BrowserTabs.openFor(url) else if (adding) BrowserTabs.open()
            if (forCookies == FOR_SITE) sheet = Sheet.COOKIES
        }
        arrived = true
    }
    DisposableEffect(Unit) {
        RedDotHost.onClosePanel = { pull.go(false) }
        RedDotHost.onCopy = onDownload
        onDispose {
            RedDotHost.onClosePanel = null
            RedDotHost.onCopy = null
            RedDotHost.panelHidden()
        }
    }
    val tab = BrowserTabs.current
    LaunchedEffect(tab) {
        finding = false
        pull.go(false)
    }
    LaunchedEffect(pull.open) { if (pull.open) RedDotHost.panelShown() else RedDotHost.panelHidden() }

    val download = { media: PageMedia ->
        val page = tab?.url.orEmpty()
        // YouTube's own page goes to yt-dlp like any pasted link.
        val link =
            if (PageWatchRules.isYouTubePage(media.source) && !PageWatchRules.isYouTube(media.source)) media.source
            else PageWatch.keep(page, media)
        // The one that failed is what this page was opened for; this takes its place once it is queued.
        tab?.replacing?.let { PageWatch.replaces(link, it) }
        onDownload(link, false)
    }

    BackHandler {
        when {
            pull.open -> pull.go(false)
            finding -> finding = false
            tab?.back() == true -> Unit
            else -> onNavigateBack()
        }
    }

    // A Surface, not a painted Box: it also sets the colour that text and icons on it take.
    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.surface) {
        Box(Modifier.fillMaxSize()) {
            // The page ends where RedDot's bar begins, or where the keyboard does when that is higher.
            val bar = WindowInsets(bottom = if (tab?.web != null) pull.rest else 0)
            Column(Modifier.fillMaxSize().statusBarsPadding().windowInsetsPadding(WindowInsets.ime.union(bar))) {
                HeaderBar(
                    tab = tab,
                    onClose = onNavigateBack,
                    onShield = { sheet = Sheet.SHIELD },
                    onTabs = {
                        tab?.snap()
                        sheet = Sheet.TABS
                    },
                    onFind = { finding = true },
                    onLibrary = onOpenLibrary,
                    onClear = { sheet = Sheet.CLEAR },
                    onCookies = { sheet = Sheet.COOKIES },
                )
                if (finding && tab?.web != null) FindBar(tab.web!!) { finding = false }
                val progress = tab?.progress ?: 0
                if (progress in 1..99) LinearProgressIndicator(progress = { progress / 100f }, modifier = Modifier.fillMaxWidth())
                StoppedBar(tab)
                if (adding) {
                    AddSiteStrip(
                        ready = tab?.web != null,
                        onAdd = {
                            val here = tab?.url.orEmpty()
                            scope.launch {
                                CookieSites.turn(here, true)
                                context.makeToast(context.getString(R.string.cookies_site_on, CookieSites.siteOf(here)))
                                onNavigateBack()
                            }
                        },
                    )
                }
                Box(
                    Modifier.fillMaxWidth().weight(1f).onGloballyPositioned {
                        val at = it.boundsInRoot()
                        RedDotHost.pageTop = at.top
                        RedDotHost.pageHeight = at.height.coerceAtLeast(1f)
                    }
                ) {
                    if (tab?.web != null) PageView(tab) else if (tab != null) StartPage { tab.go(it) }
                }
            }
            if (tab?.web != null) RedDotSheet(tab, pull, download)
        }
    }

    when (sheet) {
        Sheet.TABS -> TabsSheet { sheet = null }
        Sheet.SHIELD -> tab?.let { ShieldSheet(it) { sheet = null } }
        Sheet.CLEAR -> ClearDataDialog { sheet = null }
        Sheet.COOKIES ->
            tab?.takeIf { it.web != null }?.let {
                CookiesSheet(it, onAll = { sheet = null; onOpenCookies() }, onDismiss = { sheet = null })
            }
        null -> Unit
    }
    tab?.let { ShieldQuestions(it) }
}

@Composable
private fun PageView(tab: BrowserTab) {
    val context = LocalContext.current
    DisposableEffect(tab) {
        tab.shownIn(context)
        onDispose { tab.shownIn(null) }
    }
    AndroidView(
        modifier = Modifier.fillMaxSize(),
        factory = { FrameLayout(it) },
        update = { frame ->
            val web = tab.web ?: return@AndroidView
            if (web.parent != frame) {
                frame.removeAllViews()
                (web.parent as? ViewGroup)?.removeView(web)
                frame.addView(web)
            }
        },
        onRelease = { it.removeAllViews() },
    )
}

// -------------------------------------------------------------------- the bar on top

@Composable
private fun HeaderBar(
    tab: BrowserTab?,
    onClose: () -> Unit,
    onShield: () -> Unit,
    onTabs: () -> Unit,
    onFind: () -> Unit,
    onLibrary: () -> Unit,
    onClear: () -> Unit,
    onCookies: () -> Unit,
) {
    val scheme = MaterialTheme.colorScheme
    Row(
        // As low as fingers allow: what it leaves goes to the page.
        modifier = Modifier.fillMaxWidth().height(44.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        IconButton(onClick = onClose) { Icon(Icons.Outlined.Close, stringResource(R.string.close)) }
        Row(
            modifier = Modifier.weight(1f).height(36.dp).clip(TrawlShape.UrlBar).background(scheme.surfaceContainer),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            val open = tab?.web != null
            val guard = tab?.guard
            val on = guard?.on ?: true
            Row(
                modifier =
                    Modifier.fillMaxHeight().clickable(enabled = open, onClick = onShield).padding(start = 12.dp, end = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Icon(
                    if (on) Icons.Outlined.Shield else Icons.Outlined.RemoveModerator,
                    stringResource(R.string.shield_name),
                    tint = if (on) com.junkfood.seal.ui.theme.LocalTrawlTokens.current.ok else scheme.onSurfaceVariant,
                    modifier = Modifier.size(20.dp),
                )
                val blocked = guard?.blocked ?: 0
                if (open && on && blocked > 0) Text(if (blocked > 999) "999+" else "$blocked", style = MaterialTheme.typography.labelMedium)
            }
            AddressField(tab, Modifier.weight(1f))
            if (open) {
                IconButton(onClick = { tab?.web?.reload() }) {
                    Icon(Icons.Outlined.Refresh, stringResource(R.string.page_reload), modifier = Modifier.size(20.dp))
                }
            }
        }
        IconButton(onClick = onTabs) {
            Box(
                Modifier.size(22.dp).border(2.dp, scheme.onSurface, MaterialTheme.shapes.extraSmall),
                contentAlignment = Alignment.Center,
            ) {
                Text("${BrowserTabs.all.size}", style = MaterialTheme.typography.labelSmall)
            }
        }
        BrowserMenu(tab, onFind, onLibrary, onClear, onCookies)
    }
}

/** Shows the site, and turns into the whole address when it is touched. */
@Composable
private fun AddressField(tab: BrowserTab?, modifier: Modifier) {
    val focus = LocalFocusManager.current
    val scheme = MaterialTheme.colorScheme
    var typing by remember(tab) { mutableStateOf(false) }
    var text by remember(tab) { mutableStateOf(TextFieldValue("")) }
    val shown = if (tab?.web == null) "" else ShieldRules.site(tab.url)
    BasicTextField(
        value = if (typing) text else TextFieldValue(shown),
        onValueChange = { if (typing) text = it },
        singleLine = true,
        textStyle = MaterialTheme.typography.bodyMedium.copy(color = scheme.onSurface),
        cursorBrush = SolidColor(scheme.primary),
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Go, autoCorrectEnabled = false),
        keyboardActions =
            KeyboardActions(
                onGo = {
                    WebAddress.of(text.text)?.let { tab?.go(it) }
                    focus.clearFocus()
                }
            ),
        modifier =
            modifier.onFocusChanged {
                if (it.isFocused && !typing) {
                    val whole = if (tab?.web == null) "" else tab.url
                    text = TextFieldValue(whole, TextRange(0, whole.length))
                }
                typing = it.isFocused
            },
        decorationBox = { inner ->
            if (if (typing) text.text.isEmpty() else shown.isEmpty()) {
                Text(
                    stringResource(R.string.browser_address_hint),
                    style = MaterialTheme.typography.bodyMedium,
                    color = scheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            inner()
        },
    )
}

@Composable
private fun BrowserMenu(tab: BrowserTab?, onFind: () -> Unit, onLibrary: () -> Unit, onClear: () -> Unit, onCookies: () -> Unit) {
    var open by remember { mutableStateOf(false) }
    val clipboard = LocalClipboardManager.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val bookmarks by ExtrasDb.dao.bookmarks().collectAsState(emptyList())
    val here = tab?.url.orEmpty()
    val kept = bookmarks.any { it.url == here }
    val onPage = tab?.web != null
    Box {
        IconButton(onClick = { open = true }) { Icon(Icons.Outlined.MoreVert, stringResource(R.string.show_more_actions)) }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            if (onPage) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
                    IconButton(enabled = tab!!.canBack, onClick = { tab.back(); open = false }) {
                        Icon(Icons.AutoMirrored.Outlined.ArrowBack, stringResource(R.string.back))
                    }
                    IconButton(enabled = tab.canForward, onClick = { tab.forward(); open = false }) {
                        Icon(Icons.AutoMirrored.Outlined.ArrowForward, stringResource(R.string.browser_forward))
                    }
                    IconButton(
                        onClick = {
                            scope.launch {
                                if (kept) ExtrasDb.dao.dropBookmark(here)
                                else ExtrasDb.dao.bookmark(PageBookmark(here, tab.title.ifBlank { ShieldRules.site(here) }, System.currentTimeMillis()))
                            }
                        }
                    ) {
                        Icon(
                            if (kept) Icons.Filled.Star else Icons.Outlined.StarBorder, // STANDARD OK: filled means it is on
                            stringResource(if (kept) R.string.browser_unbookmark else R.string.browser_bookmark),
                            tint = if (kept) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    IconButton(onClick = { tab.web?.reload(); open = false }) {
                        Icon(Icons.Outlined.Refresh, stringResource(R.string.page_reload))
                    }
                }
                HorizontalDivider()
            }
            @Composable
            fun item(name: Int, icon: androidx.compose.ui.graphics.vector.ImageVector, on: Boolean = false, act: () -> Unit) =
                DropdownMenuItem(
                    text = { Text(stringResource(name)) },
                    leadingIcon = { Icon(icon, null) },
                    trailingIcon = if (on) ({ Checkbox(checked = true, onCheckedChange = null) }) else null,
                    onClick = {
                        open = false
                        act()
                    },
                )
            item(R.string.browser_library, Icons.Outlined.History, act = onLibrary)
            if (onPage) {
                item(R.string.browser_find, Icons.Outlined.Search, act = onFind)
                item(R.string.cookies, Icons.Outlined.Cookie, act = onCookies)
                item(R.string.browser_desktop, Icons.Outlined.DesktopWindows, on = tab!!.desktop) { tab.asDesktop(!tab.desktop) }
                OpenLinkMenuItem(here) { open = false }
                item(R.string.copy_link, Icons.Outlined.Link) {
                    clipboard.setText(AnnotatedString(here))
                    context.makeToast(R.string.link_copied)
                }
            }
            item(R.string.browser_clear, Icons.Outlined.DeleteOutline, act = onClear)
        }
    }
}

@Composable
private fun FindBar(web: WebView, onClose: () -> Unit) {
    var query by remember { mutableStateOf("") }
    var at by remember { mutableStateOf(0 to 0) }
    val focus = remember { FocusRequester() }
    val context = LocalContext.current
    DisposableEffect(web) {
        web.setFindListener { now, all, _ -> at = (if (all == 0) 0 else now + 1) to all }
        onDispose {
            web.clearMatches()
            web.setFindListener(null)
        }
    }
    LaunchedEffect(Unit) {
        focus.requestFocus()
        context.getSystemService(InputMethodManager::class.java)
    }
    Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        BasicTextField(
            value = query,
            onValueChange = {
                query = it
                if (it.isEmpty()) web.clearMatches() else web.findAllAsync(it)
            },
            singleLine = true,
            textStyle = MaterialTheme.typography.bodyLarge.copy(color = MaterialTheme.colorScheme.onSurface),
            cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
            keyboardActions = KeyboardActions(onSearch = { web.findNext(true) }),
            modifier =
                Modifier.weight(1f).focusRequester(focus).clip(MaterialTheme.shapes.small)
                    .background(MaterialTheme.colorScheme.surfaceContainer).padding(12.dp),
            decorationBox = { inner ->
                if (query.isEmpty()) Text(stringResource(R.string.browser_find), color = MaterialTheme.colorScheme.onSurfaceVariant)
                inner()
            },
        )
        if (query.isNotEmpty()) {
            Text(
                stringResource(R.string.browser_found, at.first, at.second),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(start = 8.dp),
            )
        }
        IconButton(onClick = { web.findNext(false) }) { Icon(Icons.Outlined.KeyboardArrowUp, stringResource(R.string.browser_find_before)) }
        IconButton(onClick = { web.findNext(true) }) { Icon(Icons.Outlined.KeyboardArrowDown, stringResource(R.string.browser_find_next)) }
        IconButton(onClick = onClose) { Icon(Icons.Outlined.Close, stringResource(R.string.close)) }
    }
}

/** A page the shield kept from opening, and the way to open it all the same. */
@Composable
private fun StoppedBar(tab: BrowserTab?) {
    val guard = tab?.guard ?: return
    val to = guard.refusedPage ?: return
    Surface(color = MaterialTheme.colorScheme.surfaceContainerHigh) {
        Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(
                stringResource(R.string.shield_stopped, ShieldRules.site(to)),
                style = MaterialTheme.typography.bodyMedium,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f).padding(vertical = 8.dp),
            )
            TextButton(onClick = { guard.letThrough()?.let(tab::go) }) { Text(stringResource(R.string.shield_open_anyway)) }
            IconButton(onClick = { guard.refusedPage = null }) { Icon(Icons.Outlined.Close, stringResource(R.string.close)) }
        }
    }
}

// -------------------------------------------------------------------- the start page

@Composable
private fun StartPage(onGo: (String) -> Unit) {
    val bookmarks by ExtrasDb.dao.bookmarks().collectAsState(emptyList())
    var typed by remember { mutableStateOf("") }
    val scheme = MaterialTheme.colorScheme
    Column(Modifier.fillMaxSize().padding(horizontal = 16.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Text(
            stringResource(R.string.app_name),
            style = MaterialTheme.typography.headlineLarge,
            modifier = Modifier.padding(top = 48.dp, bottom = 20.dp),
        )
        Row(
            Modifier.fillMaxWidth().clip(TrawlShape.UrlBar).background(scheme.surfaceContainer).padding(16.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Icon(Icons.Outlined.Search, null, tint = scheme.onSurfaceVariant)
            BasicTextField(
                value = typed,
                onValueChange = { typed = it },
                singleLine = true,
                textStyle = MaterialTheme.typography.bodyLarge.copy(color = scheme.onSurface),
                cursorBrush = SolidColor(scheme.primary),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Go, autoCorrectEnabled = false),
                keyboardActions = KeyboardActions(onGo = { WebAddress.of(typed)?.let(onGo) }),
                modifier = Modifier.weight(1f),
                decorationBox = { inner ->
                    if (typed.isEmpty()) Text(stringResource(R.string.browser_address_hint), color = scheme.onSurfaceVariant)
                    inner()
                },
            )
        }
        Text(
            stringResource(R.string.browser_bookmarks),
            style = MaterialTheme.typography.labelLarge,
            color = scheme.onSurfaceVariant,
            modifier = Modifier.align(Alignment.Start).padding(top = 24.dp, bottom = 8.dp),
        )
        if (bookmarks.isEmpty()) {
            Text(
                stringResource(R.string.browser_no_bookmarks),
                style = MaterialTheme.typography.bodyMedium,
                color = scheme.onSurfaceVariant,
                modifier = Modifier.align(Alignment.Start),
            )
        } else {
            LazyVerticalGrid(
                columns = GridCells.Adaptive(76.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
                modifier = Modifier.fillMaxWidth(),
            ) {
                items(bookmarks, key = { it.url }) { mark ->
                    Column(
                        Modifier.clip(MaterialTheme.shapes.small).clickable { onGo(mark.url) }.padding(4.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        SiteLetter(mark.url, 48.dp)
                        Text(mark.title, style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
        }
    }
}

@Composable
internal fun SiteLetter(url: String, size: androidx.compose.ui.unit.Dp) {
    Box(
        Modifier.size(size).clip(MaterialTheme.shapes.medium).background(MaterialTheme.colorScheme.surfaceContainer),
        contentAlignment = Alignment.Center,
    ) {
        Text(ShieldRules.site(url).take(1).uppercase(), style = MaterialTheme.typography.titleMedium)
    }
}

// -------------------------------------------------------------------- cookies

/** [BrowserPage]'s `forCookies`: to sign in to a site and add it, or to see the cookies of one. */
const val FOR_NEW = "new"
const val FOR_SITE = "site"

/** On top of the page while a site is being added, and gone with it. */
@Composable
private fun AddSiteStrip(ready: Boolean, onAdd: () -> Unit) {
    Surface(color = MaterialTheme.colorScheme.surfaceContainerHigh) {
        Row(
            Modifier.fillMaxWidth().padding(start = 16.dp, end = 12.dp, top = 8.dp, bottom = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(
                stringResource(if (ready) R.string.cookies_add_hint else R.string.cookies_add_go),
                style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.weight(1f),
            )
            if (ready) Button(onClick = onAdd) { Text(stringResource(R.string.cookies_use)) }
        }
    }
}

/** One site's cookies, on that site. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun CookiesSheet(tab: BrowserTab, onAll: () -> Unit, onDismiss: () -> Unit) {
    val site = CookieSites.siteOf(tab.url)
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val profiles by DatabaseUtil.getCookiesFlow().collectAsState(emptyList())
    val on = CookieSites.of(profiles, site)?.let(CookieSites::isOn) == true
    var count by remember(tab.url) { mutableStateOf(CookieSites.count(tab.url)) }
    SealModalBottomSheet(onDismissRequest = onDismiss) {
        Text(site, style = MaterialTheme.typography.titleLarge)
        Text(
            if (count == 0) stringResource(R.string.cookies_none_here) else pluralStringResource(R.plurals.cookies_here, count, count),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(bottom = 8.dp),
        )
        SwitchLine(R.string.cookies_use, stringResource(R.string.cookies_use_desc), on) { to ->
            scope.launch { CookieSites.turn(tab.url, to) }
        }
        Text(
            stringResource(R.string.cookies_use_note),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(vertical = 8.dp),
        )
        @Composable
        fun line(name: Int, icon: androidx.compose.ui.graphics.vector.ImageVector, act: () -> Unit) =
            Row(
                Modifier.fillMaxWidth().clip(MaterialTheme.shapes.small).clickable(onClick = act).padding(vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                Icon(icon, null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
                Text(stringResource(name), style = MaterialTheme.typography.bodyLarge)
            }
        line(R.string.cookies_sign_out, Icons.Outlined.DeleteOutline) {
            scope.launch {
                CookieSites.signOut(tab.url)
                CookieSites.turn(tab.url, false)
                tab.web?.reload()
                context.makeToast(context.getString(R.string.cookies_signed_out, site))
                onDismiss()
            }
        }
        line(R.string.cookies_all, Icons.Outlined.Cookie, onAll)
    }
}

// -------------------------------------------------------------------- clearing

@Composable
private fun ClearDataDialog(onDismiss: () -> Unit) {
    var signIns by remember { mutableStateOf(true) }
    var history by remember { mutableStateOf(false) }
    var files by remember { mutableStateOf(true) }
    val context = LocalContext.current
    SealDialog(
        onDismissRequest = onDismiss,
        icon = { Icon(Icons.Outlined.DeleteOutline, null) },
        title = { Text(stringResource(R.string.browser_clear)) },
        text = {
            Column(Modifier.padding(horizontal = 12.dp)) {
                @Composable
                fun line(on: Boolean, name: Int, about: Int, change: (Boolean) -> Unit) =
                    Row(
                        Modifier.fillMaxWidth().clip(MaterialTheme.shapes.small).clickable { change(!on) }.padding(vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Checkbox(checked = on, onCheckedChange = change)
                        Column {
                            Text(stringResource(name), style = MaterialTheme.typography.bodyLarge)
                            Text(stringResource(about), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                line(signIns, R.string.browser_clear_signins, R.string.browser_clear_signins_desc) { signIns = it }
                line(history, R.string.browser_history, R.string.browser_clear_history_desc) { history = it }
                line(files, R.string.browser_clear_files, R.string.browser_clear_files_desc) { files = it }
                Text(
                    stringResource(R.string.browser_clear_keeps),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(start = 12.dp, top = 8.dp),
                )
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) } },
        confirmButton = {
            TextButton(
                enabled = signIns || history || files,
                onClick = {
                    BrowserTabs.clear(signIns, history, files)
                    context.makeToast(R.string.browser_cleared)
                    onDismiss()
                },
            ) {
                Text(stringResource(R.string.browser_clear_do), color = MaterialTheme.colorScheme.error)
            }
        },
    )
}

@Composable
internal fun PageMedia.factLine(): String =
    listOfNotNull(best.height.takeIf { it > 0 }?.let { "${it}p" }, ShieldRules.site(source).ifBlank { null }).joinToString(" · ")
