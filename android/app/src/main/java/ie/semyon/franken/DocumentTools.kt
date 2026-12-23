package ie.semyon.franken

import android.graphics.Color
import android.graphics.Paint
import android.graphics.pdf.PdfDocument
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import android.util.Xml
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import org.xmlpull.v1.XmlPullParser
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.zip.ZipFile

private val office = setOf("docx", "xlsx", "pptx", "odt", "ods", "odp")
internal val Download.isDocument get() = extension in office || extension in setOf("txt", "md", "csv", "tsv", "log") || mime == "text/plain"

private const val MAX_CHARACTERS = 500_000

// read document text only. never resolve relationships, external entities, embedded
// objects or formulas. all parts share a budget including shared spreadsheet strings
private class OfficeReader(val zip: ZipFile) {
    private var remaining = 12L * 1024 * 1024
    private val output = StringBuilder()
    private val strings = mutableListOf<String>()

    private fun part(path: String, onToken: (XmlPullParser, Int) -> Unit) {
        val entry = zip.getEntry(path) ?: return
        val buffer = ByteArrayOutputStream()
        zip.getInputStream(entry).use { remaining -= it.copyBounded(buffer, remaining) }
        val parser = Xml.newPullParser()
        parser.setFeature(XmlPullParser.FEATURE_PROCESS_DOCDECL, false)
        parser.setFeature(XmlPullParser.FEATURE_PROCESS_NAMESPACES, true)
        parser.setInput(buffer.toByteArray().inputStream(), null)
        while (true) {
            val token = parser.nextToken()
            if (token == XmlPullParser.END_DOCUMENT) break
            if (token == XmlPullParser.DOCDECL || parser.depth > 96) throw ToolError("Unsupported document structure.")
            onToken(parser, token)
            if (output.length > MAX_CHARACTERS || strings.size > 100_000) throw FileTooLarge()
        }
    }

    private fun paragraphs(path: String, openDocument: Boolean = false) {
        var textDepth = 0
        part(path) { parser, token ->
            when (token) {
                XmlPullParser.START_TAG -> when (parser.name) {
                    "t" -> if (!openDocument) textDepth = parser.depth
                    "p", "h" -> if (openDocument) textDepth = parser.depth
                    "tab" -> output.append('\t')
                    "br", "line-break" -> output.append('\n')
                    "s" -> if (openDocument) output.append(' ')
                }
                XmlPullParser.TEXT, XmlPullParser.CDSECT, XmlPullParser.ENTITY_REF ->
                    if (textDepth > 0) output.append(parser.text.orEmpty())
                XmlPullParser.END_TAG -> {
                    if (parser.depth == textDepth) textDepth = 0
                    when (parser.name) {
                        "p", "h", "tr", "table-row" -> output.append('\n')
                        "tc", "table-cell" -> {
                            if (output.endsWith("\n")) output.setLength(output.length - 1)
                            output.append('\t')
                        }
                    }
                }
            }
        }
    }

    private fun spreadsheet(path: String) {
        var type = ""
        var text = false
        val value = StringBuilder()
        part(path) { p, token ->
            when (token) {
                XmlPullParser.START_TAG -> when (p.name) {
                    "c", "si" -> {
                        type = p.getAttributeValue(null, "t").orEmpty()
                        value.clear()
                    }
                    "t", "v" -> text = true
                }
                XmlPullParser.TEXT, XmlPullParser.CDSECT, XmlPullParser.ENTITY_REF -> if (text) value.append(p.text.orEmpty())
                XmlPullParser.END_TAG -> when (p.name) {
                    "t", "v" -> text = false
                    "si" -> strings.add(value.toString())
                    "c" -> {
                        val raw = value.toString()
                        output.append(when (type) {
                            "s" -> strings.getOrNull(raw.toIntOrNull() ?: -1).orEmpty()
                            "b" -> if (raw == "1") "True" else "False"
                            else -> raw
                        }).append('\t')
                    }
                    "row" -> output.append('\n')
                }
            }
        }
    }

    fun read(extension: String): String {
        if (zip.size() > 5000) throw FileTooLarge()
        when (extension) {
            "docx" -> paragraphs("word/document.xml")
            "pptx", "xlsx" -> {
                val slides = extension == "pptx"
                if (!slides) spreadsheet("xl/sharedStrings.xml")
                val prefix = if (slides) "ppt/slides/slide" else "xl/worksheets/sheet"
                val pattern = Regex("$prefix([0-9]+)\\.xml")
                val parts = zip.entries().asSequence().mapNotNull { pattern.matchEntire(it.name) }
                    .sortedBy { it.groupValues[1].toIntOrNull() }.toList()
                for (match in parts) {
                    output.append(if (slides) "Slide " else "Sheet ").append(match.groupValues[1]).append("\n\n")
                    if (slides) paragraphs(match.value) else spreadsheet(match.value)
                    output.append("\n\n")
                }
            }
            else -> paragraphs("content.xml", openDocument = true)
        }
        return output.toString()
    }
}

private fun FileWork.readDocument(): String {
    val result = if (source.extension in office) {
        val file = stage(source, ".zip", 64L * 1024 * 1024)
        ZipFile(file).use { OfficeReader(it).read(source.extension) }
    } else {
        val buffer = ByteArrayOutputStream()
        resolver.read(source).use { it.copyBounded(buffer, 2L * 1024 * 1024) }
        String(buffer.toByteArray(), Charsets.UTF_8).removePrefix("\uFEFF")
    }
    if (result.length > MAX_CHARACTERS) throw FileTooLarge()
    if (result.isBlank()) throw ToolError("No readable text in this document. Try opening the original in another app.")
    return result.trim().replace("\r\n", "\n")
}

private suspend fun textToPdf(text: String, output: File) {
    val paint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { textSize = 12f; color = Color.BLACK }
    val layout = StaticLayout.Builder.obtain(text, 0, text.length, paint, 515)
        .setAlignment(Layout.Alignment.ALIGN_NORMAL).setLineSpacing(3f, 1f).build()
    val pdf = PdfDocument()
    try {
        var first = 0
        var number = 1
        while (first < layout.lineCount) {
            currentCoroutineContext().ensureActive()
            if (number > 500) throw FileTooLarge()
            val top = layout.getLineTop(first)
            var last = first
            while (last + 1 < layout.lineCount && layout.getLineBottom(last + 1) - top <= 762) last++
            val page = pdf.startPage(PdfDocument.PageInfo.Builder(595, 842, number++).create())
            try {
                page.canvas.apply {
                    translate(40f, 40f)
                    clipRect(0, 0, 515, layout.getLineBottom(last) - top)
                    translate(0f, -top.toFloat())
                    layout.draw(this)
                }
            } finally {
                pdf.finishPage(page)
            }
            first = last + 1
        }
        output.outputStream().use { pdf.writeTo(it) }
    } finally {
        pdf.close()
    }
}

@Composable
internal fun ColumnScope.DocumentTools(work: FileWork) {
    var text by remember { mutableStateOf("") }
    LaunchedEffect(work) { work.run("Reading document", opening = true, operation = { work.readDocument() }) { text = it } }
    val lines = remember(text) { text.lines().flatMap { if (it.length > 2000) it.chunked(2000) else listOf(it) } }
    FileHint("Text preview · Layout, images and formatting are omitted.", Modifier.padding(horizontal = 18.dp, vertical = 10.dp))
    SelectionContainer(Modifier.weight(1f)) {
        LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(18.dp)) {
            items(lines) { Text(it, style = MaterialTheme.typography.bodyMedium) }
        }
    }
    Row(Modifier.fillMaxWidth().padding(14.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
        TextButton(onClick = { work.b.openDownload(work.source) }) { Text("Open with") }
        Button(onClick = {
            work.create("${work.source.stem}.pdf", "application/pdf") { textToPdf(text, it) }
        }, enabled = text.isNotEmpty()) { Text("Save text as PDF") }
    }
}
