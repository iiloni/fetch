package org.iloni.fetch.ui.browser

import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.systemBarsIgnoringVisibility
import androidx.compose.foundation.layout.windowInsetsTopHeight
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.testTag
import androidx.compose.ui.unit.toSize
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.iloni.fetch.core.design.FetchTheme
import org.iloni.fetch.core.design.FetchTopSafeArea
import org.iloni.fetch.core.engine.pageSideColor
import org.iloni.fetch.ui.tabs.TabCard
import org.iloni.fetch.ui.tabs.TabPictureContent
import org.iloni.fetch.ui.tabs.TabPictures

/** A tab beside the active one, which a swipe on the pill can bring in. */
@Immutable
internal data class PageNeighbor(
    val tabId: String,
    val isPrivate: Boolean,
    val showsNewTabPage: Boolean,
    /** What stands in for a page without a picture. */
    val card: TabCard,
    /** The page's color at its top, if it has been read. */
    val topColor: Color?,
    /** Whether it comes back in the split view it is in, whose two pages cannot slide in as one. */
    val opensSplit: Boolean = false,
)

/**
 * What a swipe shows of the tab in [slot], whose page has no surface to show it yet: the tab's last
 * picture, a stand-in with its site's icon, or Fetch's new tab page. It comes in with the finger
 * and stays over the page until that has drawn.
 */
@Stable
internal class PageFace(
    val tab: PageNeighbor,
    val slot: Int,
) {
    var picture by mutableStateOf<ImageBitmap?>(null)
        private set

    /** Whether [picture] is all there is to wait for. */
    var isLoaded by mutableStateOf(false)
        private set

    /** The color of the status bar over it: the page's own there, or its picture's. */
    var topColor by mutableStateOf(tab.topColor)
        private set

    val alpha = Animatable(1f)

    /** It is fading out over its page, which from then on stands for the tab: there is no way back. */
    var isLeaving by mutableStateOf(false)

    suspend fun load(pictures: TabPictures) {
        if (!tab.showsNewTabPage) {
            val loaded = pictures.load(tab.tabId)
            // Uploaded ahead of the first frame that shows it.
            loaded?.prepareToDraw()
            picture = loaded
            if (loaded != null && topColor == null) {
                topColor = withContext(Dispatchers.Default) { topColorOf(loaded) }
            }
        }
        isLoaded = true
    }
}

/** The background along the top of the page in [picture]. */
private fun topColorOf(picture: ImageBitmap): Color? {
    val rows = minOf(picture.height, TOP_ROWS)
    val pixels = IntArray(picture.width * rows)
    picture.readPixels(pixels, height = rows)
    return pageSideColor(pixels, picture.width)?.let(::Color)
}

/** Draws [face]. It is a picture of the tab, nothing more: silent, and out of reach. */
@Composable
internal fun PageFaceContent(
    face: PageFace,
    newTabPage: @Composable (content: PageContent, isActive: Boolean) -> Unit,
    modifier: Modifier = Modifier,
) {
    val tab = face.tab
    if (tab.showsNewTabPage) {
        Box(modifier.leaving(true, tag = PAGE_FACE_TAG)) {
            newTabPage(
                PageContent(tab.tabId, session = null, tab.isPrivate, showsNewTabPage = true, opening = false),
                false,
            )
        }
        return
    }
    val colors = FetchTheme.colors
    val background = if (tab.isPrivate) colors.privateSurface else colors.background
    Box(modifier.clearAndSetSemantics { testTag = PAGE_FACE_TAG }) {
        // Solid until the face goes: the live status bar fades in over it, not over nothing.
        Box(
            Modifier
                .fillMaxWidth()
                .windowInsetsTopHeight(WindowInsets.systemBarsIgnoringVisibility)
                .drawBehind { drawRect(face.topColor ?: background) },
        )
        FetchTopSafeArea(
            enabled = true,
            modifier = Modifier.fillMaxSize().graphicsLayer { alpha = face.alpha.value },
        ) {
            var area by remember { mutableStateOf(Size.Zero) }
            val picture = face.picture?.takeIf { pictureFits(it.width, it.height, area) }
            Box(
                Modifier
                    .fillMaxSize()
                    .onSizeChanged { area = it.toSize() }
                    .background(background)
                    .clipToBounds()
                    .drawBehind { picture?.let { drawPagePicture(it) } },
            ) {
                if (picture == null && face.isLoaded && area != Size.Zero) {
                    TabPictureContent(tab.card, tab.isPrivate, picture = null, modifier = Modifier.fillMaxSize())
                }
            }
        }
    }
}

/** Enough of the picture's top to find its background: about 32 dp of the page. */
private const val TOP_ROWS = 32

const val PAGE_FACE_TAG = "page_face"
