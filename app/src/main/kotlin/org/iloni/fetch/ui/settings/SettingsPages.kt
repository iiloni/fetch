package org.iloni.fetch.ui.settings

import androidx.annotation.StringRes
import androidx.compose.ui.graphics.vector.ImageVector
import org.iloni.fetch.R
import org.iloni.fetch.ui.icons.FetchIcons

/** The headings Settings' pages are listed under, in order. */
enum class SettingsSection(
    @param:StringRes val label: Int,
) {
    Browsing(R.string.settings_section_browsing),
    Privacy(R.string.settings_section_privacy),
    App(R.string.settings_section_app),
}

/**
 * Settings' pages, in the order they are listed: each shows the controls of one topic only, as
 * Catch's and Bounce's do. Settings opens on the first.
 */
enum class SettingsPage(
    @param:StringRes val label: Int,
    val section: SettingsSection,
) {
    Toolbar(R.string.settings_page_toolbar, SettingsSection.Browsing),

    /** The toolbar's buttons and layout, opened from [Toolbar]. */
    ToolbarEditor(R.string.settings_page_toolbar_editor, SettingsSection.Browsing),
    Links(R.string.settings_page_links, SettingsSection.Browsing),
    Appearance(R.string.settings_page_appearance, SettingsSection.Browsing),
    Search(R.string.settings_page_search, SettingsSection.Browsing),
    Translation(R.string.settings_page_translation, SettingsSection.Browsing),
    Ai(R.string.settings_page_ai, SettingsSection.Browsing),
    Tracking(R.string.settings_page_tracking, SettingsSection.Privacy),
    AdBlocker(R.string.settings_page_adblock, SettingsSection.Privacy),
    Sites(R.string.settings_page_sites, SettingsSection.Privacy),
    BrowsingData(R.string.settings_page_data, SettingsSection.Privacy),
    Updates(R.string.updates_title, SettingsSection.App),
    About(R.string.settings_page_about, SettingsSection.App),

    /** The tools for developers, opened from [About] in developer mode. */
    Developer(R.string.settings_page_developer, SettingsSection.App),
    ;

    /** The page this one is opened from, which Back goes to; null for those listed in Settings' navigation. */
    val parent: SettingsPage?
        get() =
            when (this) {
                ToolbarEditor -> Toolbar
                Developer -> About
                else -> null
            }

    val icon: ImageVector
        get() =
            when (this) {
                Search -> FetchIcons.Search
                Translation -> FetchIcons.Translate
                Ai -> FetchIcons.Summary
                Links -> FetchIcons.Peek
                Toolbar, ToolbarEditor -> FetchIcons.Toolbar
                Appearance -> FetchIcons.Appearance
                Tracking -> FetchIcons.Shield
                AdBlocker -> FetchIcons.Block
                Sites -> FetchIcons.Site
                BrowsingData -> FetchIcons.Delete
                Updates -> FetchIcons.Update
                About -> FetchIcons.Info
                Developer -> FetchIcons.Terminal
            }

    companion object {
        /** Where Settings opens. */
        val First: SettingsPage = entries.first()

        /** The pages under their headings. */
        val bySection: List<Pair<SettingsSection, List<SettingsPage>>> =
            SettingsSection.entries.map { section ->
                section to
                    entries.filter { it.section == section && it.parent == null }
            }
    }
}
