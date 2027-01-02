package org.iloni.fetch.core.engine.gecko

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.SupervisorJob
import org.iloni.fetch.core.engine.AndroidExternalApps
import org.iloni.fetch.core.engine.BrowserEngine
import org.iloni.fetch.core.engine.CapturePermissions
import org.iloni.fetch.core.engine.CapturePolicy
import org.iloni.fetch.core.engine.DevConsoleBridge
import org.iloni.fetch.core.engine.EngineActivityLauncher
import org.iloni.fetch.core.engine.EngineInfo
import org.iloni.fetch.core.engine.EnginePermissionRequest
import org.iloni.fetch.core.engine.EngineRequestQueue
import org.iloni.fetch.core.engine.EngineSession
import org.iloni.fetch.core.engine.EngineSettings
import org.iloni.fetch.core.engine.ExternalApps
import org.iloni.fetch.core.engine.LinkPreviews
import org.iloni.fetch.core.engine.PagePlace
import org.iloni.fetch.core.engine.PageTranslator
import org.iloni.fetch.core.engine.SiteDataStore
import org.iloni.fetch.core.engine.SitePermissions
import org.iloni.fetch.core.engine.TrackingProtection
import org.iloni.fetch.core.engine.extensions.ExtensionManager
import org.iloni.fetch.core.engine.extensions.HttpAmoClient
import org.iloni.fetch.core.engine.extensions.SharedPreferencesInstallerStore
import org.iloni.fetch.core.engine.extensions.UBlockOriginInstaller
import org.mozilla.geckoview.BuildConfig
import org.mozilla.geckoview.ContentBlocking
import org.mozilla.geckoview.GeckoResult
import org.mozilla.geckoview.GeckoRuntime
import org.mozilla.geckoview.GeckoRuntimeSettings
import org.mozilla.geckoview.StorageController
import org.mozilla.geckoview.withRenderBackendPerPage
import java.io.File

/**
 * [BrowserEngine] backed by GeckoView. A process may hold only one [GeckoRuntime], so the
 * app keeps a single instance of this class (`AppContainer`) and the runtime starts on the
 * first session rather than at launch. Starting it also starts uBlock Origin's check and
 * install ([extensions]) and the built-in favicon helper ([PageIconHelper]); the one that
 * darkens pages ([DarkPagesHelper]) waits until some page is to be darkened, the one that
 * lists sites' cookies ([SiteDataHelper]) until they are asked for, the one that hands over
 * tapped links ([LinkPreviewHelper]) until they are to be previewed, and the one behind the dev
 * console ([DevConsoleHelper]) until that is turned on.
 */
class GeckoBrowserEngine(
    context: Context,
    settings: EngineSettings = EngineSettings(),
) : BrowserEngine {
    private val appContext = context.applicationContext

    private val trackingProtection = LiveTrackingProtection(settings.trackingProtection)

    private val darkPages = LiveDarkPages()

    private val deviceTheme = LiveDeviceTheme()

    private val installer =
        UBlockOriginInstaller(
            amo = HttpAmoClient(),
            store = SharedPreferencesInstallerStore(appContext),
            downloadDir = File(appContext.cacheDir, "extensions"),
            // The engine lives as long as the process; GeckoView's controller wants the main thread.
            scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate),
            ioDispatcher = Dispatchers.IO,
        )

    private val runtime: GeckoRuntime by lazy {
        val level = trackingProtection.level
        GeckoRuntime.create(appContext, runtimeSettings(EngineSettings(trackingProtection = level))).also { runtime ->
            trackingProtection.attach(startedWith = level) { changed ->
                GeckoContentBlocking.of(changed).applyTo(runtime.settings.contentBlocking)
            }
            installer.attach(GeckoExtensionHost(runtime.webExtensionController))
            iconHelper = PageIconHelper(runtime.webExtensionController)
            fitHelper = PageFitHelper(runtime.webExtensionController)
            iconLoader = PageIconLoader(GeckoIconFetcher(runtime), IsolatedSvgIconDrawer(appContext))
            imageLoader = PageImageLoader(GeckoImageFetcher(runtime))
            darkPages.attach(DarkPagesHelper(runtime)::apply)
            deviceTheme.attach { isDark -> runtime.configurationChanged(nightConfiguration(isDark)) }
            linkPreviewHelper = LinkPreviewHelper(runtime).also { it.set(linkPreviews) }
            pageFootHelper = PageFootHelper(runtime).also { it.set(measuresFootBars) }
            devConsoleHelper.start(runtime)
            runtime.activityDelegate = GeckoRuntime.ActivityDelegate { pending -> activities.start(pending) }
        }
    }

    // Set as the runtime starts, which every session waits for.
    private lateinit var iconHelper: PageIconHelper
    private lateinit var fitHelper: PageFitHelper
    private lateinit var iconLoader: PageIconLoader
    private lateinit var imageLoader: PageImageLoader
    private var linkPreviewHelper: LinkPreviewHelper? = null

    private var linkPreviews = LinkPreviews.Off

    private var pageFootHelper: PageFootHelper? = null
    private var measuresFootBars = false

    override fun setMeasuresFootBars(on: Boolean) {
        measuresFootBars = on
        pageFootHelper?.set(on)
    }

    private val activities = ActivityForwarder()

    private val privateSessions = PrivateSessions(MainScope())

    /** Android permissions the engine needs, shown by whichever session is on screen. */
    private val appPermissions = EngineRequestQueue<EnginePermissionRequest>()

    /** Which apps a followed link may open in (spec: Links open where Android sends them). */
    private val externalApps: ExternalApps by lazy { AndroidExternalApps(appContext) }

    override val info: EngineInfo = INFO

    /** Lazy like the runtime, which reading a permission starts. */
    private val geckoSitePermissions = GeckoSitePermissions(GeckoPermissionStore { runtime.storageController })

    override val sitePermissions: SitePermissions get() = geckoSitePermissions

    /** Lazy like the runtime, which its first use starts. */
    override val siteData: SiteDataStore =
        GeckoSiteDataStore(SiteDataHelper(runtime = { runtime })) { site, flags ->
            runtime.storageController.clearDataFromBaseDomain(site, flags).await()
        }

    /** Lazy like the runtime, which its first use starts. */
    override val translator: PageTranslator = GeckoTranslator(start = { runtime })

    private val devConsoleHelper = DevConsoleHelper()

    override val devConsole: DevConsoleBridge get() = devConsoleHelper

    private var capturePolicy: CapturePolicy? = null

    override val extensions: ExtensionManager get() = installer

    override fun createSession(
        isPrivate: Boolean,
        desktopMode: Boolean,
        isUnderBar: Boolean,
    ): EngineSession = newSession(isPrivate, desktopMode, isUnderBar)

    private var pagePlace: PagePlace? = null

    override fun expectPagesAt(place: PagePlace) {
        pagePlace = place
    }

    /** A session of its own, or, with [windowFor], the window a page's link to that address asked for. */
    private fun newSession(
        isPrivate: Boolean,
        desktopMode: Boolean,
        isUnderBar: Boolean = false,
        windowFor: String? = null,
    ): GeckoEngineSession {
        // Read first: starting the runtime sets the icon helper and the loaders.
        val runtime = runtime
        return GeckoEngineSession(
            appContext,
            runtime,
            isPrivate,
            desktopMode,
            externalApps,
            appPermissions,
            iconHelper,
            fitHelper,
            iconLoader,
            imageLoader,
            checkNotNull(linkPreviewHelper),
            checkNotNull(pageFootHelper),
            translator,
            privateSessions,
            // Looked up at each request, so sessions already open follow a change.
            capturePolicy = { url, private ->
                capturePolicy?.permissionsFor(url, private) ?: CapturePermissions()
            },
            storedChoice = geckoSitePermissions::choiceFor,
            place = { pagePlace },
            isUnderBar = isUnderBar,
            windowFor = windowFor,
            createWindow = { desktop, url -> newSession(isPrivate, desktop, windowFor = url) },
        )
    }

    override fun setCapturePolicy(policy: CapturePolicy?) {
        capturePolicy = policy
    }

    override fun setTrackingProtection(level: TrackingProtection) {
        trackingProtection.set(level)
    }

    override fun setDeviceTheme(isDark: Boolean) = deviceTheme.set(isDark)

    override fun setDarkPages(enabled: Boolean) {
        darkPages.update { it.copy(enabled = enabled) }
    }

    override fun setDarkPageSites(
        sites: Map<String, Boolean>,
        privateSites: Map<String, Boolean>,
    ) {
        darkPages.update { it.copy(sites = sites, privateSites = privateSites) }
    }

    override fun setDarkPagesPaused(paused: Boolean) {
        darkPages.update { it.copy(isPaused = paused) }
    }

    override fun setLinkPreviews(previews: LinkPreviews) {
        linkPreviews = previews
        linkPreviewHelper?.set(previews)
    }

    override fun setActivityLauncher(launcher: EngineActivityLauncher?) {
        activities.launcher = launcher
    }

    override fun releaseActivityLauncher(launcher: EngineActivityLauncher) {
        if (activities.launcher === launcher) activities.launcher = null
    }

    override suspend fun clearBrowsingData() {
        runtime.storageController.clearData(StorageController.ClearFlags.ALL).await()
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
                .withRenderBackendPerPage()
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

    /** Applies this level to a running engine's settings, which GeckoView applies to every session. */
    fun applyTo(settings: ContentBlocking.Settings) {
        settings
            .setAntiTracking(antiTracking)
            .setEnhancedTrackingProtectionLevel(etpLevel)
            .setStrictSocialTrackingProtection(strictSocialTracking)
            .setCookieBehavior(cookieBehavior)
    }
}

/**
 * The Tracking Protection level, which may change before and after the runtime starts. Until
 * [attach], [set] only remembers the level the runtime will start with; afterwards each
 * change goes to the runtime at once.
 */
internal class LiveTrackingProtection(
    initial: TrackingProtection,
) {
    @Volatile
    var level: TrackingProtection = initial
        private set

    private var apply: ((TrackingProtection) -> Unit)? = null

    @Synchronized
    fun set(level: TrackingProtection) {
        if (level == this.level) return
        this.level = level
        apply?.invoke(level)
    }

    /**
     * The runtime started with [startedWith] and takes later changes through [apply]. A
     * change made while it was starting is applied now.
     */
    @Synchronized
    fun attach(
        startedWith: TrackingProtection,
        apply: (TrackingProtection) -> Unit,
    ) {
        this.apply = apply
        if (level != startedWith) apply(level)
    }
}

/**
 * GeckoView's [GeckoRuntime.ActivityDelegate]: Gecko asks for an activity result (Google Play
 * services' passkey or security key sheet, for WebAuthn where Credential Manager does not
 * answer) and the visible activity's [launcher] starts it. Without a launcher, or when the
 * activity is cancelled or returns nothing, the result fails at once and the page's WebAuthn
 * call rejects instead of hanging.
 */
internal class ActivityForwarder {
    var launcher: EngineActivityLauncher? = null

    fun start(pending: PendingIntent): GeckoResult<Intent> {
        val current = launcher ?: return GeckoResult.fromException(IllegalStateException("No activity to start from"))
        val result = GeckoResult<Intent>()
        current.launch(pending.intentSender) { data ->
            if (data != null) result.complete(data) else result.completeExceptionally(ActivityCancelledException())
        }
        return result
    }
}

internal class ActivityCancelledException : Exception("The activity was cancelled or returned no result")
