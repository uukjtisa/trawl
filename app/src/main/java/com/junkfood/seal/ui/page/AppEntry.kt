package com.junkfood.seal.ui.page

// Modified by the Trawl project on 2026-08-25 (GPL-3.0 section 5(a)).
// Changes: dropped the donation destinations and the home screen's support shortcut.

import com.junkfood.seal.util.DownloadType
import com.junkfood.seal.ui.page.browser.FOR_SITE
import com.junkfood.seal.ui.page.browser.FOR_NEW
import androidx.compose.runtime.CompositionLocalProvider
import com.junkfood.seal.ui.component.LocalOpenInTrawl
import com.junkfood.seal.ui.page.browser.BrowserLibraryPage
import com.junkfood.seal.ui.page.browser.BrowserPage
import android.net.Uri
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.DrawerValue
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.rememberDrawerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavGraphBuilder
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import androidx.navigation.navigation
import com.junkfood.seal.App
import com.junkfood.seal.R
import com.junkfood.seal.ui.common.HapticFeedback.slightHapticFeedback
import com.junkfood.seal.ui.common.LocalWindowWidthState
import com.junkfood.seal.ui.common.Route
import com.junkfood.seal.ui.common.animatedComposable
import com.junkfood.seal.ui.common.animatedComposableVariant
import com.junkfood.seal.ui.common.arg
import com.junkfood.seal.ui.common.id
import com.junkfood.seal.ui.common.slideInVerticallyComposable
import com.junkfood.seal.ui.page.command.TaskListPage
import com.junkfood.seal.ui.page.command.TaskLogPage
import com.junkfood.seal.ui.page.downloadv2.configure.DownloadDialogViewModel
import com.junkfood.seal.ui.page.downloadv2.configure.DownloadSheetHost
import com.junkfood.seal.ui.page.home.NewHomePage
import com.junkfood.seal.ui.page.onboarding.OnboardingScreen
import com.junkfood.seal.ui.page.settings.SettingsPage
import com.junkfood.seal.ui.page.settings.about.AboutPage
import com.junkfood.seal.ui.page.links.LinksHistoryPage
import com.junkfood.seal.ui.page.settings.about.CreditsPage
import com.junkfood.seal.ui.page.settings.about.UpdatePage
import com.junkfood.seal.ui.page.settings.appearance.AppearancePreferences
import com.junkfood.seal.ui.page.settings.appearance.DarkThemePreferences
import com.junkfood.seal.ui.page.settings.appearance.LanguagePage
import com.junkfood.seal.ui.page.settings.command.TemplateEditPage
import com.junkfood.seal.ui.page.settings.command.TemplateListPage
import com.junkfood.seal.ui.page.settings.directory.DownloadDirectoryPreferences
import com.junkfood.seal.ui.page.settings.format.DownloadFormatPreferences
import com.junkfood.seal.ui.page.settings.format.SubtitlePreference
import com.junkfood.seal.ui.page.settings.general.DirectSitesPage
import com.junkfood.seal.ui.page.settings.general.GeneralDownloadPreferences
import com.junkfood.seal.ui.page.settings.interaction.InteractionPreferencePage
import com.junkfood.seal.ui.page.settings.network.CookieProfilePage
import com.junkfood.seal.ui.page.settings.network.CookiesViewModel
import com.junkfood.seal.ui.page.settings.network.NetworkPreferences
import com.junkfood.seal.ui.page.settings.extras.TrawlExtrasPage
import com.junkfood.seal.ui.page.settings.security.SecuritySettingsPage
import com.junkfood.seal.ui.page.settings.troubleshooting.TroubleShootingPage
import com.junkfood.seal.ui.page.videolist.VideoListPage
import com.junkfood.seal.ui.page.hidden.HiddenContentPage
import com.junkfood.seal.ui.page.tools.BatchUrlImportPage
import com.junkfood.seal.ui.page.tools.MoreToolsPage
import com.junkfood.seal.ui.page.tools.CommentDetailPage
import com.junkfood.seal.ui.page.tools.CommentDownloadPage
import com.junkfood.seal.ui.page.tools.ThumbnailDownloadPage
import com.junkfood.seal.ui.page.tools.VideoInfoDetailPage
import com.junkfood.seal.ui.page.tools.VideoInfoDownloadPage
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.koin.androidx.compose.koinViewModel
import com.junkfood.seal.ui.component.AnimStyle
import com.junkfood.seal.ui.common.LocalAnimStyle

private const val TAG = "HomeEntry"

private val TopDestinations =
    listOf(Route.HOME, Route.TASK_LIST, Route.SETTINGS_PAGE, Route.DOWNLOADS, Route.MORE_TOOLS)

@Composable
fun AppEntry(dialogViewModel: DownloadDialogViewModel) {

    val navController = rememberNavController()
    val context = LocalContext.current
    val view = LocalView.current
    val windowWidth = LocalWindowWidthState.current
    val cookiesViewModel: CookiesViewModel = koinViewModel()

    val drawerState = rememberDrawerState(initialValue = DrawerValue.Closed)
    val versionReport = App.packageInfo.versionName.toString()
    val appName = stringResource(R.string.app_name)
    val scope = rememberCoroutineScope()

    val onNavigateBack: () -> Unit = {
        with(navController) {
            if (currentBackStackEntry?.lifecycle?.currentState == Lifecycle.State.RESUMED) {
                popBackStack()
            }
        }
    }

    val currentRoute = navController.currentBackStackEntryAsState().value?.destination?.route
    var currentTopDestination by rememberSaveable { mutableStateOf(currentRoute) }

    LaunchedEffect(currentRoute) {
        if (currentRoute in TopDestinations) {
            currentTopDestination = currentRoute
        }
    }

    // Over every screen, so a download started from Links or a share leaves the screen where it is.
    DownloadSheetHost(dialogViewModel)

    Box(modifier = Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
        NavigationDrawer(
            windowWidth = windowWidth,
            drawerState = drawerState,
            currentRoute = currentRoute,
            currentTopDestination = currentTopDestination,
            showQuickSettings = true,
            gesturesEnabled = currentRoute == Route.HOME,
            onDismissRequest = { drawerState.close() },
            onNavigateToRoute = {
                if (currentRoute != it) {
                    navController.navigate(it) {
                        launchSingleTop = true
                        popUpTo(route = Route.HOME)
                    }
                }
            },
        ) {
            // Every app-bar shortcut goes through this, so they cannot drift apart again.
            //
            // Under Fancy the shortcut REPLAYS the switcher move -- open, switch window, close --
            // so the bar and the menu read as one navigation system rather than two. Under Simple
            // it just navigates, because a user who picked Simple asked for exactly that.
            val animStyle = LocalAnimStyle.current
            val navigateViaSwitcher: (String) -> Unit = { route ->
                view.slightHapticFeedback()
                if (animStyle == AnimStyle.FANCY) {
                    scope.launch {
                        drawerState.open()
                        delay(260)
                        navController.navigate(route) { launchSingleTop = true }
                        delay(140)
                        drawerState.close()
                    }
                } else {
                    navController.navigate(route) { launchSingleTop = true }
                }
            }

            val openInTrawl: (String) -> Unit = {
                navController.navigate("${Route.BROWSER}?${Route.PAGE_URL}=${Uri.encode(it)}") {
                    launchSingleTop = true
                }
            }
            CompositionLocalProvider(LocalOpenInTrawl provides openInTrawl) {
            NavHost(
                modifier = Modifier.align(Alignment.Center),
                navController = navController,
                startDestination = Route.HOME,
            ) {
                animatedComposable(Route.HOME) {
                    NewHomePage(
                        dialogViewModel = dialogViewModel,
                        onMenuOpen = {
                            view.slightHapticFeedback()
                            scope.launch { drawerState.open() }
                        },
                        onNavigateToDownloads = { navigateViaSwitcher(Route.DOWNLOADS) },
                        onNavigateToLinks = { navigateViaSwitcher(Route.LINKS_HISTORY) },
                        onShowPage = openInTrawl,
                        onNavigateToSettings = { navigateViaSwitcher(Route.SETTINGS_PAGE) },
                        onNavigateToBatchUrlImport = {
                            navController.navigate(Route.BATCH_URL_IMPORT) {
                                launchSingleTop = true
                            }
                        },
                        onNavigateToVideoInfoDownload = {
                            navController.navigate(Route.VIDEO_INFO_DOWNLOAD) {
                                launchSingleTop = true
                            }
                        },
                        onNavigateToThumbnailDownload = {
                            navController.navigate(Route.THUMBNAIL_DOWNLOAD) {
                                launchSingleTop = true
                            }
                        },
                        onNavigateToCommentDownload = {
                            navController.navigate(Route.COMMENT_DOWNLOAD) {
                                launchSingleTop = true
                            }
                        },
                    )
                }
                animatedComposable(
                    "${Route.BROWSER}?${Route.PAGE_URL}={${Route.PAGE_URL}}&${Route.FOR_COOKIES}={${Route.FOR_COOKIES}}",
                    arguments =
                        listOf(
                            navArgument(Route.PAGE_URL) {
                                type = NavType.StringType
                                defaultValue = ""
                            },
                            navArgument(Route.FOR_COOKIES) {
                                type = NavType.StringType
                                defaultValue = ""
                            },
                        ),
                ) {
                    BrowserPage(
                        url = it.arguments?.getString(Route.PAGE_URL).orEmpty(),
                        onNavigateBack = onNavigateBack,
                        onOpenLibrary = { navController.navigate(Route.BROWSER_LIBRARY) { launchSingleTop = true } },
                        onOpenCookies = { navController.navigate(Route.COOKIE_PROFILE) { launchSingleTop = true } },
                        onDownload = { link, sound ->
                            dialogViewModel.postAction(
                                DownloadDialogViewModel.Action.ShowSheet(
                                    listOf(link),
                                    caught = if (sound) DownloadType.Audio else DownloadType.Video,
                                )
                            )
                        },
                        forCookies = it.arguments?.getString(Route.FOR_COOKIES).orEmpty(),
                    )
                }
                animatedComposable(Route.BROWSER_LIBRARY) { BrowserLibraryPage(onNavigateBack) }
                animatedComposable(Route.DOWNLOADS) { VideoListPage { onNavigateBack() } }
                animatedComposable(Route.LINKS_HISTORY) {
                    LinksHistoryPage(
                        onNavigateBack = onNavigateBack,
                        onPick = {
                            dialogViewModel.postAction(
                                DownloadDialogViewModel.Action.PickItems(it.url, it.id)
                            )
                        },
                        onRedownload = { url ->
                            dialogViewModel.postAction(
                                DownloadDialogViewModel.Action.ShowSheet(url)
                            )
                        },
                    )
                }
                animatedComposableVariant(Route.TASK_LIST) {
                    TaskListPage(
                        onNavigateBack = onNavigateBack,
                        onNavigateToDetail = { navController.navigate(Route.TASK_LOG id it) },
                    )
                }
                animatedComposable(Route.MORE_TOOLS) {
                    MoreToolsPage(
                        onNavigateBack = onNavigateBack,
                        onNavigateToBatchUrlImport = {
                            navController.navigate(Route.BATCH_URL_IMPORT) {
                                launchSingleTop = true
                            }
                        },
                        onNavigateToVideoInfoDownload = {
                            navController.navigate(Route.VIDEO_INFO_DOWNLOAD) {
                                launchSingleTop = true
                            }
                        },
                        onNavigateToThumbnailDownload = {
                            navController.navigate(Route.THUMBNAIL_DOWNLOAD) {
                                launchSingleTop = true
                            }
                        },
                        onNavigateToCommentDownload = {
                            navController.navigate(Route.COMMENT_DOWNLOAD) {
                                launchSingleTop = true
                            }
                        },
                    )
                }
                animatedComposable(Route.THUMBNAIL_DOWNLOAD) {
                    ThumbnailDownloadPage(onNavigateBack = onNavigateBack)
                }
                animatedComposable(Route.COMMENT_DOWNLOAD) {
                    CommentDownloadPage(
                        onNavigateBack = onNavigateBack,
                        onNavigateToDetail = {
                            navController.navigate(Route.COMMENT_DETAIL id it) {
                                launchSingleTop = true
                            }
                        },
                    )
                }
                slideInVerticallyComposable(
                    Route.COMMENT_DETAIL arg Route.COMMENT_SET_ID,
                    arguments = listOf(navArgument(Route.COMMENT_SET_ID) { type = NavType.IntType }),
                ) {
                    CommentDetailPage(
                        onNavigateBack = onNavigateBack,
                        commentSetId = it.arguments?.getInt(Route.COMMENT_SET_ID) ?: -1,
                    )
                }
                animatedComposable(Route.BATCH_URL_IMPORT) {
                    BatchUrlImportPage(
                        onNavigateBack = onNavigateBack,
                    )
                }
                animatedComposable(Route.VIDEO_INFO_DOWNLOAD) {
                    VideoInfoDownloadPage(
                        onNavigateBack = onNavigateBack,
                        onNavigateToDetail = {
                            navController.navigate(Route.VIDEO_INFO_DETAIL id it) {
                                launchSingleTop = true
                            }
                        },
                    )
                }
                slideInVerticallyComposable(
                    Route.VIDEO_INFO_DETAIL arg Route.VIDEO_INFO_ID,
                    arguments = listOf(navArgument(Route.VIDEO_INFO_ID) { type = NavType.IntType }),
                ) {
                    VideoInfoDetailPage(
                        onNavigateBack = onNavigateBack,
                        videoInfoId = it.arguments?.getInt(Route.VIDEO_INFO_ID) ?: -1,
                    )
                }
                slideInVerticallyComposable(
                    Route.TASK_LOG arg Route.TASK_HASHCODE,
                    arguments = listOf(navArgument(Route.TASK_HASHCODE) { type = NavType.IntType }),
                ) {
                    TaskLogPage(
                        onNavigateBack = onNavigateBack,
                        taskHashCode = it.arguments?.getInt(Route.TASK_HASHCODE) ?: -1,
                    )
                }

                settingsGraph(
                    onNavigateBack = onNavigateBack,
                    onNavigateTo = { route ->
                        navController.navigate(route = route) { launchSingleTop = true }
                    },
                    cookiesViewModel = cookiesViewModel,
                )
            }
            }

            AppUpdater()
            YtdlpUpdater()
        }
    }
}

fun NavGraphBuilder.settingsGraph(
    onNavigateBack: () -> Unit,
    onNavigateTo: (route: String) -> Unit,
    cookiesViewModel: CookiesViewModel,
) {
    navigation(startDestination = Route.SETTINGS_PAGE, route = Route.SETTINGS) {
        animatedComposable(Route.DOWNLOAD_DIRECTORY) {
            DownloadDirectoryPreferences(onNavigateBack)
        }
        animatedComposable(Route.SETTINGS_PAGE) {
            SettingsPage(onNavigateBack = onNavigateBack, onNavigateTo = onNavigateTo)
        }
        animatedComposable(Route.GENERAL_DOWNLOAD_PREFERENCES) {
            GeneralDownloadPreferences(
                onNavigateBack = { onNavigateBack() },
                navigateToDirectSites = { onNavigateTo(Route.DIRECT_SITES) },
            ) {
                onNavigateTo(Route.TEMPLATE)
            }
        }
        animatedComposable(Route.DOWNLOAD_FORMAT) {
            DownloadFormatPreferences(onNavigateBack = onNavigateBack) {
                onNavigateTo(Route.SUBTITLE_PREFERENCES)
            }
        }
        animatedComposable(Route.SUBTITLE_PREFERENCES) { SubtitlePreference { onNavigateBack() } }
        animatedComposable(Route.ABOUT) {
            AboutPage(
                onNavigateBack = onNavigateBack,
                onNavigateToCreditsPage = { onNavigateTo(Route.CREDITS) },
                onNavigateToUpdatePage = { onNavigateTo(Route.AUTO_UPDATE) },
            )
        }
        animatedComposable(Route.CREDITS) { CreditsPage(onNavigateBack) }
        animatedComposable(Route.AUTO_UPDATE) { UpdatePage(onNavigateBack) }
        animatedComposable(Route.APPEARANCE) {
            AppearancePreferences(onNavigateBack = onNavigateBack, onNavigateTo = onNavigateTo)
        }
        animatedComposable(Route.INTERACTION) { InteractionPreferencePage(onBack = onNavigateBack) }
        animatedComposable(Route.LANGUAGES) { LanguagePage { onNavigateBack() } }
        animatedComposable(Route.DOWNLOAD_DIRECTORY) {
            DownloadDirectoryPreferences { onNavigateBack() }
        }
        animatedComposable(Route.TEMPLATE) {
            TemplateListPage(onNavigateBack = onNavigateBack) {
                onNavigateTo(Route.TEMPLATE_EDIT id it)
            }
        }
        animatedComposable(
            Route.TEMPLATE_EDIT arg Route.TEMPLATE_ID,
            arguments = listOf(navArgument(Route.TEMPLATE_ID) { type = NavType.IntType }),
        ) {
            TemplateEditPage(onNavigateBack, it.arguments?.getInt(Route.TEMPLATE_ID) ?: -1)
        }
        animatedComposable(Route.DARK_THEME) { DarkThemePreferences { onNavigateBack() } }
        animatedComposable(Route.NETWORK_PREFERENCES) {
            NetworkPreferences(
                navigateToCookieProfilePage = { onNavigateTo(Route.COOKIE_PROFILE) }
            ) {
                onNavigateBack()
            }
        }
        animatedComposable(Route.COOKIE_PROFILE) {
            CookieProfilePage(
                cookiesViewModel = cookiesViewModel,
                onAddSite = { onNavigateTo("${Route.BROWSER}?${Route.FOR_COOKIES}=$FOR_NEW") },
                onOpenSite = {
                    val page = if ("://" in it) it else "https://$it"
                    onNavigateTo("${Route.BROWSER}?${Route.PAGE_URL}=${Uri.encode(page)}&${Route.FOR_COOKIES}=$FOR_SITE")
                },
            ) {
                onNavigateBack()
            }
        }
        animatedComposable(Route.DIRECT_SITES) { DirectSitesPage(onNavigateBack = onNavigateBack) }
        animatedComposable(Route.TRAWL_EXTRAS) {
            TrawlExtrasPage(
                onNavigateBack = onNavigateBack,
                onNavigateToSecurity = { onNavigateTo(Route.SECURITY_SETTINGS) },
                onNavigateToHiddenContent = { onNavigateTo(Route.HIDDEN_CONTENT) },
            )
        }
        animatedComposable(Route.HIDDEN_CONTENT) {
            HiddenContentPage(onNavigateBack = onNavigateBack)
        }
        animatedComposable(Route.SECURITY_SETTINGS) {
            SecuritySettingsPage(onBackPressed = onNavigateBack)
        }
        animatedComposable(Route.TROUBLESHOOTING) {
            TroubleShootingPage(onNavigateTo = onNavigateTo, onBack = onNavigateBack)
        }
        animatedComposable(Route.ONBOARDING) {
            OnboardingScreen(onFinish = onNavigateBack)
        }
    }
}
