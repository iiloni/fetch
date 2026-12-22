package org.iloni.fetch.ui.prompts

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.KeyboardActionHandler
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.OutlinedSecureTextField
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.RadioButton
import androidx.compose.material3.RadioButtonDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextFieldColors
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.autofill.ContentType
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentType
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import org.iloni.fetch.R
import org.iloni.fetch.core.design.FetchTheme
import org.iloni.fetch.core.engine.ChoiceMode
import org.iloni.fetch.core.engine.EnginePromptRequest
import org.iloni.fetch.core.engine.PromptChoice

/**
 * The dialog for [request]. [siteHeading] names the page that asked ("example.com says"),
 * from the address the user sees rather than anything the page wrote. File choosers have no
 * dialog: the host opens the system picker for them.
 */
@Composable
internal fun PromptContent(
    request: EnginePromptRequest,
    siteHeading: String,
) {
    when (request) {
        is EnginePromptRequest.Alert -> {
            AlertDialog(request, siteHeading)
        }

        is EnginePromptRequest.Confirm -> {
            ConfirmDialog(request, siteHeading)
        }

        is EnginePromptRequest.TextPrompt -> {
            TextPromptDialog(request, siteHeading)
        }

        is EnginePromptRequest.HttpAuth -> {
            HttpAuthDialog(request)
        }

        is EnginePromptRequest.Choice -> {
            ChoiceDialog(request)
        }

        is EnginePromptRequest.BeforeUnload -> {
            BeforeUnloadDialog(request)
        }

        is EnginePromptRequest.Resubmit -> {
            ResubmitDialog(request)
        }

        is EnginePromptRequest.FileChooser -> {}
    }
}

@Composable
private fun AlertDialog(
    request: EnginePromptRequest.Alert,
    siteHeading: String,
) {
    PromptDialog(
        title = siteHeading,
        body = request.message,
        onDismissRequest = request::dismiss,
        modifier = Modifier.testTag(PROMPT_ALERT_TAG),
        actions = {
            PromptAction(
                text = stringResource(R.string.prompt_ok),
                onClick = request::dismiss,
                emphasis = ActionEmphasis.Primary,
                modifier = Modifier.testTag(PROMPT_CONFIRM_TAG),
            )
        },
    )
}

@Composable
private fun ConfirmDialog(
    request: EnginePromptRequest.Confirm,
    siteHeading: String,
) {
    PromptDialog(
        title = siteHeading,
        body = request.message,
        onDismissRequest = request::dismiss,
        modifier = Modifier.testTag(PROMPT_CONFIRM_DIALOG_TAG),
        actions = {
            PromptAction(
                text = stringResource(R.string.prompt_cancel),
                onClick = { request.answer(false) },
                modifier = Modifier.testTag(PROMPT_CANCEL_TAG),
            )
            PromptAction(
                text = stringResource(R.string.prompt_ok),
                onClick = { request.answer(true) },
                emphasis = ActionEmphasis.Primary,
                modifier = Modifier.testTag(PROMPT_CONFIRM_TAG),
            )
        },
    )
}

@Composable
private fun TextPromptDialog(
    request: EnginePromptRequest.TextPrompt,
    siteHeading: String,
) {
    val text = rememberTextFieldState(initialText = request.defaultValue)
    val submit = { request.submit(text.text.toString()) }
    val focus = remember { FocusRequester() }
    PromptDialog(
        title = siteHeading,
        body = request.message,
        onDismissRequest = request::dismiss,
        modifier = Modifier.testTag(PROMPT_TEXT_DIALOG_TAG),
        actions = {
            PromptAction(
                text = stringResource(R.string.prompt_cancel),
                onClick = request::dismiss,
                modifier = Modifier.testTag(PROMPT_CANCEL_TAG),
            )
            PromptAction(
                text = stringResource(R.string.prompt_ok),
                onClick = submit,
                emphasis = ActionEmphasis.Primary,
                modifier = Modifier.testTag(PROMPT_CONFIRM_TAG),
            )
        },
    ) {
        Spacer(Modifier.height(FetchTheme.spacing.md))
        OutlinedTextField(
            state = text,
            label = { Text(stringResource(R.string.prompt_text_label)) },
            lineLimits = TextFieldLineLimits.SingleLine,
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
            onKeyboardAction = KeyboardActionHandler { submit() },
            colors = promptFieldColors(),
            shape = FetchTheme.shapes.control,
            modifier =
                Modifier
                    .fillMaxWidth()
                    .focusRequester(focus)
                    .testTag(PROMPT_TEXT_FIELD_TAG),
        )
    }
    LaunchedEffect(request) { focus.requestFocus() }
}

/**
 * HTTP authentication. The heading names the host from the engine, never the server's realm
 * text, which a site could word to look like another's sign-in. The fields carry Autofill
 * content types, so the user's password manager can fill them as it fills a page.
 */
@Composable
private fun HttpAuthDialog(request: EnginePromptRequest.HttpAuth) {
    val username = rememberTextFieldState(initialText = request.username)
    val password = rememberTextFieldState()
    val submit = { request.submit(username.text.toString(), password.text.toString()) }
    val focus = remember { FocusRequester() }
    val title =
        if (request.isProxy) {
            stringResource(R.string.prompt_auth_proxy_title, request.host)
        } else {
            stringResource(R.string.prompt_auth_title, request.host)
        }
    PromptDialog(
        title = title,
        body = if (request.previousFailed) stringResource(R.string.prompt_auth_failed) else null,
        onDismissRequest = request::dismiss,
        modifier = Modifier.testTag(PROMPT_AUTH_DIALOG_TAG),
        actions = {
            PromptAction(
                text = stringResource(R.string.prompt_cancel),
                onClick = request::dismiss,
                modifier = Modifier.testTag(PROMPT_CANCEL_TAG),
            )
            PromptAction(
                text = stringResource(R.string.prompt_auth_sign_in),
                onClick = submit,
                emphasis = ActionEmphasis.Primary,
                modifier = Modifier.testTag(PROMPT_CONFIRM_TAG),
            )
        },
    ) {
        Spacer(Modifier.height(FetchTheme.spacing.md))
        Column(verticalArrangement = Arrangement.spacedBy(FetchTheme.spacing.sm)) {
            if (!request.passwordOnly) {
                OutlinedTextField(
                    state = username,
                    label = { Text(stringResource(R.string.prompt_auth_username)) },
                    lineLimits = TextFieldLineLimits.SingleLine,
                    keyboardOptions =
                        KeyboardOptions(
                            autoCorrectEnabled = false,
                            keyboardType = KeyboardType.Email,
                            imeAction = ImeAction.Next,
                        ),
                    colors = promptFieldColors(),
                    shape = FetchTheme.shapes.control,
                    modifier =
                        Modifier
                            .fillMaxWidth()
                            .focusRequester(focus)
                            .semantics { contentType = ContentType.Username }
                            .testTag(PROMPT_USERNAME_TAG),
                )
            }
            OutlinedSecureTextField(
                state = password,
                label = { Text(stringResource(R.string.prompt_auth_password)) },
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                onKeyboardAction = KeyboardActionHandler { submit() },
                colors = promptFieldColors(),
                shape = FetchTheme.shapes.control,
                modifier =
                    Modifier
                        .fillMaxWidth()
                        .then(if (request.passwordOnly) Modifier.focusRequester(focus) else Modifier)
                        .semantics { contentType = ContentType.Password }
                        .testTag(PROMPT_PASSWORD_TAG),
            )
        }
    }
    LaunchedEffect(request) { focus.requestFocus() }
}

/**
 * A `<select>` or page menu. One choice is picked with a tap, which answers at once; several
 * are toggled and confirmed with Done.
 */
@Composable
private fun ChoiceDialog(request: EnginePromptRequest.Choice) {
    val multiple = request.mode == ChoiceMode.Multiple
    var picked by remember(request) { mutableStateOf(request.choices.selectedIds()) }
    val title = request.title.ifBlank { request.message }.ifBlank { stringResource(R.string.prompt_choice_title) }
    PromptDialog(
        title = title,
        onDismissRequest = request::dismiss,
        modifier = Modifier.testTag(PROMPT_CHOICE_DIALOG_TAG),
        actions = {
            PromptAction(
                text = stringResource(R.string.prompt_cancel),
                onClick = request::dismiss,
                modifier = Modifier.testTag(PROMPT_CANCEL_TAG),
            )
            if (multiple) {
                PromptAction(
                    text = stringResource(R.string.prompt_done),
                    onClick = { request.select(picked.toList()) },
                    emphasis = ActionEmphasis.Primary,
                    modifier = Modifier.testTag(PROMPT_CONFIRM_TAG),
                )
            }
        },
    ) {
        Spacer(Modifier.height(FetchTheme.spacing.sm))
        LazyColumn(Modifier.heightIn(max = MAX_CHOICES_HEIGHT)) {
            request.choices.forEach { choice ->
                when {
                    choice.isSeparator -> {
                        item {
                            HorizontalDivider(
                                Modifier.padding(vertical = FetchTheme.spacing.xs),
                                color = FetchTheme.colors.border,
                            )
                        }
                    }

                    choice.isGroup -> {
                        item { ChoiceGroupLabel(choice.label) }
                        choice.children.forEach { child ->
                            item {
                                ChoiceRow(child, request.mode, checked = child.id in picked) {
                                    if (multiple) {
                                        picked =
                                            picked.toggled(
                                                child.id,
                                            )
                                    } else {
                                        request.select(listOf(child.id))
                                    }
                                }
                            }
                        }
                    }

                    else -> {
                        item {
                            ChoiceRow(choice, request.mode, checked = choice.id in picked) {
                                if (multiple) picked = picked.toggled(choice.id) else request.select(listOf(choice.id))
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ChoiceGroupLabel(label: String) {
    Text(
        text = label,
        style = FetchTheme.typography.caption,
        color = FetchTheme.colors.contentMuted,
        modifier = Modifier.padding(horizontal = FetchTheme.spacing.md, vertical = FetchTheme.spacing.sm),
    )
}

@Composable
private fun ChoiceRow(
    choice: PromptChoice,
    mode: ChoiceMode,
    checked: Boolean,
    onClick: () -> Unit,
) {
    val colors = FetchTheme.colors
    val enabled = choice.isSelectable
    val rowModifier =
        Modifier
            .fillMaxWidth()
            .heightIn(min = FetchTheme.spacing.touchTarget)
            .then(
                if (mode == ChoiceMode.Multiple) {
                    Modifier.toggleable(
                        value = checked,
                        enabled = enabled,
                        role = Role.Checkbox,
                        onValueChange = { onClick() },
                    )
                } else {
                    Modifier.selectable(
                        selected = checked,
                        enabled = enabled,
                        role = Role.RadioButton,
                        onClick = onClick,
                    )
                },
            ).padding(horizontal = FetchTheme.spacing.sm)
            .testTag(choiceTag(choice.id))
    Row(rowModifier, verticalAlignment = Alignment.CenterVertically) {
        when (mode) {
            ChoiceMode.Multiple -> {
                Checkbox(
                    checked = checked,
                    onCheckedChange = null,
                    enabled = enabled,
                    colors =
                        CheckboxDefaults.colors(
                            checkedColor = colors.accent,
                            checkmarkColor = colors.onAccent,
                            uncheckedColor = colors.contentMuted,
                        ),
                )
            }

            ChoiceMode.Single -> {
                RadioButton(
                    selected = checked,
                    onClick = null,
                    enabled = enabled,
                    colors =
                        RadioButtonDefaults.colors(
                            selectedColor = colors.accent,
                            unselectedColor = colors.contentMuted,
                        ),
                )
            }

            ChoiceMode.Menu -> {}
        }
        Text(
            text = choice.label,
            style = FetchTheme.typography.body,
            color = if (enabled) colors.content else colors.contentMuted,
            modifier = Modifier.padding(start = FetchTheme.spacing.sm),
        )
    }
}

@Composable
private fun BeforeUnloadDialog(request: EnginePromptRequest.BeforeUnload) {
    PromptDialog(
        title = stringResource(R.string.prompt_leave_title),
        body = stringResource(R.string.prompt_leave_body),
        onDismissRequest = request::dismiss,
        modifier = Modifier.testTag(PROMPT_BEFORE_UNLOAD_TAG),
        actions = {
            PromptAction(
                text = stringResource(R.string.prompt_stay),
                onClick = { request.answer(false) },
                modifier = Modifier.testTag(PROMPT_CANCEL_TAG),
            )
            PromptAction(
                text = stringResource(R.string.prompt_leave),
                onClick = { request.answer(true) },
                emphasis = ActionEmphasis.Destructive,
                modifier = Modifier.testTag(PROMPT_CONFIRM_TAG),
            )
        },
    )
}

@Composable
private fun ResubmitDialog(request: EnginePromptRequest.Resubmit) {
    PromptDialog(
        title = stringResource(R.string.prompt_resubmit_title),
        body = stringResource(R.string.prompt_resubmit_body),
        onDismissRequest = request::dismiss,
        modifier = Modifier.testTag(PROMPT_RESUBMIT_TAG),
        actions = {
            PromptAction(
                text = stringResource(R.string.prompt_cancel),
                onClick = { request.answer(false) },
                modifier = Modifier.testTag(PROMPT_CANCEL_TAG),
            )
            PromptAction(
                text = stringResource(R.string.prompt_resubmit),
                onClick = { request.answer(true) },
                emphasis = ActionEmphasis.Primary,
                modifier = Modifier.testTag(PROMPT_CONFIRM_TAG),
            )
        },
    )
}

@Composable
internal fun promptFieldColors(): TextFieldColors {
    val colors = FetchTheme.colors
    return OutlinedTextFieldDefaults.colors(
        focusedTextColor = colors.content,
        unfocusedTextColor = colors.content,
        focusedBorderColor = colors.accent,
        unfocusedBorderColor = colors.border,
        focusedLabelColor = colors.accent,
        unfocusedLabelColor = colors.contentMuted,
        cursorColor = colors.accent,
    )
}

/** The ids a choice prompt starts with selected, groups flattened. */
private fun List<PromptChoice>.selectedIds(): Set<String> =
    flatMap { choice ->
        when {
            choice.isGroup -> choice.children.selectedIds()
            choice.selected -> listOf(choice.id)
            else -> emptyList()
        }
    }.toSet()

private fun Set<String>.toggled(id: String): Set<String> = if (id in this) this - id else this + id

private val MAX_CHOICES_HEIGHT = 360.dp

const val PROMPT_ALERT_TAG = "prompt_alert"
const val PROMPT_CONFIRM_DIALOG_TAG = "prompt_confirm"
const val PROMPT_TEXT_DIALOG_TAG = "prompt_text"
const val PROMPT_AUTH_DIALOG_TAG = "prompt_auth"
const val PROMPT_CHOICE_DIALOG_TAG = "prompt_choice"
const val PROMPT_BEFORE_UNLOAD_TAG = "prompt_before_unload"
const val PROMPT_RESUBMIT_TAG = "prompt_resubmit"

/** The affirmative action of any prompt (OK, Sign in, Leave, Done). */
const val PROMPT_CONFIRM_TAG = "prompt_action_confirm"

/** The negative action of any prompt (Cancel, Stay). */
const val PROMPT_CANCEL_TAG = "prompt_action_cancel"
const val PROMPT_TEXT_FIELD_TAG = "prompt_text_field"
const val PROMPT_USERNAME_TAG = "prompt_username"
const val PROMPT_PASSWORD_TAG = "prompt_password"

fun choiceTag(id: String): String = "prompt_choice_$id"
