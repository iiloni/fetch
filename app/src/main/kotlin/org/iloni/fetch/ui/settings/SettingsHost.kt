package org.iloni.fetch.ui.settings

import android.util.Log
import android.widget.Toast
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.iloni.fetch.R
import org.iloni.fetch.appicon.AppIcons
import org.iloni.fetch.core.data.settings.SettingsRepository
import org.iloni.fetch.core.design.FetchTheme
import org.iloni.fetch.core.engine.extensions.ExtensionManager
import org.iloni.fetch.tier.LayoutTier
import org.iloni.fetch.ui.BackPreviewSurface
import org.iloni.fetch.ui.BackStep
import org.iloni.fetch.ui.BackStepHandler
import org.iloni.fetch.ui.KeyboardPrivacy
import org.iloni.fetch.ui.consumeTaps
import org.iloni.fetch.ui.library.BrowsingDataCleaner
import org.iloni.fetch.ui.library.ClearBrowsingDataScope
import org.iloni.fetch.ui.rememberBackPreview
import org.iloni.fetch.ui.rememberSettingsWriter
import org.iloni.fetch.ui.sites.SiteDataListState

/**
 * Settings over the browser, bound to the app's settings, ad blocker and browsing data, laid out
 * for the window's [tier]. It fades in while [open], with its dock where the browser's bar is, so
 * the bar turns into the dock in place, and Back (predictive: the screen follows the gesture) or
 * its Back button calls [onClose], as does a swipe that pulls the page away in the Compact tier
 * ([SettingsSwipe]). It keeps the open page across a
 * fold, a tier change or a recreation. The browser underneath keeps its tab, page and chrome, so
 * closing Settings returns to exactly what was there. It opens on [openPage], the first page
 * unless something asks for another, such as the update prompt for the Updates page.
 *
 * Each change is written to [settings] at once and shown when the repository has it; the
 * rest of the app follows the same repository, so a new theme, search engine or Tracking
 * Protection level applies without a restart. [onOpenLink] opens the About section's link
 * in a tab. The app icon is switched through [appIcons], where Android keeps the choice.
 * [foldsBetweenTiers], [updatesContent], [translationContent], [aiContent], [sitesContent] and [siteDataContent] go to [SettingsScreen].
 * [isPrivate] is whether the browser underneath shows private tabs, where the keyboard must not learn what
 * is typed here either.
 */
@Composable
fun SettingsHost(
    open: Boolean,
    onClose: () -> Unit,
    settings: SettingsRepository,
    extensions: ExtensionManager,
    cleaner: BrowsingDataCleaner,
    about: AboutInfo,
    appIcons: AppIcons,
    onOpenLink: (url: String) -> Unit,
    modifier: Modifier = Modifier,
    tier: LayoutTier = LayoutTier.Compact,
    foldsBetweenTiers: Boolean = false,
    updatesContent: (@Composable () -> Unit)? = null,
    translationContent: (@Composable () -> Unit)? = null,
    aiContent: (@Composable () -> Unit)? = null,
    sitesContent: (@Composable () -> Unit)? = null,
    siteDataContent: (@Composable (SiteDataListState) -> Unit)? = null,
    openPage: SettingsPage = SettingsPage.First,
    isPrivate: Boolean = false,
) {
    var page by rememberSaveable { mutableStateOf(openPage) }
    // Saved too, so a recreation while open is not taken for opening again.
    var shownOpen by rememberSaveable { mutableStateOf(open) }
    // Settled while composing, so the first frame of an opening already shows the first page.
    if (open != shownOpen) {
        if (open) page = openPage
        shownOpen = open
    }
    // Everything Settings reads and runs lives here, outside the part that leaves when it
    // closes: it is read before Settings first opens, and a clear started in it is still
    // known as running if Settings closes and opens again meanwhile.
    val current by settings.settings.collectAsStateWithLifecycle(initialValue = null)
    val adBlocker by extensions.adBlocker.collectAsStateWithLifecycle()
    val adBlockerRunning by extensions.isRunning.collectAsStateWithLifecycle()
    val appIcon by appIcons.current.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val writer = rememberSettingsWriter(settings)
    var clearsRunning by remember { mutableIntStateOf(0) }
    var updatesChecked by remember { mutableStateOf(false) }

    fun clear(clearScope: ClearBrowsingDataScope) {
        clearsRunning++
        scope.launch(start = CoroutineStart.UNDISPATCHED) {
            // The result is told even if Settings has closed meanwhile.
            withContext(NonCancellable) {
                val cleared =
                    try {
                        cleaner.clear(clearScope)
                        true
                    } catch (error: CancellationException) {
                        throw error
                    } catch (error: Exception) {
                        Log.w(LOG_TAG, "Clearing browsing data failed", error)
                        false
                    } finally {
                        clearsRunning--
                    }
                val message = if (cleared) R.string.settings_cleared else R.string.settings_clear_failed
                Toast.makeText(context, message, Toast.LENGTH_SHORT).show()
            }
        }
    }

    val actions =
        SettingsActions(
            onSearchEngine = { engine -> writer.write { setSearchEngine(engine) } },
            onCollapseStrategy = { strategy -> writer.write { setCollapseStrategy(strategy) } },
            onUrlPillSide = { side -> writer.write { setUrlPillSide(side) } },
            onExpandedBarStyle = { style -> writer.write { setExpandedBarStyle(style) } },
            onCompactBarStyle = { style -> writer.write { setCompactBarStyle(style) } },
            onBarButtons = { form, buttons -> writer.write { setBarButtons(form, buttons) } },
            onExpandOnlyOnTap = { enabled -> writer.write { setExpandOnlyOnTap(enabled) } },
            onThemeMode = { mode -> writer.write { setThemeMode(mode) } },
            onLiveBlur = { enabled -> writer.write { setPreferLiveBlur(enabled) } },
            onDarkPages = { enabled -> writer.write { setDarkPages(enabled) } },
            onPureBlack = { enabled -> writer.write { setPureBlack(enabled) } },
            onSiteTint = { enabled -> writer.write { setSiteTint(enabled) } },
            onAppIcon = { icon ->
                if (!appIcons.select(icon)) {
                    Toast.makeText(context, R.string.settings_app_icon_failed, Toast.LENGTH_SHORT).show()
                }
            },
            onTrackingProtection = { level -> writer.write { setTrackingProtectionLevel(level) } },
            onRetryAdBlocker = extensions::retryInstall,
            onCheckAdBlockerUpdates = {
                updatesChecked = true
                extensions.checkForUpdates(force = true)
            },
            onClearBrowsingData = ::clear,
            onOpenLink = onOpenLink,
            onGestures = { change -> writer.write { changeGestures(change) } },
            onLinkPreviews = { mode -> writer.write { setLinkPreviews(mode) } },
            onPreviewExpansion = { expansion -> writer.write { setPreviewExpansion(expansion) } },
            onFloatedPage = { choice -> writer.write { setFloatedPage(choice) } },
            onDeveloperMode = { enabled -> writer.write { setDeveloperMode(enabled) } },
            onDevConsole = { enabled -> writer.write { setDevConsoleEnabled(enabled) } },
            onPinnedTabsAsIcons = { enabled -> writer.write { setPinnedTabsAsIcons(enabled) } },
        )

    val motion = FetchTheme.motion
    val back = rememberBackPreview()
    // A page opened from another goes back to it, and only that page moves with the gesture.
    val pageBack = rememberBackPreview()
    val parent = page.parent
    val goBack = {
        if (parent != null) {
            page = parent
            pageBack.settle()
        } else {
            onClose()
        }
    }

    val swipe = rememberSettingsSwipe(open, page, tier, onDismiss = goBack)
    val swipedAway = swipe?.screen?.ownsExit == true
    LaunchedEffect(open) { if (open) swipe?.screen?.reopen() }

    AnimatedVisibility(
        visible = open || swipe?.screen?.isLeaving == true,
        // A fade alone: the dock stands where the bar does, so the bar seems to turn into it.
        enter = fadeIn(motion.quick()),
        exit = if (swipedAway) ExitTransition.None else fadeOut(motion.quick()),
        modifier = modifier,
    ) {
        BackPreviewSurface(back, open)
        if (swipe != null) {
            DisposableEffect(swipe) {
                onDispose {
                    swipe.screen.reset()
                    swipe.page.reset()
                }
            }
        }
        BackStepHandler(BackStep(if (parent != null) pageBack else back, goBack).takeIf { open })
        val cornerRadius = FetchTheme.shapes.radii.dialog
        val screen =
            Modifier.fillMaxSize().graphicsLayer {
                // The screen shrinks back from the edge the gesture started at, as Android's
                // own predictive back previews do.
                val progress = if (motion.reducedMotion) 0f else back.progress
                val scale = 1f - BACK_SCALE * progress
                scaleX = scale
                scaleY = scale
                translationX = back.direction * BACK_SHIFT_FRACTION * size.width * progress
                shape = RoundedCornerShape(cornerRadius * progress)
                clip = progress > 0f
            }
        val shown = current
        if (shown == null) {
            // Not read yet (only if opened at once): still a solid screen that keeps taps.
            Box(screen.background(FetchTheme.colors.background).consumeTaps())
        } else {
            KeyboardPrivacy(isPrivate) {
                SettingsScreen(
                    page = page,
                    onPageChange = { page = it },
                    settings = shown,
                    adBlocker = adBlocker,
                    about = about,
                    actions = actions,
                    onBack = goBack,
                    pageBack = { pageBack.progress },
                    swipe = swipe,
                    tier = tier,
                    foldsBetweenTiers = foldsBetweenTiers,
                    appIcon = appIcon,
                    appIconChoices = appIcons.choices,
                    clearing = clearsRunning > 0,
                    adBlockerCheck =
                        when {
                            adBlockerRunning -> AdBlockerCheck.Running
                            updatesChecked -> AdBlockerCheck.Done
                            else -> AdBlockerCheck.None
                        },
                    updatesContent = updatesContent,
                    translationContent = translationContent,
                    aiContent = aiContent,
                    sitesContent = sitesContent,
                    siteDataContent = siteDataContent,
                    modifier = screen,
                )
            }
        }
    }
}

/** How far the screen shrinks, and moves toward the far edge, at the end of a back gesture. */
private const val BACK_SCALE = 0.1f
private const val BACK_SHIFT_FRACTION = 0.04f

private const val LOG_TAG = "FetchSettings"
