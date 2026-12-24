package com.junkfood.seal.util

// Modified by the Trawl project on 2026-08-25 (GPL-3.0 section 5(a)).
// Changes: generated cookie file header names Trawl.
// Modified 2026-12-21: new-install defaults (playlist, SponsorBlock, aria2c at 8, 3 at once,
// format picker skipped, gear and pinned switcher on, wallpaper colours off).

import android.os.Build
import androidx.annotation.DeprecatedSinceApi
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import com.junkfood.seal.App
import com.junkfood.seal.App.Companion.applicationScope
import com.junkfood.seal.App.Companion.context
import com.junkfood.seal.App.Companion.isDebugBuild
import com.junkfood.seal.App.Companion.isFDroidBuild
import com.junkfood.seal.R
import com.junkfood.seal.database.objects.CommandTemplate
import com.junkfood.seal.ui.theme.GlassLevel
import com.junkfood.seal.ui.component.AnimStyle
import com.junkfood.seal.ui.theme.MotionLevel
import com.junkfood.seal.ui.theme.TrawlTheme
import com.junkfood.seal.download.Task
import com.junkfood.seal.ui.theme.DEFAULT_SEED_COLOR
import com.junkfood.seal.util.PreferenceUtil.getInt
import com.kyant.monet.PaletteStyle
import com.tencent.mmkv.MMKV
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

const val CUSTOM_COMMAND = "custom_command"
const val CONCURRENT = "concurrent_fragments"
const val EXTRACT_AUDIO = "extract_audio"
const val THUMBNAIL = "create_thumbnail"
const val YT_DLP_VERSION = "yt-dlp_init"
const val YT_DLP_AUTO_UPDATE = "yt-dlp_update"
const val DEBUG = "debug"
const val CONFIGURE = "configure"
const val DARK_THEME_VALUE = "dark_theme_value"
const val AUDIO_CONVERT = "audio_convert"
const val AUDIO_CONVERSION_FORMAT = "audio_convert_format"
const val AUDIO_FORMAT = "audio_format_preferred"
const val AUDIO_QUALITY = "audio_quality"
const val AUDIO_BITRATE = "audio_bitrate"
const val DEFAULT_AUDIO_BITRATE = 192
val AUDIO_BITRATE_CHOICES = listOf(128, 192, 256, 320)
const val VIDEO_FORMAT = "video_format"
const val VIDEO_QUALITY = "quality"

const val FORMAT_SORTING = "format_sorting"
const val SORTING_FIELDS = "sorting_fields"

const val WELCOME_DIALOG = "welcome_dialog"
const val ONBOARDING_COMPLETED = "onboarding_completed"
const val VIDEO_DIRECTORY = "download_dir"
const val AUDIO_DIRECTORY = "audio_dir"
const val COMMAND_DIRECTORY = "command_directory"
const val SDCARD_DOWNLOAD = "sdcard_download"
const val SDCARD_URI = "sd_card_uri"
const val SUBDIRECTORY_EXTRACTOR = "sub-directory"
const val SUBDIRECTORY_PLAYLIST_TITLE = "subdirectory_playlist_title"
const val PLAYLIST = "playlist"
private const val LANGUAGE = "language"
const val NOTIFICATION = "notification"
private const val THEME_COLOR = "theme_color"
const val PALETTE_STYLE = "palette_style"
const val SUBTITLE = "subtitle"
const val EMBED_SUBTITLE = "embed_subtitle"
const val KEEP_SUBTITLE_FILES = "keep_subtitle"
const val SUBTITLE_LANGUAGE = "sub_lang"
const val AUTO_SUBTITLE = "auto_subtitle"
const val CONVERT_SUBTITLE = "convert_subtitle"
const val AUTO_TRANSLATED_SUBTITLES = "translated_subs"

const val TEMPLATE_ID = "template_id"
const val MAX_FILE_SIZE = "max_file_size"
const val SPONSORBLOCK = "sponsorblock"
const val SPONSORBLOCK_CATEGORIES = "sponsorblock_categories"
const val ARIA2C = "aria2c"
const val ARIA2C_CONNECTIONS = "aria2c_connections"
// aria2c refuses -x above 16 ("max-connection-per-server must be between 1 and 16", measured
// on the bundled 1.37.0), so the choices stop there and a saved value above it is clamped.
val ARIA2C_CONNECTION_CHOICES = listOf(2, 4, 8, 16)
const val ARIA2C_DEFAULT_CONNECTIONS = 8
const val ARIA2C_MAX_CONNECTIONS = 16
const val COOKIES = "cookies"
const val USER_AGENT = "user_agent"
const val USER_AGENT_STRING = "user_agent_string"
const val AUTO_UPDATE = "auto_update"
const val UPDATE_CHANNEL = "update_channel"
const val PRIVATE_MODE = "private_mode"
private const val DYNAMIC_COLOR = "dynamic_color"
const val CELLULAR_DOWNLOAD = "cellular_download"
const val RATE_LIMIT = "rate_limit"
const val MAX_RATE = "max_rate"
private const val HIGH_CONTRAST = "high_contrast"
private const val GRADIENT_DARK_MODE = "gradient_dark_mode"

// Trawl appearance. THEME_ID holds a TrawlTheme.id.
const val THEME_ID = "trawl_theme_id"
// Glass ships OFF: a decorative flourish should be opt-in, and the blur behind it
// only exists on API 31+.
const val GLASS_LEVEL = "glass_level"
// Ambient motion defaults to Subtle, not Off: the design's whole point is that it is
// felt rather than noticed, and nothing in it moves faster than 34 seconds.
const val MOTION_LEVEL = "motion_level"
const val DOWNLOAD_FX = "download_fx"

// Home screen. HEADER_WORDMARK defaults on -- he asked for the brand lockup Seal Plus
// had; off hands the whole first screen to the URL field.
const val HEADER_WORDMARK = "header_wordmark"
const val SHOW_MASCOT = "show_mascot"
const val FAST_DOWNLOAD = "fast_download"
// The quality a one-tap download uses. Remembered rather than asked for every time --
// that is the entire point of the fast path.
const val REMEMBERED_QUALITY = "remembered_quality"

// Navigation. The gear and the pinned switcher default ON (2026-12-21: his own layout became
// every install's). QUICK_HISTORY defaults ON: it is the one shortcut that saves a real
// round trip.
const val ANIM_STYLE = "anim_style"
const val PIN_SWITCHER = "pin_switcher"
const val QUICK_GEAR = "quick_gear"
const val QUICK_HISTORY = "quick_history"
const val SHOW_INTRO = "show_intro"
// Default ON per the design, but the bubble only actually appears once the user
// has granted "Display over other apps" -- a special permission, not a runtime one.
const val FLOATING_BUBBLE = "floating_bubble"

/**
 * Whether the home screen carries a Recent section at all.
 *
 * Off is a legitimate way to use Trawl: the links history keeps every download anyway, so
 * this section is a convenience rather than the record.
 */
const val SHOW_RECENT_SECTION = "show_recent_section"
// X/Twitter: resolve the video through X's public syndication endpoint instead of yt-dlp's
// Twitter extractor, which needs a guest token or a login and fails often without one.
// Default ON -- it is the path that actually works. Off hands X back to yt-dlp.
const val X_CDN_FIRST = "x_cdn_first"
// TikTok: resolve through the mobile share page instead of yt-dlp's TikTok extractor, which
// needs TLS impersonation (curl_cffi) that the Android build does not ship and so fails with
// "Unable to extract universal data for rehydration". Default ON.
const val TIKTOK_CDN_FIRST = "tiktok_cdn_first"
const val NEWGROUNDS_CDN_FIRST = "newgrounds_cdn_first"
const val FACEBOOK_CDN_FIRST = "facebook_cdn_first"
// Added 2026-12-22, one switch per site like the ones above.
const val INSTAGRAM_CDN_FIRST = "instagram_cdn_first"
const val THREADS_CDN_FIRST = "threads_cdn_first"
const val REDDIT_CDN_FIRST = "reddit_cdn_first"
const val PINTEREST_CDN_FIRST = "pinterest_cdn_first"
const val BLUESKY_CDN_FIRST = "bluesky_cdn_first"
const val TUMBLR_CDN_FIRST = "tumblr_cdn_first"
const val SNAPCHAT_CDN_FIRST = "snapchat_cdn_first"
const val TWITCH_CDN_FIRST = "twitch_cdn_first"
const val KICK_CDN_FIRST = "kick_cdn_first"
const val IMGUR_CDN_FIRST = "imgur_cdn_first"
const val STREAMABLE_CDN_FIRST = "streamable_cdn_first"

/**
 * The generic direct-file resolver: bare media URLs, link shorteners, and player pages that dress
 * themselves up as files.
 *
 * Its own switch rather than folded into the per-site ones, because it is the only resolver that
 * claims by URL SHAPE instead of by host -- so it is the only one that can be wrong about a site
 * it has never heard of, and the only one worth being able to turn off on its own.
 */
const val DIRECT_FILE_FIRST = "direct_file_first"
// The last resort: open the page out of sight and take what its player loads.
const val PAGE_WATCH = "page_watch"
// Ads kept out of the pages Trawl opens, and the sites it is off for, one to a line.
const val PAGE_SHIELD = "page_shield"
const val PAGE_SHIELD_OFF = "page_shield_off"
const val PAGE_SHIELD_STATE = "page_shield_state"
const val BROWSER_TABS = "browser_tabs"
const val COOKIE_SITES_OFF = "cookie_sites_off"
const val PORNHUB_CDN_FIRST = "pornhub_cdn_first"
// Paste a copied link straight into the floating panel's field when it opens. Default ON: it
// fills a text field and nothing more, so there is nothing to protect the user from. Only
// readable while that window has focus -- since Android 10 an unfocused app reads null.
const val CLIPBOARD_AUTOPASTE = "clipboard_autopaste"
// What a link pasted in the floating window becomes: 0 asks in the sheet, 1 is a video and 2 is
// audio, both queued at once with the saved preset.
const val BUBBLE_MODE = "bubble_mode"
const val BUBBLE_MODE_ASK = 0
const val BUBBLE_MODE_VIDEO = 1
const val BUBBLE_MODE_AUDIO = 2
// The floating window's size in dp once somebody has dragged it. 0: the size it comes with.
const val BUBBLE_PANEL_W = "bubble_panel_w"
const val BUBBLE_PANEL_H = "bubble_panel_h"
// Whether "Delete" also removes the downloaded file. Default ON: leaving the file behind while
// removing its only listing is how storage fills with things the app can no longer show you.
const val DELETE_FILE_WITH_ENTRY = "delete_file_with_entry"
// Set once the pre-marker history rows have been relabelled. A plain flag rather than a schema
// migration: nothing about the schema changed, only four rows of stale data.
const val TOOL_BADGE_BACKFILLED = "tool_badge_backfilled"
const val DISABLE_PREVIEW = "disable_preview"
const val PRIVATE_DIRECTORY = "private_directory"
const val CROP_ARTWORK = "crop_artwork"
const val EMBED_THUMBNAIL = "embed_thumbnail"
const val FORMAT_SELECTION = "format_selection"
const val VIDEO_CLIP = "video_clip"
const val OUTPUT_TEMPLATE = "output_template"
const val CUSTOM_OUTPUT_TEMPLATE = "custom_output_template"
const val DOWNLOAD_ARCHIVE = "download_archive"
const val EMBED_METADATA = "embed_metadata"
const val RESTRICT_FILENAMES = "restrict_filenames"
const val AV1_HARDWARE_ACCELERATED = "av1_hardware_accelerated"
const val FORCE_IPV4 = "force_ipv4"
const val NO_CHECK_CERTIFICATE = "no_check_certificate"
const val MERGE_OUTPUT_MKV = "merge_to_mkv"
const val USE_CUSTOM_AUDIO_PRESET = "custom_audio_preset"

const val MERGE_MULTI_AUDIO_STREAM = "multi_audio_stream"

const val DOWNLOAD_TYPE_INITIALIZATION = "download_type_init"
private const val DOWNLOAD_TYPE = "download_type"

// Network Type Restriction
const val NETWORK_TYPE_RESTRICTION = "network_type_restriction"
const val NETWORK_PAUSE_DELAY_SECONDS = "network_pause_delay_seconds"

// Download Control
const val MAX_CONCURRENT_DOWNLOADS = "max_concurrent_downloads"

/** How many more times a failed download is tried by itself. 0 is off. */
const val AUTO_RETRIES = "auto_retries"

// Set by the crash handler, read once on the next start: downloads cut off by a crash wait for a
// tap, downloads cut off by the system killing the app resume by themselves.
const val LAST_EXIT_CRASHED = "last_exit_crashed"

// Suggestion cards the person has put away.
/** The popup about Peek and RedDot: how often Trawl was opened, and until when it stays away. */
const val POPUP_OPENS = "popup_opens"
const val POPUP_UNTIL = "popup_until"
const val HIDE_KEEP_ALIVE_CARD = "hide_keep_alive_card"

// Format Selection Layout
const val FORMAT_LIST_VIEW = "format_list_view"

// When true, the format-selection screen only lists MP4-family formats
// (mp4 video / m4a audio). Falls back to showing all formats if a site has none.
const val FORMAT_MP4_ONLY = "format_mp4_only"

// When true, a text file with video metadata (title, description, tags) is saved
const val DOWNLOAD_DOCS = "download_docs"

// Smart Notifications
const val NOTIFICATION_SOUND = "notification_sound"
const val NOTIFICATION_VIBRATE = "notification_vibrate"
const val NOTIFICATION_LED = "notification_led"
const val NOTIFICATION_SUCCESS_SOUND = "notification_success_sound"
const val NOTIFICATION_ERROR_SOUND = "notification_error_sound"

// Battery Optimization Dialog
// NOTE: there is intentionally NO dismissal flag or cooldown here. The home-screen dialog is
// re-evaluated fresh every time the app is opened/resumed purely from the live
// BatteryUtil.isIgnoringBatteryOptimizations() check — if it's still not disabled, the dialog
// shows again, every single time, no matter how many times it was dismissed before. Earlier
// versions of this feature used a permanent "don't show again" flag (optionally with a
// regression-detection workaround), which failed to re-show the dialog for anyone who dismissed
// it while battery optimization was already restricted (there's no state transition to detect
// there). Since disabling battery optimization is required for reliable background downloads,
// this reminder must not be permanently silenceable.
const val YT_DLP_UPDATE_CHANNEL = "yt-dlp_update_channel"
const val YT_DLP_UPDATE_TIME = "yt-dlp_last_update"
const val YT_DLP_UPDATE_INTERVAL = "yt-dlp_update_interval"

private const val INTERVAL_DAY = 86_400_000L
private const val INTERVAL_WEEK = 86_400_000L * 7
private const val INTERVAL_MONTH = 86_400_000L * 30

const val DEFAULT_INTERVAL = INTERVAL_DAY // every day

val UpdateIntervalList =
    mapOf(
        INTERVAL_DAY to R.string.every_day,
        INTERVAL_WEEK to R.string.every_week,
        INTERVAL_MONTH to R.string.every_month,
    )

const val NOT_SPECIFIED = 0
const val DEFAULT = NOT_SPECIFIED
const val SYSTEM_DEFAULT = NOT_SPECIFIED
const val NOT_CONVERT = NOT_SPECIFIED

const val NONE = NOT_SPECIFIED
const val USE_PREVIOUS_SELECTION = 1

enum class DownloadType {
    Audio,
    Video,
    Playlist,
    Command,
}

const val CONVERT_ASS = 1
const val CONVERT_LRC = 2
const val CONVERT_SRT = 3
const val CONVERT_VTT = 4

const val STABLE = 0
const val PRE_RELEASE = 1

const val YT_DLP_STABLE = 0
const val YT_DLP_NIGHTLY = 1

const val OPUS = 1
const val M4A = 2

const val FORMAT_COMPATIBILITY = 1
const val FORMAT_QUALITY = 2

const val CONVERT_MP3 = 0
const val CONVERT_M4A = 1
// Opus is the one worth having: at the bitrates short clips use it beats MP3 audibly, and every
// Android build since 5.0 plays it. Ogg/Vorbis is here for players that predate that.
const val CONVERT_OPUS = 2
const val CONVERT_OGG = 3

const val HIGH = 1
const val MEDIUM = 2
const val LOW = 3
const val ULTRA_LOW = 4

const val RES_HIGHEST = 0
const val RES_2160P = 1
const val RES_1440P = 2
const val RES_1080P = 3
const val RES_720P = 4
const val RES_480P = 5
const val RES_360P = 6
const val RES_LOWEST = 7

const val TEMPLATE_EXAMPLE = """--no-mtime -S "ext""""

const val TEMPLATE_SHORTCUTS = "template_shortcuts"

const val TASK_LIST = "task_list"
const val SAVED_LINKS = "saved_links"

val paletteStyles =
    listOf(
        PaletteStyle.TonalSpot,
        PaletteStyle.Spritz,
        PaletteStyle.FruitSalad,
        PaletteStyle.Vibrant,
        PaletteStyle.Monochrome,
    )

const val STYLE_TONAL_SPOT = 0
const val STYLE_SPRITZ = 1
const val STYLE_FRUIT_SALAD = 2
const val STYLE_VIBRANT = 3
const val STYLE_MONOCHROME = 4

// Network Type Restriction Options
const val NETWORK_ANY = 0
const val NETWORK_WIFI_ONLY = 1
const val NETWORK_MOBILE_ONLY = 2

private val StringPreferenceDefaults =
    mapOf(
        SPONSORBLOCK_CATEGORIES to "default",
        MAX_RATE to "1000",
        SUBTITLE_LANGUAGE to "en.*,.*-orig",
        OUTPUT_TEMPLATE to DownloadUtil.OUTPUT_TEMPLATE_ID,
        CUSTOM_OUTPUT_TEMPLATE to DownloadUtil.OUTPUT_TEMPLATE_ID,
        THEME_ID to TrawlTheme.Default.id,
        GLASS_LEVEL to GlassLevel.Default.id,
        MOTION_LEVEL to MotionLevel.Default.id,
        REMEMBERED_QUALITY to "1080p",
        ANIM_STYLE to AnimStyle.Default.id,
    )

private val BooleanPreferenceDefaults =
    mapOf(
        X_CDN_FIRST to true,
        TIKTOK_CDN_FIRST to true,
        NEWGROUNDS_CDN_FIRST to true,
        FACEBOOK_CDN_FIRST to true,
        DIRECT_FILE_FIRST to true,
        PAGE_WATCH to true,
        PAGE_SHIELD to true,
        PORNHUB_CDN_FIRST to true,
        INSTAGRAM_CDN_FIRST to true,
        THREADS_CDN_FIRST to true,
        REDDIT_CDN_FIRST to true,
        PINTEREST_CDN_FIRST to true,
        BLUESKY_CDN_FIRST to true,
        TUMBLR_CDN_FIRST to true,
        SNAPCHAT_CDN_FIRST to true,
        TWITCH_CDN_FIRST to true,
        KICK_CDN_FIRST to true,
        IMGUR_CDN_FIRST to true,
        STREAMABLE_CDN_FIRST to true,
        CLIPBOARD_AUTOPASTE to true,
        DELETE_FILE_WITH_ENTRY to true,
        SHOW_INTRO to true,
        FLOATING_BUBBLE to true,
        SHOW_RECENT_SECTION to true,
        HEADER_WORDMARK to true,
        SHOW_MASCOT to true,
        FAST_DOWNLOAD to true,
        DOWNLOAD_FX to true,
        QUICK_HISTORY to true,
        QUICK_GEAR to true,
        PIN_SWITCHER to true,
        // Skipped by default: a one-tap download uses the remembered quality.
        FORMAT_SELECTION to false,
        PLAYLIST to true,
        SPONSORBLOCK to true,
        ARIA2C to true,
        CONFIGURE to true,
        CELLULAR_DOWNLOAD to false,
        YT_DLP_AUTO_UPDATE to true,
        NOTIFICATION to true,
        EMBED_METADATA to true,
        USE_CUSTOM_AUDIO_PRESET to false,
        AUTO_UPDATE to true,
        NOTIFICATION_SOUND to true,
        NOTIFICATION_VIBRATE to true,
        NOTIFICATION_LED to true,
        NOTIFICATION_SUCCESS_SOUND to true,
        NOTIFICATION_ERROR_SOUND to true,
        ONBOARDING_COMPLETED to false,
        FORMAT_LIST_VIEW to false,
        FORMAT_MP4_ONLY to true,
        DOWNLOAD_DOCS to false,
        USER_AGENT to true,
    )

private val IntPreferenceDefaults =
    mapOf(
        TEMPLATE_ID to 0,
        CONCURRENT to 8,
        LANGUAGE to SYSTEM_DEFAULT,
        PALETTE_STYLE to 0,
        DARK_THEME_VALUE to DarkThemePreference.ON,
        WELCOME_DIALOG to 1,
        AUDIO_CONVERSION_FORMAT to NOT_SPECIFIED,
        VIDEO_QUALITY to NOT_SPECIFIED,
        VIDEO_FORMAT to FORMAT_QUALITY,
        UPDATE_CHANNEL to STABLE,
        CONVERT_SUBTITLE to NOT_SPECIFIED,
        DOWNLOAD_TYPE_INITIALIZATION to USE_PREVIOUS_SELECTION,
        YT_DLP_UPDATE_CHANNEL to YT_DLP_STABLE,
        DOWNLOAD_TYPE to DownloadType.Video.ordinal,
        NETWORK_TYPE_RESTRICTION to NETWORK_ANY,
        NETWORK_PAUSE_DELAY_SECONDS to 25,
        // 3, not his 5: iAware killed Trawl mid-download with several running on a 4 GB phone.
        MAX_CONCURRENT_DOWNLOADS to 3,
        AUTO_RETRIES to 3,
        BUBBLE_MODE to BUBBLE_MODE_ASK,
        BUBBLE_PANEL_W to 0,
        BUBBLE_PANEL_H to 0,
        AUDIO_BITRATE to DEFAULT_AUDIO_BITRATE,
        ARIA2C_CONNECTIONS to ARIA2C_DEFAULT_CONNECTIONS,
    )

private val LongPreferenceDefaults = mapOf(
    YT_DLP_UPDATE_INTERVAL to DEFAULT_INTERVAL,
)

fun String.getStringDefault() = StringPreferenceDefaults.getOrElse(this) { "" }

object PreferenceUtil {
    private val kv: MMKV = MMKV.defaultMMKV()
    private val json = Json {
        ignoreUnknownKeys = true
        allowStructuredMapKeys = true
    }

    fun String.getInt(default: Int = IntPreferenceDefaults.getOrElse(this) { 0 }): Int =
        kv.decodeInt(this, default)

    fun String.getString(
        default: String = StringPreferenceDefaults.getOrElse(this) { "" }
    ): String = kv.decodeString(this) ?: default

    fun String.getBoolean(
        default: Boolean = BooleanPreferenceDefaults.getOrElse(this) { false }
    ): Boolean = kv.decodeBool(this, default)

    fun String.getLong(default: Long = LongPreferenceDefaults.getOrElse(this) { 0L }) =
        kv.decodeLong(this, default)

    fun String.updateString(newString: String) = kv.encode(this, newString)

    fun String.updateInt(newInt: Int) = kv.encode(this, newInt)

    fun String.updateLong(newLong: Long) = kv.encode(this, newLong)

    fun String.updateBoolean(newValue: Boolean) = kv.encode(this, newValue)

    fun updateValue(key: String, b: Boolean) = key.updateBoolean(b)

    fun encodeInt(key: String, int: Int) = key.updateInt(int)

    fun encodeString(key: String, string: String) = key.updateString(string)

    fun containsKey(key: String) = kv.containsKey(key)

    fun getAudioConvertFormat(): Int = AUDIO_CONVERSION_FORMAT.getInt()

    fun getVideoResolution(): Int = VIDEO_QUALITY.getInt()

    fun getAudioQuality(): Int = AUDIO_QUALITY.getInt()

    fun getVideoFormat(): Int = VIDEO_FORMAT.getInt()

    fun getAudioFormat(): Int = AUDIO_FORMAT.getInt()

    fun getDownloadType(
        usePreviousType: Boolean = DOWNLOAD_TYPE_INITIALIZATION.getInt() == USE_PREVIOUS_SELECTION
    ): DownloadType? {
        return if (usePreviousType) {
            DownloadType.entries.firstOrNull { it.ordinal == DOWNLOAD_TYPE.getInt() }
                ?: DownloadType.Video
        } else {
            null
        }
    }

    fun updateDownloadType(type: DownloadType) = DOWNLOAD_TYPE.updateInt(type.ordinal)

    fun isNetworkAvailable(): Boolean {
        val connectivityManager = App.connectivityManager
        val activeNetwork = connectivityManager.activeNetwork ?: return false
        val capabilities = connectivityManager.getNetworkCapabilities(activeNetwork) ?: return false
        return capabilities.hasCapability(android.net.NetworkCapabilities.NET_CAPABILITY_INTERNET) &&
            capabilities.hasCapability(android.net.NetworkCapabilities.NET_CAPABILITY_VALIDATED)
    }

    fun isNetworkAvailableForDownload(): Boolean {
        // First check if network is available at all
        if (!isNetworkAvailable()) {
            return false
        }
        
        val networkRestriction = NETWORK_TYPE_RESTRICTION.getInt()
        val isMetered = App.connectivityManager.isActiveNetworkMetered
        
        return when (networkRestriction) {
            NETWORK_WIFI_ONLY -> !isMetered  // Only allow WiFi (non-metered)
            NETWORK_MOBILE_ONLY -> isMetered  // Only allow Mobile (metered)
            NETWORK_ANY -> true  // Allow any network type (both WiFi and Mobile)
            else -> CELLULAR_DOWNLOAD.getBoolean() || !isMetered
        }
    }

    fun getNetworkPauseDelayMs(): Long {
        val seconds = NETWORK_PAUSE_DELAY_SECONDS.getInt().coerceIn(5, 120)
        return seconds.toLong() * 1000L
    }

    fun getNetworkErrorMessage(): Int {
        if (!isNetworkAvailable()) {
            return R.string.network_unavailable
        }
        
        val networkRestriction = NETWORK_TYPE_RESTRICTION.getInt()
        val isMetered = App.connectivityManager.isActiveNetworkMetered
        
        return when (networkRestriction) {
            NETWORK_WIFI_ONLY -> 
                if (isMetered) R.string.wifi_only_restriction_message
                else R.string.network_unavailable
            NETWORK_MOBILE_ONLY -> 
                if (!isMetered) R.string.mobile_only_restriction_message
                else R.string.network_unavailable
            else -> R.string.cellular_data_warning
        }
    }

    fun isAutoUpdateEnabled(): Boolean {
        return when {
            isFDroidBuild() -> false
            isDebugBuild() -> false
            else -> AUTO_UPDATE.getBoolean()
        }
    }

    @DeprecatedSinceApi(api = 33)
    fun getLocaleFromPreference(): Locale? {
        val languageCode = LANGUAGE.getInt()
        return LocaleLanguageCodeMap.entries.find { it.value == languageCode }?.key
    }

    fun saveLocalePreference(locale: Locale?) {
        if (Build.VERSION.SDK_INT >= 33) {
            // No op
        } else {
            LANGUAGE.updateInt(LocaleLanguageCodeMap[locale] ?: SYSTEM_DEFAULT)
        }
    }

    fun getConcurrentFragments(level: Int = CONCURRENT.getInt()): Float {
        return when (level) {
            1 -> 0f
            8 -> 0.33f
            16 -> 0.66f
            else -> 1f
        }
    }

    fun getSponsorBlockCategories(): String = SPONSORBLOCK_CATEGORIES.getString()

    const val COOKIE_HEADER =
        "# Netscape HTTP Cookie File\n" + "# Auto-generated by Trawl built-in WebView\n"

    val templateListStateFlow: StateFlow<List<CommandTemplate>> =
        DatabaseUtil.getTemplateFlow()
            .stateIn(applicationScope, started = SharingStarted.Eagerly, emptyList())

    private val List<CommandTemplate>.selectedTemplate: CommandTemplate?
        get() = find { it.id == TEMPLATE_ID.getInt() }

    fun getTemplate(): CommandTemplate {
        return templateListStateFlow.value.selectedTemplate
            ?: templateListStateFlow.value.firstOrNull()
            ?: throw NoSuchElementException("No command template found")
    }

    suspend fun initializeTemplateSample() {
        TEMPLATE_ID.updateInt(
            DatabaseUtil.insertTemplate(
                    CommandTemplate(
                        id = 0,
                        name = context.getString(R.string.custom_command_template),
                        template = TEMPLATE_EXAMPLE,
                    )
                )
                .toInt()
        )
    }

    data class AppSettings(
        val darkTheme: DarkThemePreference = DarkThemePreference(),
        val trawlTheme: TrawlTheme = TrawlTheme.Default,
        val glassLevel: GlassLevel = GlassLevel.Default,
        val motionLevel: MotionLevel = MotionLevel.Default,
        val downloadFx: Boolean = true,
        val headerWordmark: Boolean = true,
        val showMascot: Boolean = true,
        val fastDownload: Boolean = true,
        val rememberedQuality: String = "1080p",
        val animStyle: AnimStyle = AnimStyle.Default,
        val pinSwitcher: Boolean = false,
        val quickGear: Boolean = false,
        val quickHistory: Boolean = true,
        val showIntro: Boolean = true,
        val floatingBubble: Boolean = true,
        val showRecentSection: Boolean = true,
        val isDynamicColorEnabled: Boolean = false,
        val seedColor: Int = DEFAULT_SEED_COLOR,
        val paletteStyleIndex: Int = 0,
        val isGradientDarkModeEnabled: Boolean = false,
    )

    fun getMaxDownloadRate(): String = MAX_RATE.getString()

    private val mutableAppSettingsStateFlow =
        MutableStateFlow(
            AppSettings(
                DarkThemePreference(
                    darkThemeValue =
                        kv.decodeInt(DARK_THEME_VALUE, DarkThemePreference.ON),
                    isHighContrastModeEnabled = kv.decodeBool(HIGH_CONTRAST, false),
                ),
                isDynamicColorEnabled =
                    kv.decodeBool(DYNAMIC_COLOR, false),
                seedColor = kv.decodeInt(THEME_COLOR, DEFAULT_SEED_COLOR),
                paletteStyleIndex = kv.decodeInt(PALETTE_STYLE, 0),
                isGradientDarkModeEnabled = kv.decodeBool(GRADIENT_DARK_MODE, false),
                trawlTheme = TrawlTheme.fromId(kv.decodeString(THEME_ID)),
                glassLevel = GlassLevel.fromId(kv.decodeString(GLASS_LEVEL)),
                motionLevel = MotionLevel.fromId(kv.decodeString(MOTION_LEVEL)),
                downloadFx = kv.decodeBool(DOWNLOAD_FX, BooleanPreferenceDefaults.getValue(DOWNLOAD_FX)),
                headerWordmark = kv.decodeBool(HEADER_WORDMARK, BooleanPreferenceDefaults.getValue(HEADER_WORDMARK)),
                showMascot = kv.decodeBool(SHOW_MASCOT, BooleanPreferenceDefaults.getValue(SHOW_MASCOT)),
                fastDownload = kv.decodeBool(FAST_DOWNLOAD, BooleanPreferenceDefaults.getValue(FAST_DOWNLOAD)),
                rememberedQuality = kv.decodeString(REMEMBERED_QUALITY) ?: "1080p",
                animStyle = AnimStyle.fromId(kv.decodeString(ANIM_STYLE)),
                pinSwitcher = kv.decodeBool(PIN_SWITCHER, BooleanPreferenceDefaults.getValue(PIN_SWITCHER)),
                quickGear = kv.decodeBool(QUICK_GEAR, BooleanPreferenceDefaults.getValue(QUICK_GEAR)),
                quickHistory = kv.decodeBool(QUICK_HISTORY, BooleanPreferenceDefaults.getValue(QUICK_HISTORY)),
                showIntro = kv.decodeBool(SHOW_INTRO, BooleanPreferenceDefaults.getValue(SHOW_INTRO)),
                floatingBubble = kv.decodeBool(FLOATING_BUBBLE, BooleanPreferenceDefaults.getValue(FLOATING_BUBBLE)),
                showRecentSection = kv.decodeBool(SHOW_RECENT_SECTION, BooleanPreferenceDefaults.getValue(SHOW_RECENT_SECTION)),
            )
        )
    val AppSettingsStateFlow = mutableAppSettingsStateFlow.asStateFlow()

    fun modifyDarkThemePreference(
        darkThemeValue: Int = AppSettingsStateFlow.value.darkTheme.darkThemeValue,
        isHighContrastModeEnabled: Boolean =
            AppSettingsStateFlow.value.darkTheme.isHighContrastModeEnabled,
    ) {
        applicationScope.launch(Dispatchers.IO) {
            mutableAppSettingsStateFlow.update {
                it.copy(
                    darkTheme =
                        AppSettingsStateFlow.value.darkTheme.copy(
                            darkThemeValue = darkThemeValue,
                            isHighContrastModeEnabled = isHighContrastModeEnabled,
                        )
                )
            }
            kv.encode(DARK_THEME_VALUE, darkThemeValue)
            kv.encode(HIGH_CONTRAST, isHighContrastModeEnabled)
        }
    }

    fun modifyThemeSeedColor(colorArgb: Int, paletteStyleIndex: Int) {
        applicationScope.launch(Dispatchers.IO) {
            mutableAppSettingsStateFlow.update {
                it.copy(seedColor = colorArgb, paletteStyleIndex = paletteStyleIndex)
            }
            kv.encode(THEME_COLOR, colorArgb)
            kv.encode(PALETTE_STYLE, paletteStyleIndex)
        }
    }

    fun switchDynamicColor(
        enabled: Boolean = !mutableAppSettingsStateFlow.value.isDynamicColorEnabled
    ) {
        applicationScope.launch(Dispatchers.IO) {
            mutableAppSettingsStateFlow.update { it.copy(isDynamicColorEnabled = enabled) }
            kv.encode(DYNAMIC_COLOR, enabled)
        }
    }

    fun switchFloatingBubble(
        enabled: Boolean = !mutableAppSettingsStateFlow.value.floatingBubble
    ) {
        applicationScope.launch(Dispatchers.IO) {
            mutableAppSettingsStateFlow.update { it.copy(floatingBubble = enabled) }
            kv.encode(FLOATING_BUBBLE, enabled)
        }
    }

    fun switchShowIntro(enabled: Boolean = !mutableAppSettingsStateFlow.value.showIntro) {
        applicationScope.launch(Dispatchers.IO) {
            mutableAppSettingsStateFlow.update { it.copy(showIntro = enabled) }
            kv.encode(SHOW_INTRO, enabled)
        }
    }

    fun switchShowRecentSection(
        enabled: Boolean = !mutableAppSettingsStateFlow.value.showRecentSection
    ) {
        applicationScope.launch(Dispatchers.IO) {
            mutableAppSettingsStateFlow.update { it.copy(showRecentSection = enabled) }
            kv.encode(SHOW_RECENT_SECTION, enabled)
        }
    }

    fun modifyAnimStyle(style: AnimStyle) {
        applicationScope.launch(Dispatchers.IO) {
            mutableAppSettingsStateFlow.update { it.copy(animStyle = style) }
            kv.encode(ANIM_STYLE, style.id)
        }
    }

    fun switchPinSwitcher(
        enabled: Boolean = !mutableAppSettingsStateFlow.value.pinSwitcher
    ) {
        applicationScope.launch(Dispatchers.IO) {
            mutableAppSettingsStateFlow.update { it.copy(pinSwitcher = enabled) }
            kv.encode(PIN_SWITCHER, enabled)
        }
    }

    fun switchQuickGear(enabled: Boolean = !mutableAppSettingsStateFlow.value.quickGear) {
        applicationScope.launch(Dispatchers.IO) {
            mutableAppSettingsStateFlow.update { it.copy(quickGear = enabled) }
            kv.encode(QUICK_GEAR, enabled)
        }
    }

    fun switchQuickHistory(
        enabled: Boolean = !mutableAppSettingsStateFlow.value.quickHistory
    ) {
        applicationScope.launch(Dispatchers.IO) {
            mutableAppSettingsStateFlow.update { it.copy(quickHistory = enabled) }
            kv.encode(QUICK_HISTORY, enabled)
        }
    }

    fun switchHeaderWordmark(
        enabled: Boolean = !mutableAppSettingsStateFlow.value.headerWordmark
    ) {
        applicationScope.launch(Dispatchers.IO) {
            mutableAppSettingsStateFlow.update { it.copy(headerWordmark = enabled) }
            kv.encode(HEADER_WORDMARK, enabled)
        }
    }

    fun switchShowMascot(enabled: Boolean = !mutableAppSettingsStateFlow.value.showMascot) {
        applicationScope.launch(Dispatchers.IO) {
            mutableAppSettingsStateFlow.update { it.copy(showMascot = enabled) }
            kv.encode(SHOW_MASCOT, enabled)
        }
    }

    fun switchFastDownload(
        enabled: Boolean = !mutableAppSettingsStateFlow.value.fastDownload
    ) {
        applicationScope.launch(Dispatchers.IO) {
            mutableAppSettingsStateFlow.update { it.copy(fastDownload = enabled) }
            kv.encode(FAST_DOWNLOAD, enabled)
        }
    }

    fun modifyRememberedQuality(quality: String) {
        applicationScope.launch(Dispatchers.IO) {
            mutableAppSettingsStateFlow.update { it.copy(rememberedQuality = quality) }
            kv.encode(REMEMBERED_QUALITY, quality)
        }
    }

    fun modifyMotionLevel(level: MotionLevel) {
        applicationScope.launch(Dispatchers.IO) {
            mutableAppSettingsStateFlow.update { it.copy(motionLevel = level) }
            kv.encode(MOTION_LEVEL, level.id)
        }
    }

    fun switchDownloadFx(enabled: Boolean = !mutableAppSettingsStateFlow.value.downloadFx) {
        applicationScope.launch(Dispatchers.IO) {
            mutableAppSettingsStateFlow.update { it.copy(downloadFx = enabled) }
            kv.encode(DOWNLOAD_FX, enabled)
        }
    }

    fun modifyGlassLevel(level: GlassLevel) {
        applicationScope.launch(Dispatchers.IO) {
            mutableAppSettingsStateFlow.update { it.copy(glassLevel = level) }
            kv.encode(GLASS_LEVEL, level.id)
        }
    }

    fun modifyTrawlTheme(theme: TrawlTheme) {
        applicationScope.launch(Dispatchers.IO) {
            mutableAppSettingsStateFlow.update { it.copy(trawlTheme = theme) }
            kv.encode(THEME_ID, theme.id)
        }
    }

    fun switchGradientDarkMode(
        enabled: Boolean = !mutableAppSettingsStateFlow.value.isGradientDarkModeEnabled
    ) {
        applicationScope.launch(Dispatchers.IO) {
            mutableAppSettingsStateFlow.update { it.copy(isGradientDarkModeEnabled = enabled) }
            kv.encode(GRADIENT_DARK_MODE, enabled)
        }
    }

    fun encodeTaskListBackup(map: Map<Task, Task.State>) =
        runCatching { json.encodeToString<Map<Task, Task.State>>(map) }
            .onSuccess { kv.encode(TASK_LIST, it) }
            .onFailure { it.printStackTrace() }

    fun decodeTaskListBackup(): Map<Task, Task.State> =
        runCatching {
                kv.decodeString(TASK_LIST)?.let { json.decodeFromString<Map<Task, Task.State>>(it) }
            }
            .onFailure { it.printStackTrace() }
            .getOrNull() ?: emptyMap()

    fun getSavedLinks(): Set<String> = kv.decodeStringSet(SAVED_LINKS) ?: emptySet()

    fun updateSavedLinks(links: Set<String>) = kv.encode(SAVED_LINKS, links)

    private const val TAG = "PreferenceUtil"
}

data class DarkThemePreference(
    val darkThemeValue: Int = ON,
    val isHighContrastModeEnabled: Boolean = false,
) {
    companion object {
        const val FOLLOW_SYSTEM = 1
        const val ON = 2
        const val OFF = 3
    }

    @Composable
    fun isDarkTheme(): Boolean {
        return if (darkThemeValue == FOLLOW_SYSTEM) isSystemInDarkTheme() else darkThemeValue == ON
    }

    @Composable
    fun getDarkThemeDesc(): String {
        return when (darkThemeValue) {
            FOLLOW_SYSTEM -> stringResource(R.string.follow_system)
            ON -> stringResource(R.string.on)
            else -> stringResource(R.string.off)
        }
    }
}

object PreferenceStrings {
    fun getSubtitleConversionFormat(subtitleFormat: Int = CONVERT_SUBTITLE.getInt()): String =
        when (subtitleFormat) {
            CONVERT_LRC -> context.getString(R.string.convert_to, "lrc")
            CONVERT_ASS -> context.getString(R.string.convert_to, "ass")
            CONVERT_SRT -> context.getString(R.string.convert_to, "srt")
            CONVERT_VTT -> context.getString(R.string.convert_to, "vtt")
            else -> context.getString(R.string.not_convert)
        }

    @Composable
    fun getAudioFormatDesc(audioFormatCode: Int = PreferenceUtil.getAudioFormat()): String =
        when (audioFormatCode) {
            M4A -> "M4A"
            OPUS -> "OPUS"
            else -> stringResource(R.string.not_specified)
        }

    @Composable
    fun getAudioQualityDesc(audioQualityCode: Int = PreferenceUtil.getAudioQuality()): String =
        when (audioQualityCode) {
            NOT_SPECIFIED -> stringResource(R.string.best_quality)
            HIGH -> "192 Kbps"
            MEDIUM -> "128 Kbps"
            LOW -> "64 Kbps"
            ULTRA_LOW -> "32 Kbps"
            else -> stringResource(R.string.lowest_bitrate)
        }

    @Composable
    fun getAudioConvertDesc(audioFormatCode: Int = PreferenceUtil.getAudioConvertFormat()): String {
        return when (audioFormatCode) {
            CONVERT_MP3 -> stringResource(R.string.convert_to).format("mp3")
            CONVERT_OPUS -> stringResource(R.string.convert_to).format("opus")
            CONVERT_OGG -> stringResource(R.string.convert_to).format("ogg")
            else -> stringResource(R.string.convert_to).format("m4a")
        }
    }

    @Composable
    fun getVideoFormatDescComp(videoFormatCode: Int = PreferenceUtil.getVideoFormat()): String {
        return when (videoFormatCode) {
            FORMAT_COMPATIBILITY -> stringResource(R.string.prefer_compatibility_desc)
            FORMAT_QUALITY -> stringResource(R.string.prefer_quality_desc)
            else -> stringResource(R.string.not_specified)
        }
    }

    @Composable
    fun getVideoResolutionDesc(
        videoQualityCode: Int = PreferenceUtil.getVideoResolution()
    ): String {
        return when (videoQualityCode) {
            1 -> "2160p"
            2 -> "1440p"
            3 -> "1080p"
            4 -> "720p"
            5 -> "480p"
            6 -> "360p"
            7 -> stringResource(R.string.lowest_quality)
            else -> stringResource(R.string.best_quality)
        }
    }

    @Composable
    fun getVideoFormatLabel(videoFormatPreference: Int = PreferenceUtil.getVideoFormat()): String {
        return when (videoFormatPreference) {
            FORMAT_COMPATIBILITY -> stringResource(id = R.string.legacy)
            else -> stringResource(id = R.string.quality)
        }
    }

    @Composable
    fun getUpdateIntervalText(interval: Long): String {
        return stringResource(
            id =
                when (interval) {
                    INTERVAL_DAY -> R.string.every_day
                    INTERVAL_WEEK -> R.string.every_week
                    INTERVAL_MONTH -> R.string.every_month
                    else -> R.string.disabled
                }
        )
    }

    @Composable
    fun getAudioPresetText(preferences: DownloadUtil.DownloadPreferences): String {
        return with(preferences) {
            when {
                formatSorting -> {
                    sortingFields
                }

                !useCustomAudioPreset -> {
                    stringResource(R.string.best_quality)
                }

                convertAudio -> {
                    when (audioConvertFormat) {
                        CONVERT_MP3 -> stringResource(R.string.convert_to, "MP3")
                        CONVERT_OPUS -> stringResource(R.string.convert_to, "Opus")
                        CONVERT_OGG -> stringResource(R.string.convert_to, "Ogg")
                        else -> stringResource(R.string.convert_to, "M4A")
                    }
                }

                else -> {
                    val preferredFormat =
                        when (audioFormat) {
                            M4A -> stringResource(R.string.prefer_placeholder, "M4A")
                            OPUS -> stringResource(R.string.prefer_placeholder, "OPUS")
                            else -> null
                        }
                    val preferredQuality =
                        when (audioQuality) {
                            NOT_SPECIFIED -> stringResource(R.string.best_quality)
                            HIGH -> "192 Kbps"
                            MEDIUM -> "128 Kbps"
                            LOW -> "64 Kbps"
                            ULTRA_LOW -> "32 Kbps"
                            else -> stringResource(R.string.lowest_bitrate)
                        }
                    listOfNotNull(preferredFormat, preferredQuality).joinToString(separator = ", ")
                }
            }
        }
    }

    @Composable
    fun getVideoPresetText(preferences: DownloadUtil.DownloadPreferences): String {
        return with(preferences) {
            when {
                formatSorting -> {
                    sortingFields
                }

                else -> {
                    val preferredFormat =
                        stringResource(
                            id = R.string.prefer_placeholder,
                            stringResource(
                                id =
                                    if (videoFormat == FORMAT_QUALITY) R.string.quality
                                    else R.string.legacy
                            ),
                        )
                    val preferredResolution = getVideoResolutionDesc(videoResolution)
                    listOf(preferredFormat, preferredResolution).joinToString(separator = ", ")
                }
            }
        }
    }
}
