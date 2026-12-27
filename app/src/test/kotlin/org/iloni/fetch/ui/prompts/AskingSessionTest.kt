package org.iloni.fetch.ui.prompts

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.iloni.fetch.core.engine.EnginePromptRequest
import org.iloni.fetch.core.engine.EngineSession
import org.iloni.fetch.core.engine.testing.FakeBrowserEngine
import org.iloni.fetch.core.engine.testing.FakeEngineSession
import org.junit.Assert.assertSame
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** One page at a time asks, though up to three are on screen. */
@RunWith(AndroidJUnit4::class)
class AskingSessionTest {
    @get:Rule
    val compose = createComposeRule()

    private val engine = FakeBrowserEngine()

    private fun session() = engine.createSession(isPrivate = false, desktopMode = false).let { engine.session }

    private fun FakeEngineSession.ask() = showPrompt(EnginePromptRequest.Alert("", "Hello", onDismiss = {}))

    @Test
    fun theFirstToAskKeepsTheWordUntilItIsAnswered() {
        val left = session()
        val right = session()
        var focused by mutableStateOf(left)
        var asking: EngineSession? = null
        compose.setContent { asking = rememberAskingSession(focused, if (focused === left) right else left) }
        compose.runOnIdle { assertSame("with nothing asked, the focused page", left, asking) }

        val request = right.ask()
        compose.runOnIdle { assertSame(right, asking) }
        left.ask()
        compose.runOnIdle { assertSame(right, asking) }
        focused = right
        compose.runOnIdle { assertSame(right, asking) }
        focused = left

        request.dismiss()
        compose.runOnIdle { assertSame("then the other's turn", left, asking) }
    }

    @Test
    fun aPageUnderAFloatingTabHasItsTurnToo() {
        val (floating, stage, companion) = List(3) { session() }
        var asking: EngineSession? = null
        compose.setContent { asking = rememberAskingSession(floating, stage, companion) }
        val request = companion.ask()
        compose.runOnIdle { assertSame(companion, asking) }
        request.dismiss()
        compose.runOnIdle { assertSame("with nothing asked, the focused page", floating, asking) }
    }
}
