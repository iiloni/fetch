package org.iloni.fetch.core.engine.gecko

import android.graphics.SurfaceTexture
import android.view.TextureView
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class TextureSurfaceTest {
    private val texture = SurfaceTexture(false)
    private val gecko = RecordingListener()
    private var frames = 0
    private var losses = 0
    private val surface = TextureSurface(gecko, onFrame = { frames++ }, onLost = { losses++ })

    @Test
    fun framesAreReportedButNeverHandTheEngineItsSurfaceAgain() {
        surface.onSurfaceTextureAvailable(texture, 100, 200)
        repeat(3) { surface.onSurfaceTextureUpdated(texture) }
        assertEquals(listOf("available 100x200"), gecko.calls)
        assertEquals(3, frames)
    }

    @Test
    fun hidingTheWindowTakesTheSurfaceAndShowingItGivesANewOne() {
        surface.onSurfaceTextureAvailable(texture, 100, 200)
        surface.onHidden()
        assertEquals(1, losses)
        surface.onShown()
        assertEquals(listOf("available 100x200", "destroyed", "available 100x200"), gecko.calls)
        surface.onSurfaceTextureUpdated(texture)
        assertEquals(1, frames)
    }

    @Test
    fun repeatedVisibilityChangesCountOnce() {
        surface.onSurfaceTextureAvailable(texture, 100, 200)
        surface.onShown()
        surface.onHidden()
        surface.onHidden()
        surface.onShown()
        surface.onShown()
        assertEquals(listOf("available 100x200", "destroyed", "available 100x200"), gecko.calls)
        assertEquals(1, losses)
    }

    @Test
    fun withoutATextureTheWindowsVisibilityChangesNothing() {
        surface.onHidden()
        surface.onShown()
        surface.renew()
        assertEquals(emptyList<String>(), gecko.calls)
        assertEquals(0, losses)
    }

    @Test
    fun aSizeChangedWhileHiddenComesWithTheNewSurface() {
        surface.onSurfaceTextureAvailable(texture, 100, 200)
        surface.onSurfaceTextureSizeChanged(texture, 150, 200)
        surface.onHidden()
        surface.onSurfaceTextureSizeChanged(texture, 200, 100)
        surface.onShown()
        assertEquals(
            listOf("available 100x200", "size 150x200", "destroyed", "available 200x100"),
            gecko.calls,
        )
    }

    /** The engine scrolls to a field as its window is resized, and the page is to stay as it is (FET-242). */
    @Test
    fun theEngineHearsOfAResizeThatEndsWithTheSameSize() {
        surface.remeasure()
        surface.onSurfaceTextureAvailable(texture, 100, 200)
        surface.remeasure()
        surface.onHidden()
        surface.remeasure()
        assertEquals(listOf("available 100x200", "size 100x199", "size 100x200", "destroyed"), gecko.calls)
    }

    @Test
    fun theEngineIsReadiedOnlyForASurfaceThatGrowsUnderThePage() {
        val surface =
            TextureSurface(gecko, onFrame = {}, onLost = {}, onGrowing = { gecko.calls += "growing" })
        surface.onSurfaceTextureAvailable(texture, 100, 200)
        surface.onSurfaceTextureSizeChanged(texture, 150, 200)
        surface.onSurfaceTextureSizeChanged(texture, 140, 200)
        surface.onSurfaceTextureSizeChanged(texture, 90, 210)
        surface.onHidden()
        surface.onSurfaceTextureSizeChanged(texture, 300, 300)
        assertEquals(
            listOf(
                "available 100x200",
                "growing",
                "size 150x200",
                "size 140x200",
                "growing",
                "size 90x210",
                "destroyed",
            ),
            gecko.calls,
        )
    }

    @Test
    fun aFrameLeftFromBeforeTheWindowWasHiddenDoesNotCount() {
        surface.onSurfaceTextureAvailable(texture, 100, 200)
        surface.onHidden()
        surface.onSurfaceTextureUpdated(texture)
        assertEquals(0, frames)
    }

    @Test
    fun aTextureDestroyedWhileHiddenIsNotGivenBack() {
        surface.onSurfaceTextureAvailable(texture, 100, 200)
        surface.onHidden()
        assertFalse("GeckoView keeps the texture's release to itself", surface.onSurfaceTextureDestroyed(texture))
        gecko.calls.clear()
        surface.onShown()
        surface.renew()
        assertEquals(emptyList<String>(), gecko.calls)
        surface.onSurfaceTextureAvailable(texture, 100, 200)
        assertEquals(listOf("available 100x200"), gecko.calls)
    }

    @Test
    fun aSurfaceTheEngineCannotUseIsRenewedOnlyWhileItHasOne() {
        surface.onSurfaceTextureAvailable(texture, 100, 200)
        surface.renew()
        assertEquals(listOf("available 100x200", "destroyed", "available 100x200"), gecko.calls)
        assertEquals("the page is covered until it is drawn again", 1, losses)
        surface.onHidden()
        gecko.calls.clear()
        surface.renew()
        assertEquals(emptyList<String>(), gecko.calls)
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun aNewHeightAtTheSameWidthIsToldBeforeTheEngineHasIt() {
        val surface =
            TextureSurface(gecko, onFrame = {}, onLost = {}, onNewHeight = {
                from,
                to,
                ->
                gecko.calls += "$from to $to"
            })
        surface.onSurfaceTextureAvailable(texture, 100, 200)
        surface.onSurfaceTextureSizeChanged(texture, 100, 120)
        surface.onSurfaceTextureSizeChanged(texture, 90, 200)
        surface.onSurfaceTextureSizeChanged(texture, 90, 200)
        surface.onHidden()
        surface.onSurfaceTextureSizeChanged(texture, 90, 100)
        assertEquals(
            listOf("available 100x200", "200 to 120", "size 100x120", "size 90x200", "size 90x200"),
            gecko.calls.take(5),
        )
        assertEquals("hidden, nothing is told", 1, gecko.calls.count { " to " in it })
    }

    @Test
    fun comingBackThePageIsCoveredUntilItIsDrawnAgain() =
        runTest {
            val gate = SurfacePaintGate(backgroundScope)
            var content = SurfaceContent.Page
            val surface =
                TextureSurface(gecko, onFrame = { gate.onChange(hasPage = true) { content } }, onLost = gate::reset)
            surface.onSurfaceTextureAvailable(texture, 100, 200)
            surface.onSurfaceTextureUpdated(texture)
            assertTrue(gate.painted.value)

            surface.onHidden()
            assertFalse(gate.painted.value)
            surface.onShown()
            content = SurfaceContent.Empty
            surface.onSurfaceTextureUpdated(texture)
            assertFalse("the engine's black frame is not the page", gate.painted.value)
            content = SurfaceContent.Page
            surface.onSurfaceTextureUpdated(texture)
            assertTrue(gate.painted.value)
        }

    private class RecordingListener : TextureView.SurfaceTextureListener {
        val calls = mutableListOf<String>()

        override fun onSurfaceTextureAvailable(
            surface: SurfaceTexture,
            width: Int,
            height: Int,
        ) {
            calls += "available ${width}x$height"
        }

        override fun onSurfaceTextureSizeChanged(
            surface: SurfaceTexture,
            width: Int,
            height: Int,
        ) {
            calls += "size ${width}x$height"
        }

        override fun onSurfaceTextureDestroyed(surface: SurfaceTexture): Boolean {
            calls += "destroyed"
            return false
        }

        override fun onSurfaceTextureUpdated(surface: SurfaceTexture) {
            calls += "updated"
        }
    }
}
