package org.iloni.fetch.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import org.iloni.fetch.browser.FaviconStore
import org.iloni.fetch.core.data.sites.siteOrigin
import org.iloni.fetch.core.design.FetchTheme

/**
 * Where the chrome finds sites' icons: the browser's store, or null (previews, a screen on its
 * own), where every site shows its monogram.
 */
val LocalFavicons = staticCompositionLocalOf<FaviconStore?> { null }

/**
 * The icon of [url]'s site from [LocalFavicons], or null while it loads and when there is none:
 * the caller shows the host's monogram then. One already in memory is there from the first
 * frame. [isPrivate] looks among private browsing's icons only, and otherwise never there.
 */
@Composable
internal fun rememberFavicon(
    url: String,
    isPrivate: Boolean,
): ImageBitmap? = rememberFavicon(remember(url) { listOfNotNull(siteOrigin(url)) }, isPrivate)

/** The icon of the first of [origins] that has one, for a site known by several. */
@Composable
internal fun rememberFavicon(
    origins: List<String>,
    isPrivate: Boolean,
): ImageBitmap? {
    val favicons = LocalFavicons.current ?: return null
    if (origins.isEmpty()) return null
    // Another site starts over: the one before never shows for it, even for a frame.
    return key(favicons, origins, isPrivate) {
        val version by favicons.changes.collectAsState()
        val cached = remember { origins.firstNotNullOfOrNull { favicons.cached(it, isPrivate) }?.asImageBitmap() }
        val icon by produceState(cached, version) {
            value = origins.firstNotNullOfOrNull { favicons.load(it, isPrivate) }?.asImageBitmap()
        }
        icon
    }
}

/**
 * A site's [icon] framed on its plate, [size] across: the same light ground in either theme
 * (`FetchColors.iconPlate`), since sites draw their icons for one, so a dark mark stays visible
 * on dark glass. [ring] edges it. An [iconShape] softens the corners of icons that fill their square. Decorative: the title beside it names the site.
 */
@Composable
internal fun FaviconPlate(
    icon: ImageBitmap,
    size: Dp,
    modifier: Modifier = Modifier,
    shape: Shape = CircleShape,
    ring: Color = FetchTheme.colors.glassBorder,
    ringWidth: Dp = 1.dp,
    iconSize: Dp = size * ICON_SHARE,
    iconShape: Shape = RectangleShape,
) {
    Box(
        modifier =
            modifier
                .size(size)
                .background(FetchTheme.colors.iconPlate, shape)
                .border(ringWidth, ring, shape)
                .testTag(FAVICON_TAG),
        contentAlignment = Alignment.Center,
    ) {
        Image(
            bitmap = icon,
            contentDescription = null,
            contentScale = ContentScale.Fit,
            filterQuality = FilterQuality.High,
            modifier = Modifier.size(iconSize).clip(iconShape),
        )
    }
}

/** How much of its plate an icon spans: a square's corners stay inside the circle. */
private const val ICON_SHARE = 0.625f

const val FAVICON_TAG = "favicon"
