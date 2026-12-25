package ie.semyon.franken

import android.view.inputmethod.EditorInfo
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.KeyboardArrowDown
import androidx.compose.material.icons.outlined.KeyboardArrowUp
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.InterceptPlatformTextInput
import androidx.compose.ui.platform.PlatformTextInputMethodRequest
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.collectLatest
import org.mozilla.geckoview.GeckoSession

@Composable
fun FindBar(b: Browser, ui: Ui) {
    val tab = b.active ?: return
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { focus.requestFocus() }
    fun find(text: String?, back: Boolean = false) {
        val finder = tab.session?.finder ?: return
        finder.displayFlags = GeckoSession.FINDER_DISPLAY_HIGHLIGHT_ALL
        finder.find(text, if (back) GeckoSession.FINDER_FIND_BACKWARDS else 0).accept { r ->
            if (ui.finding && b.active === tab && (text == null || text == ui.findText)) {
                ui.findCount = if (r == null || !r.found) "0/0" else "${r.current}/${r.total}"
            }
        }
    }
    Surface(color = MaterialTheme.colorScheme.surface, modifier = Modifier.fillMaxWidth().height(BAR)) {
        Row(Modifier.padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            PlainField(
                ui.findText,
                { ui.findText = it; if (it.isNotEmpty()) find(it) else { tab.session?.finder?.clear(); ui.findCount = "" } },
                "Find in page",
                Modifier.weight(1f).focusRequester(focus),
                onGo = { find(null) },
            )
            Text(
                ui.findCount, fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 6.dp).semantics {
                    liveRegion = LiveRegionMode.Polite
                    contentDescription = ui.findCount.split("/").let { if (it.size == 2) "match ${it[0]} of ${it[1]}" else "" }
                },
            )
            BarButton(Icons.Outlined.KeyboardArrowUp, "Previous") { find(null, back = true) }
            BarButton(Icons.Outlined.KeyboardArrowDown, "Next") { find(null) }
            BarButton(Icons.Outlined.Close, "Close find") { ui.closeFind(tab) }
        }
    }
}

// asks the keyboard not to learn from or remember what's typed while on() is true, the same flag chrome and
// firefox set in private tabs. on() must read snapshot state: a field can stay focused while it flips, say the
// active tab changes under the find bar, so the keyboard is restarted with the new flag rather than keeping the old one.
// dialogs and sheets inherit this through composition locals, and nested uses add up, any one of them turns it on
@OptIn(ExperimentalComposeUiApi::class)
@Composable
fun NoKeyboardLearning(on: () -> Boolean, content: @Composable () -> Unit) {
    val current by rememberUpdatedState(on)
    InterceptPlatformTextInput(
        interceptor = { request, next ->
            val quiet = object : PlatformTextInputMethodRequest {
                override fun createInputConnection(outAttributes: EditorInfo) =
                    request.createInputConnection(outAttributes).also {
                        outAttributes.imeOptions = outAttributes.imeOptions or EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING
                    }
            }
            // each new startInputMethod cancels the last and restarts input, so the keyboard reads fresh EditorInfo
            snapshotFlow { current() }.collectLatest { private -> next.startInputMethod(if (private) quiet else request) }
            awaitCancellation()
        },
        content = content,
    )
}

@Composable
fun PlainField(
    value: String,
    onChange: (String) -> Unit,
    hint: String,
    modifier: Modifier = Modifier,
    keyboard: KeyboardType = KeyboardType.Text,
    onGo: () -> Unit = {},
) {
    val c = MaterialTheme.colorScheme
    BasicTextField(
        value = value,
        onValueChange = onChange,
        singleLine = true,
        textStyle = MaterialTheme.typography.bodyLarge.copy(color = c.onSurface),
        cursorBrush = SolidColor(c.primary),
        keyboardOptions = KeyboardOptions(keyboardType = keyboard, imeAction = ImeAction.Go),
        keyboardActions = KeyboardActions(onGo = { onGo() }),
        modifier = modifier.semantics { contentDescription = hint }.clip(RoundedCornerShape(20.dp)).background(c.surfaceVariant)
            .padding(horizontal = 16.dp, vertical = 10.dp),
        decorationBox = { inner ->
            Box {
                if (value.isEmpty()) Text(hint, Modifier.clearAndSetSemantics {}, color = c.onSurfaceVariant)
                inner()
            }
        },
    )
}
