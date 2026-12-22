package org.iloni.fetch

import android.app.Application
import android.content.Context

open class FetchApplication : Application() {
    private val lazyContainer = lazy { createContainer() }
    val container: AppContainer by lazyContainer

    /** Tests override this to run the app on a fake engine. */
    protected open fun createContainer(): AppContainer = AppContainer(this)

    /** Android wants memory back: background tabs give theirs ([AppContainer.onTrimMemory]). */
    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        if (lazyContainer.isInitialized()) container.onTrimMemory(level)
    }
}

val Context.appContainer: AppContainer
    get() = (applicationContext as FetchApplication).container
