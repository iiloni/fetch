package org.iloni.fetch

import android.app.Application
import android.content.Context

class FetchApplication : Application() {
    val container: AppContainer by lazy { AppContainer(this) }
}

val Context.appContainer: AppContainer
    get() = (applicationContext as FetchApplication).container
