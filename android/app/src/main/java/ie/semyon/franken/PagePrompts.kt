package ie.semyon.franken

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import org.mozilla.geckoview.AllowOrDeny
import org.mozilla.geckoview.GeckoResult
import org.mozilla.geckoview.GeckoSession
import org.mozilla.geckoview.GeckoSession.PromptDelegate
import org.mozilla.geckoview.GeckoSession.PromptDelegate.PromptResponse

// a geckoresult can only complete once, and a late picker or a double tap would otherwise try again and crash
class PendingPrompt(val prompt: PromptDelegate.BasePrompt, val result: GeckoResult<PromptResponse>, val session: GeckoSession) {
    private var settled = false

    fun done(r: PromptResponse) {
        if (settled) return
        settled = true
        result.complete(r)
    }

    // gecko reads a dismissal as cancel, stay or don't send for every kind of prompt that's shown
    fun dismiss() {
        if (settled || prompt.isComplete) return
        settled = true
        result.complete(prompt.dismiss())
    }
}

// dialogs, pickers and shares a tab's page asks for. one shows at a time, and only for the page on screen
class PagePrompts(private val b: Browser) : PromptDelegate {
    var open by mutableStateOf<PendingPrompt?>(null)
        private set

    // the file prompt Uploads is answering, kept because a picker never reports back to a recreated activity
    private var file: PendingPrompt? = null

    // takes the prompt off the screen, for when its dialog has answered it
    fun close(p: PendingPrompt) {
        if (open === p) open = null
    }

    fun dismiss(p: PendingPrompt) {
        close(p)
        p.dismiss()
    }

    fun dismissFrom(session: GeckoSession) {
        open?.takeIf { it.session === session }?.let(::dismiss)
        file?.takeIf { it.session === session }?.let {
            file = null
            it.dismiss()
        }
    }

    private fun show(session: GeckoSession, prompt: PromptDelegate.BasePrompt): GeckoResult<PromptResponse> {
        val pending = PendingPrompt(prompt, GeckoResult(), session)
        if (!b.onScreen(session)) {
            pending.dismiss()
            return pending.result
        }
        prompt.delegate = object : PromptDelegate.PromptInstanceDelegate {
            override fun onPromptDismiss(prompt: PromptDelegate.BasePrompt) = dismiss(pending)
        }
        open?.let(::dismiss)
        open = pending
        return pending.result
    }

    override fun onAlertPrompt(session: GeckoSession, prompt: PromptDelegate.AlertPrompt) = show(session, prompt)
    override fun onButtonPrompt(session: GeckoSession, prompt: PromptDelegate.ButtonPrompt) = show(session, prompt)
    override fun onTextPrompt(session: GeckoSession, prompt: PromptDelegate.TextPrompt) = show(session, prompt)
    override fun onAuthPrompt(session: GeckoSession, prompt: PromptDelegate.AuthPrompt) = show(session, prompt)
    override fun onChoicePrompt(session: GeckoSession, prompt: PromptDelegate.ChoicePrompt) = show(session, prompt)
    override fun onColorPrompt(session: GeckoSession, prompt: PromptDelegate.ColorPrompt) = show(session, prompt)
    override fun onDateTimePrompt(session: GeckoSession, prompt: PromptDelegate.DateTimePrompt) = show(session, prompt)
    override fun onBeforeUnloadPrompt(session: GeckoSession, prompt: PromptDelegate.BeforeUnloadPrompt) = show(session, prompt)
    override fun onRepostConfirmPrompt(session: GeckoSession, prompt: PromptDelegate.RepostConfirmPrompt) = show(session, prompt)

    // Android grants the browser folder access. Gecko separately asks to share its contents with the page.
    override fun onFolderUploadPrompt(session: GeckoSession, prompt: PromptDelegate.FolderUploadPrompt) = show(session, prompt)

    override fun onFilePrompt(session: GeckoSession, prompt: PromptDelegate.FilePrompt): GeckoResult<PromptResponse> {
        // before Uploads hears of it, since a new request there cancels the one the user has open
        val tab = b.active?.takeIf { b.onScreen(session) } ?: return GeckoResult.fromValue(prompt.dismiss())
        val before = file
        return b.uploads.ask(tab, session, prompt).also {
            // turned down on the spot when a picker is already open, and that picker still answers the earlier one
            if (prompt.isComplete) return@also
            file = PendingPrompt(prompt, it, session)
            before?.dismiss()
        }
    }

    override fun onPopupPrompt(session: GeckoSession, prompt: PromptDelegate.PopupPrompt): GeckoResult<PromptResponse> {
        // gecko already lets popups with a user gesture through, this only sees the rest
        b.message = "Blocked a pop-up"
        return GeckoResult.fromValue(prompt.confirm(AllowOrDeny.DENY))
    }

    override fun onSharePrompt(session: GeckoSession, prompt: PromptDelegate.SharePrompt): GeckoResult<PromptResponse> {
        if (!b.onScreen(session)) return GeckoResult.fromValue(prompt.dismiss())
        val shared = b.shareText(prompt.uri ?: prompt.text ?: "", prompt.title ?: "")
        val outcome = if (shared) PromptDelegate.SharePrompt.Result.SUCCESS else PromptDelegate.SharePrompt.Result.FAILURE
        return GeckoResult.fromValue(prompt.confirm(outcome))
    }
}
