package org.iloni.fetch.ui.browser

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.IntSize
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import org.iloni.fetch.R
import org.iloni.fetch.core.design.FetchTheme
import org.iloni.fetch.core.engine.EngineSessionState
import org.iloni.fetch.ui.tabs.TabPictures
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * What lies over a tab's page until the engine has drawn it: the tab's last picture, blurred, or Fetch's
 * own background when there is none, with a loader over either. Without it a page opening in a new session (a restored
 * tab, a link from another app, a new tab's first page) shows the engine's blank colors first,
 * and one coming back to the screen an empty surface.
 */
@Immutable
internal data class PageCoverState(
    val tabId: String?,
    val visible: Boolean,
    val picture: ImageBitmap?,
    /** The same [picture], blurred. */
    val blurred: ImageBitmap?,
    /** Whether the page may still come. Without that there is nothing to wait for, and no loader. */
    val isLoading: Boolean,
    /** Whether the page is loaded, and only its surface is behind: mostly a matter of a moment. */
    val isBrief: Boolean,
    /** Whether the cover, if there is one, looks as it will stay. */
    val isSettled: Boolean,
)

/**
 * The cover for the page of [tabId], shown until [page] has painted and is in the surface that
 * shows it ([surfacePainted]), or while it is still [opening] (on its way, but without an
 * address yet). A page that finishes loading without ever painting is uncovered soon after; if it never
 * came, only the picture goes, as what the session shows then is not that page. Without [pictures] the cover is
 * Fetch's background alone.
 */
@Composable
internal fun rememberPageCover(
    tabId: String?,
    page: EngineSessionState,
    opening: Boolean,
    surfacePainted: Boolean,
    pictures: TabPictures?,
): PageCoverState {
    val unpainted = opening || (!page.isBlank && !(page.hasPainted && surfacePainted))
    val underWay = opening || page.isLoading
    var gaveUp by remember(tabId) { mutableStateOf(false) }
    LaunchedEffect(tabId, unpainted, underWay, page.hasPainted) {
        gaveUp = false
        if (!unpainted) return@LaunchedEffect
        if (page.hasPainted && !opening) {
            // Only its surface is behind, so the cover stays, however long the page still loads.
            delay(SURFACE_GRACE_MS)
        } else {
            if (underWay) return@LaunchedEffect
            delay(UNPAINTED_GRACE_MS)
        }
        gaveUp = true
    }
    val visible = unpainted && (!gaveUp || page.isAwaited)
    var picture by remember(tabId) { mutableStateOf<ImageBitmap?>(null) }
    var blurred by remember(tabId) { mutableStateOf<ImageBitmap?>(null) }
    var looked by remember(tabId) { mutableStateOf(false) }
    LaunchedEffect(tabId, visible) {
        if (!visible) return@LaunchedEffect
        val loaded = tabId?.let { pictures?.load(it) }
        // Both at once: it is not to be seen sharp first.
        blurred = loaded?.let { withContext(Dispatchers.Default) { it.blurred() } }
        picture = loaded
        looked = true
    }
    return PageCoverState(
        tabId = tabId,
        visible = visible,
        picture = picture.takeUnless { gaveUp },
        blurred = blurred.takeUnless { gaveUp },
        isLoading = visible && !gaveUp,
        isBrief = page.hasPainted && !opening,
        isSettled = looked || !visible,
    )
}

/**
 * [cover] over a page. The [whole] page area is given for a pane that has only the upper part of it: a picture taken
 * there shows the page's top in the pane as well. The cover's look goes into [looks] for as long as it is there, and
 * only one that [speaks] tells TalkBack by itself that its page is loading.
 */
@Composable
internal fun PageCover(
    cover: PageCoverState,
    isPrivate: Boolean,
    modifier: Modifier = Modifier,
    whole: Size = Size.Zero,
    looks: PageCoverLooks? = null,
    speaks: Boolean = true,
) {
    val colors = FetchTheme.colors
    val motion = FetchTheme.motion
    // Another tab's cover comes and goes at once, never fading over this one's page.
    key(cover.tabId) {
        val look = rememberPageCoverLook(cover, isPrivate, motion)
        DisposableEffect(looks, look) {
            looks?.add(cover.tabId, look)
            onDispose { looks?.remove(cover.tabId, look) }
        }
        AnimatedVisibility(
            visible = cover.visible,
            modifier = modifier,
            enter = EnterTransition.None,
            exit = fadeOut(motion.quick()),
        ) {
            val picture = cover.picture
            val blurred = cover.blurred
            Box(
                Modifier
                    .fillMaxSize()
                    .background(if (isPrivate) colors.privateSurface else colors.background)
                    .clipToBounds()
                    .drawBehind {
                        if (picture != null && picture.fits(size, whole)) {
                            val alpha = look.shown?.value ?: 0f
                            val haze = if (blurred == null) 0f else look.haze.value
                            if (haze < 1f) drawPagePicture(picture, alpha)
                            if (blurred != null && haze > 0f) drawPagePicture(blurred, alpha * haze, shape = picture)
                        }
                    }.testTag(PAGE_COVER_TAG),
                contentAlignment = Alignment.Center,
            ) {
                if (look.hasLoader) {
                    val label = stringResource(R.string.page_loading)
                    Box(
                        Modifier
                            .size(LOADER_SIZE)
                            .drawBehind { drawPageLoader(look) }
                            // Without the progress, which would be read out again and again.
                            .semantics {
                                contentDescription = label
                                if (speaks) liveRegion = LiveRegionMode.Polite
                            }.testTag(PAGE_LOADER_TAG),
                    )
                }
            }
        }
    }
}

/** Draws a tab's [picture] where its page is, as wide as the page area. A smaller copy has the [shape] of the original. */
internal fun DrawScope.drawPagePicture(
    picture: ImageBitmap,
    alpha: Float = 1f,
    shape: ImageBitmap = picture,
) {
    drawImage(
        image = picture,
        dstSize =
            IntSize(
                width = size.width.roundToInt(),
                height = (size.width * shape.height / shape.width).roundToInt(),
            ),
        alpha = alpha,
        filterQuality = FilterQuality.Medium,
    )
}

/**
 * Whether a picture of [width] by [height] was taken of a page area shaped like [area]. One
 * from another layout (folded, rotated, in a split screen) would show the page as it will not be.
 */
internal fun pictureFits(
    width: Int,
    height: Int,
    area: Size,
): Boolean {
    if (width <= 0 || height <= 0 || area.minDimension <= 0f) return false
    val expected = area.width * height / width
    return abs(expected - area.height) <= area.height * SHAPE_TOLERANCE
}

/** Whether this shows a page in [area] as it will be: taken there, or in the [whole] page area it is the upper part of. */
internal fun ImageBitmap.fits(
    area: Size,
    whole: Size,
): Boolean = pictureFits(width, height, area) || pictureFits(width, height, whole)

/** How long a page that finished loading may still take to paint. */
private const val UNPAINTED_GRACE_MS = 500L

/** How long a painted page's surface may take, before an engine that never reports it is assumed. */
internal const val SURFACE_GRACE_MS = 3_000L

private const val SHAPE_TOLERANCE = 0.02f

const val PAGE_COVER_TAG = "page_cover"
const val PAGE_LOADER_TAG = "page_loader"
