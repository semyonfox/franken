package ie.semyon.franken

import android.net.Uri
import android.os.Bundle
import androidx.browser.customtabs.CustomTabsService
import androidx.browser.customtabs.CustomTabsSessionToken
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.OpenInNew
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.LockOpen
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material.icons.outlined.Public
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

// apps look for a browser offering this service before they open a custom tab in it. franken takes the sessions
// but none of the extras: no prefetching for another app, and no message channel into the page
class CustomTabs : CustomTabsService() {
    override fun warmup(flags: Long) = true
    override fun newSession(sessionToken: CustomTabsSessionToken) = true
    override fun mayLaunchUrl(sessionToken: CustomTabsSessionToken, url: Uri?, extras: Bundle?, otherLikelyBundles: MutableList<Bundle>?) = false
    override fun extraCommand(commandName: String, args: Bundle?): Bundle? = null
    override fun updateVisuals(sessionToken: CustomTabsSessionToken, bundle: Bundle?) = false
    override fun requestPostMessageChannel(sessionToken: CustomTabsSessionToken, postMessageOrigin: Uri) = false
    override fun postMessage(sessionToken: CustomTabsSessionToken, message: String, extras: Bundle?) = RESULT_FAILURE_DISALLOWED
    override fun validateRelationship(sessionToken: CustomTabsSessionToken, relation: Int, origin: Uri, extras: Bundle?) = false
    override fun receiveFile(sessionToken: CustomTabsSessionToken, uri: Uri, purpose: Int, extras: Bundle?) = false
}

// a custom tab's bar: close back to the app, where you are, share, and a way out into franken or the site's own app
@Composable
fun CustomBar(b: Browser, tab: Tab) {
    val c = MaterialTheme.colorScheme
    var menu by remember { mutableStateOf(false) }
    // only looked up when the menu opens, it asks the package manager
    val app = remember(menu, tab.url) { if (menu) b.appFor(tab.url) else null }
    Surface(color = c.surface, modifier = Modifier.fillMaxWidth().height(BAR)) {
        Column {
            Row(Modifier.weight(1f).padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                BarButton(Icons.Outlined.Close, "Close and go back") { b.closeAppTab(tab) }
                Column(
                    Modifier.weight(1f).padding(horizontal = 6.dp)
                        .semantics(mergeDescendants = true) { contentDescription = "${tab.title.ifBlank { tab.host }}, ${tab.url}" },
                ) {
                    Text(
                        tab.title.ifBlank { tab.host.ifBlank { "Loading" } }, Modifier.clearAndSetSemantics {},
                        fontSize = 15.sp, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    )
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        val insecure = tab.secure == false
                        Icon(
                            if (insecure) Icons.Outlined.LockOpen else Icons.Outlined.Lock, null, Modifier.size(12.dp),
                            tint = if (insecure) c.error else c.onSurfaceVariant,
                        )
                        Spacer(Modifier.width(4.dp))
                        Text(
                            tab.host.ifBlank { tab.url }, Modifier.clearAndSetSemantics {},
                            fontSize = 12.sp, color = c.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                BarButton(Icons.Outlined.Share, "Share", enabled = !tab.isBlank) { b.share(tab) }
                Box {
                    BarButton(Icons.Outlined.MoreVert, "More") { menu = true }
                    DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                        DropdownMenuItem(
                            text = { Text("Open in Franken") },
                            leadingIcon = { Icon(Icons.Outlined.Public, null) },
                            onClick = { menu = false; b.adopt(tab) },
                        )
                        if (app != null) {
                            DropdownMenuItem(
                                text = { Text("Open in ${app.second}") },
                                leadingIcon = { Icon(Icons.AutoMirrored.Outlined.OpenInNew, null) },
                                onClick = { menu = false; b.openInApp(tab, app.first) },
                            )
                        }
                    }
                }
            }
            HorizontalDivider(color = c.outlineVariant.copy(alpha = 0.5f))
        }
    }
}
