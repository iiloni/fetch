package org.iloni.fetch.core.data.settings

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.MutablePreferences
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.map
import java.io.IOException

/** PROTOTYPE (FET-242): how a bar that a site fixes to the bottom of the screen and Fetch's own share it. To go once one is chosen. */
enum class SiteBarStyle {
    AsToday,

    /** A: the site's bar right above the address bar, with what floats over that above both. */
    Lower,

    /** B: as [Lower], until the bar is small. The site's bar is then at the bottom, with the small one over it. */
    Swap,

    /** C: the site's bar always at the bottom, and Fetch's over it. */
    Under,
}

/** How the floating bar gets out of the way while a page scrolls (spec: Scroll collapse). */
enum class CollapseStrategy {
    /** Shrinks to a mini-pill centered at the bottom. */
    Center,

    /** Shrinks to a mini-pill at the bottom corner on the thumb's side. */
    Side,

    /** Slides off screen until the page scrolls back. */
    Hide,
}

/** Where the URL pill sits in the expanded tier's single row (spec: Responsive tiers). */
enum class UrlPillSide { Right, Left }

/**
 * Which edge the bar is anchored to. v1 ships [Bottom] only and Settings does not offer
 * it; the value exists so layouts take it as a parameter from the start.
 */
enum class BarPosition { Bottom, Top }

/** Light or dark appearance; [System] follows the device. */
enum class ThemeMode { System, Light, Dark }

/** GeckoView's Enhanced Tracking Protection level (spec: Engine and privacy). */
enum class TrackingProtectionLevel { Standard, Strict }

/** Which links open in a preview when tapped, rather than in the tab (spec: Links and peek previews). */
enum class LinkPreviewMode { Off, OtherSites, AllLinks }

/** Where a preview's page goes when it is expanded. Holding the button does the other one. */
enum class PreviewExpansion {
    NewTab,
    CurrentTab,
    ;

    val other: PreviewExpansion get() = if (this == NewTab) CurrentTab else NewTab
}

/** What translates a page (spec: Page translation). */
enum class TranslationService {
    /** The engine's own translator, which sends the page nowhere. */
    Device,

    /** Google's site, which is sent the page's address and shows a translated copy of it. */
    Google,
}

/** What a page that was alone on a phone's screen floats over (spec: Floating tabs). */
enum class FloatedPageChoice {
    /** The tab the user picks among the others. */
    ChooseTab,

    /** The tab shown last before it. */
    LastTab,
}

/** A side of the screen that a floating tab's window stands at (spec: Floating tabs). */
enum class FloatingSide { Left, Right }

data class BrowserSettings(
    val collapseStrategy: CollapseStrategy = CollapseStrategy.Center,
    val urlPillSide: UrlPillSide = UrlPillSide.Right,
    /** A [SearchEngines] id; [searchEngine] resolves it, falling back to the default. */
    val searchEngineId: String = SearchEngines.Default.id,
    val themeMode: ThemeMode = ThemeMode.System,
    val trackingProtectionLevel: TrackingProtectionLevel = TrackingProtectionLevel.Standard,
    /**
     * Whether glass blurs the page behind it where the engine's surface allows. Off, glass
     * is always the translucent tint, which costs less GPU time (ADR 0002).
     */
    val preferLiveBlur: Boolean = true,
    /**
     * Whether a collapsed bar comes back only when tapped, never on an upward scroll. Apart
     * from [CollapseStrategy], so each strategy keeps its stored value; [CollapseStrategy.Hide]
     * leaves nothing on screen to tap, so it always comes back on an upward scroll.
     */
    val expandOnlyOnTap: Boolean = false,
    /** Whether a pinned tab is only its site's icon in the Expanded tier's tab strip. */
    val pinnedTabsAsIcons: Boolean = true,
    /** Whether light pages are given dark colors, but for sites that differ (`SiteOverride`). */
    val darkPages: Boolean = false,
    /** Whether the dark theme is drawn on true black rather than warm graphite. */
    val pureBlack: Boolean = false,
    /** Whether glass over a page takes a hint of the site's color; never in private tabs. */
    val siteTint: Boolean = false,
    val linkPreviews: LinkPreviewMode = LinkPreviewMode.Off,
    val previewExpansion: PreviewExpansion = PreviewExpansion.NewTab,
    val translationService: TranslationService = TranslationService.Device,
    /** Counts only on a phone's screen: a large one always shows the tab before. */
    val floatedPage: FloatedPageChoice = FloatedPageChoice.ChooseTab,
    /** Where a floating tab's window last stood at a side, null until one has. Remembered, not a choice in Settings. */
    val floatingSide: FloatingSide? = null,
    /** Whether Fetch's tools for developers can be used. Each has a switch of its own, which this leaves as it is. */
    val developerMode: Boolean = false,
    /** The dev console's own switch, which counts only in [developerMode]: ask [isDevConsoleOn]. */
    val devConsoleEnabled: Boolean = false,
    val expandedBarStyle: ExpandedBarStyle = ExpandedBarStyle.OneRow,
    val compactBarStyle: CompactBarStyle = CompactBarStyle.OneRow,
    /** The bars whose buttons the user chose; [barButtons] has the defaults for the others. */
    val customBarButtons: Map<BarForm, BarButtons> = emptyMap(),
    val gestures: BarGestures = BarGestures(),
    val translationOffers: TranslationOfferSettings = TranslationOfferSettings(),
    val siteBarStyle: SiteBarStyle = SiteBarStyle.AsToday,
) {
    fun barButtons(form: BarForm): BarButtons = customBarButtons[form] ?: form.defaultButtons

    val barPosition: BarPosition get() = BarPosition.Bottom

    val searchEngine: SearchEngine get() = SearchEngines.byId(searchEngineId)

    val isDevConsoleOn: Boolean get() = developerMode && devConsoleEnabled
}

/** When Fetch offers to translate a page by itself, and what the user said it never should. */
data class TranslationOfferSettings(
    val enabled: Boolean = true,
    /** BCP 47 tags, as the engine names a page's language. */
    val neverLanguages: Set<String> = emptySet(),
    /** Origins, such as `https://example.com`. */
    val neverSites: Set<String> = emptySet(),
)

interface SettingsRepository {
    val settings: Flow<BrowserSettings>

    suspend fun setCollapseStrategy(strategy: CollapseStrategy)

    suspend fun setSiteBarStyle(style: SiteBarStyle)

    suspend fun setUrlPillSide(side: UrlPillSide)

    /** Stores [engine]'s id; only [SearchEngines.all] are accepted. */
    suspend fun setSearchEngine(engine: SearchEngine)

    suspend fun setThemeMode(mode: ThemeMode)

    suspend fun setTrackingProtectionLevel(level: TrackingProtectionLevel)

    suspend fun setPreferLiveBlur(enabled: Boolean)

    suspend fun setExpandOnlyOnTap(enabled: Boolean)

    suspend fun setPinnedTabsAsIcons(enabled: Boolean)

    suspend fun setDarkPages(enabled: Boolean)

    suspend fun setPureBlack(enabled: Boolean)

    suspend fun setSiteTint(enabled: Boolean)

    suspend fun setLinkPreviews(mode: LinkPreviewMode)

    suspend fun setPreviewExpansion(expansion: PreviewExpansion)

    suspend fun setTranslationService(service: TranslationService)

    suspend fun setFloatedPage(choice: FloatedPageChoice)

    suspend fun setFloatingSide(side: FloatingSide)

    suspend fun setDeveloperMode(enabled: Boolean)

    suspend fun setDevConsoleEnabled(enabled: Boolean)

    suspend fun setExpandedBarStyle(style: ExpandedBarStyle)

    suspend fun setCompactBarStyle(style: CompactBarStyle)

    /** Puts [buttons] on the bar's [form]. Its default ones make it follow the defaults again. */
    suspend fun setBarButtons(
        form: BarForm,
        buttons: BarButtons,
    )

    /** Stores what [change] makes of the gestures as they are by then, so quick changes never undo each other. */
    suspend fun changeGestures(change: (BarGestures) -> BarGestures)

    /** Stores what [change] makes of them as they are by then. */
    suspend fun changeTranslationOffers(change: (TranslationOfferSettings) -> TranslationOfferSettings)
}

/**
 * Settings stored with Preferences DataStore. Unknown stored values, and a file that cannot
 * be read, fall back to defaults rather than failing the screens that read them.
 */
internal class DataStoreSettingsRepository(
    private val store: DataStore<Preferences>,
) : SettingsRepository {
    override val settings: Flow<BrowserSettings> =
        store.data
            .catch { error -> if (error is IOException) emit(emptyPreferences()) else throw error }
            .map { prefs ->
                val defaults = BrowserSettings()
                BrowserSettings(
                    collapseStrategy = prefs[COLLAPSE].toEnum(defaults.collapseStrategy),
                    urlPillSide = prefs[PILL_SIDE].toEnum(defaults.urlPillSide),
                    searchEngineId = SearchEngines.byId(prefs[SEARCH_ENGINE]).id,
                    themeMode = prefs[THEME_MODE].toEnum(defaults.themeMode),
                    trackingProtectionLevel = prefs[TRACKING_PROTECTION].toEnum(defaults.trackingProtectionLevel),
                    preferLiveBlur = prefs[LIVE_BLUR] ?: defaults.preferLiveBlur,
                    expandOnlyOnTap = prefs[EXPAND_ONLY_ON_TAP] ?: defaults.expandOnlyOnTap,
                    pinnedTabsAsIcons = prefs[PINNED_TABS_AS_ICONS] ?: defaults.pinnedTabsAsIcons,
                    darkPages = prefs[DARK_PAGES] ?: defaults.darkPages,
                    pureBlack = prefs[PURE_BLACK] ?: defaults.pureBlack,
                    siteTint = prefs[SITE_TINT] ?: defaults.siteTint,
                    linkPreviews = prefs[LINK_PREVIEWS].toEnum(defaults.linkPreviews),
                    previewExpansion = prefs[PREVIEW_EXPANSION].toEnum(defaults.previewExpansion),
                    translationService = prefs[TRANSLATION_SERVICE].toEnum(defaults.translationService),
                    floatedPage = prefs[FLOATED_PAGE].toEnum(defaults.floatedPage),
                    floatingSide = FloatingSide.entries.firstOrNull { it.name == prefs[FLOATING_SIDE] },
                    developerMode = prefs[DEVELOPER_MODE] ?: defaults.developerMode,
                    devConsoleEnabled = prefs[DEV_CONSOLE] ?: defaults.devConsoleEnabled,
                    expandedBarStyle = prefs[EXPANDED_BAR_STYLE].toEnum(defaults.expandedBarStyle),
                    compactBarStyle = prefs[COMPACT_BAR_STYLE].toEnum(defaults.compactBarStyle),
                    customBarButtons =
                        BarForm.entries
                            .mapNotNull { form -> prefs[form.key]?.let { form to BarButtons.decode(it, form) } }
                            .toMap(),
                    gestures = prefs.gestures(),
                    translationOffers = prefs.translationOffers(),
                    siteBarStyle = prefs[SITE_BAR_STYLE].toEnum(defaults.siteBarStyle),
                )
            }

    override suspend fun setSiteBarStyle(style: SiteBarStyle) {
        store.edit { it[SITE_BAR_STYLE] = style.name }
    }

    override suspend fun setCollapseStrategy(strategy: CollapseStrategy) {
        store.edit { it[COLLAPSE] = strategy.name }
    }

    override suspend fun setUrlPillSide(side: UrlPillSide) {
        store.edit { it[PILL_SIDE] = side.name }
    }

    override suspend fun setSearchEngine(engine: SearchEngine) {
        require(engine in SearchEngines.all) { "Unknown search engine: ${engine.id}" }
        store.edit { it[SEARCH_ENGINE] = engine.id }
    }

    override suspend fun setThemeMode(mode: ThemeMode) {
        store.edit { it[THEME_MODE] = mode.name }
    }

    override suspend fun setTrackingProtectionLevel(level: TrackingProtectionLevel) {
        store.edit { it[TRACKING_PROTECTION] = level.name }
    }

    override suspend fun setPreferLiveBlur(enabled: Boolean) {
        store.edit { it[LIVE_BLUR] = enabled }
    }

    override suspend fun setExpandOnlyOnTap(enabled: Boolean) {
        store.edit { it[EXPAND_ONLY_ON_TAP] = enabled }
    }

    override suspend fun setPinnedTabsAsIcons(enabled: Boolean) {
        store.edit { it[PINNED_TABS_AS_ICONS] = enabled }
    }

    override suspend fun setDarkPages(enabled: Boolean) {
        store.edit { it[DARK_PAGES] = enabled }
    }

    override suspend fun setPureBlack(enabled: Boolean) {
        store.edit { it[PURE_BLACK] = enabled }
    }

    override suspend fun setSiteTint(enabled: Boolean) {
        store.edit { it[SITE_TINT] = enabled }
    }

    override suspend fun setLinkPreviews(mode: LinkPreviewMode) {
        store.edit { it[LINK_PREVIEWS] = mode.name }
    }

    override suspend fun setPreviewExpansion(expansion: PreviewExpansion) {
        store.edit { it[PREVIEW_EXPANSION] = expansion.name }
    }

    override suspend fun setTranslationService(service: TranslationService) {
        store.edit { it[TRANSLATION_SERVICE] = service.name }
    }

    override suspend fun setFloatedPage(choice: FloatedPageChoice) {
        store.edit { it[FLOATED_PAGE] = choice.name }
    }

    override suspend fun setFloatingSide(side: FloatingSide) {
        store.edit { it[FLOATING_SIDE] = side.name }
    }

    override suspend fun setDeveloperMode(enabled: Boolean) {
        store.edit { it[DEVELOPER_MODE] = enabled }
    }

    override suspend fun setDevConsoleEnabled(enabled: Boolean) {
        store.edit { it[DEV_CONSOLE] = enabled }
    }

    override suspend fun setExpandedBarStyle(style: ExpandedBarStyle) {
        store.edit { it[EXPANDED_BAR_STYLE] = style.name }
    }

    override suspend fun setCompactBarStyle(style: CompactBarStyle) {
        store.edit { it[COMPACT_BAR_STYLE] = style.name }
    }

    override suspend fun setBarButtons(
        form: BarForm,
        buttons: BarButtons,
    ) {
        store.edit { prefs ->
            if (buttons == form.defaultButtons) prefs.remove(form.key) else prefs[form.key] = buttons.encode()
        }
    }

    override suspend fun changeGestures(change: (BarGestures) -> BarGestures) {
        store.edit { prefs ->
            val before = prefs.gestures()
            val after = change(before)

            // Only what changed: a choice another version stored stays until the user makes another.
            fun MutablePreferences.store(
                key: Preferences.Key<String>,
                choice: (BarGestures) -> GestureChoice?,
            ) {
                val chosen = choice(after)
                when {
                    chosen == choice(before) -> Unit
                    chosen == null -> remove(key)
                    else -> this[key] = chosen.id
                }
            }
            prefs.store(SIDE_SWIPE) { it.sideSwipe }
            prefs.store(SWIPE_UP) { it.swipeUp }
            prefs.store(SWIPE_UP_HOLD) { it.swipeUpHold }
            prefs.store(UNFOLDED_SWIPE_UP) { it.unfoldedSwipeUp }
            prefs.store(UNFOLDED_SWIPE_UP_HOLD) { it.unfoldedSwipeUpHold }
            // Where none is stored it goes by the holds, which must not change it along with them.
            if (prefs.swipeUp() != after.swipeUp) prefs[SWIPE_UP] = after.swipeUp.id
            prefs.store(SWIPE_DOWN) { it.swipeDown }
            prefs.store(HOLD_TAB_COUNT) { it.holdTabCount }
            prefs.store(HOLD_ADDRESS) { it.holdAddress }
            prefs.store(DOUBLE_TAP_ADDRESS) { it.doubleTapAddress }
            prefs.store(HOLD_MENU) { it.holdMenu }
            prefs.store(HOLD_MINI_PILL) { it.holdMiniPill }
            prefs.store(PULL_DOWN) { it.pullDown }
            for (button in BarAction.entries) prefs.store(button.holdKey) { it.customButtonHolds[button] }
        }
    }

    override suspend fun changeTranslationOffers(change: (TranslationOfferSettings) -> TranslationOfferSettings) {
        store.edit { prefs ->
            val after = change(prefs.translationOffers())
            prefs[TRANSLATION_OFFERS] = after.enabled
            prefs[TRANSLATION_NEVER_LANGUAGES] = after.neverLanguages
            prefs[TRANSLATION_NEVER_SITES] = after.neverSites
        }
    }

    private companion object {
        val COLLAPSE = stringPreferencesKey("collapse_strategy")
        val PILL_SIDE = stringPreferencesKey("url_pill_side")
        val SEARCH_ENGINE = stringPreferencesKey("search_engine_id")
        val THEME_MODE = stringPreferencesKey("theme_mode")
        val TRACKING_PROTECTION = stringPreferencesKey("tracking_protection_level")
        val LIVE_BLUR = booleanPreferencesKey("prefer_live_blur")
        val EXPAND_ONLY_ON_TAP = booleanPreferencesKey("expand_only_on_tap")
        val PINNED_TABS_AS_ICONS = booleanPreferencesKey("pinned_tabs_as_icons")
        val DARK_PAGES = booleanPreferencesKey("dark_pages")
        val PURE_BLACK = booleanPreferencesKey("pure_black")
        val SITE_BAR_STYLE = stringPreferencesKey("site_bar_style")
        val SITE_TINT = booleanPreferencesKey("site_tint")
        val LINK_PREVIEWS = stringPreferencesKey("link_previews")
        val PREVIEW_EXPANSION = stringPreferencesKey("preview_expansion")
        val TRANSLATION_SERVICE = stringPreferencesKey("translation_service")
        val FLOATED_PAGE = stringPreferencesKey("floated_page")
        val FLOATING_SIDE = stringPreferencesKey("floating_side")
        val DEVELOPER_MODE = booleanPreferencesKey("developer_mode")
        val DEV_CONSOLE = booleanPreferencesKey("dev_console")
        val EXPANDED_BAR_STYLE = stringPreferencesKey("expanded_bar_style")
        val COMPACT_BAR_STYLE = stringPreferencesKey("compact_bar_style")
        val SIDE_SWIPE = stringPreferencesKey("gesture_side_swipe")
        val SWIPE_UP = stringPreferencesKey("gesture_swipe_up")
        val SWIPE_UP_HOLD = stringPreferencesKey("gesture_swipe_up_hold")
        val UNFOLDED_SWIPE_UP = stringPreferencesKey("gesture_unfolded_swipe_up")
        val UNFOLDED_SWIPE_UP_HOLD = stringPreferencesKey("gesture_unfolded_swipe_up_hold")
        val SWIPE_DOWN = stringPreferencesKey("gesture_swipe_down")
        val HOLD_TAB_COUNT = stringPreferencesKey("gesture_hold_tab_count")
        val HOLD_ADDRESS = stringPreferencesKey("gesture_hold_address")
        val DOUBLE_TAP_ADDRESS = stringPreferencesKey("gesture_double_tap_address")
        val HOLD_MENU = stringPreferencesKey("gesture_hold_menu")
        val HOLD_MINI_PILL = stringPreferencesKey("gesture_hold_mini_pill")
        val PULL_DOWN = stringPreferencesKey("gesture_pull_down")
        val TRANSLATION_OFFERS = booleanPreferencesKey("translation_offers")
        val TRANSLATION_NEVER_LANGUAGES = stringSetPreferencesKey("translation_never_languages")
        val TRANSLATION_NEVER_SITES = stringSetPreferencesKey("translation_never_sites")

        /** The switch that [PULL_DOWN] was before it had choices. Read until the user makes one, never written. */
        val PULL_TO_REFRESH = booleanPreferencesKey("pull_to_refresh")

        /** Where a bar's buttons are stored: only once the user has changed them. */
        val BarForm.key: Preferences.Key<String>
            get() =
                when (this) {
                    BarForm.Pill -> stringPreferencesKey("bar_buttons_pill")
                    BarForm.PhoneCard -> stringPreferencesKey("bar_buttons_phone_card")
                    BarForm.OneRow -> stringPreferencesKey("bar_buttons_one_row")
                    BarForm.TwoRows -> stringPreferencesKey("bar_buttons_two_rows")
                }

        /** Where what holding a button does is stored: only once the user has chosen it. */
        val BarAction.holdKey: Preferences.Key<String> get() = stringPreferencesKey("gesture_hold_button_$id")

        inline fun <reified T : Enum<T>> String?.toEnum(default: T): T =
            enumValues<T>().firstOrNull { it.name == this } ?: default

        inline fun <reified T> String?.toChoice(): T? where T : Enum<T>, T : GestureChoice =
            enumValues<T>().firstOrNull { it.id == this }

        inline fun <reified T> String?.toChoice(default: T): T where T : Enum<T>, T : GestureChoice =
            toChoice<T>() ?: default

        /**
         * [SwipeUp.DragToTabs] leaves a hold nothing to do, and was not always the default. So where a hold was chosen
         * beside the default of then, which was never stored, the swipe up stays that: [SwipeUp.TabSwitcher].
         */
        fun Preferences.swipeUp(): SwipeUp {
            fun holds(key: Preferences.Key<String>) = (this[key].toChoice<SwipeUp>() ?: SwipeUp.Off) != SwipeUp.Off
            val holdsUnfolded =
                holds(UNFOLDED_SWIPE_UP_HOLD) && this[UNFOLDED_SWIPE_UP].toChoice<SwipeUp>() == null
            return this[SWIPE_UP].toChoice(
                if (holds(SWIPE_UP_HOLD) || holdsUnfolded) SwipeUp.TabSwitcher else BarGestures().swipeUp,
            )
        }

        fun Preferences.translationOffers(): TranslationOfferSettings {
            val defaults = TranslationOfferSettings()
            return TranslationOfferSettings(
                enabled = this[TRANSLATION_OFFERS] ?: defaults.enabled,
                neverLanguages = this[TRANSLATION_NEVER_LANGUAGES] ?: defaults.neverLanguages,
                neverSites = this[TRANSLATION_NEVER_SITES] ?: defaults.neverSites,
            )
        }

        fun Preferences.gestures(): BarGestures {
            val defaults = BarGestures()
            return BarGestures(
                sideSwipe = this[SIDE_SWIPE].toChoice(defaults.sideSwipe),
                swipeUp = swipeUp(),
                swipeUpHold = this[SWIPE_UP_HOLD].toChoice(defaults.swipeUpHold),
                unfoldedSwipeUp = this[UNFOLDED_SWIPE_UP].toChoice<SwipeUp>(),
                unfoldedSwipeUpHold = this[UNFOLDED_SWIPE_UP_HOLD].toChoice<SwipeUp>(),
                swipeDown = this[SWIPE_DOWN].toChoice(defaults.swipeDown),
                holdTabCount = this[HOLD_TAB_COUNT].toChoice(defaults.holdTabCount),
                holdAddress = this[HOLD_ADDRESS].toChoice(defaults.holdAddress),
                doubleTapAddress = this[DOUBLE_TAP_ADDRESS].toChoice(defaults.doubleTapAddress),
                holdMenu = this[HOLD_MENU].toChoice(defaults.holdMenu),
                holdMiniPill = this[HOLD_MINI_PILL].toChoice(defaults.holdMiniPill),
                pullDown =
                    this[PULL_DOWN].toChoice(
                        // A choice that is no more, such as the tab switcher, was one all the same.
                        if (PULL_DOWN !in this && this[PULL_TO_REFRESH] == false) PullDown.Off else defaults.pullDown,
                    ),
                customButtonHolds =
                    BarAction.entries
                        .mapNotNull { button ->
                            // One the button does not offer is as unknown as one nothing offers.
                            button.holds.firstOrNull { it.id == this[button.holdKey] }?.let { button to it }
                        }.toMap(),
            )
        }
    }
}
