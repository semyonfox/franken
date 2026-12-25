package ie.semyon.franken

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.Translate
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.ModalBottomSheetProperties
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.SecureFlagPolicy
import java.util.Locale

// any language gecko has models for, the phone's own first. the page's language is left out
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun TranslatePicker(b: Browser, ui: Ui) {
    val tab = b.active ?: return
    val close = { ui.translatePicker = false }
    LaunchedEffect(Unit) { b.translation.loadTargets() }
    val mine = LocalConfiguration.current.locales[0].language
    // gecko lists chinese twice (zh-Hans, zh-Hant), so tags with a script keep it in the name
    fun label(code: String) = Locale.forLanguageTag(code).let { if (it.script.isEmpty()) languageName(code) else it.getDisplayName(Locale.getDefault()) }
    val from = tab.docLang?.let { Locale.forLanguageTag(it.replace('_', '-')).language }
    var query by remember { mutableStateOf("") }
    // matches the name in the phone's language or the language's own, so "german" and "deutsch" both find it
    fun matches(code: String) = query.isBlank() || listOf(label(code), Locale.forLanguageTag(code).getDisplayName(Locale.forLanguageTag(code)))
        .any { it.contains(query.trim(), ignoreCase = true) }
    val targets = b.translation.targets?.let { all ->
        all.filter { Locale.forLanguageTag(it).language != from }
            .sortedWith(compareBy({ Locale.forLanguageTag(it).language != mine }, { label(it) }))
    }
    val shown = targets?.filter(::matches)
    // fully open, so the search box stays above the keyboard
    ModalBottomSheet(onDismissRequest = close, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = MaterialTheme.colorScheme.surface,
        properties = ModalBottomSheetProperties(securePolicy = if (tab.private) SecureFlagPolicy.SecureOn else SecureFlagPolicy.Inherit)) {
        Text(if (from != null) "Translate from ${languageName(from)} into" else "Translate into",
            Modifier.padding(horizontal = 24.dp, vertical = 8.dp).semantics { heading() }, style = MaterialTheme.typography.titleMedium)
        when {
            targets == null -> Text("Loading languages", Modifier.padding(24.dp), color = MaterialTheme.colorScheme.onSurfaceVariant)
            targets.isEmpty() -> Text("Translation isn't available right now", Modifier.padding(24.dp), color = MaterialTheme.colorScheme.onSurfaceVariant)
            else -> {
                PlainField(query, { query = it }, "Search languages", Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 8.dp),
                    onGo = { shown?.firstOrNull()?.let { close(); b.translation.translate(tab, it) } })
                if (shown.isNullOrEmpty()) Text("No language matches “${query.trim()}”", Modifier.padding(24.dp), color = MaterialTheme.colorScheme.onSurfaceVariant)
                LazyColumn(Modifier.fillMaxWidth().padding(bottom = 16.dp)) {
                    items(shown.orEmpty(), key = { it }) { code ->
                        Text(label(code), Modifier.fillMaxWidth().clickable(role = Role.Button) { close(); b.translation.translate(tab, code) }
                            .heightIn(min = 48.dp).padding(horizontal = 24.dp, vertical = 14.dp), fontSize = 16.sp)
                    }
                }
            }
        }
    }
}

// a small pill rather than a popup, so it never covers the page. the first translation of a language pair
// downloads its models, which the chip says before anything is fetched
@Composable
fun TranslateChip(b: Browser, ui: Ui) {
    val tab = b.active ?: return
    if (!tab.offerTranslate || tab.translated || tab.custom || ui.overlay != Overlay.NONE || ui.editing || ui.finding) return
    val c = MaterialTheme.colorScheme
    val lang = languageName(tab.docLang)
    var menu by remember { mutableStateOf(false) }
    Box(Modifier.fillMaxWidth().padding(bottom = 6.dp), contentAlignment = Alignment.Center) {
        Surface(shape = RoundedCornerShape(50), color = c.surfaceContainerHigh, contentColor = c.onSurface, shadowElevation = 2.dp) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Row(
                    Modifier.clickable(role = Role.Button) { b.translation.translate(tab) }.heightIn(min = 48.dp).padding(start = 14.dp, end = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(Icons.Outlined.Translate, null, Modifier.size(18.dp), tint = c.primary)
                    Spacer(Modifier.width(8.dp))
                    Text("Translate from $lang", fontSize = 14.sp, fontWeight = FontWeight.Medium)
                    tab.translateSize?.takeIf { it > 0 }?.let {
                        Text(" · ${(it + 999_999) / 1_000_000} MB once", fontSize = 13.sp, color = c.onSurfaceVariant)
                    }
                }
                Box {
                    IconButton(onClick = { menu = true }) { Icon(Icons.Filled.MoreVert, "Translation options", Modifier.size(20.dp)) }
                    DropdownMenu(menu, { menu = false }) {
                        DropdownMenuItem({ Text("Always translate $lang") }, { menu = false; b.translation.always(tab) })
                        DropdownMenuItem({ Text("Translate into another language") }, { menu = false; ui.translatePicker = true })
                        if (!tab.private) DropdownMenuItem({ Text("Never for this site") }, { menu = false; b.translation.neverForSite(tab) })
                    }
                }
                IconButton(onClick = { b.translation.dismiss(tab) }) { Icon(Icons.Outlined.Close, "Dismiss", Modifier.size(20.dp)) }
            }
        }
    }
}
