package org.iloni.fetch.ui.ai

import android.util.Log
import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.iloni.fetch.R
import org.iloni.fetch.ai.AiClient
import org.iloni.fetch.ai.AiException
import org.iloni.fetch.ai.AiMessage
import org.iloni.fetch.ai.AiModel
import org.iloni.fetch.ai.AiProblem
import org.iloni.fetch.ai.AiRequest
import org.iloni.fetch.ai.AiRole
import org.iloni.fetch.ai.isPlainAddress
import org.iloni.fetch.core.data.ai.AiConnection
import org.iloni.fetch.core.data.ai.AiKeyUnreadableException
import org.iloni.fetch.core.data.ai.AiProvider
import org.iloni.fetch.core.data.ai.AiRepository
import org.iloni.fetch.core.design.FetchTheme
import org.iloni.fetch.ui.settings.SettingsActionRow
import org.iloni.fetch.ui.settings.SettingsChoiceRow
import org.iloni.fetch.ui.settings.SettingsChoices
import org.iloni.fetch.ui.settings.SettingsDivider
import org.iloni.fetch.ui.settings.SettingsGroup
import org.iloni.fetch.ui.settings.SettingsPageRow
import org.iloni.fetch.ui.translate.Note
import java.io.IOException
import java.security.GeneralSecurityException

/** What the user is entering about a provider. */
private enum class Entering { Address, Key, Model }

/** How the connection test is going. */
private sealed interface TestState {
    data object NotRun : TestState

    data object Running : TestState

    data object Works : TestState

    data class Failed(
        val problem: AiProblem,
    ) : TestState
}

/**
 * Settings' AI page: which provider summarizes pages, if any, and what it takes to reach it. Nothing is sent from here
 * but for the list of models, when the user opens it, and the connection test.
 */
@Composable
fun AiSettingsPage(
    repository: AiRepository,
    client: AiClient,
    modifier: Modifier = Modifier,
) {
    val settings = repository.settings.collectAsStateWithLifecycle(initialValue = null).value ?: return
    val scope = rememberCoroutineScope()

    fun write(block: suspend AiRepository.() -> Unit) {
        scope.launch(start = CoroutineStart.UNDISPATCHED) {
            // Finished even if the page closes in the same frame.
            withContext(NonCancellable) {
                try {
                    repository.block()
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Log.w(LOG_TAG, "Not stored: ${e.javaClass.simpleName}")
                }
            }
        }
    }

    Column(modifier, verticalArrangement = Arrangement.spacedBy(FetchTheme.spacing.xl)) {
        SettingsGroup(
            title = stringResource(R.string.ai_provider_title),
            footer = stringResource(R.string.ai_provider_footer),
        ) {
            SettingsChoices {
                for (provider in listOf(null) + AiProvider.entries) {
                    if (provider != null) SettingsDivider()
                    SettingsChoiceRow(
                        title = stringResource(provider?.title ?: R.string.ai_provider_none),
                        detail = stringResource(provider.detail),
                        selected = settings.provider == provider,
                        onSelect = { write { setProvider(provider) } },
                        modifier = Modifier.testTag(aiProviderTag(provider)),
                    )
                }
            }
        }
        settings.current?.let { Connection(it, repository, client, ::write) }
    }
}

@Composable
private fun Connection(
    connection: AiConnection,
    repository: AiRepository,
    client: AiClient,
    write: (suspend AiRepository.() -> Unit) -> Unit,
) {
    val isCompatible = connection.provider == AiProvider.Compatible
    val scope = rememberCoroutineScope()
    var entering by remember(connection.provider) { mutableStateOf<Entering?>(null) }
    // Entered anew, the key may well be another: what the last test found is about the one before.
    var keysEntered by remember { mutableIntStateOf(0) }
    var test by remember(connection, keysEntered) { mutableStateOf<TestState>(TestState.NotRun) }
    SettingsGroup(
        title = stringResource(R.string.ai_connection_title),
        footer =
            if (isCompatible) {
                stringResource(R.string.ai_connection_footer_address)
            } else {
                stringResource(R.string.ai_connection_footer, connection.recipient())
            },
    ) {
        if (isCompatible) {
            SettingsPageRow(
                title = stringResource(R.string.ai_address),
                detail = connection.address.ifEmpty { stringResource(R.string.ai_address_none) },
                onClick = { entering = Entering.Address },
                modifier = Modifier.testTag(AI_ADDRESS_TAG),
            )
            if (isPlainAddress(connection.address)) {
                Note(
                    stringResource(R.string.ai_plain_warning),
                    Modifier
                        .padding(horizontal = FetchTheme.spacing.lg)
                        .padding(bottom = FetchTheme.spacing.md)
                        .testTag(AI_PLAIN_TAG),
                    FetchTheme.colors.destructive,
                )
            }
        }
        if (connection.address.isNotEmpty()) {
            if (isCompatible) SettingsDivider()
            SettingsPageRow(
                title = stringResource(R.string.ai_key),
                detail =
                    stringResource(
                        when {
                            connection.hasKey -> R.string.ai_key_saved
                            isCompatible -> R.string.ai_key_none_optional
                            else -> R.string.ai_key_none
                        },
                    ),
                onClick = { entering = Entering.Key },
                modifier = Modifier.testTag(AI_KEY_TAG),
            )
            SettingsDivider()
            SettingsPageRow(
                title = stringResource(R.string.ai_model),
                detail = connection.model.ifEmpty { stringResource(R.string.ai_model_none) },
                onClick = { entering = Entering.Model },
                modifier = Modifier.testTag(AI_MODEL_TAG),
            )
            SettingsDivider()
            SettingsActionRow(
                title = stringResource(R.string.ai_test),
                detail = testText(test, connection),
                onClick = {
                    test = TestState.Running
                    scope.launch {
                        val result = client.test(repository, connection.provider)
                        // Not where the connection has become another meanwhile.
                        if (test == TestState.Running) test = result
                    }
                },
                enabled = connection.isReady && test != TestState.Running,
                modifier = Modifier.testTag(AI_TEST_TAG).semantics { liveRegion = LiveRegionMode.Polite },
            )
            if (connection.hasKey) {
                SettingsDivider()
                SettingsActionRow(
                    title = stringResource(R.string.ai_key_remove),
                    onClick = { write { removeKey(connection.provider) } },
                    destructive = true,
                    modifier = Modifier.testTag(AI_KEY_REMOVE_TAG),
                )
            }
        }
    }

    when (entering) {
        Entering.Address -> {
            AiAddressDialog(
                address = connection.address,
                onSave = {
                    entering = null
                    write { setAddress(it) }
                },
                onDismiss = { entering = null },
            )
        }

        Entering.Key -> {
            AiKeyDialog(
                recipient = connection.recipient(),
                onSave = { key ->
                    val isSaved =
                        try {
                            repository.setKey(connection.provider, connection.address, key)
                            true
                        } catch (e: GeneralSecurityException) {
                            Log.w(LOG_TAG, "No key stored: ${e.javaClass.simpleName}")
                            false
                        } catch (e: IOException) {
                            // Such as where the phone is full.
                            Log.w(LOG_TAG, "No key stored: ${e.javaClass.simpleName}")
                            false
                        }
                    if (isSaved) {
                        keysEntered++
                        entering = null
                    }
                    isSaved
                },
                onDismiss = { entering = null },
            )
        }

        Entering.Model -> {
            var models by remember { mutableStateOf<ModelList>(ModelList.Loading) }
            LaunchedEffect(Unit) {
                models =
                    try {
                        ModelList.Loaded(client.models(repository.access(connection.provider)))
                    } catch (e: AiException) {
                        ModelList.Failed(e.problem)
                    } catch (_: AiKeyUnreadableException) {
                        ModelList.Failed(AiProblem.KeyMissing)
                    }
            }
            AiModelDialog(
                models = models,
                connection = connection,
                onPick = {
                    entering = null
                    write { setModel(connection.provider, it) }
                },
                onDismiss = { entering = null },
            )
        }

        null -> {}
    }
}

/** The models a provider says it has, once it has said so. */
internal sealed interface ModelList {
    data object Loading : ModelList

    data class Loaded(
        val models: List<AiModel>,
    ) : ModelList

    data class Failed(
        val problem: AiProblem,
    ) : ModelList
}

/** Asks the model itself, which takes all that a summary does: the address, the key, the model and some credit. */
private suspend fun AiClient.test(
    repository: AiRepository,
    provider: AiProvider,
): TestState =
    try {
        ask(repository.access(provider), TEST_REQUEST).collect()
        TestState.Works
    } catch (e: AiException) {
        TestState.Failed(e.problem)
    } catch (_: AiKeyUnreadableException) {
        TestState.Failed(AiProblem.KeyMissing)
    }

@Composable
private fun testText(
    test: TestState,
    connection: AiConnection,
): String =
    when (test) {
        TestState.NotRun -> stringResource(R.string.ai_test_detail)
        TestState.Running -> stringResource(R.string.ai_test_running)
        TestState.Works -> stringResource(R.string.ai_test_works)
        is TestState.Failed -> problemText(test.problem, connection)
    }

@get:StringRes
private val AiProvider?.detail: Int
    get() =
        when (this) {
            null -> R.string.ai_provider_none_detail
            AiProvider.Anthropic -> R.string.ai_provider_anthropic_detail
            AiProvider.Gemini -> R.string.ai_provider_gemini_detail
            AiProvider.Compatible -> R.string.ai_provider_compatible_detail
        }

private val TEST_REQUEST = AiRequest("Answer with one word.", listOf(AiMessage(AiRole.User, "Say OK.")))
private const val LOG_TAG = "FetchAi"

internal const val AI_ADDRESS_TAG = "ai_address"
internal const val AI_PLAIN_TAG = "ai_plain"
internal const val AI_KEY_TAG = "ai_key"
internal const val AI_KEY_REMOVE_TAG = "ai_key_remove"
internal const val AI_MODEL_TAG = "ai_model"
internal const val AI_TEST_TAG = "ai_test"

internal fun aiProviderTag(provider: AiProvider?): String = "ai_provider_${provider?.name ?: "none"}"
