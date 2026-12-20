package org.iloni.fetch.core.engine.gecko

import android.content.Context
import org.iloni.fetch.core.engine.BrowserEngine
import org.iloni.fetch.core.engine.EngineInfo
import org.iloni.fetch.core.engine.EngineSession
import org.iloni.fetch.core.engine.EngineSettings
import org.iloni.fetch.core.engine.TrackingProtection
import org.mozilla.geckoview.BuildConfig
import org.mozilla.geckoview.ContentBlocking
import org.mozilla.geckoview.GeckoRuntime
import org.mozilla.geckoview.GeckoRuntimeSettings
import org.mozilla.geckoview.GeckoSession
import org.mozilla.geckoview.GeckoSessionSettings

/**
 * [BrowserEngine] backed by GeckoView. A process may hold only one [GeckoRuntime], so the
 * app keeps a single instance of this class (`AppContainer`) and the runtime starts on the
 * first session rather than at launch.
 */
class GeckoBrowserEngine(
    context: Context,
    private val settings: EngineSettings = EngineSettings(),
) : BrowserEngine {
    private val appContext = context.applicationContext

    private val runtime: GeckoRuntime by lazy {
        GeckoRuntime.create(appContext, runtimeSettings(settings))
    }

    override val info: EngineInfo = INFO

    override fun createSession(isPrivate: Boolean): EngineSession {
        val session =
            GeckoSession(
                GeckoSessionSettings
                    .Builder()
                    .usePrivateMode(isPrivate)
                    .build(),
            )
        session.open(runtime)
        return GeckoEngineSession(session, isPrivate)
    }

    companion object {
        val INFO = EngineInfo(name = "GeckoView", version = BuildConfig.MOZ_APP_VERSION)

        internal fun runtimeSettings(settings: EngineSettings): GeckoRuntimeSettings =
            GeckoRuntimeSettings
                .Builder()
                .contentBlocking(
                    ContentBlocking.Settings
                        .Builder()
                        .antiTracking(settings.trackingProtection.toGecko())
                        .build(),
                ).build()

        private fun TrackingProtection.toGecko(): Int =
            when (this) {
                TrackingProtection.Standard -> ContentBlocking.AntiTracking.DEFAULT
                TrackingProtection.Strict -> ContentBlocking.AntiTracking.STRICT
            }
    }
}

private class GeckoEngineSession(
    private val session: GeckoSession,
    override val isPrivate: Boolean,
) : EngineSession {
    override fun load(url: String) {
        session.loadUri(url)
    }

    override fun close() {
        if (session.isOpen) session.close()
    }
}
