package org.iloni.fetch.core.engine.gecko

import android.Manifest
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancel
import org.iloni.fetch.core.engine.CapturePermissions
import org.iloni.fetch.core.engine.EnginePermissionRequest
import org.iloni.fetch.core.engine.EngineRequestQueue
import org.iloni.fetch.core.engine.SitePermissionChoice
import org.iloni.fetch.core.engine.SitePermissionKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.mozilla.geckoview.GeckoSession.PermissionDelegate
import org.mozilla.geckoview.GeckoSession.PermissionDelegate.ContentPermission
import org.mozilla.geckoview.GeckoSession.PermissionDelegate.MediaSource

/** Hosts are parsed with Android's `Uri`, so this runs on Robolectric. */
@RunWith(AndroidJUnit4::class)
class GeckoPermissionDelegateTest {
    private val queue = EngineRequestQueue<EnginePermissionRequest>()

    /** Android permission requests, which every session shares. */
    private val appQueue = EngineRequestQueue<EnginePermissionRequest>()
    private val held = mutableSetOf<String>()
    private var pageUrl = "https://news.example/article"

    private fun delegate(isPrivate: Boolean = false) =
        GeckoPermissionDelegate(
            isPrivate,
            queue,
            appQueue,
            { url, private -> captures[url to private] ?: CapturePermissions() },
            CoroutineScope(Dispatchers.Unconfined),
            { question ->
                questions += question
                stored
            },
            { pageUrl },
        ) { it in held }

    /** What Gecko has stored for whatever is asked, and what was looked up. */
    private var stored = SitePermissionChoice.Ask
    private val questions = mutableListOf<PermissionQuestion>()

    /** What each site may do with the camera and microphone, by address and private browsing. */
    private val captures = mutableMapOf<Pair<String, Boolean>, CapturePermissions>()

    private class RecordingCallback {
        var answers = mutableListOf<Boolean>()

        fun answer(granted: Boolean) {
            answers += granted
        }
    }

    @Test
    fun androidPermissionsFetchHoldsAreGrantedWithoutAsking() {
        held += Manifest.permission.CAMERA
        val callback = RecordingCallback()

        delegate().requestAndroidPermissions(listOf(Manifest.permission.CAMERA), callback::answer)

        assertEquals(listOf(true), callback.answers)
        assertNull(appQueue.current.value)
    }

    @Test
    fun missingAndroidPermissionsAreAskedForAndAnswered() {
        held += Manifest.permission.CAMERA
        val callback = RecordingCallback()

        delegate().requestAndroidPermissions(
            listOf(Manifest.permission.CAMERA, Manifest.permission.RECORD_AUDIO),
            callback::answer,
        )
        val request = appQueue.current.value as EnginePermissionRequest.AndroidPermissions
        assertEquals(listOf(Manifest.permission.RECORD_AUDIO), request.permissions)

        request.onResult(mapOf(Manifest.permission.RECORD_AUDIO to true))
        assertEquals(listOf(true), callback.answers)
        assertNull(appQueue.current.value)
    }

    @Test
    fun androidPermissionsAreRejectedWhenAnyIsRefusedOrTheQueueCloses() {
        val refused = RecordingCallback()
        delegate().requestAndroidPermissions(
            listOf(Manifest.permission.CAMERA, Manifest.permission.RECORD_AUDIO),
            refused::answer,
        )
        (appQueue.current.value as EnginePermissionRequest.AndroidPermissions).onResult(
            mapOf(Manifest.permission.CAMERA to true, Manifest.permission.RECORD_AUDIO to false),
        )
        assertEquals(listOf(false), refused.answers)

        val closed = RecordingCallback()
        delegate().requestAndroidPermissions(listOf(Manifest.permission.CAMERA), closed::answer)
        appQueue.dismissAll()
        assertEquals(listOf(false), closed.answers)
    }

    @Test
    fun aBlockedSiteNeverBringsUpAndroidsDialog() {
        captures[pageUrl to false] = CapturePermissions(camera = SitePermissionChoice.Block)
        val camera = RecordingCallback()
        delegate().requestAppPermissions(listOf(Manifest.permission.CAMERA), camera::answer)
        assertEquals(listOf(false), camera.answers)
        assertNull(appQueue.current.value)

        delegate().requestAppPermissions(listOf(Manifest.permission.RECORD_AUDIO), RecordingCallback()::answer)
        assertTrue("only what is blocked", appQueue.current.value is EnginePermissionRequest.AndroidPermissions)
    }

    @Test
    fun approximateLocationStandsInForPrecise() {
        val chosen = RecordingCallback()
        delegate().requestAndroidPermissions(listOf(Manifest.permission.ACCESS_FINE_LOCATION), chosen::answer)
        (appQueue.current.value as EnginePermissionRequest.AndroidPermissions).onResult(
            mapOf(
                Manifest.permission.ACCESS_FINE_LOCATION to false,
                Manifest.permission.ACCESS_COARSE_LOCATION to true,
            ),
        )
        assertEquals(listOf(true), chosen.answers)

        // Already holding approximate location, Fetch does not ask again.
        held += Manifest.permission.ACCESS_COARSE_LOCATION
        val again = RecordingCallback()
        delegate().requestAndroidPermissions(listOf(Manifest.permission.ACCESS_FINE_LOCATION), again::answer)
        assertEquals(listOf(true), again.answers)
        assertNull(appQueue.current.value)
    }

    @Test
    fun androidPermissionsNeverWaitInATabsOwnQueue() {
        delegate().requestAndroidPermissions(listOf(Manifest.permission.CAMERA), RecordingCallback()::answer)

        assertNull(queue.current.value)
        assertTrue(appQueue.current.value is EnginePermissionRequest.AndroidPermissions)
    }

    @Test
    fun aSitePermissionIsAskedAndAllowingIsRemembered() {
        held += Manifest.permission.ACCESS_FINE_LOCATION
        val answers = mutableListOf<Int>()
        delegate().requestContentPermission(
            PermissionDelegate.PERMISSION_GEOLOCATION,
            "https://maps.example/route",
            thirdPartyOrigin = "https://maps.example",
            privateMode = false,
        ) { answers += it }

        val request = queue.current.value as EnginePermissionRequest.ContentPermission
        assertEquals("maps.example", request.host)
        assertEquals(setOf(SitePermissionKind.Location), request.kinds)
        assertFalse(request.isPrivate)
        assertNull(request.thirdPartyHost)

        request.answer(true)
        assertEquals(listOf(ContentPermission.VALUE_ALLOW), answers)
    }

    @Test
    fun denyingOrClosingAsksAgainNextTime() {
        val answers = mutableListOf<Int>()
        repeat(2) {
            delegate().requestContentPermission(
                PermissionDelegate.PERMISSION_PERSISTENT_STORAGE,
                "https://a.example/",
                null,
                false,
            ) {
                answers += it
            }
        }
        (queue.current.value as EnginePermissionRequest.ContentPermission).answer(false)
        queue.dismissAll()

        assertEquals(listOf(ContentPermission.VALUE_PROMPT, ContentPermission.VALUE_PROMPT), answers)
    }

    @Test
    fun privateTabsAreMarkedSoTheDialogCanSaySo() {
        delegate(
            isPrivate = true,
        ).requestContentPermission(PermissionDelegate.PERMISSION_GEOLOCATION, "https://a.example/", null, false) {
        }
        assertTrue((queue.current.value as EnginePermissionRequest.ContentPermission).isPrivate)
        queue.dismissAll()

        // Gecko's own flag is honored too.
        delegate().requestContentPermission(
            PermissionDelegate.PERMISSION_GEOLOCATION,
            "https://a.example/",
            null,
            true,
        ) {}
        assertTrue((queue.current.value as EnginePermissionRequest.ContentPermission).isPrivate)
    }

    @Test
    fun storageAccessNamesThePageAndTheEmbeddedSite() {
        // Gecko names only the embedded site for storage access, in both fields.
        delegate().requestContentPermission(
            PermissionDelegate.PERMISSION_STORAGE_ACCESS,
            "https://comments.example/frame",
            thirdPartyOrigin = "https://comments.example",
            privateMode = false,
        ) {}
        val request = queue.current.value as EnginePermissionRequest.ContentPermission
        assertEquals(setOf(SitePermissionKind.StorageAccess), request.kinds)
        assertEquals("news.example", request.host)
        assertEquals("comments.example", request.thirdPartyHost)
    }

    @Test
    fun policyAnswersWhatIsNotAskedWithoutADialog() {
        val answers = mutableListOf<Int>()
        listOf(
            PermissionDelegate.PERMISSION_AUTOPLAY_INAUDIBLE,
            PermissionDelegate.PERMISSION_AUTOPLAY_AUDIBLE,
            PermissionDelegate.PERMISSION_DESKTOP_NOTIFICATION,
            PermissionDelegate.PERMISSION_XR,
            PermissionDelegate.PERMISSION_TRACKING,
        ).forEach { permission ->
            delegate().requestContentPermission(permission, "https://a.example/", null, false) { answers += it }
        }

        assertNull(queue.current.value)
        assertEquals(
            listOf(
                ContentPermission.VALUE_ALLOW,
                ContentPermission.VALUE_PROMPT,
                ContentPermission.VALUE_PROMPT,
                ContentPermission.VALUE_PROMPT,
                ContentPermission.VALUE_PROMPT,
            ),
            answers,
        )
    }

    @Test
    fun everyUserJudgedPermissionIsAsked() {
        mapOf(
            PermissionDelegate.PERMISSION_GEOLOCATION to SitePermissionKind.Location,
            PermissionDelegate.PERMISSION_PERSISTENT_STORAGE to SitePermissionKind.PersistentStorage,
            PermissionDelegate.PERMISSION_MEDIA_KEY_SYSTEM_ACCESS to SitePermissionKind.ProtectedMedia,
            PermissionDelegate.PERMISSION_STORAGE_ACCESS to SitePermissionKind.StorageAccess,
            PermissionDelegate.PERMISSION_LOCAL_NETWORK_ACCESS to SitePermissionKind.LocalNetwork,
            PermissionDelegate.PERMISSION_LOCAL_DEVICE_ACCESS to SitePermissionKind.LocalDevice,
        ).forEach { (permission, kind) ->
            assertEquals(ContentPolicy.Ask(kind), contentPermissionPolicy(permission))
        }
    }

    @Test
    fun mediaPicksTheFirstCameraAndMicrophone() {
        val pick =
            pickMediaSources(
                video = listOf(MediaSource.SOURCE_CAMERA, MediaSource.SOURCE_CAMERA),
                audio = listOf(MediaSource.SOURCE_MICROPHONE),
            ) { it }
        assertEquals(setOf(SitePermissionKind.Camera, SitePermissionKind.Microphone), pick?.kinds)

        val audioOnly = pickMediaSources(emptyList(), listOf(MediaSource.SOURCE_MICROPHONE)) { it }
        assertEquals(setOf(SitePermissionKind.Microphone), audioOnly?.kinds)
        assertNull(audioOnly?.video)
    }

    @Test
    fun mediaRefusesScreensAndHalfRequests() {
        assertNull(pickMediaSources(listOf(MediaSource.SOURCE_SCREEN), emptyList<Int>()) { it })
        assertNull(pickMediaSources(listOf(MediaSource.SOURCE_SCREEN), listOf(MediaSource.SOURCE_MICROPHONE)) { it })
        assertNull(pickMediaSources(emptyList<Int>(), emptyList()) { it })
    }

    private val call = setOf(SitePermissionKind.Camera, SitePermissionKind.Microphone)

    private fun capture(
        kinds: Set<SitePermissionKind>,
        uri: String = pageUrl,
        isPrivate: Boolean = false,
    ): List<Boolean> =
        mutableListOf<Boolean>().also { answers ->
            delegate(isPrivate).requestCapture(uri, kinds) {
                answers +=
                    it
            }
        }

    @Test
    fun aSiteWithoutAChoiceIsAskedAboutEachCapture() {
        assertTrue(capture(call).isEmpty())
        val request = queue.current.value as EnginePermissionRequest.ContentPermission
        assertEquals("news.example", request.host)
        assertEquals(call, request.kinds)
    }

    @Test
    fun aChosenCaptureIsAnsweredWithoutAsking() {
        captures[pageUrl to false] = CapturePermissions(SitePermissionChoice.Allow, SitePermissionChoice.Block)
        assertEquals(listOf(true), capture(setOf(SitePermissionKind.Camera)))
        assertEquals(listOf(false), capture(setOf(SitePermissionKind.Microphone)))
        assertEquals("a call needs both", listOf(false), capture(call))
        assertNull(queue.current.value)
    }

    @Test
    fun anAllowedCameraStillAsksForACallsMicrophone() {
        captures[pageUrl to false] = CapturePermissions(camera = SitePermissionChoice.Allow)
        assertTrue(capture(call).isEmpty())
        assertTrue(queue.current.value is EnginePermissionRequest.ContentPermission)
    }

    @Test
    fun aRegularCaptureChoiceSaysNothingInPrivateBrowsing() {
        captures[pageUrl to false] = CapturePermissions(SitePermissionChoice.Allow, SitePermissionChoice.Allow)
        assertTrue(capture(call, isPrivate = true).isEmpty())
        assertTrue(queue.current.value is EnginePermissionRequest.ContentPermission)
    }

    @Test
    fun anEmbeddedSiteIsHeldToThePagesChoiceToo() {
        val frame = "https://frame.example/"
        val camera = setOf(SitePermissionKind.Camera)
        captures[pageUrl to false] = CapturePermissions(camera = SitePermissionChoice.Allow)
        assertTrue("the page's own camera is not the frame's", capture(camera, frame).isEmpty())

        captures[frame to false] = CapturePermissions(camera = SitePermissionChoice.Allow)
        assertEquals(listOf(true), capture(camera, frame))

        captures[pageUrl to false] = CapturePermissions(camera = SitePermissionChoice.Block)
        assertEquals(listOf(false), capture(camera, frame))
    }

    private fun location(isPrivate: Boolean = false): List<Int> =
        mutableListOf<Int>().also { answers ->
            delegate(isPrivate).requestContentPermission(
                PermissionDelegate.PERMISSION_GEOLOCATION,
                "https://maps.example/",
                null,
                isPrivate,
            ) { answers += it }
        }

    @Test
    fun aStoredAnswerIsGivenBackWithoutAsking() {
        // Gecko asks for location whatever it has stored, and stores the reply over it.
        held += Manifest.permission.ACCESS_FINE_LOCATION
        stored = SitePermissionChoice.Block
        assertEquals(listOf(ContentPermission.VALUE_DENY), location())
        stored = SitePermissionChoice.Allow
        assertEquals(listOf(ContentPermission.VALUE_ALLOW), location(isPrivate = true))
        assertNull(queue.current.value)
        assertEquals(
            listOf(false, true).map { PermissionQuestion("https://maps.example/", SitePermissionKind.Location, it) },
            questions,
        )
    }

    @Test
    fun refusingAndroidsLocationPermissionLeavesTheSiteToAskAgain() {
        val answers = location()
        (queue.current.value as EnginePermissionRequest.ContentPermission).answer(true)
        val android = appQueue.current.value as EnginePermissionRequest.AndroidPermissions
        assertTrue("Android is asked before the site is allowed", answers.isEmpty())
        android.onResult(mapOf(Manifest.permission.ACCESS_FINE_LOCATION to false))
        assertEquals("not blocked for good", listOf(ContentPermission.VALUE_PROMPT), answers)
    }

    @Test
    fun closingWhileTheStoredAnswerIsReadStillAnswers() {
        val scope = CoroutineScope(Dispatchers.Unconfined)
        val delegate =
            GeckoPermissionDelegate(
                false,
                queue,
                appQueue,
                { _, _ -> CapturePermissions() },
                scope,
                { awaitCancellation() },
                { pageUrl },
            ) { true }
        val answers = mutableListOf<Int>()
        delegate.requestContentPermission(PermissionDelegate.PERMISSION_GEOLOCATION, pageUrl, null, false) {
            answers += it
        }
        assertTrue(answers.isEmpty())
        scope.cancel()
        assertEquals(listOf(ContentPermission.VALUE_PROMPT), answers)
    }
}
