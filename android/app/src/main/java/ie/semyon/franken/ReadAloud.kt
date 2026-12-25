package ie.semyon.franken

import android.os.Handler
import android.os.Looper
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Pause
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material.icons.outlined.SkipNext
import androidx.compose.material.icons.outlined.SkipPrevious
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.util.Locale

// reads the page's article with the phone's own text-to-speech, paragraph by paragraph. the whole rest of the
// article is queued with the engine, so it keeps talking while the app is in the background, and the media
// notification keeps the process alive and gives lock screen controls
class ReadAloud(private val b: Browser) {
    var tab by mutableStateOf<Tab?>(null)
        private set
    var title by mutableStateOf("")
        private set
    var parts by mutableStateOf<List<String>>(emptyList())
        private set
    var index by mutableIntStateOf(0)
        private set
    var playing by mutableStateOf(false)
        private set

    private var tts: TextToSpeech? = null
    private var ready = false
    // bumped on every requeue, so callbacks from the queue that was just dropped are ignored
    private var gen = 0
    // counts engines made, so a late init from one already shut down is ignored
    private var engines = 0
    private val main = Handler(Looper.getMainLooper())
    private val ctx get() = b.activity.applicationContext

    private val controls = object : MediaControls {
        override fun play() = resume()
        override fun pause() = this@ReadAloud.pause()
        override fun stop() = this@ReadAloud.stop()
    }

    fun start(t: Tab) {
        stop()
        val asked = gen
        b.message = "Finding the article"
        b.blocker.articleText { found, list ->
            // stopped or started again while the text was on its way
            if (gen != asked) return@articleText
            if (list.isEmpty()) {
                b.message = "Couldn't find an article to read on this page"
                return@articleText
            }
            if (t !in b.store.tabs) return@articleText
            b.message = null
            tab = t
            title = found.ifBlank { t.title.ifBlank { t.host } }
            parts = chunk(list)
            index = 0
            playing = true
            notifyService()
            // speaking starts once the engine has bound, in onInit
            val mine = ++engines
            tts = TextToSpeech(ctx) { status -> main.post { if (engines == mine) onInit(status, t) } }.also { listen(it) }
        }
    }

    private fun onInit(status: Int, t: Tab) {
        val e = tts ?: return
        if (status != TextToSpeech.SUCCESS) {
            b.message = "This phone has no text-to-speech voice. Add one in Android settings, Accessibility."
            stop()
            return
        }
        ready = true
        // the page's own language first, the phone's if there's no voice for it
        val lang = t.docLang?.let { Locale.forLanguageTag(it) }
        if (lang == null || e.setLanguage(lang) < TextToSpeech.LANG_AVAILABLE) e.setLanguage(Locale.getDefault())
        if (playing) speakFromIndex()
    }

    private fun listen(e: TextToSpeech) = e.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
        override fun onStart(id: String) {
            main.post { parse(id)?.let { (g, i) -> if (g == gen) index = i } }
        }

        override fun onDone(id: String) {
            main.post { parse(id)?.let { (g, i) -> if (g == gen && i == parts.lastIndex) finished() } }
        }

        @Deprecated("still called on older engines")
        override fun onError(id: String?) {}

        override fun onError(id: String?, errorCode: Int) {
            main.post { if (id != null && parse(id)?.first == gen) { b.message = "Read aloud stopped, the voice reported an error"; stop() } }
        }
    })

    private fun parse(id: String): Pair<Int, Int>? {
        val g = id.substringBefore(':').toIntOrNull() ?: return null
        val i = id.substringAfter(':').toIntOrNull() ?: return null
        return g to i
    }

    private fun speakFromIndex() {
        val e = tts ?: return
        if (!ready) return
        gen++
        e.stop()
        e.setSpeechRate(b.store.settings.readSpeed / 100f)
        for (i in index until parts.size) e.speak(parts[i], TextToSpeech.QUEUE_ADD, null, "$gen:$i")
        playing = true
        notifyService()
    }

    fun pause() {
        gen++
        tts?.stop()
        playing = false
        notifyService()
    }

    fun resume() {
        if (tab == null) return
        playing = true
        speakFromIndex()
    }

    fun skip(delta: Int) {
        if (parts.isEmpty()) return
        index = (index + delta).coerceIn(0, parts.lastIndex)
        if (playing) speakFromIndex()
    }

    fun cycleSpeed() {
        val s = b.store.settings
        val i = SPEEDS.indexOf(s.readSpeed)
        s.readSpeed = SPEEDS[(i + 1) % SPEEDS.size]
        b.store.save()
        if (playing) speakFromIndex()
    }

    private fun finished() {
        b.message = "Finished reading"
        stop()
    }

    // gives the voice engine back, it holds a service binding and its own memory
    fun stop() {
        gen++
        tts?.stop()
        tts?.shutdown()
        tts = null
        ready = false
        playing = false
        tab = null
        parts = emptyList()
        index = 0
        MediaService.stop(ctx, OWNER)
    }

    private fun notifyService() {
        val t = tab ?: return
        MediaService.play(ctx, OWNER, t.private, controls, playing, title = title, artist = "Read aloud, ${t.host}")
    }

    companion object {
        // tab ids count up from 1, so this can't clash with a page's own media
        const val OWNER = -1L
        val SPEEDS = listOf(100, 125, 150, 175, 200, 75)

        // engines refuse an utterance longer than this, long paragraphs are split on sentence ends
        private val MAX = TextToSpeech.getMaxSpeechInputLength() - 100

        fun chunk(parts: List<String>): List<String> = parts.flatMap { p ->
            if (p.length <= MAX) return@flatMap listOf(p)
            val out = ArrayList<String>()
            for (sentence in p.split(Regex("(?<=[.!?])\\s+"))) {
                val last = out.lastOrNull()
                if (last != null && last.length + sentence.length + 1 <= MAX) out[out.lastIndex] = "$last $sentence"
                else out += sentence.chunked(MAX)
            }
            out
        }
    }
}

fun speedLabel(percent: Int): String =
    (percent / 100.0).toString().trimEnd('0').trimEnd('.') + "×"

@Composable
fun ReadAloudBar(b: Browser) {
    val r = b.speech ?: return
    r.tab ?: return
    val c = MaterialTheme.colorScheme
    val speed = b.store.settings.readSpeed
    Surface(
        Modifier.padding(horizontal = 12.dp, vertical = 4.dp).fillMaxWidth().semantics { paneTitle = "Read aloud" },
        shape = RoundedCornerShape(16.dp),
        color = c.surfaceContainerHigh,
        shadowElevation = 6.dp,
    ) {
        Row(Modifier.padding(start = 14.dp, end = 2.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(
                Modifier.weight(1f).padding(vertical = 8.dp)
                    .clearAndSetSemantics { contentDescription = "Reading ${r.title}, part ${r.index + 1} of ${r.parts.size}" },
            ) {
                Text(r.title, maxLines = 1, overflow = TextOverflow.Ellipsis, fontSize = 13.sp, fontWeight = FontWeight.Medium, color = c.onSurface)
                Text("${r.index + 1} of ${r.parts.size}", fontSize = 12.sp, color = c.onSurfaceVariant)
            }
            BarButton(Icons.Outlined.SkipPrevious, "Previous paragraph") { r.skip(-1) }
            BarButton(if (r.playing) Icons.Outlined.Pause else Icons.Outlined.PlayArrow, if (r.playing) "Pause" else "Play") {
                if (r.playing) r.pause() else r.resume()
            }
            BarButton(Icons.Outlined.SkipNext, "Next paragraph") { r.skip(1) }
            TextButton(
                onClick = { r.cycleSpeed() },
                modifier = Modifier.size(52.dp, 48.dp).semantics { contentDescription = "Reading speed ${speedLabel(speed)}, tap to change" },
                contentPadding = PaddingValues(0.dp),
            ) { Text(speedLabel(speed), fontSize = 13.sp) }
            BarButton(Icons.Outlined.Close, "Stop reading") { r.stop() }
        }
    }
}
