package com.junkfood.seal.util

// NEW FILE (Trawl project, 2026-12-22). Not inherited from upstream.

import com.junkfood.seal.App
import com.junkfood.seal.util.FileUtil.getCookiesFile
import com.junkfood.seal.util.PreferenceUtil.getBoolean
import com.junkfood.seal.util.PreferenceUtil.getString
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/**
 * The person's own cookies, for the resolvers.
 *
 * Read out of the Netscape file the app already builds for yt-dlp, so signing in once serves both
 * the resolver and the fallback. Until 2026-12-22 only TikTok's resolver read it, and a post that
 * needs a login failed in the resolver on every other site.
 */
object UserCookies {
    private const val STALE_MS = 60_000L

    /** Empty when cookies are off or there are none for this site: the request stays as it was. */
    fun headerFor(url: String): String =
        runCatching {
                if (!COOKIES.getBoolean()) return ""
                val host = url.toHttpUrlOrNull()?.host ?: return ""
                val file = App.context.getCookiesFile()
                if (System.currentTimeMillis() - file.lastModified() > STALE_MS) {
                    DownloadUtil.refreshCookiesFile()
                }
                if (!file.isFile) return ""
                file.useLines { header(it, host, System.currentTimeMillis() / 1000) }
            }
            .getOrDefault("")

    /** The login page's user agent, which some sites tie the session to. */
    fun userAgent(): String =
        if (USER_AGENT.getBoolean()) USER_AGENT_STRING.getString() else ""

    /** Netscape format: domain, subdomains, path, secure, expiry, name, value. */
    internal fun header(lines: Sequence<String>, host: String, nowSeconds: Long): String =
        lines
            // An HttpOnly cookie is written with a prefix that looks like a comment.
            .map { it.removePrefix("#HttpOnly_") }
            .filter { it.isNotBlank() && !it.startsWith("#") }
            .map { it.split('\t', limit = 7) }
            .filter { it.size == 7 }
            .filter { matches(it[0].removePrefix("."), host) }
            .filter { row -> (row[4].toLongOrNull() ?: 0L).let { it <= 0L || it > nowSeconds } }
            .associate { it[5] to it[6].trim() }
            .entries
            .joinToString("; ") { "${it.key}=${it.value}" }

    private fun matches(domain: String, host: String): Boolean =
        domain.isNotBlank() &&
            (host.equals(domain, ignoreCase = true) || host.endsWith(".$domain", ignoreCase = true))
}
