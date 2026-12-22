package org.iloni.fetch.core.engine.gecko

import android.app.Activity
import android.graphics.SurfaceTexture
import android.os.Looper
import android.view.TextureView
import android.view.View
import org.iloni.fetch.core.engine.RenderBackend
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.mozilla.gecko.GeckoAppShell
import org.mozilla.geckoview.GeckoSession
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf

/** The view's side of [TextureSurface]: which of its events reach it. No engine runs here. */
@RunWith(RobolectricTestRunner::class)
class FetchGeckoViewSurfaceTest {
    private val events = mutableListOf<String>()

    private fun view(name: String = "") =
        FetchGeckoView(RuntimeEnvironment.getApplication()).apply {
            useBackend(RenderBackend.TextureView)
            onFrame = { events += "frame$name" }
            onSurfaceLost = { events += "lost$name" }
        }

    private val FetchGeckoView.listener: TextureView.SurfaceTextureListener
        get() = (getChildAt(0) as TextureView).surfaceTextureListener!!

    @Test
    fun theSurfaceGoesWithTheWindowAndComesBackWithIt() {
        val view = view()
        val texture = SurfaceTexture(false)
        assertTrue(view.listener is TextureSurface)
        view.listener.onSurfaceTextureAvailable(texture, 100, 200)
        view.listener.onSurfaceTextureUpdated(texture)
        view.dispatchWindowVisibilityChanged(View.GONE)
        view.listener.onSurfaceTextureUpdated(texture)
        view.dispatchWindowVisibilityChanged(View.VISIBLE)
        view.listener.onSurfaceTextureUpdated(texture)
        assertEquals(listOf("frame", "lost", "frame"), events)
    }

    @Test
    fun bothPanesOfASplitViewLoseAndRegainTheirOwnSurface() {
        val panes = listOf(view("1"), view("2"))
        val textures = panes.map { SurfaceTexture(false) }
        panes.zip(textures) { pane, texture -> pane.listener.onSurfaceTextureAvailable(texture, 100, 200) }
        panes.forEach { it.dispatchWindowVisibilityChanged(View.GONE) }
        panes.forEach { it.dispatchWindowVisibilityChanged(View.VISIBLE) }
        panes.zip(textures) { pane, texture -> pane.listener.onSurfaceTextureUpdated(texture) }
        assertEquals(listOf("lost1", "lost2", "frame1", "frame2"), events)
    }

    @Test
    fun aSurfaceTheEngineAsksForComesOnceItIsDoneWithTheLast() {
        val view = view()
        Robolectric
            .buildActivity(Activity::class.java)
            .setup()
            .get()
            .setContentView(view)
        view.listener.onSurfaceTextureAvailable(SurfaceTexture(false), 100, 200)
        events.clear()
        view.requestNewSurface()
        assertEquals(emptyList<String>(), events)
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals(listOf("lost"), events)
    }

    @Test
    fun aPageStaysActiveBehindOtherAppsUntilItsTabIsLeft() {
        // GeckoView's accessibility settings read it, which the engine sets as it starts.
        GeckoAppShell.setApplicationContext(RuntimeEnvironment.getApplication())
        val view = view()
        val told = mutableListOf<Boolean>()
        val session =
            object : GeckoSession() {
                override fun setActive(active: Boolean) {
                    told += active
                }
            }
        view.setSession(session)
        view.listener.onSurfaceTextureAvailable(SurfaceTexture(false), 100, 200)
        told.clear()
        view.dispatchWindowVisibilityChanged(View.GONE)
        assertEquals(emptyList<Boolean>(), told)
        view.releaseSession()
        assertEquals(listOf(false), told)
    }

    @Test
    fun aSurfaceViewIsLeftToAndroid() {
        val view = view().apply { useBackend(RenderBackend.SurfaceView) }
        view.dispatchWindowVisibilityChanged(View.GONE)
        view.dispatchWindowVisibilityChanged(View.VISIBLE)
        assertEquals(emptyList<String>(), events)
    }
}
