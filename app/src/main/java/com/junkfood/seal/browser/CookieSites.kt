package com.junkfood.seal.browser

// NEW FILE (Trawl project, 2026-12-24). Not inherited from upstream.

import android.webkit.CookieManager
import android.webkit.WebStorage
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.webkit.CookieManagerCompat
import androidx.webkit.WebViewFeature
import com.junkfood.seal.database.objects.CookieProfile
import com.junkfood.seal.util.COOKIES
import com.junkfood.seal.util.COOKIE_SITES_OFF
import com.junkfood.seal.util.DatabaseUtil
import com.junkfood.seal.util.DownloadUtil
import com.junkfood.seal.util.PreferenceUtil.getString
import com.junkfood.seal.util.PreferenceUtil.updateBoolean
import com.junkfood.seal.util.PreferenceUtil.updateString
import com.junkfood.seal.util.USER_AGENT_STRING
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/** "https://m.example.co.uk/a" is "example.co.uk": what a sign-in covers. */
internal fun signInSiteOf(url: String): String {
    val http = (if ("://" in url) url else "https://$url").toHttpUrlOrNull() ?: return ""
    return http.topPrivateDomain() ?: http.host
}

/**
 * The browser's cookies, for the sites a person turned on for downloads.
 *
 * There is one store, the browser's own. A site on the list is only permission to read it: the cookies
 * are taken fresh for each download, and go to that site alone.
 */
object CookieSites {
    /** Sites kept on the list but switched off, by their row: one with pasted cookies must not lose them. */
    var off by mutableStateOf(COOKIE_SITES_OFF.getString().lineSequence().mapNotNull { it.toIntOrNull() }.toSet())
        private set

    fun isOn(profile: CookieProfile) = profile.id !in off

    fun siteOf(url: String): String = signInSiteOf(url)

    fun of(profiles: List<CookieProfile>, site: String) = profiles.firstOrNull { site.isNotEmpty() && siteOf(it.url) == site }

    fun switch(profile: CookieProfile, on: Boolean) {
        off = if (on) off - profile.id else off + profile.id
        COOKIE_SITES_OFF.updateString(off.joinToString("\n"))
        if (on) COOKIES.updateBoolean(true)
    }

    /** From the browser: puts [url]'s site on the list when it is not there yet. */
    suspend fun turn(url: String, on: Boolean) =
        withContext(Dispatchers.IO) {
            val site = siteOf(url).ifEmpty { return@withContext }
            val kept = of(DatabaseUtil.getCookieProfileList(), site)
            if (kept != null) withContext(Dispatchers.Main) { switch(kept, on) }
            else if (on) {
                DatabaseUtil.insertCookieProfile(CookieProfile(id = 0, url = "https://$site", content = ""))
                COOKIES.updateBoolean(true)
            }
            // Some sites tie a sign-in to the browser it was made in.
            if (on) USER_AGENT_STRING.updateString(BrowserTabs.agent)
            CookieManager.getInstance().flush()
            DownloadUtil.refreshCookiesFile()
        }

    private fun addresses(url: String): List<String> {
        val site = siteOf(url).ifEmpty { return emptyList() }
        return listOf(url, "https://$site/", "https://www.$site/", "https://m.$site/").filter { it.startsWith("http") }.distinct()
    }

    /** How many cookies [url]'s site has in the browser. */
    fun count(url: String): Int {
        val jar = CookieManager.getInstance()
        return addresses(url)
            .flatMap { jar.getCookie(it).orEmpty().split(';') }
            .map { it.substringBefore('=').trim() }
            .filter { it.isNotEmpty() }
            .distinct()
            .size
    }

    /** Out of one site, leaving every other. */
    fun signOut(url: String) {
        val jar = CookieManager.getInstance()
        val site = siteOf(url).ifEmpty { return }
        val exact = WebViewFeature.isFeatureSupported(WebViewFeature.GET_COOKIE_INFO)
        for (at in addresses(url)) {
            if (exact)
                CookieManagerCompat.getCookieInfo(jar, at).forEach { said ->
                    // Only its own name, domain and path take a cookie away.
                    val parts = said.split(';').map { it.trim() }
                    val where = parts.drop(1).filter { it.startsWith("domain=", true) || it.startsWith("path=", true) || it.equals("secure", true) }
                    jar.setCookie(at, (listOf(parts[0].substringBefore('=') + "=", "Max-Age=0") + where).joinToString("; "))
                }
            else
                jar.getCookie(at).orEmpty().split(';').map { it.substringBefore('=').trim() }.filter { it.isNotEmpty() }.forEach { name ->
                    jar.setCookie(at, "$name=; Max-Age=0; Path=/; Secure")
                    jar.setCookie(at, "$name=; Max-Age=0; Path=/; Domain=$site; Secure")
                }
        }
        jar.flush()
        WebStorage.getInstance().getOrigins { origins ->
            origins.orEmpty().keys.map { it.toString() }.filter { siteOf(it) == site }.forEach { WebStorage.getInstance().deleteOrigin(it) }
        }
    }
}
