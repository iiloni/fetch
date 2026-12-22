package org.iloni.fetch.ui.browser

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import org.iloni.fetch.core.design.LocalFetchGlassWash
import org.iloni.fetch.core.design.rememberFetchSiteWash

/**
 * The Site tint setting: the wash glass over the page takes ([LocalFetchGlassWash]) from
 * [pageColor], the color at the top of the page in [tab], or none unless [enabled] and [hasPage]
 * (the new tab page is Fetch's own).
 *
 * The color is unknown for a moment on every navigation. The tab's last one stays until then, so
 * following links within a site does not blink its tint off and on.
 */
@Composable
internal fun rememberSiteTint(
    enabled: Boolean,
    tab: String?,
    hasPage: Boolean,
    pageColor: Color?,
): State<Color> {
    var last by remember(tab, hasPage) { mutableStateOf<Color?>(null) }
    LaunchedEffect(tab, hasPage, pageColor) { if (pageColor != null) last = pageColor }
    return rememberFetchSiteWash((pageColor ?: last).takeIf { enabled && hasPage })
}
