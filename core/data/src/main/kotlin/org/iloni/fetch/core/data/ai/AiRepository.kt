package org.iloni.fetch.core.data.ai

import kotlinx.coroutines.flow.Flow

/** Who answers, by the interface they speak. Stored by name. */
enum class AiProvider(
    /** Where its requests go, or null where the user says so. */
    val address: String?,
) {
    Anthropic("https://api.anthropic.com"),
    Gemini("https://generativelanguage.googleapis.com"),

    /** OpenAI's Chat Completions, which many services and programs such as Ollama offer too. */
    Compatible(null),
}

/** What the user set up for one [provider]. Whether there is a key is all that it says about it. */
data class AiConnection(
    val provider: AiProvider,
    /** Where its requests go, or empty until the user has said. */
    val address: String = provider.address.orEmpty(),
    val model: String = "",
    val hasKey: Boolean = false,
    /** Whether the user has been told what is sent to this address, and went on. */
    val isNoticeAccepted: Boolean = false,
) {
    /** Whether there is all that a request needs. Programs on the user's own network often take no key. */
    val isReady: Boolean
        get() = address.isNotEmpty() && model.isNotEmpty() && (hasKey || provider == AiProvider.Compatible)

    /** Whether both send the same things to the same place. */
    fun isSameAs(other: AiConnection): Boolean =
        provider == other.provider && address == other.address && model == other.model
}

/** The connection in use, if any, and what is set up for each provider. */
data class AiSettings(
    val provider: AiProvider? = null,
    val connections: Map<AiProvider, AiConnection> = AiProvider.entries.associateWith { AiConnection(it) },
) {
    val current: AiConnection? get() = provider?.let(connections::get)
}

/** What one request needs, read at once so that the key and the address belong together. */
class AiAccess(
    val provider: AiProvider,
    val address: String,
    val model: String,
    val key: String?,
) {
    /** Without the key, whatever it ends up in. */
    override fun toString(): String = "AiAccess($provider, $model)"
}

/** The key that is stored cannot be read any more, such as after Android lost its own. It has to be entered again. */
class AiKeyUnreadableException : Exception("The stored key cannot be read")

/**
 * The user's own AI providers (spec: AI). Each keeps its setup while another is in use. A key is encrypted
 * with Android's keystore, for the address it was entered for, and leaves here only in [access].
 */
interface AiRepository {
    val settings: Flow<AiSettings>

    /** Uses [provider], or none at all. */
    suspend fun setProvider(provider: AiProvider?)

    /** Where [AiProvider.Compatible] is. Another address than before has no key, no model and no notice yet. */
    suspend fun setAddress(address: String)

    suspend fun setModel(
        provider: AiProvider,
        model: String,
    )

    /**
     * Stores [key] for [provider] at [address], and nothing if that is no longer where it is. Throws if
     * Android cannot encrypt it.
     */
    suspend fun setKey(
        provider: AiProvider,
        address: String,
        key: String,
    )

    suspend fun removeKey(provider: AiProvider)

    /** The user knows what is sent to [connection]'s address. */
    suspend fun acceptNotice(connection: AiConnection)

    /**
     * What a request to [provider] needs now, whatever of it is missing, with its key in the clear: for that request alone, to
     * [AiAccess.address] alone. Throws [AiKeyUnreadableException].
     */
    suspend fun access(provider: AiProvider): AiAccess
}
