package org.iloni.fetch.core.data.ai

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.stringPreferencesKey
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import java.io.IOException
import java.security.GeneralSecurityException
import java.security.ProviderException

/** [AiRepository] in a file of its own, so that nothing that reads the app's settings has the keys at hand. */
internal class DataStoreAiRepository(
    private val store: DataStore<Preferences>,
    private val cipher: KeyCipher = AesKeyCipher(),
    private val io: CoroutineDispatcher = Dispatchers.IO,
) : AiRepository {
    override val settings: Flow<AiSettings> =
        store.data
            .catch { error -> if (error is IOException) emit(emptyPreferences()) else throw error }
            .map { it.toSettings() }
            .distinctUntilChanged()

    override suspend fun setProvider(provider: AiProvider?) {
        store.edit { if (provider == null) it.remove(PROVIDER) else it[PROVIDER] = provider.name }
    }

    override suspend fun setAddress(address: String) {
        store.edit {
            if (it[ADDRESS].orEmpty() == address) return@edit
            it[ADDRESS] = address
            it.remove(keyOf(AiProvider.Compatible))
            it.remove(modelOf(AiProvider.Compatible))
            it.remove(noticeOf(AiProvider.Compatible))
        }
    }

    override suspend fun setModel(
        provider: AiProvider,
        model: String,
    ) {
        store.edit { it[modelOf(provider)] = model }
    }

    override suspend fun setKey(
        provider: AiProvider,
        address: String,
        key: String,
    ) {
        val encrypted =
            withContext(io) {
                try {
                    cipher.encrypt(key, purposeOf(provider, address))
                } catch (error: ProviderException) {
                    throw GeneralSecurityException(error)
                }
            }
        store.edit { if (it.addressOf(provider) == address) it[keyOf(provider)] = encrypted }
    }

    override suspend fun removeKey(provider: AiProvider) {
        store.edit { it.remove(keyOf(provider)) }
    }

    override suspend fun acceptNotice(connection: AiConnection) {
        store.edit {
            if (it.addressOf(connection.provider) == connection.address) it[noticeOf(connection.provider)] = true
        }
    }

    override suspend fun access(provider: AiProvider): AiAccess {
        val stored =
            try {
                store.data.first()
            } catch (_: IOException) {
                throw AiKeyUnreadableException()
            }
        val address = stored.addressOf(provider)
        val key =
            stored[keyOf(provider)]?.let { encrypted ->
                withContext(io) {
                    try {
                        cipher.decrypt(encrypted, purposeOf(provider, address))
                    } catch (_: GeneralSecurityException) {
                        throw AiKeyUnreadableException()
                    } catch (_: IOException) {
                        throw AiKeyUnreadableException()
                    } catch (_: ProviderException) {
                        // The keystore itself failed, which it says without being checked.
                        throw AiKeyUnreadableException()
                    }
                }
            }
        return AiAccess(provider, address, stored[modelOf(provider)].orEmpty(), key)
    }

    private fun Preferences.toSettings() =
        AiSettings(
            provider = AiProvider.entries.find { it.name == this[PROVIDER] },
            connections =
                AiProvider.entries.associateWith {
                    AiConnection(
                        provider = it,
                        address = addressOf(it),
                        model = this[modelOf(it)].orEmpty(),
                        hasKey = this[keyOf(it)] != null,
                        isNoticeAccepted = this[noticeOf(it)] == true,
                    )
                },
        )

    private fun Preferences.addressOf(provider: AiProvider): String = provider.address ?: this[ADDRESS].orEmpty()

    /** A key is of use only for the address it was entered for, even if this file is changed. */
    private fun purposeOf(
        provider: AiProvider,
        address: String,
    ) = "${provider.name} $address"

    private companion object {
        val PROVIDER = stringPreferencesKey("provider")
        val ADDRESS = stringPreferencesKey("compatible_address")

        fun keyOf(provider: AiProvider) = stringPreferencesKey("key_${provider.name}")

        fun modelOf(provider: AiProvider) = stringPreferencesKey("model_${provider.name}")

        fun noticeOf(provider: AiProvider) = booleanPreferencesKey("notice_${provider.name}")
    }
}
