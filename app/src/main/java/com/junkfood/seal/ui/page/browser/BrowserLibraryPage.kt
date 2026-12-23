package com.junkfood.seal.ui.page.browser

// NEW FILE (Trawl project, 2026-12-23). Not inherited from upstream.

import android.text.format.DateFormat
import android.text.format.DateUtils
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LargeTopAppBar
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.junkfood.seal.R
import com.junkfood.seal.browser.BrowserTabs
import com.junkfood.seal.database.ExtrasDb
import com.junkfood.seal.ui.component.BackButton
import com.junkfood.seal.ui.component.SealDialog
import com.junkfood.seal.ui.component.TrawlSegmented
import com.junkfood.seal.util.ShieldRules
import kotlinx.coroutines.launch

private data class Line(val url: String, val title: String, val at: Long)

/** The browser's history and its bookmarks. Opening one goes back to the browser with it. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BrowserLibraryPage(onNavigateBack: () -> Unit) {
    val scroll = TopAppBarDefaults.exitUntilCollapsedScrollBehavior()
    val scope = rememberCoroutineScope()
    var which by rememberSaveable { mutableIntStateOf(0) }
    var searching by rememberSaveable { mutableStateOf(false) }
    var query by rememberSaveable { mutableStateOf("") }
    var clearing by remember { mutableStateOf(false) }
    val visits by ExtrasDb.dao.visits().collectAsState(emptyList())
    val bookmarks by ExtrasDb.dao.bookmarks().collectAsState(emptyList())
    val history = which == 0
    val all = if (history) visits.map { Line(it.url, it.title, it.at) } else bookmarks.map { Line(it.url, it.title, it.at) }
    val shown = all.filter { query.isBlank() || it.title.contains(query, true) || it.url.contains(query, true) }

    Scaffold(
        modifier = Modifier.fillMaxSize().nestedScroll(scroll.nestedScrollConnection),
        topBar = {
            LargeTopAppBar(
                title = { Text(stringResource(if (history) R.string.browser_history else R.string.browser_bookmarks)) },
                navigationIcon = { BackButton(onNavigateBack) },
                actions = {
                    IconButton(onClick = { searching = !searching; query = "" }) {
                        Icon(Icons.Outlined.Search, stringResource(R.string.search))
                    }
                    if (history && visits.isNotEmpty()) {
                        IconButton(onClick = { clearing = true }) {
                            Icon(Icons.Outlined.DeleteOutline, stringResource(R.string.browser_clear_history))
                        }
                    }
                },
                scrollBehavior = scroll,
            )
        },
    ) { padding ->
        Column(Modifier.padding(padding).fillMaxSize().padding(horizontal = 16.dp)) {
            TrawlSegmented(
                options = listOf(0 to stringResource(R.string.browser_history), 1 to stringResource(R.string.browser_bookmarks)),
                selected = which,
                onSelect = { which = it },
            )
            if (searching) {
                OutlinedTextField(
                    value = query,
                    onValueChange = { query = it },
                    singleLine = true,
                    placeholder = { Text(stringResource(R.string.search)) },
                    modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                )
            }
            if (shown.isEmpty()) {
                Text(
                    stringResource(
                        when {
                            query.isNotBlank() -> R.string.browser_nothing_found
                            history -> R.string.browser_no_history
                            else -> R.string.browser_no_bookmarks
                        }
                    ),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(vertical = 24.dp),
                )
            }
            val context = LocalContext.current
            val clock = remember { DateFormat.getTimeFormat(context) }
            LazyColumn(contentPadding = PaddingValues(bottom = 24.dp)) {
                val days = if (history) shown.groupBy { dayOf(it.at) } else mapOf("" to shown)
                days.forEach { (day, lines) ->
                    if (day.isNotEmpty()) {
                        item(key = "day-$day") {
                            Text(
                                day,
                                style = MaterialTheme.typography.labelLarge,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(top = 16.dp, bottom = 4.dp),
                            )
                        }
                    }
                    items(lines, key = { it.url }) { line ->
                        Row(
                            Modifier.fillMaxWidth().clickable {
                                BrowserTabs.open(line.url)
                                onNavigateBack()
                            }.padding(vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            SiteLetter(line.url, 40.dp)
                            Column(Modifier.weight(1f)) {
                                Text(line.title, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text(
                                    ShieldRules.site(line.url) + if (history) " · " + clock.format(line.at) else "",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            IconButton(
                                onClick = {
                                    scope.launch { if (history) ExtrasDb.dao.dropVisit(line.url) else ExtrasDb.dao.dropBookmark(line.url) }
                                }
                            ) {
                                Icon(Icons.Outlined.Close, stringResource(R.string.browser_remove))
                            }
                        }
                    }
                }
            }
        }
    }
    if (clearing) {
        SealDialog(
            onDismissRequest = { clearing = false },
            icon = { Icon(Icons.Outlined.DeleteOutline, null) },
            title = { Text(stringResource(R.string.browser_clear_history)) },
            text = { Text(stringResource(R.string.browser_clear_history_ask), Modifier.padding(horizontal = 24.dp)) },
            dismissButton = { TextButton(onClick = { clearing = false }) { Text(stringResource(R.string.cancel)) } },
            confirmButton = {
                TextButton(
                    onClick = {
                        clearing = false
                        BrowserTabs.clear(signIns = false, history = true, cache = false)
                    }
                ) {
                    Text(stringResource(R.string.browser_clear_history), color = MaterialTheme.colorScheme.error)
                }
            },
        )
    }
}

private fun dayOf(at: Long): String =
    DateUtils.getRelativeTimeSpanString(at, System.currentTimeMillis(), DateUtils.DAY_IN_MILLIS, 0).toString()
