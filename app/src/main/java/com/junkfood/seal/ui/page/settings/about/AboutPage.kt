package com.junkfood.seal.ui.page.settings.about

// NEW FILE (Trawl project, 2026-08-25), rewritten 2026-12-22 around the maker's signature page.

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.LargeTopAppBar
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.rememberTopAppBarState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.res.vectorResource
import com.junkfood.seal.App.Companion.packageInfo
import com.junkfood.seal.R
import com.junkfood.seal.ui.about.AboutLink
import com.junkfood.seal.ui.about.AboutRow
import com.junkfood.seal.ui.about.Credit
import com.junkfood.seal.ui.about.SignatureAboutPage
import com.junkfood.seal.ui.about.SignatureIcons
import com.junkfood.seal.ui.about.SignaturePalette
import com.junkfood.seal.ui.component.BackButton

// Kept for LanguagesPage, which links contributors to the translation project these strings
// came from. Trawl inherits upstream's translations, so that link still improves what it ships.
const val weblate = "https://hosted.weblate.org/engage/seal/"

// Public because TemplateListPage links to it from the custom-command help.
const val YtdlpRepository = "https://github.com/yt-dlp/yt-dlp"

private const val PROFILE = "https://github.com/uukjtisa"

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AboutPage(
    onNavigateBack: () -> Unit,
    onNavigateToCreditsPage: () -> Unit,
    onNavigateToUpdatePage: () -> Unit,
) {
    val scrollBehavior =
        TopAppBarDefaults.exitUntilCollapsedScrollBehavior(rememberTopAppBarState())
    val uriHandler = LocalUriHandler.current
    val scheme = MaterialTheme.colorScheme
    val palette =
        SignaturePalette.derive(
            surface = scheme.surface,
            raised = scheme.surfaceContainer,
            accent = scheme.primary,
            onSurface = scheme.onSurface,
            fg2 = scheme.onSurfaceVariant,
            lineSoft = scheme.outlineVariant,
        )

    Scaffold(
        modifier = Modifier.fillMaxSize().nestedScroll(scrollBehavior.nestedScrollConnection),
        topBar = {
            LargeTopAppBar(
                title = { Text(stringResource(R.string.about)) },
                navigationIcon = { BackButton { onNavigateBack() } },
                scrollBehavior = scrollBehavior,
            )
        },
    ) { padding ->
        SignatureAboutPage(
            p = palette,
            appName = stringResource(R.string.app_name),
            appIcon = ImageVector.vectorResource(R.drawable.trawl_mark),
            description = stringResource(R.string.about_pitch),
            report =
                AboutLink(
                    stringResource(R.string.about_report),
                    stringResource(R.string.about_report_desc),
                    "$PROFILE/trawl/issues",
                ),
            source =
                AboutLink(stringResource(R.string.about_source), "github.com/uukjtisa/trawl", "$PROFILE/trawl"),
            licence =
                AboutLink(
                    stringResource(R.string.licence),
                    stringResource(R.string.licence_gpl3),
                    "https://www.gnu.org/licenses/gpl-3.0.html",
                ),
            siblings =
                listOf(
                    AboutLink("Filet", stringResource(R.string.about_filet), "$PROFILE/filet"),
                    AboutLink("RedDot", stringResource(R.string.about_reddot), "$PROFILE/reddot"),
                    AboutLink("Peek", stringResource(R.string.about_peek), "$PROFILE/peek"),
                ),
            // The two apps Trawl is built from come first, always. The full list, with links, is
            // the Credits page below.
            credits =
                listOf(
                    Credit("Seal", "JunkFood02, the app this began as", "GPL-3.0"),
                    Credit("Seal Plus", "MaheshTechnicals, the fork Trawl is based on", "GPL-3.0"),
                    Credit("yt-dlp", "the download engine", "Unlicense"),
                    Credit("youtubedl-android", "runs it on Android", "GPL-3.0"),
                    Credit("FFmpeg", "joins and converts", "GPL-2.0"),
                    Credit("aria2", "faster transfers", "GPL-2.0"),
                ),
            version = packageInfo.versionName.orEmpty(),
            versionSubtitle = stringResource(R.string.check_for_updates),
            onVersion = onNavigateToUpdatePage,
            onOpen = { uriHandler.openUri(it) },
            modifier = Modifier.padding(padding),
            afterVersion = {
                AboutRow(
                    icon = SignatureIcons.File,
                    title = stringResource(R.string.credits),
                    subtitle = stringResource(R.string.credits_desc),
                    p = palette,
                    trailing = false,
                    onClick = onNavigateToCreditsPage,
                )
            },
        )
    }
}
