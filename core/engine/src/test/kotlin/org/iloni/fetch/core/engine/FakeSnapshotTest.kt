package org.iloni.fetch.core.engine

import kotlinx.coroutines.test.runTest
import org.iloni.fetch.core.engine.testing.FakeEngineSession
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class FakeSnapshotTest {
    @Test
    fun aSnapshotBringsBackEvenAPrivateSessionsHistory() =
        runTest {
            val session = FakeEngineSession(isPrivate = true)
            assertNull("nothing to reopen yet", session.snapshot())
            session.loadUrl("https://one.example/")
            session.loadUrl("https://two.example/")
            assertNull("a private session has no form that could be written down", session.saveState())
            val snapshot = session.snapshot()!!
            session.close()

            val reopened = FakeEngineSession(isPrivate = true)
            assertTrue(reopened.restore(snapshot))
            assertEquals("https://two.example/", reopened.state.value.url)
            assertTrue(reopened.state.value.canGoBack)
        }
}
