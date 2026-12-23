package com.junkfood.seal.browser

// NEW FILE (Trawl project, 2026-12-23). Not inherited from upstream.

import java.net.URLEncoder

/** What was typed in the address bar: an address, or words to look for. */
object WebAddress {
    private val HOST = Regex("""^([\w-]+\.)+[a-z\d-]{2,}(:\d+)?([/?#].*)?$""", RegexOption.IGNORE_CASE)
    private val PLACE = Regex("""^(localhost|\d{1,3}(\.\d{1,3}){3})(:\d+)?([/?#].*)?$""", RegexOption.IGNORE_CASE)

    fun of(typed: String): String? {
        val said = typed.trim()
        return when {
            said.isEmpty() -> null
            said.startsWith("http://", true) || said.startsWith("https://", true) -> said
            ' ' !in said && PLACE.matches(said) -> "http://$said"
            ' ' !in said && HOST.matches(said) -> "https://$said"
            else -> "https://www.google.com/search?q=" + URLEncoder.encode(said, "UTF-8")
        }
    }
}
