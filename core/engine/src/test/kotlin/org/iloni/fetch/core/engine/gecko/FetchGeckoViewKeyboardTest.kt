package org.iloni.fetch.core.engine.gecko

import android.graphics.Matrix
import android.graphics.SurfaceTexture
import android.view.TextureView
import android.view.View
import android.view.inputmethod.EditorInfo
import androidx.core.view.OnApplyWindowInsetsListener
import androidx.core.view.WindowInsetsCompat
import org.iloni.fetch.core.engine.RenderBackend
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

/** What GeckoView's listener for the keyboard hears from each view, and what is on screen as its height changes. */
@RunWith(RobolectricTestRunner::class)
class FetchGeckoViewKeyboardTest {
    private class Gecko : OnApplyWindowInsetsListener {
        val heard = mutableListOf<Int>()

        override fun onApplyWindowInsets(
            view: View,
            insets: WindowInsetsCompat,
        ): WindowInsetsCompat {
            heard += insets.getInsets(WindowInsetsCompat.Type.ime()).bottom
            assertEquals(
                "GeckoView would take it off",
                0,
                insets.getInsets(WindowInsetsCompat.Type.navigationBars()).bottom,
            )
            return insets
        }
    }

    private fun view() =
        FetchGeckoView(RuntimeEnvironment.getApplication()).apply { useBackend(RenderBackend.TextureView) }

    @Test
    fun withoutAConnectionToAFieldThereIsNone() {
        val field = EditorInfo().apply { inputType = EditorInfo.TYPE_CLASS_TEXT }
        assertNull(FetchGeckoView(RuntimeEnvironment.getApplication()).onCreateInputConnection(field))
        assertEquals(EditorInfo.TYPE_NULL, field.inputType)
    }

    @Test
    fun eachPageHearsOfItsOwnKeyboardAlone() {
        val views = List(2) { view() }
        val gecko = List(2) { Gecko() }
        views.zip(gecko) { view, listener -> view.addWindowInsetsListener("keyboard", listener) }
        views[0].keyboardHeight = 300
        views[0].keyboardHeight = 300
        views[1].keyboardHeight = 200
        views[1].removeWindowInsetsListener("keyboard")
        views[0].keyboardHeight = 0
        assertEquals(listOf(0, 300, 0), gecko[0].heard)
        assertEquals(listOf(0, 200), gecko[1].heard)
    }

    /** Or a page as tall as the screen would grow by what Fetch's bar took of it, and its list lose its place (FET-242). */
    @Test
    fun whatTheBarCoveredBeforeIsNotTheKeyboards() {
        val view = view()
        val gecko = Gecko()
        view.addWindowInsetsListener("keyboard", gecko)
        view.keyboardHeight = 300
        view.coveredBefore = 100
        view.keyboardHeight = 0
        view.coveredBefore = 0
        assertEquals(listOf(0, 300, 200, 0, 0), gecko.heard)
    }

    /** Its session may have heard of a keyboard in the view it had before. */
    @Test
    fun aPageHearsHowItIsAsItsViewIsAttached() {
        val view = view()
        view.keyboardHeight = 300
        val gecko = Gecko()
        view.addWindowInsetsListener("keyboard", gecko)
        assertEquals(listOf(300), gecko.heard)
    }

    @Test
    fun aFrameFromBeforeKeepsItsScaleUntilThereIsAnother() {
        val texture = view().getChildAt(0) as TextureView
        val surface = SurfaceTexture(false)
        val listener = checkNotNull(texture.surfaceTextureListener)
        listener.onSurfaceTextureAvailable(surface, 100, 200)
        listener.onSurfaceTextureSizeChanged(surface, 100, 100)
        assertEquals(2f, texture.stretch(), 0f)
        listener.onSurfaceTextureSizeChanged(surface, 100, 50)
        assertEquals("it is still the first one", 4f, texture.stretch(), 0f)
        listener.onSurfaceTextureUpdated(surface)
        assertEquals(1f, texture.stretch(), 0f)
        listener.onSurfaceTextureSizeChanged(surface, 100, 200)
        assertEquals(0.25f, texture.stretch(), 0f)
    }

    private fun TextureView.stretch() = FloatArray(9).also { getTransform(null).getValues(it) }[Matrix.MSCALE_Y]
}
