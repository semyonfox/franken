package ie.semyon.franken

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.util.Xml
import androidx.exifinterface.media.ExifInterface
import com.googlecode.tesseract.android.TessBaseAPI
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import com.tom_roush.pdfbox.io.MemoryUsageSetting
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPage
import com.tom_roush.pdfbox.pdmodel.PDPageContentStream
import com.tom_roush.pdfbox.pdmodel.common.PDRectangle
import com.tom_roush.pdfbox.pdmodel.font.PDType0Font
import com.tom_roush.pdfbox.pdmodel.graphics.image.JPEGFactory
import com.tom_roush.pdfbox.pdmodel.graphics.state.RenderingMode
import com.tom_roush.pdfbox.util.Matrix as PdfMatrix
import java.io.File
import java.io.FileNotFoundException
import java.io.StringReader
import java.text.Normalizer
import kotlin.math.abs
import kotlin.math.atan
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import org.xmlpull.v1.XmlPullParser
import org.xmlpull.v1.XmlPullParserException

// tessdata_fast eng from tesseract-ocr/tessdata_fast tag 4.1.0. bump the folder with the model so phones recopy it
private const val MODEL_DIR = "tesseract-fast-4.1.0"
private const val MODEL_ASSET = "tessdata/eng.traineddata"
// pdfbox-android ships this for its own font fallback, so the text layer needs no font asset of ours
private const val TEXT_FONT = "com/tom_roush/pdfbox/resources/ttf/LiberationSans-Regular.ttf"
// about 260 dpi on an A4 page, enough for 8 pt print. the visible photo matches photosToPdf
private const val OCR_EDGE = 3000
private const val PHOTO_EDGE = 2400
private const val PAGE_EDGE = 842f
private val LINE_CLASSES = setOf("ocr_line", "ocr_header", "ocr_textfloat", "ocr_caption")
private val modelLock = Any()

// positions are pixels of the image tesseract saw. a line's baseline is y = bottom + offset + slope * (x - left)
private class OcrWord(val text: String, val left: Float, val right: Float)
private class OcrLine(val left: Float, val bottom: Float, val slope: Float, val offset: Float, val size: Float, val words: List<OcrWord>)

internal suspend fun FileWork.writeScanPdf(pages: List<File>, searchable: Boolean, output: File) {
    if (pages.isEmpty()) throw ToolError("Add at least one page.")
    PDFBoxResourceLoader.init(context)
    val job = currentCoroutineContext()[Job]
    val ocr = if (searchable) ScanOcr(context, job) else null
    try {
        PDDocument(MemoryUsageSetting.setupMixed(12L * 1024 * 1024, 512L * 1024 * 1024).setTempDir(dir)).use { document ->
            val font = if (ocr != null) TextLayerFont(context.assets.open(TEXT_FONT).use { PDType0Font.load(document, it, true) }) else null
            for ((i, file) in pages.withIndex()) {
                currentCoroutineContext().ensureActive()
                val step = 1f / pages.size
                progress = i * step
                val lines: List<OcrLine>
                val ocrWidth: Int
                val photo: Bitmap
                if (ocr == null) {
                    photo = decodePage(file, PHOTO_EDGE, i)
                    lines = emptyList()
                    ocrWidth = photo.width
                } else {
                    val full = decodePage(file, OCR_EDGE, i)
                    ocrWidth = full.width
                    val ocrHeight = full.height
                    val grey = full.grey()
                    photo = full.fitWithin(PHOTO_EDGE)
                    if (photo !== full) full.recycle()
                    // dpi only steers tesseract's size heuristics, the page is PAGE_EDGE points on its long edge
                    val dpi = (max(ocrWidth, ocrHeight) * 72f / PAGE_EDGE).roundToInt()
                    val hocr = ocr.read(grey, ocrWidth, ocrHeight, dpi) { progress = (i + it) * step }
                    currentCoroutineContext().ensureActive()
                    lines = try {
                        parseHocr(hocr ?: throw ToolError("Couldn’t read the text on page ${i + 1}. Try saving without searchable text."))
                    } catch (_: XmlPullParserException) {
                        throw ToolError("Couldn’t read the text on page ${i + 1}. Try saving without searchable text.")
                    }
                }
                try {
                    document.addScanPage(photo, ocrWidth, lines, font)
                } finally {
                    photo.recycle()
                }
            }
            currentCoroutineContext().ensureActive()
            if (searchable) document.documentCatalog.language = "en"
            document.save(output)
            progress = 1f
        }
    } finally {
        ocr?.close()
    }
}

private class ScanOcr(context: Context, private val job: Job?) : AutoCloseable {
    private lateinit var api: TessBaseAPI
    private var report: (Float) -> Unit = {}
    private var lastPercent = -1

    init {
        val data = context.ocrData()
        api = try {
            // tesseract only calls back on the thread that's recognising, so stopping from here can't race it
            TessBaseAPI(TessBaseAPI.ProgressNotifier { values ->
                if (job?.isActive == false) api.stop()
                else if (values.percent != lastPercent) {
                    lastPercent = values.percent
                    report(values.percent / 100f)
                }
            })
        } catch (_: LinkageError) {
            throw ToolError("Text recognition isn’t available on this phone. Save without searchable text.")
        }
        val ready = try {
            api.init(data.absolutePath, "eng", TessBaseAPI.OEM_LSTM_ONLY)
        } catch (_: IllegalArgumentException) {
            false
        }
        if (!ready) {
            api.recycle()
            throw ToolError("Text recognition couldn’t start. Save without searchable text.")
        }
        api.setPageSegMode(TessBaseAPI.PageSegMode.PSM_AUTO)
        // tiled otsu copes with the shadows and uneven light of phone photos better than one global threshold
        api.setVariable("thresholding_method", "1")
    }

    // returns hOCR for one 8-bit grey image, or null if tesseract failed or was stopped
    fun read(grey: ByteArray, width: Int, height: Int, dpi: Int, onProgress: (Float) -> Unit): String? {
        report = onProgress
        lastPercent = -1
        api.setVariable("user_defined_dpi", dpi.coerceIn(70, 2400).toString())
        api.setImage(grey, width, height, 1, width)
        return try {
            // getHOCRText is the only call tesseract4android lets stop() interrupt, and it carries baselines
            api.getHOCRText(0)
        } finally {
            api.clear()
            report = {}
        }
    }

    override fun close() = api.recycle()
}

// tesseract needs a real file path, so the model is copied out of the apk once
private fun Context.ocrData(): File {
    val root = File(noBackupFilesDir, MODEL_DIR)
    val model = File(root, MODEL_ASSET)
    synchronized(modelLock) {
        if (model.isFile && model.length() > 0) return root
        val folder = model.parentFile ?: throw ToolError("Text recognition couldn’t start. Save without searchable text.")
        folder.mkdirs()
        val part = File(folder, "${model.name}.part")
        try {
            assets.open(MODEL_ASSET).use { input -> part.outputStream().use { input.copyTo(it) } }
            if (!part.renameTo(model)) throw ToolError("Text recognition couldn’t start. Save without searchable text.")
        } catch (_: FileNotFoundException) {
            throw ToolError("Text recognition isn’t included in this build. Save without searchable text.")
        } finally {
            part.delete()
        }
        noBackupFilesDir.listFiles()?.filter { it.name.startsWith("tesseract-") && it.name != MODEL_DIR }?.forEach { it.deleteRecursively() }
    }
    return root
}

private fun decodePage(file: File, edge: Int, index: Int): Bitmap {
    val unreadable = "Page ${index + 1} couldn’t be opened. Retake it and try again."
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeFile(file.path, bounds)
    if (bounds.outWidth <= 0 || bounds.outHeight <= 0) throw ToolError(unreadable)
    val opts = BitmapFactory.Options().apply { inSampleSize = 1 }
    while (max(bounds.outWidth, bounds.outHeight) / opts.inSampleSize > edge * 1.25f ||
        bounds.outWidth.toLong() * bounds.outHeight / opts.inSampleSize / opts.inSampleSize > 13_000_000L) opts.inSampleSize *= 2
    val image = BitmapFactory.decodeFile(file.path, opts) ?: throw ToolError(unreadable)
    // the scanner hands over upright pixels, but a camera file may still carry its orientation in exif
    val exif = runCatching { ExifInterface(file) }.getOrNull()
    val scale = min(1f, edge.toFloat() / max(image.width, image.height))
    val matrix = Matrix().apply {
        if (scale < 1f) postScale(scale, scale)
        if (exif?.isFlipped == true) postScale(-1f, 1f)
        val turn = exif?.rotationDegrees ?: 0
        if (turn != 0) postRotate(turn.toFloat())
    }
    val upright = if (matrix.isIdentity) image
    else Bitmap.createBitmap(image, 0, 0, image.width, image.height, matrix, true).also { if (it !== image) image.recycle() }
    return upright.onWhite().also { if (it !== upright) upright.recycle() }
}

private fun Bitmap.fitWithin(edge: Int): Bitmap {
    val scale = edge.toFloat() / max(width, height)
    if (scale >= 1f) return this
    return Bitmap.createScaledBitmap(this, max(1, (width * scale).roundToInt()), max(1, (height * scale).roundToInt()), true)
}

// tesseract greys the image anyway. handing it 8-bit grey keeps a quarter of the native copy
private fun Bitmap.grey(): ByteArray {
    val row = IntArray(width)
    val out = ByteArray(width * height)
    for (y in 0 until height) {
        getPixels(row, 0, width, 0, y, width, 1)
        val start = y * width
        for (x in 0 until width) {
            val p = row[x]
            out[start + x] = (((p shr 16 and 0xff) * 77 + (p shr 8 and 0xff) * 150 + (p and 0xff) * 29) shr 8).toByte()
        }
    }
    return out
}

private fun String?.hocrProps(): Map<String, List<String>> = orEmpty().split(';').mapNotNull { part ->
    val tokens = part.trim().split(' ').filter { it.isNotEmpty() }
    tokens.firstOrNull()?.let { it to tokens.drop(1) }
}.toMap()

private fun Map<String, List<String>>.box(): FloatArray? =
    get("bbox")?.mapNotNull { it.toFloatOrNull() }?.takeIf { it.size == 4 }?.toFloatArray()

// tesseract's hOCR is well-formed xml: one ocr_page div, its text escaped. reading order is document order
private fun parseHocr(hocr: String): List<OcrLine> {
    val parser = Xml.newPullParser()
    parser.setInput(StringReader("<hocr>$hocr</hocr>"))
    val lines = ArrayList<OcrLine>()
    var lineProps: Map<String, List<String>>? = null
    var lineBox: FloatArray? = null
    var lineDepth = -1
    val words = ArrayList<OcrWord>()
    var wordText: StringBuilder? = null
    var wordBox: FloatArray? = null
    var wordDepth = -1
    while (true) {
        when (parser.next()) {
            XmlPullParser.START_TAG -> {
                val kind = parser.getAttributeValue(null, "class")
                if (kind == "ocrx_word" && lineBox != null && wordText == null) {
                    wordText = StringBuilder()
                    wordBox = parser.getAttributeValue(null, "title").hocrProps().box()
                    wordDepth = parser.depth
                } else if (kind in LINE_CLASSES && lineBox == null) {
                    val props = parser.getAttributeValue(null, "title").hocrProps()
                    lineBox = props.box() ?: continue
                    lineProps = props
                    lineDepth = parser.depth
                    words.clear()
                }
            }
            XmlPullParser.TEXT -> wordText?.append(parser.text)
            XmlPullParser.END_TAG -> {
                val text = wordText
                val line = lineBox
                if (text != null && parser.depth == wordDepth) {
                    val box = wordBox
                    val clean = text.toString().trim()
                    if (box != null && clean.isNotEmpty() && box[2] > box[0]) words += OcrWord(clean, box[0], box[2])
                    wordText = null
                    wordBox = null
                } else if (line != null && parser.depth == lineDepth) {
                    val props = lineProps.orEmpty()
                    val height = line[3] - line[1]
                    val size = props["x_size"]?.firstOrNull()?.toFloatOrNull()?.takeIf { it > 0f } ?: height
                    val baseline = props["baseline"]?.mapNotNull { it.toFloatOrNull() }?.takeIf { it.size == 2 }
                    val descent = props["x_descenders"]?.firstOrNull()?.toFloatOrNull()?.let { abs(it) } ?: (height * .2f)
                    if (words.isNotEmpty() && height > 0f) {
                        lines += OcrLine(line[0], line[3], baseline?.get(0) ?: 0f, baseline?.get(1) ?: -descent, size, words.toList())
                    }
                    lineBox = null
                    lineProps = null
                }
            }
            XmlPullParser.END_DOCUMENT -> return lines
        }
    }
}

private class TextLayerFont(val font: PDType0Font) {
    private val known = HashMap<Int, Boolean>()
    val space = font.getStringWidth(" ").takeIf { it > 0f } ?: 250f

    // a ligature or a glyph the font lacks would break search or make showText throw
    fun clean(text: String): String = buildString {
        var i = 0
        while (i < text.length) {
            val cp = text.codePointAt(i)
            i += Character.charCount(cp)
            val piece = String(Character.toChars(cp))
            val plain = if (cp in 0xFB00..0xFB06) Normalizer.normalize(piece, Normalizer.Form.NFKC) else piece
            var j = 0
            while (j < plain.length) {
                val c = plain.codePointAt(j)
                j += Character.charCount(c)
                if (known.getOrPut(c) { runCatching { font.encode(String(Character.toChars(c))) }.isSuccess }) appendCodePoint(c)
            }
        }
    }
}

private fun PDDocument.addScanPage(photo: Bitmap, ocrWidth: Int, lines: List<OcrLine>, text: TextLayerFont?) {
    val scale = PAGE_EDGE / max(photo.width, photo.height)
    val width = photo.width * scale
    val height = photo.height * scale
    val page = PDPage(PDRectangle(width, height))
    addPage(page)
    photo.setHasAlpha(false)
    val image = JPEGFactory.createFromImage(this, photo, .85f)
    PDPageContentStream(this, page).use { content ->
        content.drawImage(image, 0f, 0f, width, height)
        if (text == null || lines.isEmpty()) return@use
        val k = width / ocrWidth
        content.beginText()
        // render mode 3: no fill, no stroke. viewers still find, select and copy it
        content.setRenderingMode(RenderingMode.NEITHER)
        for (line in lines) {
            val words = line.words.mapNotNull { w -> text.clean(w.text).takeIf { it.isNotEmpty() }?.let { OcrWord(it, w.left, w.right) } }
            if (words.isEmpty()) continue
            // corrected pages are near level. the clamp keeps a stray steep fit from blowing up the scaling below
            val angle = atan(line.slope.coerceIn(-1f, 1f))
            val c = cos(angle)
            val s = sin(angle)
            val size = max(line.size * k, .5f)
            content.setFont(text.font, size)
            for ((n, word) in words.withIndex()) {
                val glyphs = text.font.getStringWidth(word.text) / 1000f * size
                if (glyphs <= 0f) continue
                val baseline = line.bottom + line.offset + line.slope * (word.left - line.left)
                // image y runs down and pdf y runs up, so a downhill baseline turns clockwise
                content.setTextMatrix(PdfMatrix(c, -s, s, c, word.left * k, height - baseline * k))
                content.setHorizontalScaling(100f * (word.right - word.left) * k / c / glyphs)
                content.showText(word.text)
                // a real space between words, stretched over the gap, so copied text and search get word breaks
                val next = words.getOrNull(n + 1) ?: continue
                val spaceWidth = text.space / 1000f * size
                val gap = max((next.left - word.right) * k / c, spaceWidth * .1f)
                content.setHorizontalScaling(100f * gap / spaceWidth)
                content.showText(" ")
            }
        }
        content.endText()
    }
}
