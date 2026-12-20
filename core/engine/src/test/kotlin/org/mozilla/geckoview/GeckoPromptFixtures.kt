package org.mozilla.geckoview

import android.content.Context
import android.net.Uri
import org.mozilla.gecko.util.GeckoBundle
import org.mozilla.geckoview.GeckoSession.PromptDelegate.AlertPrompt
import org.mozilla.geckoview.GeckoSession.PromptDelegate.AuthPrompt
import org.mozilla.geckoview.GeckoSession.PromptDelegate.BasePrompt
import org.mozilla.geckoview.GeckoSession.PromptDelegate.BeforeUnloadPrompt
import org.mozilla.geckoview.GeckoSession.PromptDelegate.ButtonPrompt
import org.mozilla.geckoview.GeckoSession.PromptDelegate.ChoicePrompt
import org.mozilla.geckoview.GeckoSession.PromptDelegate.FilePrompt
import org.mozilla.geckoview.GeckoSession.PromptDelegate.PromptResponse
import org.mozilla.geckoview.GeckoSession.PromptDelegate.TextPrompt

// GeckoView builds these from its own message bundles through package-private constructors,
// and prompts take a protected observer type, so tests that need real instances build them
// here, in GeckoView's package.

// Java's protected members are visible within their package, which this file shares.
private object NoObserver : BasePrompt.Observer

/** A `<select>` option, or an `<optgroup>` when [items] are given. */
fun testChoice(
    id: String,
    label: String,
    disabled: Boolean = false,
    selected: Boolean = false,
    separator: Boolean = false,
    items: List<ChoicePrompt.Choice> = emptyList(),
): ChoicePrompt.Choice = ChoicePrompt.Choice(choiceBundle(id, label, disabled, selected, separator, items))

private fun choiceBundle(
    id: String,
    label: String,
    disabled: Boolean,
    selected: Boolean,
    separator: Boolean,
    items: List<ChoicePrompt.Choice>,
): GeckoBundle =
    GeckoBundle(8).apply {
        putString("id", id)
        putString("label", label)
        putBoolean("disabled", disabled)
        putBoolean("selected", selected)
        putBoolean("separator", separator)
        if (items.isNotEmpty()) {
            putBundleArray(
                "items",
                items.map {
                    choiceBundle(
                        it.id,
                        it.label,
                        it.disabled,
                        it.selected,
                        it.separator,
                        it.items.orEmpty().toList(),
                    )
                },
            )
        }
    }

fun testAuthOptions(
    uri: String,
    flags: Int,
    username: String = "",
): AuthPrompt.AuthOptions =
    AuthPrompt.AuthOptions(
        GeckoBundle(5).apply {
            putInt("flags", flags)
            putString("uri", uri)
            putInt("level", 0)
            putString("username", username)
            putString("password", "")
        },
    )

// Prompts that record how they were answered, on top of GeckoView's own bookkeeping.

class RecordingAlert(
    message: String,
) : AlertPrompt("id", "", message, NoObserver) {
    var dismissed = false

    override fun dismiss(): PromptResponse = super.dismiss().also { dismissed = true }
}

class RecordingButton : ButtonPrompt("id", "", "Delete everything?", NoObserver) {
    var button: Int? = null
    var dismissed = false

    override fun confirm(selection: Int): PromptResponse = super.confirm(selection).also { button = selection }

    override fun dismiss(): PromptResponse = super.dismiss().also { dismissed = true }
}

class RecordingText(
    defaultValue: String,
) : TextPrompt("id", "", "Your name?", defaultValue, NoObserver) {
    var text: String? = null
    var dismissed = false

    override fun confirm(text: String): PromptResponse = super.confirm(text).also { this.text = text }

    override fun dismiss(): PromptResponse = super.dismiss().also { dismissed = true }
}

class RecordingAuth(
    options: AuthPrompt.AuthOptions,
) : AuthPrompt("id", "", "Sign in", options, NoObserver) {
    var credentials: Pair<String?, String>? = null

    override fun confirm(password: String): PromptResponse =
        super.confirm(password).also {
            credentials =
                null to password
        }

    override fun confirm(
        username: String,
        password: String,
    ): PromptResponse = super.confirm(username, password).also { credentials = username to password }
}

class RecordingChoice(
    type: Int,
    choices: Array<ChoicePrompt.Choice>,
) : ChoicePrompt("id", "", "", type, choices, NoObserver) {
    var ids: List<String>? = null

    override fun confirm(selectedId: String): PromptResponse =
        super.confirm(selectedId).also { ids = listOf(selectedId) }

    override fun confirm(selectedIds: Array<String>): PromptResponse =
        super.confirm(selectedIds).also {
            ids =
                selectedIds.toList()
        }
}

class RecordingFile(
    type: Int,
    mimeTypes: Array<String>?,
    capture: Int = FilePrompt.Capture.NONE,
) : FilePrompt("id", "", type, capture, mimeTypes, NoObserver) {
    var uris: List<Uri>? = null
    var dismissed = false

    // GeckoView would resolve the documents through the content resolver; recording is enough.
    override fun confirm(
        context: Context,
        uri: Uri,
    ): PromptResponse = super.dismiss().also { uris = listOf(uri) }

    override fun confirm(
        context: Context,
        uris: Array<Uri>,
    ): PromptResponse = super.dismiss().also { this.uris = uris.toList() }

    override fun dismiss(): PromptResponse = super.dismiss().also { dismissed = true }
}

class RecordingBeforeUnload : BeforeUnloadPrompt("id", NoObserver) {
    var answer: AllowOrDeny? = null

    override fun confirm(allowOrDeny: AllowOrDeny?): PromptResponse =
        super.confirm(allowOrDeny).also {
            answer =
                allowOrDeny
        }
}
