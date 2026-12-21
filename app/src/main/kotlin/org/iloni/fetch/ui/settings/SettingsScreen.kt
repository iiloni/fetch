package org.iloni.fetch.ui.settings

import androidx.annotation.StringRes
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import org.iloni.fetch.R
import org.iloni.fetch.ReleaseChannel
import org.iloni.fetch.core.data.settings.BrowserSettings
import org.iloni.fetch.core.data.settings.CollapseStrategy
import org.iloni.fetch.core.data.settings.SearchEngine
import org.iloni.fetch.core.data.settings.SearchEngines
import org.iloni.fetch.core.data.settings.ThemeMode
import org.iloni.fetch.core.data.settings.TrackingProtectionLevel
import org.iloni.fetch.core.data.settings.UrlPillSide
import org.iloni.fetch.core.design.FetchTheme
import org.iloni.fetch.core.engine.EngineInfo
import org.iloni.fetch.core.engine.extensions.AdBlockerStatus
import org.iloni.fetch.ui.consumeTaps
import org.iloni.fetch.ui.extensions.AdBlockerStatusCard
import org.iloni.fetch.ui.icons.FetchIcons
import org.iloni.fetch.ui.library.ClearBrowsingDataDialog
import org.iloni.fetch.ui.library.ClearBrowsingDataScope

/** How the ad blocker's update check that Settings can start is going. */
enum class AdBlockerCheck {
    /** Not asked for while Settings has been up. */
    None,

    /** A check, install or update check is running. */
    Running,

    /** The check Settings asked for has finished. */
    Done,
}

/** What the About section says about this build. */
@Immutable
data class AboutInfo(
    val versionName: String,
    val versionCode: Long,
    val channel: ReleaseChannel,
    val engine: EngineInfo,
)

/** What Settings' rows do. The screen keeps no settings of its own; it shows what it is given. */
class SettingsActions(
    val onSearchEngine: (SearchEngine) -> Unit,
    val onCollapseStrategy: (CollapseStrategy) -> Unit,
    val onUrlPillSide: (UrlPillSide) -> Unit,
    val onThemeMode: (ThemeMode) -> Unit,
    val onLiveBlur: (Boolean) -> Unit,
    val onTrackingProtection: (TrackingProtectionLevel) -> Unit,
    val onRetryAdBlocker: () -> Unit,
    val onCheckAdBlockerUpdates: () -> Unit,
    val onClearBrowsingData: (ClearBrowsingDataScope) -> Unit,
    val onOpenLink: (url: String) -> Unit,
)

/**
 * The v1 Settings screen (spec: Settings): the search engine, how the bar gets out of the
 * way, the address's side on wide screens, theme and live blur, Tracking Protection, the ad
 * blocker, clearing browsing data, and what this build is. The bar's anchor is not offered:
 * v1 keeps it at the bottom.
 *
 * It fills the window on Fetch's background, with its rows in one column no wider than a
 * comfortable reading width, so it reads the same on a phone, an unfolded Fold and a tablet.
 * [clearing] mutes the clear row while a clear runs, and [adBlockerCheck] says how the ad
 * blocker's update check is going. [updatesContent] is where the self-updater's controls go
 * (FET-20), under the build's version.
 */
@Composable
fun SettingsScreen(
    settings: BrowserSettings,
    adBlocker: AdBlockerStatus,
    about: AboutInfo,
    actions: SettingsActions,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    clearing: Boolean = false,
    adBlockerCheck: AdBlockerCheck = AdBlockerCheck.None,
    updatesContent: (@Composable () -> Unit)? = null,
) {
    val colors = FetchTheme.colors
    val spacing = FetchTheme.spacing
    val title = stringResource(R.string.settings_title)
    val scroll = rememberScrollState()
    val titleScrollPx = with(LocalDensity.current) { TITLE_SCROLL_DISTANCE.toPx() }
    // The top bar takes the title once the large one has scrolled away under it. Derived, so
    // scrolling recomposes only when these flip.
    val titleInBar by remember(titleScrollPx) { derivedStateOf { scroll.value >= titleScrollPx } }
    val scrolled by remember { derivedStateOf { scroll.value > 0 } }
    var clearDialogOpen by rememberSaveable { mutableStateOf(false) }

    Column(
        modifier =
            modifier
                .fillMaxSize()
                .background(colors.background)
                // Nothing reaches the browser underneath, even between rows.
                .consumeTaps()
                .semantics { paneTitle = title }
                .testTag(SETTINGS_TAG),
    ) {
        SettingsTopBar(title = title, showTitle = titleInBar, scrolled = scrolled, onBack = onBack)
        Box(
            modifier =
                Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .verticalScroll(scroll)
                    .testTag(SETTINGS_LIST_TAG),
            contentAlignment = Alignment.TopCenter,
        ) {
            Column(
                modifier =
                    Modifier
                        .windowInsetsPadding(
                            WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal + WindowInsetsSides.Bottom),
                        ).widthIn(max = CONTENT_MAX_WIDTH)
                        .fillMaxWidth()
                        .padding(start = spacing.gutter, end = spacing.gutter, bottom = spacing.xxl),
                verticalArrangement = Arrangement.spacedBy(spacing.xl),
            ) {
                Text(
                    text = title,
                    style = FetchTheme.typography.display,
                    color = colors.content,
                    modifier =
                        Modifier
                            .padding(start = spacing.lg, end = spacing.lg, top = spacing.xs, bottom = spacing.xs)
                            .semantics { heading() },
                )
                SearchSettings(settings, actions)
                BarSettings(settings, actions)
                AppearanceSettings(settings, actions)
                PrivacySettings(settings, adBlocker, adBlockerCheck, actions)
                SettingsGroup(title = stringResource(R.string.settings_data_title)) {
                    SettingsActionRow(
                        title = stringResource(if (clearing) R.string.settings_clearing else R.string.history_clear),
                        detail = stringResource(R.string.settings_clear_detail),
                        onClick = { clearDialogOpen = true },
                        enabled = !clearing,
                        destructive = true,
                        modifier = Modifier.testTag(SETTINGS_CLEAR_DATA_TAG),
                    )
                }
                AboutSettings(about, actions, updatesContent)
            }
        }
    }

    if (clearDialogOpen) {
        val haptics = FetchTheme.haptics
        ClearBrowsingDataDialog(
            onDismiss = { clearDialogOpen = false },
            onConfirm = { scope ->
                haptics.confirm()
                clearDialogOpen = false
                actions.onClearBrowsingData(scope)
            },
        )
    }
}

@Composable
private fun SettingsTopBar(
    title: String,
    showTitle: Boolean,
    scrolled: Boolean,
    onBack: () -> Unit,
) {
    val colors = FetchTheme.colors
    val spacing = FetchTheme.spacing
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    val dividerAlpha by animateFloatAsState(
        if (scrolled) 1f else 0f,
        FetchTheme.motion.quick(),
        label = "topBarDivider",
    )
    Column(
        modifier =
            Modifier
                .fillMaxWidth()
                .background(colors.background)
                .windowInsetsPadding(
                    WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal),
                ),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().height(spacing.pillHeight).padding(horizontal = spacing.xs),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                modifier =
                    Modifier
                        .size(spacing.touchTarget)
                        .clip(CircleShape)
                        .clickable(role = Role.Button, onClick = onBack)
                        .testTag(SETTINGS_BACK_TAG),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = FetchIcons.ArrowBack,
                    contentDescription = stringResource(R.string.settings_back),
                    tint = colors.content,
                    modifier = Modifier.graphicsLayer { if (rtl) scaleX = -1f },
                )
            }
            AnimatedVisibility(
                visible = showTitle,
                enter = fadeIn(FetchTheme.motion.quick()),
                exit = fadeOut(FetchTheme.motion.quick()),
                modifier = Modifier.padding(start = spacing.sm),
            ) {
                // The large title is the screen's heading; this one only echoes it.
                Text(text = title, style = FetchTheme.typography.title, color = colors.content)
            }
        }
        HorizontalDivider(thickness = 1.dp, color = colors.border, modifier = Modifier.alpha(dividerAlpha))
    }
}

@Composable
private fun SearchSettings(
    settings: BrowserSettings,
    actions: SettingsActions,
) {
    SettingsGroup(
        title = stringResource(R.string.settings_search_title),
        footer = stringResource(R.string.settings_search_footer),
    ) {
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
private fun BarSettings(
    settings: BrowserSettings,
    actions: SettingsActions,
) {
    SettingsGroup(title = stringResource(R.string.settings_scroll_title)) {
        SettingsChoices {
            CollapseStrategy.entries.forEachIndexed { index, strategy ->
                if (index > 0) SettingsDivider()
                SettingsChoiceRow(
                    title = stringResource(strategy.titleRes),
                    detail = stringResource(strategy.detailRes),
                    selected = settings.collapseStrategy == strategy,
                    onSelect = { actions.onCollapseStrategy(strategy) },
                    modifier = Modifier.testTag(collapseTag(strategy)),
                )
            }
        }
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
}

@Composable
private fun AppearanceSettings(
    settings: BrowserSettings,
    actions: SettingsActions,
) {
    SettingsGroup(title = stringResource(R.string.settings_appearance_title)) {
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
            title = stringResource(R.string.settings_live_blur),
            detail = stringResource(R.string.settings_live_blur_detail),
            checked = settings.preferLiveBlur,
            onCheckedChange = actions.onLiveBlur,
            modifier = Modifier.testTag(SETTINGS_LIVE_BLUR_TAG),
        )
    }
}

@Composable
private fun PrivacySettings(
    settings: BrowserSettings,
    adBlocker: AdBlockerStatus,
    check: AdBlockerCheck,
    actions: SettingsActions,
) {
    SettingsGroup(title = stringResource(R.string.settings_tracking_title)) {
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
    SettingsGroup(title = stringResource(R.string.settings_adblock_title), card = false) {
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
                        checking -> {
                            stringResource(R.string.settings_adblock_check_checking)
                        }

                        installed == null -> {
                            stringResource(R.string.settings_adblock_check_unavailable)
                        }

                        newer != null -> {
                            stringResource(R.string.settings_adblock_check_newer, newer)
                        }

                        check == AdBlockerCheck.Done -> {
                            stringResource(R.string.settings_adblock_check_done)
                        }

                        else -> {
                            stringResource(R.string.settings_adblock_check_current)
                        }
                    },
                onClick = actions.onCheckAdBlockerUpdates,
                enabled = installed != null && !checking,
                modifier = Modifier.testTag(SETTINGS_ADBLOCK_CHECK_TAG),
            )
        }
    }
}

@Composable
private fun AboutSettings(
    about: AboutInfo,
    actions: SettingsActions,
    updatesContent: (@Composable () -> Unit)?,
) {
    SettingsGroup(title = stringResource(R.string.settings_about_title)) {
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
        if (updatesContent != null) {
            SettingsDivider()
            Box(Modifier.fillMaxWidth().testTag(SETTINGS_UPDATES_TAG)) { updatesContent() }
        }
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
private val CollapseStrategy.detailRes: Int
    get() =
        when (this) {
            CollapseStrategy.Center -> R.string.settings_collapse_center_detail
            CollapseStrategy.Side -> R.string.settings_collapse_side_detail
            CollapseStrategy.Hide -> R.string.settings_collapse_hide_detail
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

const val SETTINGS_TAG = "settings"
const val SETTINGS_BACK_TAG = "settings_back"
internal const val SETTINGS_LIST_TAG = "settings_list"
internal const val SETTINGS_LIVE_BLUR_TAG = "settings_live_blur"
internal const val SETTINGS_ADBLOCK_CHECK_TAG = "settings_adblock_check"
internal const val SETTINGS_CLEAR_DATA_TAG = "settings_clear_data"
internal const val SETTINGS_VERSION_TAG = "settings_version"
internal const val SETTINGS_CHANNEL_TAG = "settings_channel"
internal const val SETTINGS_ENGINE_TAG = "settings_engine"
internal const val SETTINGS_LICENSE_TAG = "settings_license"
internal const val SETTINGS_SOURCE_TAG = "settings_source"
internal const val SETTINGS_UPDATES_TAG = "settings_updates"

internal fun searchEngineTag(engine: SearchEngine) = "settings_search_${engine.id}"

internal fun collapseTag(strategy: CollapseStrategy) = "settings_collapse_${strategy.name}"

internal fun pillSideTag(side: UrlPillSide) = "settings_pill_side_${side.name}"

internal fun themeTag(mode: ThemeMode) = "settings_theme_${mode.name}"

internal fun trackingTag(level: TrackingProtectionLevel) = "settings_tracking_${level.name}"

private val CONTENT_MAX_WIDTH = 640.dp

/** About the large title's height: past it, the title has gone under the top bar. */
private val TITLE_SCROLL_DISTANCE = 44.dp

@Preview
@Composable
private fun SettingsScreenPreview() {
    FetchTheme {
        SettingsScreen(
            settings = BrowserSettings(),
            adBlocker = AdBlockerStatus.Installed(version = "1.62.0", enabledInPrivate = true),
            about = AboutInfo("0.1.0-dev", 1, ReleaseChannel.Dev, EngineInfo("GeckoView", "146.0")),
            actions = SettingsActions({}, {}, {}, {}, {}, {}, {}, {}, {}, {}),
            onBack = {},
        )
    }
}
