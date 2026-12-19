package ie.semyon.franken

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.error
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.json.JSONArray
import org.json.JSONObject
import java.net.URLEncoder

// a search engine the user added. "kw words" in the address bar loads template with %s swapped for the words
data class CustomSearch(val name: String, val keyword: String, val template: String)

fun CustomSearch.json(): JSONObject = JSONObject().put("name", name).put("keyword", keyword).put("template", template)

// state.json and imported files both come through here, so a hand-edited file can't bring in a template or a
// duplicate keyword the dialog would have refused
fun JSONArray.customSearches(): List<CustomSearch> {
    val out = ArrayList<CustomSearch>()
    forEachObj { o ->
        val keyword = o.optString("keyword").trim()
        val template = o.optString("template").trim()
        if (keywordError(keyword, out) == null && templateError(template) == null) {
            out += CustomSearch(o.optString("name").trim().ifBlank { hostOf(template) }, keyword, template)
        }
    }
    return out
}

// null when the template is safe to load, otherwise what's wrong with it in words the dialog can show.
// only http and https get through, which keeps out javascript:, data:, file:, intent: and the rest
fun templateError(template: String): String? {
    val t = template.trim()
    if (t.isEmpty()) return "Enter the address of the site's search"
    if (t.any { it.isWhitespace() || it.isISOControl() }) return "The address can't have spaces in it"
    val rest = when {
        t.startsWith("https://", ignoreCase = true) -> t.substring(8)
        t.startsWith("http://", ignoreCase = true) -> t.substring(7)
        else -> return "The address must start with https:// or http://"
    }
    val host = rest.takeWhile { it != '/' && it != '?' && it != '#' }
    // a login part or a backslash can make the address go somewhere other than where it reads, and the
    // search words have no business in the site name
    if (host.isEmpty() || host.any { it == '@' || it == '\\' || it == '%' }) return "The address needs a plain site name, like example.com"
    if ("%s" !in rest.substring(host.length)) return "Put %s after the site name, where the search words go"
    return null
}

// null when the keyword can be used. others is every custom search except the one being edited
fun keywordError(keyword: String, others: List<CustomSearch>): String? {
    val k = keyword.trim()
    if (k.isEmpty()) return "Enter a keyword, like yt"
    // with a colon the address bar would read "kw: words" as an address, so the keyword would never fire
    if (k.any { it.isWhitespace() || it == ':' }) return "A keyword is one word, with no spaces or colons"
    if (others.any { it.keyword.equals(k, ignoreCase = true) }) return "Another search engine already uses $k"
    return null
}

// the words go in form encoded. before the ? a plus would be read as a real plus, so spaces become %20 there
private fun fill(template: String, query: String): String {
    val enc = URLEncoder.encode(query, "UTF-8")
    val cut = template.indexOf('?').let { if (it < 0) template.length else it }
    return template.substring(0, cut).replace("%s", enc.replace("+", "%20")) + template.substring(cut).replace("%s", enc)
}

class SearchHit(val label: String, val keyword: String, val query: String, private val template: String) {
    val url: String get() = fill(template, query)
}

// "kw words" against the user's keywords first, so one of theirs can replace a built-in, then SiteSearch
fun Store.keywordSearch(input: String): SearchHit? {
    val t = input.trim()
    val space = t.indexOf(' ')
    if (space <= 0) return null
    val q = t.substring(space + 1).trim()
    if (q.isEmpty()) return null
    val kw = t.substring(0, space)
    searches.firstOrNull { it.keyword.equals(kw, ignoreCase = true) }?.let { return SearchHit(it.name, it.keyword, q, it.template) }
    return SiteSearch.match(t)?.let { (site, words) -> SearchHit(site.label, site.keyword, words, site.template) }
}

// the custom search engine chosen as the default, while it still exists. Settings.engine stays set underneath,
// so deleting the entry, or importing settings without it, drops back to the built-in engine
val Store.customDefault: CustomSearch?
    get() = settings.customEngine?.let { k -> searches.firstOrNull { it.keyword.equals(k, ignoreCase = true) } }

val Store.engineLabel: String get() = customDefault?.name ?: (settings.engine ?: Engine.DDG).label

fun Store.searchUrl(query: String): String =
    fill(customDefault?.template ?: (settings.engine ?: Engine.DDG).url(settings.searchAi), query)

private fun deleteSearch(b: Browser, c: CustomSearch) {
    val s = b.store.settings
    b.store.searches.remove(c)
    // otherwise a later entry that reuses the keyword would quietly become the default
    if (s.customEngine.equals(c.keyword, ignoreCase = true)) s.customEngine = null
    b.store.save()
    b.message = "Deleted ${c.name}"
}

// ---- settings ---------------------------------------------------------------------------

private const val NEW = -1

@Composable
fun CustomEnginesPage(b: Browser) {
    val store = b.store
    // an index into store.searches, or NEW
    var editing by remember { mutableStateOf<Int?>(null) }
    EnginesNote("Add the search of any site. In the address bar, type its keyword, a space, then what you're looking for.")
    EnginesHeading("Your search engines")
    if (store.searches.isEmpty()) EnginesNote("None yet")
    val default = store.customDefault
    store.searches.forEachIndexed { i, c ->
        SearchRow(
            c, c == default,
            onEdit = { editing = i },
            onDefault = { store.settings.customEngine = c.keyword; store.save() },
            onDelete = { deleteSearch(b, c) },
        )
    }
    Row(
        Modifier.fillMaxWidth().heightIn(min = 48.dp).clickable(role = Role.Button) { editing = NEW }.padding(horizontal = 20.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(Icons.Outlined.Add, null, Modifier.size(20.dp), tint = MaterialTheme.colorScheme.primary)
        Spacer(Modifier.width(16.dp))
        Text("Add search engine", fontSize = 16.sp, color = MaterialTheme.colorScheme.primary)
    }
    EnginesNote(
        "The built-in keywords still work: " + SiteSearch.entries.joinToString(", ") { "${it.keyword} ${it.label}" } +
            ". One of yours with the same keyword replaces it.",
    )
    SearchEngineChoice(b)
    editing?.let { i -> CustomSearchDialog(b, i) { editing = null } }
}

// the default engine, built-in or custom, as one radio group. picking a built-in clears the custom choice
@Composable
fun SearchEngineChoice(b: Browser) {
    val s = b.store.settings
    val custom = b.store.customDefault
    EnginesHeading("Default search engine")
    Column(Modifier.selectableGroup()) {
        Engine.entries.forEach { e ->
            EngineRadio(e.label, custom == null && (s.engine ?: Engine.DDG) == e) { s.engine = e; s.customEngine = null; b.store.save() }
        }
        b.store.searches.forEach { c ->
            EngineRadio("${c.name} (custom)", c == custom) { s.customEngine = c.keyword; b.store.save() }
        }
    }
}

// these three look like Header, RadioRow and the grey notes in SettingsUi, whose helpers are private to that file
@Composable
private fun EnginesHeading(text: String) {
    Text(
        text, Modifier.padding(start = 20.dp, top = 18.dp, bottom = 4.dp).semantics { heading() },
        color = MaterialTheme.colorScheme.primary, fontSize = 13.sp, fontWeight = FontWeight.SemiBold,
    )
}

@Composable
private fun EnginesNote(text: String) {
    Text(text, Modifier.padding(horizontal = 20.dp, vertical = 8.dp), fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

@Composable
private fun EngineRadio(text: String, selected: Boolean, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().selectable(selected, role = Role.RadioButton, onClick = onClick).padding(horizontal = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RadioButton(selected, null, Modifier.minimumInteractiveComponentSize())
        Text(text, fontSize = 15.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
private fun SearchRow(c: CustomSearch, isDefault: Boolean, onEdit: () -> Unit, onDefault: () -> Unit, onDelete: () -> Unit) {
    // touch deletes from the dialog and picks the default in the list below. TalkBack can do both from the row
    val actions = buildList {
        if (!isDefault) add(CustomAccessibilityAction("Use as default search engine") { onDefault(); true })
        add(CustomAccessibilityAction("Delete") { onDelete(); true })
    }
    val host = hostOf(c.template)
    Column(
        Modifier.fillMaxWidth().heightIn(min = 48.dp).clickable(onClickLabel = "edit", role = Role.Button, onClick = onEdit)
            .semantics { customActions = actions }.padding(horizontal = 20.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.Center,
    ) {
        Text(c.name, fontSize = 16.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Text(
            "Keyword ${c.keyword} · $host" + if (isDefault) " · default" else "",
            // the dots are only there to look at
            Modifier.semantics { contentDescription = "Keyword ${c.keyword}, $host" + if (isDefault) ", default search engine" else "" },
            fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun CustomSearchDialog(b: Browser, index: Int, dismiss: () -> Unit) {
    val list = b.store.searches
    val old = list.getOrNull(index)
    var name by remember { mutableStateOf(old?.name.orEmpty()) }
    var keyword by remember { mutableStateOf(old?.keyword.orEmpty()) }
    var template by remember { mutableStateOf(old?.template.orEmpty()) }
    // nothing is flagged until the first save, so TalkBack isn't told off halfway through typing an address.
    // after that the errors follow the typing and clear as each one is fixed
    var tried by remember { mutableStateOf(false) }
    val others = list.filterIndexed { i, _ -> i != index }
    val keywordErr = if (tried) keywordError(keyword, others) else null
    val templateErr = if (tried) templateError(template) else null
    val replaced = SiteSearch.entries.firstOrNull { it.keyword.equals(keyword.trim(), ignoreCase = true) }
    val keywordFocus = remember { FocusRequester() }
    val templateFocus = remember { FocusRequester() }
    val title = if (old == null) "Add search engine" else "Edit ${old.name}"

    fun save() {
        val k = keyword.trim()
        val t = template.trim()
        val keywordBad = keywordError(k, others) != null
        if (keywordBad || templateError(t) != null) {
            tried = true
            // the first field that needs fixing takes focus, and TalkBack reads its error with it
            (if (keywordBad) keywordFocus else templateFocus).requestFocus()
            return
        }
        val entry = CustomSearch(name.trim().ifBlank { hostOf(t) }, k, t)
        if (old == null) {
            list += entry
        } else {
            list[index] = entry
            // the default is stored by keyword, so it has to follow a rename
            val s = b.store.settings
            if (s.customEngine.equals(old.keyword, ignoreCase = true)) s.customEngine = k
        }
        b.store.save()
        dismiss()
    }

    AlertDialog(
        onDismissRequest = dismiss,
        modifier = Modifier.semantics { paneTitle = title },
        title = { Text(title, Modifier.semantics { heading() }, maxLines = 2, overflow = TextOverflow.Ellipsis) },
        text = {
            // scrolls, three fields and the keyboard don't fit a small screen
            Column(Modifier.verticalScroll(rememberScrollState())) {
                OutlinedTextField(
                    name, { name = it }, Modifier.fillMaxWidth(), label = { Text("Name") }, singleLine = true,
                    keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Words, imeAction = ImeAction.Next),
                )
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(
                    keyword, { keyword = it },
                    Modifier.fillMaxWidth().focusRequester(keywordFocus).semantics { if (keywordErr != null) error(keywordErr) },
                    label = { Text("Keyword") }, singleLine = true, isError = keywordErr != null,
                    keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.None, autoCorrectEnabled = false, imeAction = ImeAction.Next),
                )
                FieldNote(keywordErr, replaced?.let { "Replaces the built-in ${it.label} keyword" } ?: "Type this, a space, then your search")
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(
                    template, { template = it },
                    Modifier.fillMaxWidth().focusRequester(templateFocus).semantics { if (templateErr != null) error(templateErr) },
                    label = { Text("Address with %s") }, singleLine = true, isError = templateErr != null,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Done),
                    keyboardActions = KeyboardActions(onDone = { save() }),
                )
                FieldNote(templateErr, "Search on the site, copy the address of the results, then swap your words for %s")
                if (old != null) {
                    TextButton(onClick = { deleteSearch(b, old); dismiss() }, modifier = Modifier.semantics { contentDescription = "Delete ${old.name}" }) {
                        Text("Delete", color = MaterialTheme.colorScheme.error)
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = { save() }) { Text(if (old == null) "Add" else "Save") } },
        dismissButton = { TextButton(onClick = dismiss) { Text("Cancel") } },
    )
}

// the hint and the error share one node that is always in the tree: TalkBack reads a live region when its
// text changes, not when it first appears, so an error that popped in as a new node could go unannounced
@Composable
private fun FieldNote(problem: String?, hint: String) {
    Text(
        problem ?: hint,
        Modifier.padding(start = 16.dp, top = 4.dp, end = 16.dp).semantics { liveRegion = LiveRegionMode.Polite },
        fontSize = 12.sp,
        color = if (problem != null) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
    )
}
