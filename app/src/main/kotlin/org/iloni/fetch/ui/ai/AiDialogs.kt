package org.iloni.fetch.ui.ai

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.KeyboardActionHandler
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.clearText
import androidx.compose.material3.OutlinedSecureTextField
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import org.iloni.fetch.R
import org.iloni.fetch.ai.AiAddress
import org.iloni.fetch.ai.AiModel
import org.iloni.fetch.ai.isKey
import org.iloni.fetch.ai.isModelName
import org.iloni.fetch.core.data.ai.AiConnection
import org.iloni.fetch.core.design.FetchTheme
import org.iloni.fetch.ui.KeyboardPrivacy
import org.iloni.fetch.ui.prompts.ActionEmphasis
import org.iloni.fetch.ui.prompts.PromptAction
import org.iloni.fetch.ui.prompts.PromptDialog
import org.iloni.fetch.ui.prompts.promptFieldColors
import org.iloni.fetch.ui.translate.Note

/** Asks for the address of an OpenAI-compatible provider, [address] being the one there is. */
@Composable
internal fun AiAddressDialog(
    address: String,
    onSave: (address: String) -> Unit,
    onDismiss: () -> Unit,
) {
    var typed by remember { mutableStateOf(address) }
    var problem by remember { mutableStateOf<Int?>(null) }
    val focus = remember { FocusRequester() }

    fun save() {
        when (val parsed = AiAddress.parse(typed)) {
            is AiAddress.Valid -> onSave(parsed.url)
            AiAddress.NeedsHttps -> problem = R.string.ai_address_needs_https
            AiAddress.Invalid -> problem = R.string.ai_address_invalid
        }
    }
    KeyboardPrivacy(isPrivate = true) {
        PromptDialog(
            title = stringResource(R.string.ai_address),
            body = if (address.isEmpty()) null else stringResource(R.string.ai_address_clears),
            onDismissRequest = onDismiss,
            modifier = Modifier.testTag(AI_DIALOG_TAG),
            actions = { SaveActions(typed.isNotBlank(), ::save, onDismiss) },
        ) {
            Spacer(Modifier.height(FetchTheme.spacing.md))
            OutlinedTextField(
                value = typed,
                onValueChange = {
                    typed = it
                    problem = null
                },
                label = { Text(stringResource(R.string.ai_address)) },
                supportingText = { FieldNote(problem ?: R.string.ai_address_hint) },
                isError = problem != null,
                singleLine = true,
                keyboardOptions =
                    KeyboardOptions(
                        autoCorrectEnabled = false,
                        keyboardType = KeyboardType.Uri,
                        imeAction = ImeAction.Done,
                    ),
                keyboardActions = KeyboardActions(onDone = { save() }),
                colors = promptFieldColors(),
                shape = FetchTheme.shapes.control,
                modifier = Modifier.fillMaxWidth().focusRequester(focus).testTag(AI_FIELD_TAG),
            )
        }
    }
    LaunchedEffect(Unit) { focus.requestFocus() }
}

/**
 * Asks for a key, for [recipient]. What is typed is hidden, is kept nowhere but here, not in the state that Android saves
 * either, and is gone with the dialog. [onSave] says whether it could be stored.
 */
@Composable
internal fun AiKeyDialog(
    recipient: String,
    onSave: suspend (key: String) -> Boolean,
    onDismiss: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    val typed = remember { TextFieldState() }
    var problem by remember { mutableStateOf<Int?>(null) }
    var isSaving by remember { mutableStateOf(false) }
    val focus = remember { FocusRequester() }

    fun save() {
        val key = typed.text.toString().trim()
        if (isSaving) return
        if (!isKey(key)) {
            problem = R.string.ai_key_invalid
            return
        }
        isSaving = true
        scope.launch {
            if (onSave(key)) typed.clearText() else problem = R.string.ai_key_failed
            isSaving = false
        }
    }
    LaunchedEffect(typed) { snapshotFlow { typed.text.length }.collect { problem = null } }
    KeyboardPrivacy(isPrivate = true) {
        PromptDialog(
            title = stringResource(R.string.ai_key_title, recipient),
            body = stringResource(R.string.ai_key_body),
            onDismissRequest = onDismiss,
            modifier = Modifier.testTag(AI_DIALOG_TAG),
            actions = { SaveActions(typed.text.isNotBlank() && !isSaving, ::save, onDismiss) },
        ) {
            Spacer(Modifier.height(FetchTheme.spacing.md))
            OutlinedSecureTextField(
                state = typed,
                label = { Text(stringResource(R.string.ai_key)) },
                supportingText = problem?.let { { FieldNote(it) } },
                isError = problem != null,
                keyboardOptions =
                    KeyboardOptions(
                        autoCorrectEnabled = false,
                        keyboardType = KeyboardType.Password,
                        imeAction = ImeAction.Done,
                    ),
                onKeyboardAction = KeyboardActionHandler { save() },
                colors = promptFieldColors(),
                shape = FetchTheme.shapes.control,
                modifier = Modifier.fillMaxWidth().focusRequester(focus).testTag(AI_FIELD_TAG),
            )
        }
    }
    LaunchedEffect(Unit) { focus.requestFocus() }
}

/** Picks one of the provider's [models], or any other by its name. */
@Composable
internal fun AiModelDialog(
    models: ModelList,
    connection: AiConnection,
    onPick: (model: String) -> Unit,
    onDismiss: () -> Unit,
) {
    var typed by remember { mutableStateOf("") }
    val name = typed.trim()
    val found =
        remember(models, name) {
            (models as? ModelList.Loaded)?.models.orEmpty().filter {
                it.id.contains(name, ignoreCase = true) || it.name.contains(name, ignoreCase = true)
            }
        }
    PromptDialog(
        title = stringResource(R.string.ai_model),
        onDismissRequest = onDismiss,
        modifier = Modifier.testTag(AI_DIALOG_TAG),
        actions = {
            SaveActions(isModelName(name), { onPick(name) }, onDismiss, stringResource(R.string.ai_model_use))
        },
    ) {
        Spacer(Modifier.height(FetchTheme.spacing.md))
        OutlinedTextField(
            value = typed,
            onValueChange = { typed = it },
            label = { Text(stringResource(R.string.ai_model_hint)) },
            singleLine = true,
            keyboardOptions = KeyboardOptions(autoCorrectEnabled = false, imeAction = ImeAction.Done),
            keyboardActions = KeyboardActions(onDone = { if (isModelName(name)) onPick(name) }),
            colors = promptFieldColors(),
            shape = FetchTheme.shapes.control,
            modifier = Modifier.fillMaxWidth().testTag(AI_FIELD_TAG),
        )
        Spacer(Modifier.height(FetchTheme.spacing.sm))
        val note =
            when {
                models is ModelList.Loading -> stringResource(R.string.ai_models_loading)
                models is ModelList.Failed -> problemText(models.problem, connection)
                found.isEmpty() && name.isNotEmpty() -> stringResource(R.string.ai_models_none)
                else -> null
            }
        if (note != null) {
            Note(note, Modifier.testTag(AI_MODELS_NOTE_TAG).semantics { liveRegion = LiveRegionMode.Polite })
        }
        LazyColumn(Modifier.weight(1f, fill = false).heightIn(max = LIST_MAX_HEIGHT)) {
            items(found) { ModelRow(it, it.id == connection.model) { onPick(it.id) } }
        }
    }
}

@Composable
private fun ModelRow(
    model: AiModel,
    isSelected: Boolean,
    onPick: () -> Unit,
) {
    val colors = FetchTheme.colors
    val spacing = FetchTheme.spacing
    Column(
        Modifier
            .fillMaxWidth()
            .clip(FetchTheme.shapes.control)
            .selectable(isSelected, role = Role.RadioButton, onClick = onPick)
            .heightIn(min = spacing.touchTarget)
            .padding(horizontal = spacing.sm, vertical = spacing.xs)
            .testTag(aiModelTag(model.id)),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.Start,
    ) {
        Text(
            text = model.name,
            style = FetchTheme.typography.body,
            color = if (isSelected) colors.accent else colors.content,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        if (model.name != model.id) {
            Text(
                text = model.id,
                style = FetchTheme.typography.bodySmall,
                color = colors.contentMuted,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun SaveActions(
    canSave: Boolean,
    onSave: () -> Unit,
    onDismiss: () -> Unit,
    save: String = stringResource(R.string.ai_save),
) {
    PromptAction(stringResource(R.string.ai_cancel), onDismiss)
    PromptAction(
        text = save,
        onClick = onSave,
        modifier = Modifier.testTag(AI_SAVE_TAG),
        emphasis = ActionEmphasis.Primary,
        enabled = canSave,
    )
}

@Composable
private fun FieldNote(text: Int) = Text(stringResource(text), Modifier.semantics { liveRegion = LiveRegionMode.Polite })

private val LIST_MAX_HEIGHT = 320.dp

internal const val AI_DIALOG_TAG = "ai_dialog"
internal const val AI_FIELD_TAG = "ai_field"
internal const val AI_SAVE_TAG = "ai_save"
internal const val AI_MODELS_NOTE_TAG = "ai_models_note"

internal fun aiModelTag(id: String): String = "ai_model_$id"
