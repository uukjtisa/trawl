package com.junkfood.seal.ui.page.settings.general

// NEW FILE (Trawl project, 2026-12-22). Not inherited from upstream.

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Bolt
import androidx.compose.material.icons.outlined.Link
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.LargeTopAppBar
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.res.stringResource
import com.junkfood.seal.R
import com.junkfood.seal.ui.component.BackButton
import com.junkfood.seal.ui.component.PreferenceInfo
import com.junkfood.seal.ui.component.PreferenceSwitch
import com.junkfood.seal.util.DIRECT_FILE_FIRST
import com.junkfood.seal.util.DirectResolvers
import com.junkfood.seal.util.PAGE_SHIELD
import com.junkfood.seal.util.PAGE_WATCH
import com.junkfood.seal.util.PreferenceUtil
import com.junkfood.seal.util.PreferenceUtil.getBoolean
import androidx.compose.material.icons.outlined.Shield
import androidx.compose.material.icons.outlined.TravelExplore

/** One switch for every site Trawl reads by itself. The list is the registry, never a copy. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DirectSitesPage(onNavigateBack: () -> Unit) {
    val scrollBehavior = TopAppBarDefaults.exitUntilCollapsedScrollBehavior()
    Scaffold(
        modifier = Modifier.fillMaxSize().nestedScroll(scrollBehavior.nestedScrollConnection),
        topBar = {
            LargeTopAppBar(
                title = { Text(stringResource(R.string.direct_sites)) },
                navigationIcon = { BackButton(onNavigateBack) },
                scrollBehavior = scrollBehavior,
            )
        },
    ) { padding ->
        LazyColumn(Modifier.padding(padding)) {
            items(DirectResolvers.all, key = { it.key }) { site ->
                var on by remember { mutableStateOf(site.enabled()) }
                PreferenceSwitch(
                    title = site.platform,
                    icon =
                        if (site.key == DIRECT_FILE_FIRST) Icons.Outlined.Link
                        else Icons.Outlined.Bolt,
                    isChecked = on,
                    onClick = {
                        on = !on
                        PreferenceUtil.updateValue(site.key, on)
                    },
                )
            }
            item {
                var on by remember { mutableStateOf(PAGE_WATCH.getBoolean()) }
                PreferenceSwitch(
                    title = stringResource(R.string.page_watch),
                    description = stringResource(R.string.page_watch_desc),
                    icon = Icons.Outlined.TravelExplore,
                    isChecked = on,
                    onClick = {
                        on = !on
                        PreferenceUtil.updateValue(PAGE_WATCH, on)
                    },
                )
            }
            item {
                var on by remember { mutableStateOf(PAGE_SHIELD.getBoolean()) }
                PreferenceSwitch(
                    title = stringResource(R.string.page_shield),
                    description = stringResource(R.string.page_shield_desc),
                    icon = Icons.Outlined.Shield,
                    isChecked = on,
                    onClick = {
                        on = !on
                        PreferenceUtil.updateValue(PAGE_SHIELD, on)
                    },
                )
            }
            item { PreferenceInfo(text = stringResource(R.string.direct_sites_info)) }
        }
    }
}
