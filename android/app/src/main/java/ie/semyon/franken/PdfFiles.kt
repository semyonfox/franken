package ie.semyon.franken

import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import androidx.compose.runtime.*
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import com.tom_roush.pdfbox.cos.COSDictionary
import com.tom_roush.pdfbox.cos.COSName
import com.tom_roush.pdfbox.io.MemoryUsageSetting
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPage
import com.tom_roush.pdfbox.pdmodel.PDPageContentStream
import com.tom_roush.pdfbox.pdmodel.PDResources
import com.tom_roush.pdfbox.pdmodel.common.PDRectangle
import com.tom_roush.pdfbox.pdmodel.font.PDType0Font
import com.tom_roush.pdfbox.pdmodel.font.PDType1Font
import com.tom_roush.pdfbox.pdmodel.graphics.image.JPEGFactory
import com.tom_roush.pdfbox.pdmodel.graphics.image.LosslessFactory
import com.tom_roush.pdfbox.pdmodel.interactive.annotation.PDAnnotation
import com.tom_roush.pdfbox.pdmodel.interactive.annotation.PDAppearanceDictionary
import com.tom_roush.pdfbox.pdmodel.interactive.annotation.PDAppearanceStream
import com.tom_roush.pdfbox.pdmodel.interactive.form.PDCheckBox
import com.tom_roush.pdfbox.pdmodel.interactive.form.PDChoice
import com.tom_roush.pdfbox.pdmodel.interactive.form.PDRadioButton
import com.tom_roush.pdfbox.pdmodel.interactive.form.PDTerminalField
import com.tom_roush.pdfbox.pdmodel.interactive.form.PDTextField
import com.tom_roush.pdfbox.pdmodel.interactive.form.PDVariableText
import com.tom_roush.pdfbox.util.Matrix
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import java.io.File
import java.util.Locale
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sqrt

internal class FormEntry(val key: String, val label: String, val original: String, val check: Boolean, val options: List<String>) {
    var value by mutableStateOf(original)
}

internal class PdfSource(val file: File, val count: Int, val fields: List<FormEntry>, val signed: Boolean) {
    var preview by mutableStateOf(file)
}

internal data class Stamp(val image: Bitmap, val left: Float, val top: Float, val width: Float, val height: Float) {
    fun move(x: Float, y: Float) = copy(left = x.coerceIn(0f, (1f - width).coerceAtLeast(0f)), top = y.coerceIn(0f, (1f - height).coerceAtLeast(0f)))
    fun resize(w: Float): Stamp {
        val ratio = (w / width).coerceAtMost(1f / height)
        return copy(width = width * ratio, height = height * ratio).move(left, top)
    }
}

internal class PdfPage(val input: PdfSource, val index: Int) {
    val id = "${input.file.name}/$index"
    var rotation by mutableIntStateOf(0)
    val marks = mutableStateListOf<Stamp>()

    fun rotate() {
        rotation = (rotation + 90) % 360
        for (i in marks.indices) {
            val m = marks[i]
            marks[i] = Stamp(m.image.rotated(90), 1f - m.top - m.height, m.left, m.height, m.width).let { it.move(it.left, it.top) }
        }
    }
}

internal fun Bitmap.rotated(degrees: Int): Bitmap {
    if (degrees == 0) return this
    val matrix = android.graphics.Matrix().apply { postRotate(degrees.toFloat()) }
    return Bitmap.createBitmap(this, 0, 0, width, height, matrix, true)
}

private fun FileWork.memory() = MemoryUsageSetting.setupMixed(12L * 1024 * 1024, 512L * 1024 * 1024).setTempDir(dir)

internal fun FileWork.stage(source: Download, suffix: String, limit: Long): File {
    dir.mkdirs()
    if (source.size > limit) throw FileTooLarge()
    val file = File.createTempFile("source-", suffix, dir)
    try {
        resolver.read(source).use { input -> file.outputStream().use { input.copyBounded(it, limit) } }
        return file
    } catch (e: Throwable) {
        file.delete()
        throw e
    }
}

internal suspend fun FileWork.pdfPages(inputs: List<Download>, existing: Int): List<PdfPage> {
    PDFBoxResourceLoader.init(context)
    if (inputs.size > 24) throw ToolError("Add up to 24 PDFs at a time.")
    val pages = ArrayList<PdfPage>()
    for (input in inputs) {
        currentCoroutineContext().ensureActive()
        val file = stage(input, ".pdf", 128L * 1024 * 1024)
        val section = try {
            PDDocument.load(file, memory()).use { document ->
                if (document.isEncrypted) throw ToolError("Open an unprotected copy to edit it.")
                if (document.numberOfPages < 1 || existing + pages.size + document.numberOfPages > 500) {
                    throw ToolError("Choose PDFs with 1 to 500 pages in total.")
                }
                val fields = document.documentCatalog.acroForm?.fieldTree?.mapNotNull { field ->
                    if (field.isReadOnly) return@mapNotNull null
                    val key = field.fullyQualifiedName ?: return@mapNotNull null
                    val label = field.alternateFieldName?.ifBlank { key } ?: key
                    // signatures and push buttons can't be filled here, and a malformed field is left
                    // out instead of failing the whole PDF
                    try {
                        when (field) {
                            is PDTextField -> if (field.isPassword) null else FormEntry(key, label, field.value.orEmpty(), false, emptyList())
                            is PDCheckBox -> FormEntry(key, label, field.checked().toString(), true, emptyList())
                            is PDRadioButton -> field.onValues.toList().takeIf { it.isNotEmpty() }?.let {
                                FormEntry(key, label, field.value.takeIf { v -> v != "Off" }.orEmpty(), false, it)
                            }
                            is PDChoice -> FormEntry(key, label, field.value.firstOrNull().orEmpty(), false, field.options)
                            else -> null
                        }
                    } catch (_: Exception) {
                        null
                    }
                }.orEmpty().distinctBy { it.key }
                PdfSource(file, document.numberOfPages, fields, document.signatureDictionaries.isNotEmpty()).also {
                    if (fields.isNotEmpty() || document.pages.any { page -> page.visibleAnnotations().isNotEmpty() }) {
                        it.preview = flatPreview(document, it) ?: file
                    }
                }
            }
        } catch (_: com.tom_roush.pdfbox.pdmodel.encryption.InvalidPasswordException) {
            throw ToolError("This PDF needs a password. Open an unprotected copy to edit it.")
        } catch (e: NoClassDefFoundError) {
            if (e.message?.contains("bouncycastle") != true) throw e
            throw ToolError("This PDF uses certificate protection. Open an unprotected copy to edit it.")
        }
        pages += List(section.count) { PdfPage(section, it) }
    }
    return pages
}

private inline fun <T> File.renderPdf(block: (PdfRenderer) -> T): T {
    val fd = ParcelFileDescriptor.open(this, ParcelFileDescriptor.MODE_READ_ONLY)
    val renderer = try { PdfRenderer(fd) } catch (e: Throwable) { fd.close(); throw e }
    return renderer.use(block)
}

private fun PdfRenderer.Page.bitmap(edge: Int): Bitmap {
    val scale = edge.toFloat() / max(width, height)
    val output = Bitmap.createBitmap(max(1, (width * scale).roundToInt()), max(1, (height * scale).roundToInt()), Bitmap.Config.ARGB_8888)
    output.eraseColor(Color.WHITE)
    render(output, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
    return output
}

internal fun PdfPage.render(edge: Int, turn: Int = rotation): Bitmap = input.preview.renderPdf { pdf ->
    pdf.openPage(index).use { page -> page.bitmap(edge).rotated(turn) }
}

internal fun FileWork.formPreview(input: PdfSource): File {
    val preview = File.createTempFile("preview-", ".pdf", dir)
    try {
        PDDocument.load(input.file, memory()).use { it.saveFlat(input, preview) }
        return preview
    } catch (e: Throwable) {
        preview.delete()
        throw e
    }
}

// the original document is already loaded while opening, so its first preview reuses it.
// without one the raw file still renders, only without its annotations
private fun FileWork.flatPreview(document: PDDocument, input: PdfSource): File? {
    val preview = File.createTempFile("preview-", ".pdf", dir)
    return try {
        document.saveFlat(input, preview)
        preview
    } catch (_: Exception) {
        preview.delete()
        null
    }
}

// android's PdfRenderer draws page content only. before the updatable pdf module it ignores every
// annotation, so form values, signature fields and comments must be drawn into the pages to show
private fun PDDocument.saveFlat(input: PdfSource?, output: File) {
    if (input != null) fill(input)
    for (page in pages) bake(page)
    save(output)
}

private fun PDCheckBox.checked() = try {
    isChecked
} catch (_: Exception) {
    // isChecked throws when the widget has no appearance states to read the on value from
    value.let { it.isNotEmpty() && it != COSName.Off.name }
}

private fun PDAnnotation.visible(): Boolean {
    if (isHidden || isNoView || subtype == "Popup") return false
    val box = normalAppearanceStream?.bBox ?: return false
    val rect = rectangle ?: return false
    return box.width > 0f && box.height > 0f && rect.width > 0f && rect.height > 0f
}

private fun PDPage.visibleAnnotations(): List<PDAnnotation> = try {
    annotations.filter { runCatching { it.visible() }.getOrDefault(false) }
} catch (_: Exception) {
    emptyList()
}

// draws each visible annotation and removes them all, so nothing is drawn twice
private fun PDDocument.bake(page: PDPage) {
    drawAppearances(page, page.visibleAnnotations())
    page.cosObject.removeItem(COSName.ANNOTS)
}

// draws normal appearances into the page content where a viewer would place them (pdf 32000 12.5.5)
private fun PDDocument.drawAppearances(page: PDPage, shown: List<PDAnnotation>) {
    if (shown.isNotEmpty()) PDPageContentStream(this, page, PDPageContentStream.AppendMode.APPEND, true, true).use { content ->
        for (annotation in shown) {
            val appearance = annotation.normalAppearanceStream
            val box = appearance.bBox
            val m = appearance.matrix
            val xs = FloatArray(4)
            val ys = FloatArray(4)
            for ((i, corner) in listOf(box.lowerLeftX to box.lowerLeftY, box.upperRightX to box.lowerLeftY,
                box.lowerLeftX to box.upperRightY, box.upperRightX to box.upperRightY).withIndex()) {
                xs[i] = m.scaleX * corner.first + m.shearX * corner.second + m.translateX
                ys[i] = m.shearY * corner.first + m.scaleY * corner.second + m.translateY
            }
            val left = xs.min()
            val bottom = ys.min()
            val rect = annotation.rectangle
            val sx = rect.width / (xs.max() - left)
            val sy = rect.height / (ys.max() - bottom)
            if (!sx.isFinite() || !sy.isFinite() || sx == 0f || sy == 0f) continue
            content.saveGraphicsState()
            content.transform(Matrix(sx, 0f, 0f, sy, rect.lowerLeftX - left * sx, rect.lowerLeftY - bottom * sy))
            content.drawForm(appearance)
            content.restoreGraphicsState()
        }
    }
}

// saved copies finish the fields the user changed: their appearances become page content, so
// readers that skip form widgets (android's PdfRenderer without the pdf module update) show the
// values too. those fields are removed, so the copy has no editable duplicate over the drawn
// value. untouched fields, links and comments stay interactive
private fun PDDocument.finish(input: PdfSource) {
    val form = documentCatalog.acroForm ?: return
    val keys = input.fields.filter { it.value != it.original }.mapTo(HashSet()) { it.key }
    if (keys.isEmpty()) return
    val done = form.fieldTree.filterIsInstance<PDTerminalField>().filter { it.fullyQualifiedName in keys }
    val widgets = done.flatMap { it.widgets }.mapTo(HashSet()) { it.cosObject }
    for (page in pages) {
        val annotations = try { page.annotations } catch (_: Exception) { continue }
        if (annotations.none { it.cosObject in widgets }) continue
        drawAppearances(page, annotations.filter { it.cosObject in widgets && runCatching { it.visible() }.getOrDefault(false) })
        page.annotations = annotations.filter { it.cosObject !in widgets }
    }
    val order = form.cosObject.getCOSArray(COSName.CO)
    for (field in done) {
        (field.parent?.cosObject?.getCOSArray(COSName.KIDS) ?: form.cosObject.getCOSArray(COSName.FIELDS))?.removeObject(field.cosObject)
        order?.removeObject(field.cosObject)
    }
}

private val unicodeFonts = listOf("RobotoStatic-Regular.ttf", "Roboto-Regular.ttf", "NotoSans-Regular.ttf", "DroidSans.ttf")

// writes the filler's values and gives every field an appearance that shows its value, also when
// the value is unchanged but the original appearance never drew it. preview and export share this
private fun PDDocument.fill(input: PdfSource) {
    val form = documentCatalog.acroForm ?: return
    val entries = input.fields.associateBy { it.key }
    val flag = form.cosObject.getItem(COSName.NEED_APPEARANCES)
    val regenerate = form.needAppearances
    // PDFBox only writes appearance streams while NeedAppearances is off
    form.needAppearances = false
    val resources = form.defaultResources ?: PDResources().also { form.defaultResources = it }
    var latin: COSName? = null
    var unicode: PDType0Font? = null
    var unicodeName: COSName? = null
    val fallbacks = sequence {
        yield(latin ?: resources.add(PDType1Font.HELVETICA).also { latin = it })
        val file = unicodeFonts.map { File("/system/fonts", it) }.firstOrNull { it.isFile } ?: return@sequence
        yield(unicodeName ?: resources.add(PDType0Font.load(this@fill, file).also { unicode = it }).also { unicodeName = it })
    }
    var changed = false
    val typed = StringBuilder()
    for (field in form.fieldTree) {
        // a regenerated password appearance would show the stored value in plain text
        if (field !is PDTerminalField || field is PDTextField && field.isPassword) continue
        val entry = entries[field.fullyQualifiedName]
        val edit = entry?.value?.takeIf { it != entry.original }
        if (edit == null && !regenerate && !field.lacksAppearance()) continue
        try {
            when (field) {
                is PDCheckBox -> {
                    addCheckStates(field)
                    when (edit) {
                        null -> field.setValue(field.value.ifEmpty { COSName.Off.name })
                        "true" -> field.check()
                        else -> field.unCheck()
                    }
                }
                is PDRadioButton -> field.setValue((edit ?: field.value).ifEmpty { COSName.Off.name })
                is PDVariableText -> {
                    // PDFBox skips a widget with no appearance at all when the field has a format action
                    for (widget in field.widgets) if (widget.appearance == null) widget.appearance = PDAppearanceDictionary()
                    field.write(fallbacks) {
                        when {
                            edit != null -> field.setValue(edit)
                            field is PDChoice -> field.setValue(field.value)
                            else -> field.setValue(field.valueAsString)
                        }
                    }
                    typed.append(field.valueAsString)
                    if (field is PDChoice) field.optionsDisplayValues.forEach { typed.append(it) }
                }
            }
            if (edit != null) changed = true
        } catch (_: Exception) {
            // an unchanged field keeps its original appearance
            if (edit != null) throw ToolError("Couldn’t fill “${entry?.label ?: field.fullyQualifiedName}”. Try placing text on the page instead.")
        }
    }
    // PDFBox only subsets fonts used through a page content stream. appearance streams don't
    // record their characters, so without this the fallback font is saved unembedded and blank
    unicode?.let { font ->
        typed.codePoints().forEach(font::addToSubset)
        font.subset()
    }
    form.cosObject.setItem(COSName.NEED_APPEARANCES, flag)
    // viewers that read XFA would show its stale data instead of the new values
    if (changed && form.hasXFA()) form.xfa = null
}

// the form's font may be missing from its resources, or an embedded subset without the typed
// characters, so retry with Helvetica and then a system font that covers most scripts
private fun PDVariableText.write(fallbacks: Sequence<COSName>, apply: () -> Unit) {
    try {
        apply()
    } catch (e: Exception) {
        for (font in fallbacks) {
            useFont(font)
            try {
                apply()
                return
            } catch (_: Exception) {
            }
        }
        throw e
    }
}

private fun PDVariableText.useFont(font: COSName) {
    fun swap(da: String?) = when {
        da == null -> null
        "Tf" in da -> da.replace(Regex("""/\S+(\s+[\d.]+\s+Tf)"""), "/${font.name}$1")
        else -> "/${font.name} 0 Tf $da"
    }
    defaultAppearance = swap(defaultAppearance)
    for (widget in widgets) swap(widget.cosObject.getString(COSName.DA))?.let { widget.cosObject.setString(COSName.DA, it) }
}

private fun PDTerminalField.lacksAppearance(): Boolean = try {
    widgets.any { widget ->
        val appearance = widget.normalAppearanceStream ?: return@any true
        // an appearance stream that never begins a text object can't be showing the value
        this is PDVariableText && valueAsString.isNotEmpty() && "BT" !in String(appearance.contentStream.toByteArray(), Charsets.ISO_8859_1)
    }
} catch (_: Exception) {
    true
}

// check() needs an on state to switch to, so a checkbox drawn without appearance states gets a tick
private fun PDDocument.addCheckStates(box: PDCheckBox) {
    for (widget in box.widgets) {
        val normal = widget.appearance?.normalAppearance
        if (normal != null && normal.isSubDictionary && normal.subDictionary.keys.any { it != COSName.Off }) continue
        val rect = widget.rectangle ?: continue
        val size = min(rect.width, rect.height) * .8f
        fun state(content: String) = PDAppearanceStream(this).apply {
            bBox = PDRectangle(rect.width, rect.height)
            resources = PDResources().apply { put(COSName.getPDFName("ZaDb"), PDType1Font.ZAPF_DINGBATS) }
            contentStream.createOutputStream().use { it.write(content.toByteArray(Charsets.US_ASCII)) }
        }
        // ZapfDingbats "4" is a tick 0.846 em wide
        val tick = String.format(Locale.ROOT, "q 0 g BT /ZaDb %.2f Tf %.2f %.2f Td (4) Tj ET Q",
            size, (rect.width - size * .846f) / 2f, (rect.height - size * .7f) / 2f)
        // poppler ignores the states when this dictionary is written as an indirect object
        val states = COSDictionary().apply { isDirect = true }
        states.setItem(COSName.getPDFName("Yes"), state(tick))
        states.setItem(COSName.Off, state(""))
        val appearance = widget.appearance ?: PDAppearanceDictionary().also { widget.appearance = it }
        appearance.cosObject.setItem(COSName.N, states)
        appearance.cosObject.removeItem(COSName.D)
    }
}

private fun PDDocument.annotate(page: PDPage, edit: PdfPage) {
    page.rotation = (page.rotation + edit.rotation) % 360
    if (edit.marks.isEmpty()) return
    val box = page.cropBox
    val x = box.lowerLeftX
    val y = box.lowerLeftY
    val w = box.width
    val h = box.height
    // normalised screen positions use the visible crop box after rotation.
    // PDF content streams use unrotated points measured from the bottom left
    val transform = when (page.rotation) {
        90 -> Matrix(0f, 1f, -1f, 0f, x + w, y)
        180 -> Matrix(-1f, 0f, 0f, -1f, x + w, y + h)
        270 -> Matrix(0f, -1f, 1f, 0f, x, y + h)
        else -> Matrix(1f, 0f, 0f, 1f, x, y)
    }
    val width = if (page.rotation % 180 == 0) w else h
    val height = if (page.rotation % 180 == 0) h else w
    PDPageContentStream(this, page, PDPageContentStream.AppendMode.APPEND, true, true).use { content ->
        content.transform(transform)
        for (mark in edit.marks) {
            val image = LosslessFactory.createFromImage(this, mark.image)
            content.drawImage(image, mark.left * width, (1f - mark.top - mark.height) * height, mark.width * width, mark.height * height)
        }
    }
}

// finish: see PDDocument.finish. merged, extracted and split copies, and copies of signed PDFs,
// always turn every form field and annotation into page content and drop links
internal suspend fun FileWork.writePdf(pages: List<PdfPage>, output: File, finish: Boolean = true) {
    val inputs = pages.map { it.input }.distinct()
    val intact = inputs.size == 1 && pages.size == inputs.first().count && !inputs.first().signed
    if (intact) {
        val input = inputs.single()
        PDDocument.load(input.file, memory()).use { document ->
            document.fill(input)
            if (finish) document.finish(input)
            val original = document.pages.toList()
            if (pages.indices.any { pages[it].index != it }) {
                // inherited page attributes would otherwise disappear along with the old parent
                for (page in original) {
                    page.resources = page.resources
                    page.mediaBox = page.mediaBox
                    page.cropBox = page.cropBox
                    page.rotation = page.rotation
                }
                original.forEach { document.removePage(it) }
                pages.forEach { document.addPage(original[it.index]) }
            }
            for (edit in pages) {
                currentCoroutineContext().ensureActive()
                document.annotate(original[edit.index], edit)
            }
            document.save(output)
        }
    } else {
        // extracted pages must not retain the old catalog, form fields spanning other
        // pages or link targets that point back into the original document
        val loaded = mutableMapOf<PdfSource, PDDocument>()
        try {
            PDDocument(memory()).use { dest ->
                for (edit in pages) {
                    currentCoroutineContext().ensureActive()
                    val source = loaded.getOrPut(edit.input) {
                        PDDocument.load(edit.input.file, memory()).also {
                            loaded[edit.input] = it
                            it.fill(edit.input)
                        }
                    }
                    val page = source.getPage(edit.index)
                    // annotations can't follow the page into a new document, so their appearances
                    // (form values, signature fields, comments) become page content
                    source.bake(page)
                    val copy = PDPage(page.mediaBox)
                    copy.cropBox = page.cropBox
                    copy.rotation = page.rotation
                    copy.resources = page.resources
                    copy.setContents(com.tom_roush.pdfbox.pdmodel.common.PDStream(dest, page.contents, com.tom_roush.pdfbox.cos.COSName.FLATE_DECODE))
                    dest.addPage(copy)
                    dest.annotate(copy, edit)
                }
                dest.save(output)
            }
        } finally {
            loaded.values.forEach { it.close() }
        }
    }
}

private fun PDDocument.addPhoto(bitmap: Bitmap, width: Float, height: Float, quality: Float) {
    val page = PDPage(PDRectangle(width, height))
    addPage(page)
    bitmap.setHasAlpha(false)
    val photo = JPEGFactory.createFromImage(this, bitmap, quality)
    PDPageContentStream(this, page).use { it.drawImage(photo, 0f, 0f, width, height) }
}

private fun PDDocument.photoPage(photo: Bitmap) {
    val scale = 842f / max(photo.width, photo.height)
    addPhoto(photo, photo.width * scale, photo.height * scale, .88f)
}

internal fun FileWork.photoToPdf(photo: Bitmap, output: File) {
    PDFBoxResourceLoader.init(context)
    PDDocument(memory()).use { document ->
        document.photoPage(photo)
        document.save(output)
    }
}

internal suspend fun FileWork.photosToPdf(photos: List<Download>, output: File) {
    PDFBoxResourceLoader.init(context)
    PDDocument(memory()).use { document ->
        for ((i, file) in photos.withIndex()) {
            currentCoroutineContext().ensureActive()
            val photo = resolver.decodePhoto(file, 2400).onWhite()
            document.photoPage(photo)
            photo.recycle()
            progress = (i + 1f) / photos.size
        }
        document.save(output)
    }
}

internal suspend fun FileWork.compressPdf(pages: List<PdfPage>, output: File, target: Long) {
    val edited = File.createTempFile("edited-", ".pdf", dir)
    val flat = File.createTempFile("flat-", ".pdf", dir)
    try {
        writePdf(pages, edited)
        if (edited.length() <= target) {
            edited.copyTo(output, overwrite = true)
            return
        }
        // the pages become images, and PdfRenderer would leave out form values and annotations
        PDDocument.load(edited, memory()).use { it.saveFlat(null, flat) }
        flat.renderPdf { pdf ->
            var edge = 1800
            for (quality in listOf(.86f, .72f, .60f, .48f, .36f)) {
                PDDocument(memory()).use { result ->
                    for (n in 0 until pdf.pageCount) {
                        currentCoroutineContext().ensureActive()
                        pdf.openPage(n).use { page ->
                            val bitmap = page.bitmap(edge)
                            result.addPhoto(bitmap, page.width.toFloat(), page.height.toFloat(), quality)
                            bitmap.recycle()
                        }
                        progress = (n + 1f) / pdf.pageCount
                    }
                    result.save(output)
                }
                if (output.length() <= target) return
                edge = (edge * sqrt(target.toDouble() / output.length())).roundToInt().coerceIn(480, edge)
            }
        }
        throw ToolError("This PDF won’t fit at a readable size. Try a higher limit or split the pages.")
    } finally {
        edited.delete()
        flat.delete()
    }
}
