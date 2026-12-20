package org.iloni.fetch.core.engine

import android.net.Uri

/**
 * A question a page asks with the engine's built-in dialogs: `alert()`, `confirm()`,
 * `prompt()`, a `<select>`, a file input, HTTP authentication or leaving a page with unsaved
 * changes. The page waits until the request is answered, once, through the methods of its
 * type or [dismiss].
 *
 * The constructors take the answers as callbacks, so the engine adapter and test doubles
 * build them the same way.
 */
sealed class EnginePromptRequest(
    onDismiss: () -> Unit,
) : EngineRequest(onDismiss) {
    /** A heading from the page or the engine; often empty, when the dialog names the site. */
    abstract val title: String

    /** `alert()`: a message to acknowledge, by dismissing it. */
    class Alert(
        override val title: String,
        val message: String,
        onDismiss: () -> Unit,
    ) : EnginePromptRequest(onDismiss)

    /** `confirm()`: OK or Cancel. Dismissing it answers Cancel. */
    class Confirm(
        override val title: String,
        val message: String,
        private val onResult: (confirmed: Boolean) -> Unit,
        onDismiss: () -> Unit = { onResult(false) },
    ) : EnginePromptRequest(onDismiss) {
        fun answer(confirmed: Boolean) = complete { onResult(confirmed) }
    }

    /** `prompt()`: a line of text, starting from [defaultValue]. */
    class TextPrompt(
        override val title: String,
        val message: String,
        val defaultValue: String,
        private val onSubmit: (String) -> Unit,
        onDismiss: () -> Unit,
    ) : EnginePromptRequest(onDismiss) {
        fun submit(text: String) = complete { onSubmit(text) }
    }

    /**
     * A site (or proxy) asks for a user name and password (HTTP Basic or Digest). [host] is
     * who asks, for the dialog to name, since the page cannot be trusted to say.
     */
    class HttpAuth(
        override val title: String,
        val message: String,
        val host: String,
        /** The user name to start from, if the engine remembered one. */
        val username: String,
        /** Only a password is asked for: the user name is already known. */
        val passwordOnly: Boolean,
        /** The last attempt was refused. */
        val previousFailed: Boolean,
        /** A proxy asks, not the site. */
        val isProxy: Boolean,
        private val onSubmit: (username: String, password: String) -> Unit,
        onDismiss: () -> Unit,
    ) : EnginePromptRequest(onDismiss) {
        fun submit(
            username: String,
            password: String,
        ) = complete { onSubmit(username, password) }
    }

    /**
     * A file input: pick one file, or several when [multiple]. [mimeTypes] are what the page
     * accepts (`image/png`, `application/pdf`, wildcards like `image/` plus `*`), never empty:
     * [ANY_MIME_TYPE] when it accepts anything.
     */
    class FileChooser(
        override val title: String,
        val mimeTypes: List<String>,
        val multiple: Boolean,
        /** The page prefers a fresh photo or recording (`capture`) to an existing file. */
        val prefersCapture: Boolean,
        private val onSelect: (List<Uri>) -> Unit,
        onDismiss: () -> Unit,
    ) : EnginePromptRequest(onDismiss) {
        /** Hands [uris] to the page; nothing chosen counts as a dismissal. */
        fun select(uris: List<Uri>) {
            val chosen = if (multiple) uris else uris.take(1)
            if (chosen.isEmpty()) dismiss() else complete { onSelect(chosen) }
        }

        companion object {
            const val ANY_MIME_TYPE = "*/*"
        }
    }

    /** A `<select>` or a page menu: pick one choice, or several in [ChoiceMode.Multiple]. */
    class Choice(
        override val title: String,
        val message: String,
        val mode: ChoiceMode,
        val choices: List<PromptChoice>,
        private val onSelect: (ids: List<String>) -> Unit,
        onDismiss: () -> Unit,
    ) : EnginePromptRequest(onDismiss) {
        /**
         * Answers with the choices whose ids are [ids]. Ids that are not selectable choices
         * are ignored; a single-choice prompt takes the first that is.
         */
        fun select(ids: List<String>) {
            val selectable = choices.selectableIds()
            val valid = ids.filter { it in selectable }.distinct()
            val chosen = if (mode == ChoiceMode.Multiple) valid else valid.take(1)
            if (mode != ChoiceMode.Multiple && chosen.isEmpty()) return
            complete { onSelect(chosen) }
        }
    }

    /**
     * The page has unsaved changes and asks before it is left (`beforeunload`). Dismissing it
     * stays on the page.
     */
    class BeforeUnload(
        override val title: String,
        private val onResult: (leave: Boolean) -> Unit,
        onDismiss: () -> Unit = { onResult(false) },
    ) : EnginePromptRequest(onDismiss) {
        fun answer(leave: Boolean) = complete { onResult(leave) }
    }

    /** Reloading would send a form again (a purchase, a post). Dismissing it does not resend. */
    class Resubmit(
        override val title: String,
        private val onResult: (resend: Boolean) -> Unit,
        onDismiss: () -> Unit = { onResult(false) },
    ) : EnginePromptRequest(onDismiss) {
        fun answer(resend: Boolean) = complete { onResult(resend) }
    }
}

enum class ChoiceMode {
    /** A page's own menu: one tap picks and closes. */
    Menu,

    /** A `<select>`: one choice. */
    Single,

    /** A `<select multiple>`: any number, confirmed together. */
    Multiple,
}

/** One entry in a [EnginePromptRequest.Choice]: a choice, a group of them, or a separator. */
data class PromptChoice(
    val id: String,
    val label: String,
    val enabled: Boolean = true,
    val selected: Boolean = false,
    val isSeparator: Boolean = false,
    /** An `<optgroup>`'s choices; a group itself cannot be chosen. */
    val children: List<PromptChoice> = emptyList(),
) {
    val isGroup: Boolean get() = children.isNotEmpty()

    /** Whether the user can pick this entry. */
    val isSelectable: Boolean get() = enabled && !isSeparator && !isGroup
}

/** The ids the user can pick, groups flattened, in order. */
fun List<PromptChoice>.selectableIds(): List<String> =
    flatMap { choice ->
        if (choice.isGroup) choice.children.selectableIds() else listOfNotNull(choice.id.takeIf { choice.isSelectable })
    }
