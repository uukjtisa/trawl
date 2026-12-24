package com.junkfood.seal.ui.page.browser

// NEW FILE (Trawl project, 2026-12-23). Not inherited from upstream.

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowRight
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.KeyboardArrowDown
import androidx.compose.material.icons.outlined.Shield
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.junkfood.seal.R
import com.junkfood.seal.browser.BrowserTab
import com.junkfood.seal.browser.BrowserTabs
import com.junkfood.seal.ui.component.SealDialog
import com.junkfood.seal.ui.component.SealModalBottomSheet
import com.junkfood.seal.ui.component.TrawlSegmented
import com.junkfood.seal.util.PageShield
import com.junkfood.seal.util.ShieldLevel
import com.junkfood.seal.util.ShieldRules
import com.junkfood.seal.util.makeToast

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun TabsSheet(onDismiss: () -> Unit) {
    val scheme = MaterialTheme.colorScheme
    SealModalBottomSheet(onDismissRequest = onDismiss) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                stringResource(R.string.browser_tabs, BrowserTabs.all.size, BrowserTabs.MOST),
                style = MaterialTheme.typography.titleLarge,
                modifier = Modifier.weight(1f),
            )
            Button(
                enabled = BrowserTabs.all.size < BrowserTabs.MOST,
                onClick = {
                    BrowserTabs.open()
                    onDismiss()
                },
            ) {
                Text(stringResource(R.string.browser_new_tab))
            }
        }
        LazyVerticalGrid(
            columns = GridCells.Fixed(2),
            verticalArrangement = Arrangement.spacedBy(12.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            modifier = Modifier.padding(top = 12.dp).heightIn(max = 460.dp),
        ) {
            items(BrowserTabs.all, key = { it.id }) { tab ->
                val front = tab == BrowserTabs.current
                Column(
                    Modifier.clip(MaterialTheme.shapes.medium).background(scheme.surfaceContainer)
                        .border(2.dp, if (front) scheme.primary else scheme.surfaceContainer, MaterialTheme.shapes.medium)
                        .clickable {
                            BrowserTabs.show(tab.id)
                            onDismiss()
                        }
                ) {
                    Row(Modifier.padding(start = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            tab.title.ifBlank { stringResource(R.string.browser_start) },
                            style = MaterialTheme.typography.bodyMedium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                        IconButton(
                            onClick = {
                                BrowserTabs.close(tab)
                                if (BrowserTabs.all.isEmpty()) {
                                    BrowserTabs.open()
                                    onDismiss()
                                }
                            },
                            modifier = Modifier.size(40.dp),
                        ) {
                            Icon(Icons.Outlined.Close, stringResource(R.string.browser_close_tab), modifier = Modifier.size(18.dp))
                        }
                    }
                    Box(Modifier.fillMaxWidth().aspectRatio(1.1f).background(scheme.surfaceVariant), contentAlignment = Alignment.Center) {
                        val shot = tab.picture
                        if (shot != null) {
                            Image(shot.asImageBitmap(), null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop, alignment = Alignment.TopCenter)
                        } else if (tab.url.isNotEmpty()) SiteLetter(tab.url, 48.dp)
                    }
                }
            }
        }
    }
}

private val ShieldLevel.label: Int
    get() =
        when (this) {
            ShieldLevel.OFF -> R.string.page_shield_off
            ShieldLevel.LIGHT -> R.string.shield_light
            ShieldLevel.STRONG -> R.string.page_shield_strong
            ShieldLevel.AGGRESSIVE -> R.string.shield_aggressive
        }

private val ShieldLevel.about: Int
    get() =
        when (this) {
            ShieldLevel.OFF -> R.string.shield_off_desc
            ShieldLevel.LIGHT -> R.string.shield_light_desc
            ShieldLevel.STRONG -> R.string.shield_strong_desc
            ShieldLevel.AGGRESSIVE -> R.string.shield_aggressive_desc
        }

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ShieldSheet(tab: BrowserTab, onDismiss: () -> Unit) {
    val guard = tab.guard ?: return
    val state = PageShield.state
    val site = ShieldRules.site(tab.url)
    val context = LocalContext.current
    var level by remember { mutableStateOf(PageShield.levelFor(tab.url)) }
    var siteOnly by remember { mutableStateOf(true) }
    val scheme = MaterialTheme.colorScheme

    fun reload() {
        guard.top = tab.url
        tab.web?.reload()
    }
    SealModalBottomSheet(onDismissRequest = onDismiss) {
        Column(Modifier.heightIn(max = 620.dp).verticalScroll(rememberScrollState())) {
            Text(stringResource(R.string.shield_name), style = MaterialTheme.typography.titleLarge)
            Text(
                pluralStringResource(R.plurals.shield_blocked, guard.blocked, guard.blocked, site),
                style = MaterialTheme.typography.bodyMedium,
                color = scheme.onSurfaceVariant,
                modifier = Modifier.padding(bottom = 12.dp),
            )
            TrawlSegmented(
                options = ShieldLevel.entries.map { it to stringResource(it.label) },
                selected = level,
                onSelect = { chosen ->
                    level = chosen
                    PageShield.change { if (siteOnly) it.withLevel(tab.url, level) else it.copy(level = level, sites = it.sites - site) }
                    reload()
                },
            )
            Text(
                stringResource(level.about),
                style = MaterialTheme.typography.bodySmall,
                color = scheme.onSurfaceVariant,
                modifier = Modifier.padding(vertical = 8.dp),
            )
            SwitchLine(R.string.shield_site_only, stringResource(R.string.shield_site_only_desc), siteOnly) { siteOnly = it }
            Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilledTonalButton(
                    onClick = {
                        guard.pick()
                        context.makeToast(R.string.shield_hide_hint)
                        onDismiss()
                    },
                    modifier = Modifier.weight(1f),
                ) {
                    Text(stringResource(R.string.shield_hide))
                }
                FilledTonalButton(
                    onClick = {
                        guard.watching = true
                        context.makeToast(R.string.shield_catch_hint)
                        onDismiss()
                    },
                    modifier = Modifier.weight(1f),
                ) {
                    Text(stringResource(R.string.shield_catch))
                }
            }
            if (level > ShieldLevel.OFF) {
                TextButton(
                    onClick = {
                        level = ShieldLevel.entries[level.ordinal - 1]
                        PageShield.change { it.withLevel(tab.url, level) }
                        reload()
                    }
                ) {
                    Text(stringResource(R.string.shield_broken))
                }
            }
            SwitchLine(R.string.shield_nag, null, state.nag) { on -> PageShield.change { it.copy(nag = on) } }
            SwitchLine(R.string.shield_scam, stringResource(R.string.shield_scam_desc), state.scam) { on -> PageShield.change { it.copy(scam = on) } }
            SwitchLine(R.string.shield_cookies, null, state.cookies) { on -> PageShield.change { it.copy(cookies = on) } }
            SwitchLine(R.string.shield_social, null, state.social) { on -> PageShield.change { it.copy(social = on) } }
            SwitchLine(R.string.shield_links, stringResource(R.string.shield_with_aggressive), state.links) { on -> PageShield.change { it.copy(links = on) } }
            SwitchLine(R.string.shield_radar, stringResource(R.string.shield_with_aggressive), state.radar) { on -> PageShield.change { it.copy(radar = on) } }

            Fold(R.string.shield_lessons, state.lessons.size) {
                state.lessons.forEach { l ->
                    GoneLine(
                        stringResource(if (l.window) R.string.shield_lesson_window else R.string.shield_lesson_move, l.ad),
                        pluralStringResource(R.plurals.shield_lesson_seen, l.stopped, l.site, l.stopped),
                    ) {
                        PageShield.change { it.copy(lessons = it.lessons - l) }
                    }
                }
            }
            Fold(R.string.shield_hidden, state.hidden.size) {
                state.hidden.forEach { h ->
                    GoneLine(h.name.ifBlank { h.selector }, h.site) {
                        PageShield.change { it.copy(hidden = it.hidden - h) }
                        if (ShieldRules.within(site, h.site)) reload()
                    }
                }
            }
            Fold(R.string.shield_sites, state.sites.size) {
                state.sites.toSortedMap().forEach { (host, at) ->
                    GoneLine(host, stringResource(at.label)) { PageShield.change { it.copy(sites = it.sites - host) } }
                }
            }
            Fold(R.string.shield_lists, null) {
                SwitchLine(R.string.shield_ads, "EasyList, uBlock Origin, Peter Lowe", state.ads) { on -> PageShield.change { it.copy(ads = on) } }
                SwitchLine(R.string.shield_trackers, "EasyPrivacy, uBlock Origin", state.trackers) { on -> PageShield.change { it.copy(trackers = on) } }
                state.lists.forEach { l ->
                    GoneLine(l.substringAfter("://"), stringResource(R.string.shield_own_list)) { PageShield.change { it.copy(lists = it.lists - l) } }
                }
                AddList()
            }
        }
    }
}

@Composable
private fun AddList() {
    var link by remember { mutableStateOf("") }
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedTextField(
            value = link,
            onValueChange = { link = it.trim() },
            singleLine = true,
            placeholder = { Text(stringResource(R.string.shield_add_list_hint)) },
            modifier = Modifier.weight(1f),
        )
        TextButton(
            enabled = link.startsWith("https://") && link.length > 12,
            onClick = {
                PageShield.change { if (link in it.lists) it else it.copy(lists = it.lists + link) }
                link = ""
            },
        ) {
            Text(stringResource(R.string.shield_add_list))
        }
    }
}

@Composable
internal fun SwitchLine(name: Int, about: String?, on: Boolean, change: (Boolean) -> Unit) =
    Row(
        Modifier.fillMaxWidth().clip(MaterialTheme.shapes.small).clickable { change(!on) }.padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Column(Modifier.weight(1f)) {
            Text(stringResource(name), style = MaterialTheme.typography.bodyLarge)
            about?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
        }
        Switch(checked = on, onCheckedChange = change)
    }

@Composable
private fun Fold(name: Int, count: Int?, inside: @Composable () -> Unit) {
    var open by remember { mutableStateOf(false) }
    Row(
        Modifier.fillMaxWidth().clip(MaterialTheme.shapes.small).clickable { open = !open }.padding(vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(stringResource(name), style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
        count?.let { Text("$it", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant) }
        Icon(if (open) Icons.Outlined.KeyboardArrowDown else Icons.AutoMirrored.Outlined.KeyboardArrowRight, null)
    }
    if (open) {
        if (count == 0) {
            Text(
                stringResource(R.string.shield_none_yet),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(bottom = 8.dp),
            )
        }
        inside()
    }
}

@Composable
private fun GoneLine(name: String, about: String, onGone: () -> Unit) =
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(name, style = MaterialTheme.typography.bodyMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Text(about, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        TextButton(onClick = onGone) { Text(stringResource(R.string.shield_forget)) }
    }

/** After "Hide something" and "Catch a bad click": what was found, for the person to decide. */
@Composable
internal fun ShieldQuestions(tab: BrowserTab) {
    val guard = tab.guard ?: return
    guard.picked?.let { found ->
        SealDialog(
            onDismissRequest = { guard.picked = null },
            icon = { Icon(Icons.Outlined.Shield, null) },
            title = { Text(stringResource(R.string.shield_hide_title)) },
            text = { Text(stringResource(R.string.shield_hide_text, found.name, found.site), Modifier.padding(horizontal = 24.dp)) },
            dismissButton = { TextButton(onClick = { guard.picked = null }) { Text(stringResource(R.string.cancel)) } },
            confirmButton = {
                TextButton(
                    onClick = {
                        guard.hide(found)
                        tab.web?.reload()
                    }
                ) {
                    Text(stringResource(R.string.shield_hide_do))
                }
            },
        )
    }
    guard.caught?.let { lesson ->
        SealDialog(
            onDismissRequest = { guard.caught = null },
            icon = { Icon(Icons.Outlined.Shield, null) },
            title = { Text(stringResource(R.string.shield_caught_title)) },
            text = { Text(stringResource(R.string.shield_caught_text, lesson.ad), Modifier.padding(horizontal = 24.dp)) },
            dismissButton = { TextButton(onClick = { guard.caught = null }) { Text(stringResource(R.string.cancel)) } },
            confirmButton = {
                TextButton(
                    onClick = {
                        PageShield.change { it.learned(lesson) }
                        guard.caught = null
                    }
                ) {
                    Text(stringResource(R.string.shield_caught_do, lesson.ad))
                }
            },
        )
    }
}
