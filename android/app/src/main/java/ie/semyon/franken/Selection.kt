package ie.semyon.franken

import android.view.ActionMode
import android.view.Menu
import android.view.MenuItem
import org.mozilla.geckoview.BasicSelectionActionDelegate
import org.mozilla.geckoview.GeckoSession

// gecko's own copy, paste and "process text" menu, plus a search for the selected text in a new tab next to this one.
// franken's own "search with franken" entry is hidden from the process text list, the search item does the same job
class Selection(private val b: Browser, private val tab: Tab) : BasicSelectionActionDelegate(b.activity) {
    override fun getAllActions(): Array<String> = arrayOf(SEARCH) + super.getAllActions()

    override fun isActionAvailable(id: String): Boolean {
        if (id != SEARCH) return super.isActionAvailable(id)
        val sel = mSelection ?: return false
        return sel.text.isNotBlank() && sel.flags and GeckoSession.SelectionActionDelegate.FLAG_IS_EDITABLE == 0
    }

    override fun prepareAction(id: String, item: MenuItem) {
        if (id == SEARCH) item.title = "Search" else super.prepareAction(id, item)
    }

    // gecko adds one item per app that takes selected text, franken's own among them
    override fun onPrepareActionMode(mode: ActionMode, menu: Menu): Boolean {
        val changed = super.onPrepareActionMode(mode, menu)
        for (i in 0 until menu.size()) {
            val item = menu.getItem(i)
            if (item.intent?.component?.packageName == b.activity.packageName) item.isVisible = false
        }
        return changed
    }

    override fun performAction(id: String, item: MenuItem): Boolean {
        if (id != SEARCH) return super.performAction(id, item)
        val text = mSelection?.text?.trim()?.take(500) ?: return false
        clearSelection()
        b.openFrom(tab, b.store.searchUrl(text))
        return true
    }

    companion object {
        const val SEARCH = "ie.semyon.franken.SEARCH"
    }
}
