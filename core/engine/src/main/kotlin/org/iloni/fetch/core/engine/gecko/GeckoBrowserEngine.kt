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

        internal fun runtimeSettings(settings: EngineSettings): GeckoRuntimeSettings {
            val blocking = GeckoContentBlocking.of(settings.trackingProtection)
            return GeckoRuntimeSettings
                .Builder()
                .contentBlocking(
                    ContentBlocking.Settings
                        .Builder()
                        .antiTracking(blocking.antiTracking)
                        .enhancedTrackingProtectionLevel(blocking.etpLevel)
                        .strictSocialTrackingProtection(blocking.strictSocialTracking)
                        .cookieBehavior(blocking.cookieBehavior)
                        .build(),
                ).build()
        }
    }
}

/**
 * Gecko's content-blocking configuration for each [TrackingProtection] level, matching
 * Firefox's Standard and Strict modes. Every level sets every field, so a level never
 * inherits another's (or GeckoView's default) behavior.
 */
internal data class GeckoContentBlocking(
    val antiTracking: Int,
    val etpLevel: Int,
    val strictSocialTracking: Boolean,
    val cookieBehavior: Int,
) {
    companion object {
        fun of(level: TrackingProtection): GeckoContentBlocking =
            when (level) {
                TrackingProtection.Standard -> {
                    GeckoContentBlocking(
                        antiTracking = ContentBlocking.AntiTracking.DEFAULT,
                        etpLevel = ContentBlocking.EtpLevel.DEFAULT,
                        strictSocialTracking = false,
                        // Total Cookie Protection: third-party cookies are partitioned per site.
                        cookieBehavior = ContentBlocking.CookieBehavior.ACCEPT_FIRST_PARTY_AND_ISOLATE_OTHERS,
                    )
                }

                TrackingProtection.Strict -> {
                    GeckoContentBlocking(
                        antiTracking = ContentBlocking.AntiTracking.STRICT,
                        etpLevel = ContentBlocking.EtpLevel.STRICT,
                        strictSocialTracking = true,
                        cookieBehavior = ContentBlocking.CookieBehavior.ACCEPT_FIRST_PARTY_AND_ISOLATE_OTHERS,
                    )
                }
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
