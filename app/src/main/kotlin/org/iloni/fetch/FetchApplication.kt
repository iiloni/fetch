package org.iloni.fetch

import android.app.Application
import android.content.Context

open class FetchApplication : Application() {
    val container: AppContainer by lazy { createContainer() }

    /** Tests override this to run the app on a fake engine. */
    protected open fun createContainer(): AppContainer = AppContainer(this)
}

val Context.appContainer: AppContainer
    get() = (applicationContext as FetchApplication).container
