package org.iloni.fetch.ui.browser

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlurEffect
import androidx.compose.ui.graphics.GraphicsLayerScope
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.testTag
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.toSize
import androidx.compose.ui.zIndex
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.iloni.fetch.core.data.settings.TabSwipeStyle
import org.iloni.fetch.core.design.FetchPageEdge
import org.iloni.fetch.core.design.FetchTopSafeArea
import org.iloni.fetch.core.engine.EngineSession
import org.iloni.fetch.core.engine.EngineSessionState
import org.iloni.fetch.core.engine.EngineSurface
import org.iloni.fetch.core.engine.RenderBackend
import org.iloni.fetch.ui.tabs.TabPictures
import kotlin.math.abs

/**
 * The page area: the active tab's page and, for a moment after a switch, the one before it
 * ([PageStack]). Only the active tab's page takes touches, keeps focus and speaks to
 * accessibility services. The page the user sees is recorded into [edge] for the status bar.
 * While a swipe goes between tabs ([PageSlide]), the pages move side by side or blur into one
 * another, by [swipeStyle].
 *
 * [newTabPage] draws Fetch's own page over a blank one. [onCover] tells, for the active tab,
 * whether its page's cover looks as it will stay.
 */
@Composable
internal fun PageStage(
    stack: PageStack,
    pictures: TabPictures,
    backend: RenderBackend,
    edge: FetchPageEdge,
    pictureInPicture: Boolean,
    swipeStyle: TabSwipeStyle,
    onPull: (distancePx: Float) -> Unit,
    onPullEnd: (released: Boolean) -> Unit,
    onCover: (PageCoverState) -> Unit,
    newTabPage: @Composable (content: PageContent, isActive: Boolean) -> Unit,
    modifier: Modifier = Modifier,
) {
    val layers = stack.layers
    val slide = stack.slide
    val blurs = swipeStyle == TabSwipeStyle.Blur
    val gap = if (blurs) 0f else with(LocalDensity.current) { SLIDE_GAP.toPx() }
    SideEffect { slide.measure(slide.width, gap) }
    // Of two pages blurring into one another, one lies over the other.
    val over = if (blurs) stack.over else null

    fun lift(slot: Int) = if (slot == over) layers.size + 1f else 0f
    Box(modifier.onSizeChanged { slide.measure(it.width.toFloat(), gap) }) {
        for (layer in layers.sortedBy { it.order }) {
            // Its view stays as the page goes from active to leaving, or back, and a new tab page
            // stays as it is from one new tab to the next.
            key(layer.order) {
                val isActive = layer === stack.current
                val content = layer.content
                val session = content.session
                val page by session.collectState()
                val surfacePainted by session.collectSurfacePainted()
                val latest = rememberPageCover(content.tabId, page, content.opening, surfacePainted, pictures)
                // A page on its way out stays as it was seen, though its tab may close under it.
                val kept = remember { KeptCover(latest) }
                if (isActive) kept.cover = latest
                val cover = kept.cover
                var area by remember { mutableStateOf(Size.Zero) }
                val hasPicture = cover.picture?.let { pictureFits(it.width, it.height, area) } ?: false
                SideEffect {
                    // A picture stands in at once for a page still to load; one that is loaded is
                    // worth the wait for its first frame, rather than going soft and sharp again.
                    layer.isReady =
                        content.showsNewTabPage || !cover.visible || (hasPicture && !page.hasPainted)
                    if (isActive) onCover(cover)
                }
                Box(
                    Modifier
                        .fillMaxSize()
                        .zIndex(layers.indexOf(layer) + lift(layer.slot))
                        .graphicsLayer {
                            alpha = layer.alpha.value
                            if (blurs) {
                                blurPage(stack, layer.slot)
                                // Only its face shows: the two together would show twice.
                                if (stack.over == layer.slot && stack.isFaced(layer)) alpha = 0f
                            } else {
                                translationX = slide.offsetOf(layer.slot)
                            }
                        }.leaving(!isActive),
                ) {
                    if (session != null) {
                        // The page stays clear of the status bar, which shows the page's top edge
                        // blurred under glass, until the page goes fullscreen.
                        FetchTopSafeArea(
                            enabled = !page.isFullScreen && !pictureInPicture,
                            modifier = Modifier.fillMaxSize(),
                            edge = edge.takeIf { layer === stack.shown },
                        ) {
                            EngineSurface(
                                session = session,
                                modifier = Modifier.fillMaxSize().onSizeChanged { area = it.toSize() },
                                backend = backend,
                                onPull = { if (isActive) onPull(it) },
                                onPullEnd = { if (isActive) onPullEnd(it) },
                            )
                            // Out of sight there is nothing to cover, nor a fade to finish in sight.
                            if (layer.isRevealed) {
                                PageCover(cover, isPrivate = content.isPrivate, modifier = Modifier.fillMaxSize())
                            }
                        }
                    }
                    if (content.showsNewTabPage) newTabPage(content, isActive)
                }
            }
        }
        for (face in stack.faces) {
            key(face) {
                PageFaceContent(
                    face = face,
                    newTabPage = newTabPage,
                    modifier =
                        Modifier
                            .fillMaxSize()
                            .zIndex(layers.size + lift(face.slot))
                            .graphicsLayer {
                                if (blurs) blurPage(stack, face.slot) else translationX = slide.offsetOf(face.slot)
                            },
                )
            }
        }
    }
}

/**
 * Draws the page in [slot] as far into a blur as the swipe is: smeared sideways, the way the finger
 * goes, and fading out if it lies over the other page, which stays solid so that nothing shows
 * through the two.
 */
private fun GraphicsLayerScope.blurPage(
    stack: PageStack,
    slot: Int,
) {
    val away = abs(slot - stack.slide.position)
    alpha *=
        when {
            stack.over == slot -> stack.presenceOf(slot)
            away < 1f -> 1f
            else -> 0f
        }
    val radius = away.coerceAtMost(1f) * SWIPE_BLUR.toPx()
    renderEffect = if (radius >= 1f) BlurEffect(radius, 0f, TileMode.Clamp) else null
    clip = radius >= 1f
}

/** How far a page is blurred by the time the next one has taken its place. */
private val SWIPE_BLUR = 48.dp

/** What shows between two pages as they slide, of Fetch's own background. */
private val SLIDE_GAP = 16.dp

/** The cover a page had while its tab was active. Not state: it changes as its page composes. */
private class KeptCover(
    var cover: PageCoverState,
)

/** For a page on its way out, once [isLeaving]: it is a picture of the tab, nothing more. */
@Composable
internal fun Modifier.leaving(
    isLeaving: Boolean,
    tag: String = LEAVING_PAGE_TAG,
): Modifier {
    val focus = LocalFocusManager.current
    var hasFocus by remember { mutableStateOf(false) }
    // Keys must not reach the last tab's page. Focus that has moved on, to the bar, stays there.
    LaunchedEffect(isLeaving) { if (isLeaving && hasFocus) focus.clearFocus(force = true) }
    val followed = onFocusChanged { hasFocus = it.hasFocus }
    if (!isLeaving) return followed
    return followed
        .clearAndSetSemantics { testTag = tag }
        .pointerInput(Unit) {
            awaitPointerEventScope {
                while (true) awaitPointerEvent(PointerEventPass.Initial).changes.forEach { it.consume() }
            }
        }
}

// Keyed by the session: the state would otherwise start as the last session's and show it, under
// the new tab, until the new flow is first collected a frame later.

@Composable
internal fun EngineSession?.collectState() = key(this) { (this?.state ?: NoSession).collectAsStateWithLifecycle() }

@Composable
private fun EngineSession?.collectSurfacePainted() =
    key(this) { (this?.surfacePainted ?: NoSurface).collectAsStateWithLifecycle() }

private val NoSession: StateFlow<EngineSessionState> = MutableStateFlow(EngineSessionState())
private val NoSurface: StateFlow<Boolean> = MutableStateFlow(false)

/** A page that is still on screen, though its tab is no longer the active one. */
const val LEAVING_PAGE_TAG = "leaving_page"
