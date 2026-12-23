package com.junkfood.seal.ui.component

// NEW FILE (Trawl project, 2026-12-22). Not inherited from upstream.

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.OpenInNew
import androidx.compose.material.icons.outlined.Language
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import com.junkfood.seal.R
import com.junkfood.seal.util.makeToast

/**
 * "Open in X": the post in whatever this phone opens such a link with, its own app or a browser.
 *
 * One entry for every menu that has a link in it. Nothing is shown for a card without a web link,
 * such as sound taken from a file on the phone.
 */
@Composable
fun OpenLinkMenuItem(url: String, onDone: () -> Unit) {
    if (!url.startsWith("http", ignoreCase = true)) return
    val context = LocalContext.current
    val target = remember(url) { targetFor(context, url) }
    DropdownMenuItem(
        text = {
            Text(
                if (target.name == null) stringResource(R.string.open_url)
                else stringResource(R.string.open_in, target.name)
            )
        },
        onClick = {
            onDone()
            runCatching { context.startActivity(target.intent) }
                .recoverCatching { context.startActivity(view(url)) }
                .onFailure { context.makeToast(R.string.no_app_for_link) }
        },
        leadingIcon = {
            Icon(
                imageVector = Icons.AutoMirrored.Outlined.OpenInNew,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.tertiary,
            )
        },
    )
}

/** Opens a link in Trawl's own browser. Null where there is no way to it, such as the share sheet. */
val LocalOpenInTrawl = staticCompositionLocalOf<((String) -> Unit)?> { null }

/** The page of a download in Trawl's own browser, where RedDot can take the video again. */
@Composable
fun OpenInTrawlMenuItem(url: String, onDone: () -> Unit) {
    val open = LocalOpenInTrawl.current ?: return
    if (!url.startsWith("http", ignoreCase = true)) return
    DropdownMenuItem(
        text = { Text(stringResource(R.string.open_in_trawl)) },
        onClick = {
            onDone()
            open(url)
        },
        leadingIcon = {
            Icon(Icons.Outlined.Language, contentDescription = null, tint = MaterialTheme.colorScheme.tertiary)
        },
    )
}

private fun view(url: String) =
    Intent(Intent.ACTION_VIEW, Uri.parse(url))
        .addCategory(Intent.CATEGORY_BROWSABLE)
        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

/** Where a link goes. [name] is null when the phone will ask, or has nothing for it. */
private class Target(val intent: Intent, val name: String?)

/**
 * The site's own app when it is installed, else whatever the phone uses for links.
 *
 * Android 12 and later send a link to the browser unless its app has been approved for it, so the
 * phone's own answer for a TikTok link was a browser with TikTok installed beside it. An app that
 * takes this link but not any link at all is the site's app, and it is named outright.
 */
private fun targetFor(context: Context, url: String): Target {
    val pm = context.packageManager
    fun takers(link: String) =
        runCatching { pm.queryIntentActivities(view(link), PackageManager.MATCH_ALL) }
            .getOrDefault(emptyList())
            .mapNotNull { it.activityInfo }
            .filter { it.exported }
    val anyLink = takers("https://example.com/").mapTo(HashSet()) { it.packageName }
    val own = takers(url).firstOrNull { it.packageName !in anyLink && it.packageName != context.packageName }
    if (own != null) {
        return Target(
            view(url).setClassName(own.packageName, own.name),
            own.applicationInfo.loadLabel(pm).toString().ifBlank { null },
        )
    }
    val usual = runCatching { pm.resolveActivity(view(url), 0)?.activityInfo }.getOrNull()
    // The system's own "open with" screen, by its stock name and the makers' versions.
    val asks = usual == null || usual.packageName == "android" || ".android.internal" in usual.packageName
    return Target(
        view(url),
        if (asks) null else usual!!.applicationInfo.loadLabel(pm).toString().ifBlank { null },
    )
}
