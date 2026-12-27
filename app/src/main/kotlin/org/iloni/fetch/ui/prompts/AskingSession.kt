package org.iloni.fetch.ui.prompts

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import org.iloni.fetch.core.engine.EngineSession

/**
 * The one session of those [onScreen] whose requests to answer now: several pages show at once (a
 * peek or a floating tab over a split view), and only one may ask at a time. The first that asks, in the order given,
 * keeps the word until it has its answer, wherever the focus goes meanwhile: a system picker may be
 * open for it. While none asks it is the first one.
 */
@Composable
internal fun rememberAskingSession(vararg onScreen: EngineSession?): EngineSession? {
    val sessions = onScreen.filterNotNull().distinct()
    var asking by remember { mutableStateOf<EngineSession?>(null) }
    LaunchedEffect(sessions) {
        while (true) {
            asking?.takeIf { it in sessions }?.isAsking()?.first { !it }
            asking = null
            if (sessions.isEmpty()) return@LaunchedEffect
            asking =
                combine(
                    sessions.map { it.isAsking() },
                ) { asks -> asks.indexOf(true) }.first { it >= 0 }.let(sessions::get)
        }
    }
    return asking?.takeIf { it in sessions } ?: sessions.firstOrNull()
}

private fun EngineSession.isAsking(): Flow<Boolean> =
    combine(prompt, permissionRequest) { prompt, permission -> prompt != null || permission != null }
