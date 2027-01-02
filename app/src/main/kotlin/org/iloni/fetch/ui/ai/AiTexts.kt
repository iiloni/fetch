package org.iloni.fetch.ui.ai

import androidx.annotation.StringRes
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import org.iloni.fetch.R
import org.iloni.fetch.ai.AiProblem
import org.iloni.fetch.ai.hostOf
import org.iloni.fetch.core.data.ai.AiConnection
import org.iloni.fetch.core.data.ai.AiProvider

@get:StringRes
internal val AiProvider.title: Int
    get() =
        when (this) {
            AiProvider.Anthropic -> R.string.ai_provider_anthropic
            AiProvider.Gemini -> R.string.ai_provider_gemini
            AiProvider.Compatible -> R.string.ai_provider_compatible
        }

/** Who gets what is sent: the provider's name, or the host of an address that the user entered. */
@Composable
internal fun AiConnection.recipient(): String =
    if (provider == AiProvider.Compatible && address.isNotEmpty()) hostOf(address) else stringResource(provider.title)

/** What went wrong and what the user can do about it, in Fetch's words only. */
@Composable
internal fun problemText(
    problem: AiProblem,
    connection: AiConnection,
): String {
    val isOwnAddress = connection.provider == AiProvider.Compatible
    val text =
        when (problem) {
            AiProblem.NotSetUp -> R.string.ai_problem_not_set_up
            AiProblem.KeyMissing -> R.string.ai_problem_key_missing
            AiProblem.WrongKey -> R.string.ai_problem_wrong_key
            AiProblem.NotAllowed -> R.string.ai_problem_not_allowed
            AiProblem.NoCredit -> R.string.ai_problem_no_credit
            AiProblem.TooManyRequests -> R.string.ai_problem_too_many
            AiProblem.NoModel -> R.string.ai_problem_no_model
            AiProblem.TooLong -> R.string.ai_problem_too_long
            AiProblem.Refused -> R.string.ai_problem_refused
            AiProblem.Busy -> R.string.ai_problem_busy
            AiProblem.Unreachable if isOwnAddress -> R.string.ai_problem_unreachable_address
            AiProblem.Unreachable -> R.string.ai_problem_unreachable
            AiProblem.Insecure if isOwnAddress -> R.string.ai_problem_insecure_address
            AiProblem.Insecure -> R.string.ai_problem_insecure
            AiProblem.NotOwnNetwork -> R.string.ai_problem_not_own_network
            AiProblem.Timeout -> R.string.ai_problem_timeout
            AiProblem.BadAddress -> R.string.ai_problem_bad_address
            AiProblem.BadRequest -> R.string.ai_problem_bad_request
            AiProblem.BadAnswer -> R.string.ai_problem_bad_answer
        }
    return stringResource(text, connection.recipient())
}

/** Whether it takes another setup to get past it. */
internal val AiProblem.isAboutSetup: Boolean
    get() =
        when (this) {
            AiProblem.NotSetUp, AiProblem.KeyMissing, AiProblem.WrongKey, AiProblem.NotAllowed, AiProblem.NoModel,
            AiProblem.Insecure, AiProblem.NotOwnNetwork, AiProblem.BadAddress, AiProblem.BadRequest,
            -> true

            else -> false
        }
