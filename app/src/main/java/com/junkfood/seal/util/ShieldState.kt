package com.junkfood.seal.util

// NEW FILE (Trawl project, 2026-12-23). Not inherited from upstream.
//
// What the shield does where. The levels, the switches and what a click can teach it are Peek
// Shield's (src/shield/rules.h, the same author's browser); the engine behind it is Brave's.

import kotlinx.serialization.Serializable

@Serializable
enum class ShieldLevel {
    /** Nothing is blocked. */
    OFF,
    /** Advertisements and trackers are not fetched; the page itself is left alone. */
    LIGHT,
    /** Also hides the boxes they came in, and stops windows and moves nobody asked for. */
    STRONG,
    /** Also cleans the tracking off links and blocks more trackers. Some sites may break. */
    AGGRESSIVE,
}

/** A click that did something nobody asked for: opened [ad] in a window, or sent the page there. */
@Serializable
data class ShieldLesson(val site: String, val ad: String, val window: Boolean, val stopped: Int = 0)

/** Something a person pointed at: gone from [site] until they bring it back. */
@Serializable data class ShieldHidden(val site: String, val selector: String, val name: String)

@Serializable
data class ShieldState(
    val level: ShieldLevel = ShieldLevel.STRONG,
    val sites: Map<String, ShieldLevel> = emptyMap(),
    val nag: Boolean = true,
    val scam: Boolean = true,
    /** Links and more trackers are part of Aggressive, and can be left out of it. */
    val links: Boolean = true,
    val radar: Boolean = true,
    val cookies: Boolean = false,
    val social: Boolean = false,
    val ads: Boolean = true,
    val trackers: Boolean = true,
    /** Lists of the person's own, by address. */
    val lists: List<String> = emptyList(),
    val lessons: List<ShieldLesson> = emptyList(),
    val hidden: List<ShieldHidden> = emptyList(),
) {
    /** A site's own level covers everything below it. */
    fun levelFor(page: String): ShieldLevel {
        var host = ShieldRules.site(page)
        while (host.isNotEmpty()) {
            sites[host]?.let { return it }
            host = host.substringAfter('.', "")
        }
        return level
    }

    /** The general level again takes the site off the list. */
    fun withLevel(page: String, to: ShieldLevel): ShieldState {
        val host = ShieldRules.site(page)
        if (host.isEmpty()) return this
        val without = copy(sites = sites - host)
        return if (without.levelFor(page) == to) without else copy(sites = sites + (host to to))
    }

    fun learned(lesson: ShieldLesson): ShieldState =
        if (lessons.any { it.ad == lesson.ad && it.site == lesson.site }) this else copy(lessons = lessons + lesson)

    fun stoppedAgain(ad: String): ShieldState =
        copy(lessons = lessons.map { if (ShieldRules.within(ad, it.ad)) it.copy(stopped = it.stopped + 1) else it })

    fun isLearned(url: String): Boolean = lessons.any { ShieldRules.within(ShieldRules.site(url), it.ad) }

    fun hiddenOn(page: String): List<ShieldHidden> = hidden.filter { ShieldRules.within(ShieldRules.site(page), it.site) }

    /** Which filter lists this asks for: a change of them means the engine is made anew. */
    fun wanted(): Set<String> = buildSet {
        if (ads) addAll(listOf("easylist", "ubo-filters", "ubo-quick", "lowe"))
        if (trackers) addAll(listOf("easyprivacy", "ubo-privacy"))
        if (scam) add("ubo-badware")
        if (nag) addAll(listOf("ubo-annoyances", "annoyances"))
        if (cookies) addAll(listOf("cookies", "ubo-cookies"))
        if (social) add("social")
        if (isNotEmpty()) add("ubo-unbreak")
        lists.forEach { add("own-" + Integer.toHexString(it.hashCode())) }
    }
}
