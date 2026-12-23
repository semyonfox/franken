package ie.semyon.franken

import android.content.Context
import android.view.inputmethod.InputMethodManager
import org.mozilla.geckoview.GeckoSession
import org.mozilla.geckoview.GeckoView

// the page view. every tab shares this one view and only its session changes, see PageView.
// gecko already sets IME_FLAG_NO_PERSONALIZED_LEARNING on fields in private sessions, from the document's private
// browsing state, so imeOptions and autofill are left exactly as GeckoView makes them. what it doesn't do is restart
// input when the view changes session: the keyboard keeps the old session's connection, so after a tab switch with the
// keyboard up, typing still goes to the tab that was left and is learned or not by that tab's flags. its own restart
// can't fix that, since it looks the view up through the old session, which no longer has one
class BrowserView(context: Context) : GeckoView(context) {
    init {
        // compose's root view only walks child views that say they matter for autofill. without this the page's
        // fields never reach the structure, so bitwarden and every other autofill service saw an empty screen
        importantForAutofill = IMPORTANT_FOR_AUTOFILL_YES
    }

    override fun setSession(session: GeckoSession) {
        super.setSession(session)
        restartKeyboard()
    }

    override fun releaseSession(): GeckoSession? = super.releaseSession().also { restartKeyboard() }

    // only when the keyboard is connected to this view, so a swap behind an overlay or with no field focused costs nothing
    private fun restartKeyboard() {
        val imm = context.getSystemService(InputMethodManager::class.java) ?: return
        if (imm.isActive(this)) imm.restartInput(this)
    }
}
