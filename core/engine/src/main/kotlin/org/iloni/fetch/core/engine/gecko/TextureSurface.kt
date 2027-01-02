package org.iloni.fetch.core.engine.gecko

import android.graphics.SurfaceTexture
import android.view.TextureView

/**
 * Stands between a `TextureView` and GeckoView's own listener ([gecko]), and gives the engine the
 * lifecycle a `SurfaceView` has, which is the one it is built for: the surface goes when the
 * window is hidden, and a new one comes when it is shown.
 *
 * Android tells a `TextureView`'s listener of neither. It keeps the `SurfaceTexture` while the
 * window is hidden and only drops the layer that draws it, so the engine's compositor would never
 * pause, and coming back the new layer has nothing in it until the engine draws again.
 *
 * GeckoView makes up for that by handing the engine the surface again on every frame shown.
 * That reconnects the engine to it, which drops the frame on its way to the screen and forces
 * another one, for as long as the page is up, even a still one. Coming back to the app the engine
 * answered with a black frame and nothing after it, so the page stayed black until it was
 * scrolled (FET-77). So [gecko] is not told of frames; [renew] does the one other thing that was good for.
 */
internal class TextureSurface(
    private val gecko: TextureView.SurfaceTextureListener,
    private val onFrame: () -> Unit,
    /** The engine lost the surface, which stays without its page until it draws in it again. */
    private val onLost: () -> Unit,
    /** The engine is about to get a surface wider or taller than the page it has drawn. */
    private val onGrowing: () -> Unit = {},
    /** The surface has another height and the same width, and still the frame from before. */
    private val onNewHeight: (from: Int, to: Int) -> Unit = { _, _ -> },
) : TextureView.SurfaceTextureListener {
    private var surface: SurfaceTexture? = null
    private var width = 0
    private var height = 0

    /** Whether the engine has [surface] to draw in. */
    private var isGiven = false

    /** Whether there is a surface the engine is kept from, as the window is hidden. */
    val isWithheld: Boolean get() = surface != null && !isGiven

    override fun onSurfaceTextureAvailable(
        surface: SurfaceTexture,
        width: Int,
        height: Int,
    ) {
        this.surface = surface
        this.width = width
        this.height = height
        give()
    }

    override fun onSurfaceTextureSizeChanged(
        surface: SurfaceTexture,
        width: Int,
        height: Int,
    ) {
        if (isGiven && (width > this.width || height > this.height)) onGrowing()
        if (isGiven && width == this.width && height != this.height) onNewHeight(this.height, height)
        this.width = width
        this.height = height
        // Hidden, the engine gets the new size with the surface.
        if (isGiven) gecko.onSurfaceTextureSizeChanged(surface, width, height)
    }

    override fun onSurfaceTextureDestroyed(surface: SurfaceTexture): Boolean {
        this.surface = null
        isGiven = false
        // Told even if the engine has let go already: the listener says who releases the texture.
        return gecko.onSurfaceTextureDestroyed(surface)
    }

    override fun onSurfaceTextureUpdated(surface: SurfaceTexture) {
        // One from before the window was hidden may still come: it is not the engine's any more.
        if (isGiven) onFrame()
    }

    /** The window went out of sight: the engine stops drawing and lets go of the surface. */
    fun onHidden() {
        if (isGiven) take()
    }

    /** The window is in sight again: the engine takes the surface up as a new one, and draws. */
    fun onShown() {
        if (!isGiven) give()
    }

    /**
     * The engine cannot use the surface it has (its GPU process died), or lost track of it (the
     * session was closed and opened again): it lets go of it and takes it up as a new one.
     */
    fun renew() {
        if (!isGiven) return
        take()
        give()
    }

    /**
     * Has the engine's window hear of a new size, and end up with the one it has. It scrolls to the field in use on that, and otherwise only
     * half a second after it was asked to.
     */
    fun remeasure() {
        val surface = surface?.takeIf { isGiven && height > 1 } ?: return
        gecko.onSurfaceTextureSizeChanged(surface, width, height - 1)
        gecko.onSurfaceTextureSizeChanged(surface, width, height)
    }

    private fun take() {
        val surface = surface ?: return
        isGiven = false
        gecko.onSurfaceTextureDestroyed(surface)
        onLost()
    }

    /** GeckoView makes a new `Surface` of the texture each time it becomes available. */
    private fun give() {
        val surface = surface ?: return
        isGiven = true
        gecko.onSurfaceTextureAvailable(surface, width, height)
    }
}
