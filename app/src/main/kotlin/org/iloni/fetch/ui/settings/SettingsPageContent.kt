package org.iloni.fetch.ui.settings

import androidx.annotation.StringRes
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import org.iloni.fetch.R
import org.iloni.fetch.appicon.AppIcon
import org.iloni.fetch.core.data.settings.BrowserSettings
import org.iloni.fetch.core.data.settings.CollapseStrategy
import org.iloni.fetch.core.data.settings.FloatedPageChoice
import org.iloni.fetch.core.data.settings.LinkPreviewMode
import org.iloni.fetch.core.data.settings.PreviewExpansion
import org.iloni.fetch.core.data.settings.SearchEngine
import org.iloni.fetch.core.data.settings.SearchEngines
import org.iloni.fetch.core.data.settings.SiteBarStyle
import org.iloni.fetch.core.data.settings.ThemeMode
import org.iloni.fetch.core.data.settings.TrackingProtectionLevel
import org.iloni.fetch.core.data.settings.UrlPillSide
import org.iloni.fetch.core.design.FetchTheme
import org.iloni.fetch.core.engine.extensions.AdBlockerStatus
import org.iloni.fetch.tier.LayoutTier
import org.iloni.fetch.ui.extensions.AdBlockerStatusCard
import org.iloni.fetch.ui.sites.SiteDataListState

/** What a page of Settings shows, beyond the settings themselves. */
internal class SettingsPageState(
    val settings: BrowserSettings,
    val adBlocker: AdBlockerStatus,
    val about: AboutInfo,
    val appIcon: AppIcon,
    val appIconChoices: List<AppIcon>,
    val clearing: Boolean,
    val adBlockerCheck: AdBlockerCheck,
)

/** The groups of one page of Settings, under its title. */
@Composable
internal fun SettingsPageBody(
    page: SettingsPage,
    state: SettingsPageState,
    actions: SettingsActions,
    onOpenPage: (SettingsPage) -> Unit,
    tier: LayoutTier,
    foldsBetweenTiers: Boolean,
    scroll: ScrollState,
    onClearRequest: () -> Unit,
    updatesContent: (@Composable () -> Unit)?,
    translationContent: (@Composable () -> Unit)?,
    sitesContent: (@Composable () -> Unit)?,
    siteDataContent: (@Composable (SiteDataListState) -> Unit)?,
    siteData: SiteDataListState,
) {
    when (page) {
        SettingsPage.Search -> {
            SearchPage(state.settings, actions)
        }

        SettingsPage.Translation -> {
            translationContent?.invoke()
        }

        SettingsPage.Links -> {
            LinksPage(state.settings, actions)
        }

        SettingsPage.Toolbar -> {
            ToolbarPage(
                state.settings,
                actions,
                hasPhoneBar = foldsBetweenTiers || tier == LayoutTier.Compact,
                hasUnfoldedBar = foldsBetweenTiers || tier == LayoutTier.Expanded,
                onOpenEditor = { onOpenPage(SettingsPage.ToolbarEditor) },
            )
        }

        SettingsPage.ToolbarEditor -> {
            BarEditorPage(state.settings, actions, tier, foldsBetweenTiers, scroll)
        }

        SettingsPage.Appearance -> {
            AppearancePage(state, actions)
        }

        SettingsPage.Tracking -> {
            TrackingPage(state.settings, actions)
        }

        SettingsPage.AdBlocker -> {
            AdBlockerPage(state.adBlocker, state.adBlockerCheck, actions)
        }

        SettingsPage.Sites -> {
            sitesContent?.invoke()
        }

        SettingsPage.BrowsingData -> {
            BrowsingDataPage(state.clearing, onClearRequest)
            siteDataContent?.invoke(siteData)
        }

        SettingsPage.Updates -> {
            updatesContent?.let {
                Box(
                    Modifier.fillMaxWidth().testTag(SETTINGS_UPDATES_TAG),
                ) { it() }
            }
        }

        SettingsPage.About -> {
            AboutPage(state, actions, onOpenDeveloper = { onOpenPage(SettingsPage.Developer) })
        }

        SettingsPage.Developer -> {
            DeveloperPage(state.settings, actions)
        }
    }
}

@Composable
private fun SearchPage(
    settings: BrowserSettings,
    actions: SettingsActions,
) {
    SettingsGroup(title = stringResource(R.string.settings_search_title)) {
        SettingsChoices {
            SearchEngines.all.forEachIndexed { index, engine ->
                if (index > 0) SettingsDivider()
                SettingsChoiceRow(
                    title = engine.name,
                    detail = engine.domain,
                    selected = settings.searchEngine == engine,
                    onSelect = { actions.onSearchEngine(engine) },
                    modifier = Modifier.testTag(searchEngineTag(engine)),
                )
            }
        }
    }
}

@Composable
private fun LinksPage(
    settings: BrowserSettings,
    actions: SettingsActions,
) {
    SettingsGroup(
        title = stringResource(R.string.settings_link_previews_title),
        footer = stringResource(R.string.settings_link_previews_footer),
    ) {
        SettingsChoices {
            LinkPreviewMode.entries.forEachIndexed { index, mode ->
                if (index > 0) SettingsDivider()
                SettingsChoiceRow(
                    title = stringResource(mode.titleRes),
                    detail = mode.detailRes?.let { stringResource(it) },
                    selected = settings.linkPreviews == mode,
                    onSelect = { actions.onLinkPreviews(mode) },
                    modifier = Modifier.testTag(linkPreviewsTag(mode)),
                )
            }
        }
    }
    // Whatever the choice above: a held link can always be previewed.
    SettingsGroup(
        title = stringResource(R.string.settings_preview_expansion_title),
        footer = stringResource(R.string.settings_preview_expansion_footer),
    ) {
        SettingsChoices {
            PreviewExpansion.entries.forEachIndexed { index, expansion ->
                if (index > 0) SettingsDivider()
                SettingsChoiceRow(
                    title = stringResource(expansion.titleRes),
                    detail = expansion.detailRes?.let { stringResource(it) },
                    selected = settings.previewExpansion == expansion,
                    onSelect = { actions.onPreviewExpansion(expansion) },
                    modifier = Modifier.testTag(previewExpansionTag(expansion)),
                )
            }
        }
    }
}

private val PreviewExpansion.titleRes: Int
    get() =
        when (this) {
            PreviewExpansion.NewTab -> R.string.settings_preview_expansion_new
            PreviewExpansion.CurrentTab -> R.string.settings_preview_expansion_current
        }

private val PreviewExpansion.detailRes: Int?
    get() =
        when (this) {
            PreviewExpansion.NewTab -> null
            PreviewExpansion.CurrentTab -> R.string.settings_preview_expansion_current_detail
        }

private val LinkPreviewMode.titleRes: Int
    get() =
        when (this) {
            LinkPreviewMode.Off -> R.string.settings_link_previews_off
            LinkPreviewMode.OtherSites -> R.string.settings_link_previews_other
            LinkPreviewMode.AllLinks -> R.string.settings_link_previews_all
        }

private val LinkPreviewMode.detailRes: Int?
    get() =
        when (this) {
            LinkPreviewMode.Off, LinkPreviewMode.OtherSites -> null
            LinkPreviewMode.AllLinks -> R.string.settings_link_previews_all_detail
        }

@Composable
private fun ToolbarPage(
    settings: BrowserSettings,
    actions: SettingsActions,
    /** This device has the phone's bar, and the unfolded one; a foldable that opens into the latter has both. */
    hasPhoneBar: Boolean,
    hasUnfoldedBar: Boolean,
    onOpenEditor: () -> Unit,
) {
    SettingsGroup {
        SettingsPageRow(
            title = stringResource(R.string.settings_page_toolbar_editor),
            detail = stringResource(R.string.settings_toolbar_editor_detail),
            onClick = onOpenEditor,
            modifier = Modifier.testTag(SETTINGS_TOOLBAR_EDITOR_TAG),
        )
    }
    GestureSettings(settings, actions.onGestures, hasPhoneBar, hasUnfoldedBar)
    if (hasPhoneBar) FloatedPageGroup(settings.floatedPage, actions.onFloatedPage, onlyFolded = hasUnfoldedBar)
    // PROTOTYPE (FET-242), to go with the choice.
    SettingsGroup(
        title = stringResource(R.string.settings_site_bar_title),
        footer = stringResource(R.string.settings_site_bar_footer),
    ) {
        SettingsChoices {
            SiteBarStyle.entries.forEachIndexed { index, style ->
                if (index > 0) SettingsDivider()
                SettingsChoiceRow(
                    title =
                        stringResource(
                            when (style) {
                                SiteBarStyle.AsToday -> R.string.settings_site_bar_today
                                SiteBarStyle.Lower -> R.string.settings_site_bar_lower
                                SiteBarStyle.Swap -> R.string.settings_site_bar_swap
                                SiteBarStyle.Under -> R.string.settings_site_bar_under
                            },
                        ),
                    selected = settings.siteBarStyle == style,
                    onSelect = { actions.onSiteBarStyle(style) },
                )
            }
        }
    }
    SettingsGroup(title = stringResource(R.string.settings_scroll_title)) {
        SettingsChoices {
            CollapseStrategy.entries.forEachIndexed { index, strategy ->
                if (index > 0) SettingsDivider()
                SettingsChoiceRow(
                    title = stringResource(strategy.titleRes),
                    selected = settings.collapseStrategy == strategy,
                    onSelect = { actions.onCollapseStrategy(strategy) },
                    modifier = Modifier.testTag(collapseTag(strategy)),
                )
            }
        }
    }
    // A hidden bar has nothing to tap, so with Hide it always comes back on scrolling up.
    val hiding = settings.collapseStrategy == CollapseStrategy.Hide
    SettingsGroup {
        SettingsSwitchRow(
            title = stringResource(R.string.settings_expand_on_tap),
            detail =
                stringResource(
                    if (hiding) R.string.settings_expand_on_tap_hidden else R.string.settings_expand_on_tap_detail,
                ),
            checked = settings.expandOnlyOnTap && !hiding,
            onCheckedChange = actions.onExpandOnlyOnTap,
            enabled = !hiding,
            modifier = Modifier.testTag(SETTINGS_EXPAND_ON_TAP_TAG),
        )
    }
    SettingsGroup(
        title = stringResource(R.string.settings_pill_side_title),
        footer = stringResource(R.string.settings_pill_side_footer),
    ) {
        SettingsSegmentedRow(
            title = stringResource(R.string.settings_pill_side),
            // Laid out as they sit on screen.
            options = listOf(UrlPillSide.Left, UrlPillSide.Right),
            selected = settings.urlPillSide,
            label = { side ->
                stringResource(
                    if (side ==
                        UrlPillSide.Left
                    ) {
                        R.string.settings_pill_side_left
                    } else {
                        R.string.settings_pill_side_right
                    },
                )
            },
            onSelect = actions.onUrlPillSide,
            optionTag = ::pillSideTag,
            // Sides of the screen, not of the reading direction, as the bar places the pill.
            physical = true,
        )
    }
    // Only that bar has the tabs in it.
    if (hasUnfoldedBar) {
        SettingsGroup {
            SettingsSwitchRow(
                title = stringResource(R.string.settings_pinned_icons),
                detail = stringResource(R.string.settings_pinned_icons_detail),
                checked = settings.pinnedTabsAsIcons,
                onCheckedChange = actions.onPinnedTabsAsIcons,
                modifier = Modifier.testTag(SETTINGS_PINNED_ICONS_TAG),
            )
        }
    }
}

/** What a page floats over on a phone's screen, which a foldable has [onlyFolded]. */
@Composable
private fun FloatedPageGroup(
    selected: FloatedPageChoice,
    onSelect: (FloatedPageChoice) -> Unit,
    onlyFolded: Boolean,
) {
    SettingsGroup(
        title = stringResource(R.string.settings_floated_page_title),
        footer = if (onlyFolded) stringResource(R.string.settings_floated_page_folded) else null,
    ) {
        SettingsChoices {
            FloatedPageChoice.entries.forEachIndexed { index, choice ->
                if (index > 0) SettingsDivider()
                SettingsChoiceRow(
                    title = stringResource(choice.titleRes),
                    detail = stringResource(choice.detailRes),
                    selected = selected == choice,
                    onSelect = { onSelect(choice) },
                    modifier = Modifier.testTag(floatedPageTag(choice)),
                )
            }
        }
    }
}

private val FloatedPageChoice.titleRes: Int
    get() =
        when (this) {
            FloatedPageChoice.ChooseTab -> R.string.settings_floated_page_choose
            FloatedPageChoice.LastTab -> R.string.settings_floated_page_last
        }

private val FloatedPageChoice.detailRes: Int
    get() =
        when (this) {
            FloatedPageChoice.ChooseTab -> R.string.settings_floated_page_choose_detail
            FloatedPageChoice.LastTab -> R.string.settings_floated_page_last_detail
        }

@Composable
private fun AppearancePage(
    state: SettingsPageState,
    actions: SettingsActions,
) {
    val settings = state.settings
    // Pure black and Dark web pages only count while the app is dark. The Light theme never is;
    // System may be later, so they can be set ahead of time. Settings is drawn in the app's theme.
    val light = settings.themeMode == ThemeMode.Light
    SettingsGroup {
        SettingsSegmentedRow(
            title = stringResource(R.string.settings_theme),
            options = ThemeMode.entries,
            selected = settings.themeMode,
            label = { mode ->
                stringResource(
                    when (mode) {
                        ThemeMode.System -> R.string.settings_theme_system
                        ThemeMode.Light -> R.string.settings_theme_light
                        ThemeMode.Dark -> R.string.settings_theme_dark
                    },
                )
            },
            onSelect = actions.onThemeMode,
            optionTag = ::themeTag,
        )
        SettingsDivider()
        SettingsSwitchRow(
            title = stringResource(R.string.settings_pure_black),
            detail =
                stringResource(
                    when {
                        light -> R.string.settings_pure_black_light
                        !FetchTheme.colors.isDark -> R.string.settings_pure_black_system_light
                        else -> R.string.settings_pure_black_detail
                    },
                ),
            checked = settings.pureBlack && !light,
            onCheckedChange = actions.onPureBlack,
            enabled = !light,
            modifier = Modifier.testTag(SETTINGS_PURE_BLACK_TAG),
        )
        SettingsDivider()
        SettingsSwitchRow(
            title = stringResource(R.string.settings_dark_pages),
            detail =
                stringResource(
                    when {
                        light -> R.string.settings_dark_pages_light
                        !FetchTheme.colors.isDark -> R.string.settings_dark_pages_system_light
                        else -> R.string.settings_dark_pages_detail
                    },
                ),
            checked = settings.darkPages && !light,
            onCheckedChange = actions.onDarkPages,
            enabled = !light,
            modifier = Modifier.testTag(SETTINGS_DARK_PAGES_TAG),
        )
        SettingsDivider()
        SettingsSwitchRow(
            title = stringResource(R.string.settings_live_blur),
            detail = stringResource(R.string.settings_live_blur_detail),
            checked = settings.preferLiveBlur,
            onCheckedChange = actions.onLiveBlur,
            modifier = Modifier.testTag(SETTINGS_LIVE_BLUR_TAG),
        )
        SettingsDivider()
        SettingsSwitchRow(
            title = stringResource(R.string.settings_site_tint),
            detail = stringResource(R.string.settings_site_tint_detail),
            checked = settings.siteTint,
            onCheckedChange = actions.onSiteTint,
            modifier = Modifier.testTag(SETTINGS_SITE_TINT_TAG),
        )
    }
    if (state.appIconChoices.size > 1) {
        SettingsGroup(title = stringResource(R.string.settings_app_icon)) {
            AppIconPicker(choices = state.appIconChoices, selected = state.appIcon, onSelect = actions.onAppIcon)
        }
    }
}

@Composable
private fun TrackingPage(
    settings: BrowserSettings,
    actions: SettingsActions,
) {
    SettingsGroup(footer = stringResource(R.string.settings_tracking_footer)) {
        SettingsChoices {
            TrackingProtectionLevel.entries.forEachIndexed { index, level ->
                if (index > 0) SettingsDivider()
                SettingsChoiceRow(
                    title = stringResource(level.titleRes),
                    detail = stringResource(level.detailRes),
                    selected = settings.trackingProtectionLevel == level,
                    onSelect = { actions.onTrackingProtection(level) },
                    modifier = Modifier.testTag(trackingTag(level)),
                )
            }
        }
    }
}

@Composable
private fun AdBlockerPage(
    adBlocker: AdBlockerStatus,
    check: AdBlockerCheck,
    actions: SettingsActions,
) {
    SettingsGroup(card = false) {
        AdBlockerStatusCard(status = adBlocker, onRetry = actions.onRetryAdBlocker)
        val installed = adBlocker as? AdBlockerStatus.Installed
        val newer = installed?.newerOnAmo
        // A working install stays Installed while it is rechecked, so the run itself is followed.
        val checking =
            check == AdBlockerCheck.Running ||
                adBlocker == AdBlockerStatus.Checking ||
                adBlocker == AdBlockerStatus.Downloading ||
                adBlocker == AdBlockerStatus.Installing
        val shape = FetchTheme.shapes.card
        Column(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .clip(shape)
                    .background(FetchTheme.colors.surface)
                    .border(1.dp, FetchTheme.colors.border, shape),
        ) {
            SettingsActionRow(
                title = stringResource(R.string.settings_adblock_check),
                detail =
                    when {
                        checking -> stringResource(R.string.settings_adblock_check_checking)
                        installed == null -> stringResource(R.string.settings_adblock_check_unavailable)
                        newer != null -> stringResource(R.string.settings_adblock_check_newer, newer)
                        check == AdBlockerCheck.Done -> stringResource(R.string.settings_adblock_check_done)
                        else -> stringResource(R.string.settings_adblock_check_current)
                    },
                onClick = actions.onCheckAdBlockerUpdates,
                enabled = installed != null && !checking,
                modifier = Modifier.testTag(SETTINGS_ADBLOCK_CHECK_TAG),
            )
        }
    }
}

@Composable
private fun BrowsingDataPage(
    clearing: Boolean,
    onClearRequest: () -> Unit,
) {
    SettingsGroup {
        SettingsActionRow(
            title = stringResource(if (clearing) R.string.settings_clearing else R.string.settings_clear_data),
            detail = stringResource(R.string.settings_clear_detail),
            onClick = onClearRequest,
            enabled = !clearing,
            destructive = true,
            modifier = Modifier.testTag(SETTINGS_CLEAR_DATA_TAG),
        )
    }
}

@Composable
private fun AboutPage(
    state: SettingsPageState,
    actions: SettingsActions,
    onOpenDeveloper: () -> Unit,
) {
    val about = state.about
    SettingsGroup {
        Column(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = FetchTheme.spacing.lg, vertical = FetchTheme.spacing.md)
                    .semantics(mergeDescendants = true) {}
                    .testTag(SETTINGS_LICENSE_TAG),
        ) {
            Text(
                text = stringResource(R.string.app_name),
                style = FetchTheme.typography.title,
                color = FetchTheme.colors.content,
            )
            Text(
                text = stringResource(R.string.settings_license_value),
                style = FetchTheme.typography.bodySmall,
                color = FetchTheme.colors.contentMuted,
            )
        }
        SettingsDivider()
        SettingsInfoRow(
            label = stringResource(R.string.settings_version),
            value = stringResource(R.string.settings_version_value, about.versionName, about.versionCode),
            modifier = Modifier.testTag(SETTINGS_VERSION_TAG),
        )
        SettingsDivider()
        SettingsInfoRow(
            label = stringResource(R.string.settings_channel),
            value = stringResource(about.channel.labelRes ?: R.string.settings_channel_stable),
            modifier = Modifier.testTag(SETTINGS_CHANNEL_TAG),
        )
        SettingsDivider()
        SettingsInfoRow(
            label = stringResource(R.string.settings_engine),
            value = stringResource(R.string.settings_engine_value, about.engine.name, about.engine.version),
            modifier = Modifier.testTag(SETTINGS_ENGINE_TAG),
        )
        SettingsDivider()
        SettingsInfoRow(
            label = stringResource(R.string.settings_source),
            value = SOURCE_URL.substringAfter("://"),
            onClick = { actions.onOpenLink(SOURCE_URL) },
            modifier = Modifier.testTag(SETTINGS_SOURCE_TAG),
        )
    }
    SettingsGroup(footer = stringResource(R.string.settings_developer_mode_footer)) {
        SettingsSwitchRow(
            title = stringResource(R.string.settings_developer_mode),
            checked = state.settings.developerMode,
            onCheckedChange = actions.onDeveloperMode,
            modifier = Modifier.testTag(SETTINGS_DEVELOPER_MODE_TAG),
        )
        if (state.settings.developerMode) {
            SettingsDivider()
            SettingsPageRow(
                title = stringResource(R.string.settings_page_developer),
                onClick = onOpenDeveloper,
                modifier = Modifier.testTag(SETTINGS_DEVELOPER_TAG),
            )
        }
    }
}

/** A switch for each of the tools for developers. With developer mode off none of them can be used, whatever is here. */
@Composable
private fun DeveloperPage(
    settings: BrowserSettings,
    actions: SettingsActions,
) {
    SettingsGroup {
        SettingsSwitchRow(
            title = stringResource(R.string.settings_dev_console),
            checked = settings.devConsoleEnabled,
            onCheckedChange = actions.onDevConsole,
            modifier = Modifier.testTag(SETTINGS_DEV_CONSOLE_TAG),
            detail = stringResource(R.string.settings_dev_console_detail),
        )
    }
}

/** The engine's site as people know it: `google.com`, not its search URL. */
private val SearchEngine.domain: String
    get() = searchTemplate.substringAfter("://").substringBefore('/').removePrefix("www.")

@get:StringRes
private val CollapseStrategy.titleRes: Int
    get() =
        when (this) {
            CollapseStrategy.Center -> R.string.settings_collapse_center
            CollapseStrategy.Side -> R.string.settings_collapse_side
            CollapseStrategy.Hide -> R.string.settings_collapse_hide
        }

@get:StringRes
private val TrackingProtectionLevel.titleRes: Int
    get() =
        when (this) {
            TrackingProtectionLevel.Standard -> R.string.settings_tracking_standard
            TrackingProtectionLevel.Strict -> R.string.settings_tracking_strict
        }

@get:StringRes
private val TrackingProtectionLevel.detailRes: Int
    get() =
        when (this) {
            TrackingProtectionLevel.Standard -> R.string.settings_tracking_standard_detail
            TrackingProtectionLevel.Strict -> R.string.settings_tracking_strict_detail
        }

/** Fetch's source, which the MIT License covers. */
internal const val SOURCE_URL = "https://github.com/iiloni/fetch"
