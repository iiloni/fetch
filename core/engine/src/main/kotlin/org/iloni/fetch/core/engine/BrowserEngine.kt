package org.iloni.fetch.core.engine

/**
 * The browser engine as the rest of the app sees it. GeckoView is the only implementation
 * (ADR 0001); keeping its types inside `:core:engine` lets the UI and data layers be built
 * and tested without it.
 */
interface BrowserEngine {
    /** Static facts about the engine. Reading them never starts the engine. */
    val info: EngineInfo

    /**
     * Opens a session. A private session keeps its cookies, storage and history apart
     * from regular ones and leaves nothing behind once it closes.
     */
    fun createSession(isPrivate: Boolean = false): EngineSession
}

data class EngineInfo(
    val name: String,
    val version: String,
)

interface EngineSession : AutoCloseable {
    val isPrivate: Boolean

    fun load(url: String)

    override fun close()
}

/** Tracking Protection levels the engine applies to every session (spec: Privacy). */
enum class TrackingProtection {
    /** Blocks known trackers without breaking sites; the default. */
    Standard,

    /** Also blocks tracking content and fingerprinters; may break some sites. */
    Strict,
}

data class EngineSettings(
    val trackingProtection: TrackingProtection = TrackingProtection.Standard,
)
