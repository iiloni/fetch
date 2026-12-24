package org.iloni.fetch.images

import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.core.net.toUri
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runTest
import org.iloni.fetch.core.engine.DownloadRequest
import org.iloni.fetch.core.engine.ImageProblem
import org.iloni.fetch.core.engine.PageImage
import org.iloni.fetch.core.engine.PageImageResult
import org.iloni.fetch.core.engine.testing.FakeEngineSession
import org.iloni.fetch.downloads.TestBody
import org.iloni.fetch.downloads.TestFileTypes
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class ImageActionsTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val downloads = mutableListOf<DownloadRequest>()
    private val copied = mutableListOf<HeldImage>()
    private val notices = mutableListOf<ImageNotice>()
    private val body = TestBody("picture")

    private fun TestScope.actions(): ImageActions {
        val scope = CoroutineScope(backgroundScope.coroutineContext + UnconfinedTestDispatcher(testScheduler))
        val handover =
            ImageHandover(context, io = Dispatchers.Unconfined, types = TestFileTypes, addressOf = Uri::fromFile)
        return ImageActions(scope, handover, { copied += it }, { downloads += it }).also { actions ->
            scope.launch { actions.notices.collect { notices += it } }
        }
    }

    private fun session(isPrivate: Boolean = false) =
        FakeEngineSession(isPrivate).also {
            it.images[IMAGE.url] =
                PageImageResult.Loaded(
                    DownloadRequest(IMAGE.url, "cat.png", "image/png", isPrivate = isPrivate, body = body),
                )
        }

    @After
    fun forget() = PrivateImages.clear()

    @Test
    fun savingIsADownload() =
        runTest {
            actions().save(session(), IMAGE)
            assertSame("the bytes that came are the ones saved", body, downloads.single().body)
            assertTrue(notices.isEmpty())
            assertTrue(copied.isEmpty())
        }

    @Test
    fun aPrivateTabsPictureStaysPrivate() =
        runTest {
            val actions = actions()
            actions.copy(session(isPrivate = true), IMAGE)
            assertTrue(copied.single().isPrivate)
            assertEquals(listOf(ImageNotice.Copied), notices)
        }

    @Test
    fun aShareWaitsForTheScreenButNotForAnotherTab() =
        runTest {
            val actions = actions()
            actions.share(session(), IMAGE, "one")
            actions.onShown(setOf("one"))
            val image = actions.share.value!!
            actions.finishShare(image)
            assertNull(actions.share.value)

            actions.share(session(), IMAGE, "one")
            assertNotNull(actions.share.value)
            actions.onShown(setOf("two"))
            assertNull(actions.share.value)

            val slow = session().apply { imageGate = CompletableDeferred() }
            actions.share(slow, IMAGE, "two")
            actions.onShown(setOf("three"))
            slow.imageGate!!.complete(Unit)
            assertNull("it is not on its way any more", actions.share.value)
        }

    @Test
    fun aShareIsKeptWhileItsTabIsInEitherPane() =
        runTest {
            val actions = actions()
            val slow = session().apply { imageGate = CompletableDeferred() }
            actions.share(slow, IMAGE, "one")
            actions.onShown(setOf("two", "one"))
            slow.imageGate!!.complete(Unit)
            assertNotNull(actions.share.value)
        }

    @Test
    fun clearingBrowsingDataCallsOffWhatIsOnItsWay() =
        runTest {
            val actions = actions()
            val slow = session().apply { imageGate = CompletableDeferred() }
            actions.copy(slow, IMAGE)
            actions.clear()
            slow.imageGate!!.complete(Unit)
            assertTrue(copied.isEmpty())

            actions.share(session(), IMAGE, "one")
            assertNotNull(actions.share.value)
            actions.clear()
            assertNull("its file is gone", actions.share.value)

            val private = session(isPrivate = true).apply { imageGate = CompletableDeferred() }
            actions.copy(private, IMAGE)
            actions.clear()
            private.imageGate!!.complete(Unit)
            assertTrue("it has no file", copied.single().isPrivate)
        }

    @Test
    fun aCopyOutlivesTheTabShowing() =
        runTest {
            val actions = actions()
            val slow = session().apply { imageGate = CompletableDeferred() }
            actions.copy(slow, IMAGE)
            actions.onShown(setOf("two"))
            slow.imageGate!!.complete(Unit)
            assertEquals(1, copied.size)
        }

    @Test
    fun privateBrowsingsEndCallsOffWhatIsOnItsWay() =
        runTest {
            val actions = actions()
            val slow = session(isPrivate = true).apply { imageGate = CompletableDeferred() }
            actions.copy(slow, IMAGE)
            actions.save(slow, IMAGE)
            actions.forgetPrivate()
            slow.imageGate!!.complete(Unit)
            assertTrue(copied.isEmpty())
            assertTrue(downloads.isEmpty())

            actions.share(session(isPrivate = true), IMAGE, "one")
            assertNotNull(actions.share.value)
            actions.forgetPrivate()
            assertNull(actions.share.value)
        }

    @Test
    fun aLaterCopyTakesTheEarlierOnesPlace() =
        runTest {
            val actions = actions()
            val slow = session().apply { imageGate = CompletableDeferred() }
            actions.copy(slow, IMAGE)
            actions.copy(session(), IMAGE)
            slow.imageGate!!.complete(Unit)
            assertEquals(1, copied.size)
        }

    @Test
    fun whatTakesLongOrFailsIsSaid() =
        runTest {
            val actions = actions()
            val slow = session().apply { imageGate = CompletableDeferred() }
            slow.images[IMAGE.url] = PageImageResult.Failed(ImageProblem.NotAnImage)
            actions.save(slow, IMAGE)
            assertTrue(notices.isEmpty())
            advanceTimeBy(1_100)
            slow.imageGate!!.complete(Unit)
            assertEquals(listOf(ImageNotice.Loading, ImageNotice.Failed(ImageProblem.NotAnImage)), notices)
            assertTrue(downloads.isEmpty())
        }

    @Test
    fun aSharedPictureCanBeReadAndNothingMore() {
        val image = HeldImage("content://org.example/1".toUri(), "cat.png", "image/png", isPrivate = false)
        val chooser = shareImageIntent(context, image)

        @Suppress("DEPRECATION")
        val send = chooser.getParcelableExtra<Intent>(Intent.EXTRA_INTENT)!!
        assertEquals("image/png", send.type)
        assertEquals(Intent.FLAG_GRANT_READ_URI_PERMISSION, send.flags and GRANTS)
        assertEquals(image.uri, send.clipData!!.getItemAt(0).uri)
        assertNull("not its address", send.getStringExtra(Intent.EXTRA_TEXT))
    }

    @Test
    fun aCopiedPictureIsSensitiveOnlyFromAPrivateTab() {
        val clipboard = context.getSystemService(ClipboardManager::class.java)
        for (isPrivate in listOf(true, false)) {
            copyImage(context, HeldImage("content://org.example/1".toUri(), "cat.png", "image/png", isPrivate))
            val clip = clipboard.primaryClip!!
            assertEquals("image/png", clip.description.getMimeType(0))
            assertEquals("content://org.example/1".toUri(), clip.getItemAt(0).uri)
            val extras = clip.description.extras
            assertEquals(isPrivate, extras?.getBoolean(ClipDescription.EXTRA_IS_SENSITIVE) == true)
        }
    }

    private companion object {
        val IMAGE = PageImage("https://example.com/cat.png", pageUrl = "https://example.com/")
        const val GRANTS =
            Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION or
                Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION or Intent.FLAG_GRANT_PREFIX_URI_PERMISSION
    }
}
