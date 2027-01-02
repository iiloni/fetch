package org.iloni.fetch.ai

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.update
import org.iloni.fetch.core.data.ai.AiAccess
import org.iloni.fetch.core.data.ai.AiConnection
import org.iloni.fetch.core.data.ai.AiKeyUnreadableException
import org.iloni.fetch.core.data.ai.AiProvider
import org.iloni.fetch.core.data.ai.AiRepository
import org.iloni.fetch.core.data.ai.AiSettings
import java.io.IOException
import java.security.GeneralSecurityException

/** The AI providers' setup in memory, readable at once by the test. */
class FakeAiRepository(
    initial: AiSettings = AiSettings(),
) : AiRepository {
    override val settings = MutableStateFlow(initial)
    val keys = mutableMapOf<AiProvider, String>()
    var canEncrypt = true
    var canStore = true
    var canDecrypt = true

    private fun change(
        provider: AiProvider,
        change: (AiConnection) -> AiConnection,
    ) = settings.update {
        it.copy(connections = it.connections + (provider to change(it.connections.getValue(provider))))
    }

    override suspend fun setProvider(provider: AiProvider?) = settings.update { it.copy(provider = provider) }

    override suspend fun setAddress(address: String) {
        if (settings.value.connections
                .getValue(AiProvider.Compatible)
                .address == address
        ) {
            return
        }
        keys -= AiProvider.Compatible
        change(AiProvider.Compatible) { AiConnection(AiProvider.Compatible, address) }
    }

    override suspend fun setModel(
        provider: AiProvider,
        model: String,
    ) = change(provider) { it.copy(model = model) }

    override suspend fun setKey(
        provider: AiProvider,
        address: String,
        key: String,
    ) {
        if (!canEncrypt) throw GeneralSecurityException()
        if (!canStore) throw IOException()
        keys[provider] = key
        change(provider) { it.copy(hasKey = true) }
    }

    override suspend fun removeKey(provider: AiProvider) {
        keys -= provider
        change(provider) { it.copy(hasKey = false) }
    }

    override suspend fun acceptNotice(connection: AiConnection) =
        change(connection.provider) { it.copy(isNoticeAccepted = true) }

    override suspend fun access(provider: AiProvider): AiAccess {
        if (!canDecrypt) throw AiKeyUnreadableException()
        val connection = settings.value.connections.getValue(provider)
        return AiAccess(provider, connection.address, connection.model, keys[provider])
    }

    companion object {
        /** With Anthropic set up, all but for the notice. */
        fun ready(isNoticeAccepted: Boolean = false) =
            FakeAiRepository().apply {
                keys[AiProvider.Anthropic] = "test-key"
                change(AiProvider.Anthropic) {
                    it.copy(model = "m-1", hasKey = true, isNoticeAccepted = isNoticeAccepted)
                }
                settings.update { it.copy(provider = AiProvider.Anthropic) }
            }
    }
}

/** A provider that answers with [answers], one after the other, and keeps what it was asked. */
class FakeAiClient : AiClient {
    var answers = listOf(AiAnswer("* First"), AiAnswer("* First\n* Second", AiEnd.Complete))

    /** Instead of an answer, or after the part of it that is there. */
    var problem: AiProblem? = null

    /** Holds back the last answer until it completes. */
    var gate: CompletableDeferred<Unit>? = null
    var list = listOf(AiModel("m-1", "Model One"), AiModel("m-2", "Model Two"))
    val asked = mutableListOf<Pair<AiAccess, AiRequest>>()

    override fun ask(
        access: AiAccess,
        request: AiRequest,
    ): Flow<AiAnswer> =
        flow {
            asked += access to request
            answers.forEachIndexed { index, answer ->
                if (index == answers.lastIndex) {
                    gate?.await()
                    problem?.let { throw AiException(it) }
                }
                emit(answer)
            }
        }

    override suspend fun models(access: AiAccess): List<AiModel> {
        problem?.let { throw AiException(it) }
        return list
    }
}
