package ie.semyon.franken

import android.content.ContentResolver
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.graphics.Paint
import android.os.Build
import androidx.annotation.RequiresApi
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.RotateRight
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.exifinterface.media.ExifInterface
import androidx.heifwriter.HeifWriter
import com.google.zxing.BinaryBitmap
import com.google.zxing.DecodeHintType
import com.google.zxing.RGBLuminanceSource
import com.google.zxing.common.HybridBinarizer
import com.google.zxing.qrcode.QRCodeReader
import java.io.File
import kotlin.math.max
import kotlin.math.roundToInt

private val FullImage = Rect(0f, 0f, 1f, 1f)
private enum class Format(val suffix: String, val mime: String) {
    JPG("jpg", "image/jpeg"), PNG("png", "image/png"), WEBP("webp", "image/webp"), HEIC("heic", "image/heic")
}

private fun ContentResolver.dimensions(source: Download): IntSize {
    val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    read(source).use { BitmapFactory.decodeStream(it, null, opts) }
    if (opts.outWidth <= 0 || opts.outHeight <= 0) throw ToolError("This image format isn’t supported on this phone.")
    return IntSize(opts.outWidth, opts.outHeight)
}

internal fun ContentResolver.decodePhoto(file: Download, edge: Int): Bitmap {
    val size = dimensions(file)
    val opts = BitmapFactory.Options().apply { inSampleSize = 1 }
    while (max(size.width, size.height) / opts.inSampleSize > edge * 1.25f ||
        size.width.toLong() * size.height / opts.inSampleSize / opts.inSampleSize > 13_000_000L) opts.inSampleSize *= 2
    val image = read(file).use { BitmapFactory.decodeStream(it, null, opts) } ?: throw ToolError("Couldn’t open the image.")
    val exif = runCatching { read(file).use { ExifInterface(it) } }.getOrNull() ?: return image
    if (!exif.isFlipped && exif.rotationDegrees == 0) return image
    val matrix = Matrix().apply {
        if (exif.isFlipped) postScale(-1f, 1f)
        postRotate(exif.rotationDegrees.toFloat())
    }
    return Bitmap.createBitmap(image, 0, 0, image.width, image.height, matrix, true).also { if (it !== image) image.recycle() }
}

internal fun Bitmap.onWhite(): Bitmap {
    if (!hasAlpha()) return this
    val result = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
    android.graphics.Canvas(result).apply {
        drawColor(android.graphics.Color.WHITE)
        drawBitmap(this@onWhite, 0f, 0f, null)
    }
    result.setHasAlpha(false)
    return result
}

@RequiresApi(29)
private object Heic {
    fun write(image: Bitmap, dest: File, quality: Int) {
        try {
            HeifWriter.Builder(dest.absolutePath, image.width, image.height, HeifWriter.INPUT_MODE_BITMAP)
                .setQuality(quality).setMaxImages(1).build().use { writer ->
                    writer.start()
                    writer.addBitmap(image)
                    writer.stop(30_000)
                }
        } catch (_: Exception) {
            throw ToolError("HEIC encoding isn’t available for this image on this phone. Try JPG or WebP.")
        }
    }
}

private fun Bitmap.writeImage(dest: File, format: Format, quality: Int) {
    if (format == Format.HEIC) {
        if (Build.VERSION.SDK_INT < 29) throw ToolError("HEIC export requires Android 10 or later.")
        return Heic.write(this, dest, quality)
    }
    @Suppress("DEPRECATION")
    val type = when (format) {
        Format.JPG -> Bitmap.CompressFormat.JPEG
        Format.PNG -> Bitmap.CompressFormat.PNG
        else -> if (Build.VERSION.SDK_INT >= 30) Bitmap.CompressFormat.WEBP_LOSSY else Bitmap.CompressFormat.WEBP
    }
    dest.outputStream().use { if (!compress(type, quality, it)) throw ToolError("Couldn’t convert the image.") }
}

private fun FileWork.editedImage(crop: Rect, rotation: Int, pixels: IntSize, opaque: Boolean): Bitmap {
    val original = resolver.decodePhoto(source, 4096)
    val photo = original.rotated(rotation)
    if (photo !== original) original.recycle()
    val result = Bitmap.createBitmap(pixels.width, pixels.height, Bitmap.Config.ARGB_8888)
    val canvas = android.graphics.Canvas(result)
    if (opaque) canvas.drawColor(android.graphics.Color.WHITE)
    val src = photo.boundsOf(crop)
    canvas.drawBitmap(photo, src, android.graphics.Rect(0, 0, result.width, result.height), Paint(Paint.FILTER_BITMAP_FLAG))
    photo.recycle()
    return result
}

private fun Bitmap.boundsOf(crop: Rect): android.graphics.Rect {
    val left = (width * crop.left).roundToInt().coerceIn(0, width - 1)
    val top = (height * crop.top).roundToInt().coerceIn(0, height - 1)
    return android.graphics.Rect(left, top, (width * crop.right).roundToInt().coerceIn(left + 1, width),
        (height * crop.bottom).roundToInt().coerceIn(top + 1, height))
}

private fun scanQr(image: Bitmap): String {
    val pixels = IntArray(image.width * image.height)
    image.getPixels(pixels, 0, image.width, 0, 0, image.width, image.height)
    val source = RGBLuminanceSource(image.width, image.height, pixels)
    val hints = mapOf(DecodeHintType.TRY_HARDER to true)
    for (input in listOf(source, source.invert())) {
        val result = runCatching { QRCodeReader().decode(BinaryBitmap(HybridBinarizer(input)), hints) }.getOrNull()
        if (!result?.text.isNullOrBlank()) return result.text
    }
    throw ToolError("No QR code found. Try a clearer image.")
}

@Composable
internal fun ColumnScope.ImageTools(work: FileWork) {
    val file = work.source
    var image by remember { mutableStateOf<Bitmap?>(null) }
    var dimensions by remember { mutableStateOf(IntSize.Zero) }
    var crop by remember { mutableStateOf(FullImage) }
    var cropping by remember { mutableStateOf(false) }
    var turn by remember { mutableIntStateOf(0) }
    var export by remember { mutableStateOf(false) }
    var pdf by remember { mutableStateOf(false) }
    var qr by remember { mutableStateOf("") }
    val add = filePicker(work.b, "image/*") { files ->
        val photos = (listOf(file) + files).distinctBy { it.uri }
        if (photos.size == 1) work.create("${file.stem}.pdf", "application/pdf") { work.photosToPdf(photos, it) }
        else work.b.fileSession = FileSession(photos, work.session.private, work.session.temporary)
    }
    LaunchedEffect(work) {
        work.run("Opening image", opening = true, operation = { work.resolver.decodePhoto(file, 1600) to work.resolver.dimensions(file) }) { (bitmap, size) ->
            image = bitmap
            dimensions = if ((bitmap.width > bitmap.height) == (size.width > size.height)) size else IntSize(size.height, size.width)
        }
    }
    val photo = image ?: return
    val pixels = IntSize((dimensions.width * crop.width).roundToInt().coerceAtLeast(1),
        (dimensions.height * crop.height).roundToInt().coerceAtLeast(1))
    val preview = remember(photo, cropping, crop) {
        if (cropping || crop == FullImage) photo else {
            val rect = photo.boundsOf(crop)
            Bitmap.createBitmap(photo, rect.left, rect.top, rect.width(), rect.height())
        }
    }
    // a corner inside Android's back gesture area looks draggable but closes the editor
    val edges = if (cropping) Modifier.windowInsetsPadding(WindowInsets.systemGestures.only(WindowInsetsSides.Horizontal)) else Modifier
    Box(Modifier.fillMaxWidth().weight(1f).background(MaterialTheme.colorScheme.surfaceVariant).then(edges).padding(12.dp),
        contentAlignment = Alignment.Center) {
        Box(Modifier.aspectRatio(preview.width.toFloat() / preview.height)) {
            Image(preview.asImageBitmap(), file.name, Modifier.fillMaxSize(), contentScale = ContentScale.FillBounds)
            if (cropping) CropOverlay(crop) { crop = it; work.changed = true }
        }
    }
    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        val dimensionsLabel = "${pixels.width} × ${pixels.height} px"
        if (cropping) {
            FileHint(dimensionsLabel, Modifier.weight(1f))
            TextButton(onClick = { crop = FullImage }) { Text("Reset") }
            Button(onClick = { cropping = false }) { Text("Done") }
        } else {
            TextButton(onClick = { export = true }, contentPadding = PaddingValues(horizontal = 4.dp)) { Text(dimensionsLabel) }
            Spacer(Modifier.weight(1f))
            SaveCopyButton { export = true }
        }
    }
    if (cropping) FileHint("Drag a corner to crop or drag inside to move.", Modifier.padding(16.dp))
    else ToolsRow {
        FileTool(Icons.Outlined.Crop, "Crop") { cropping = true }
        FileTool(Icons.AutoMirrored.Outlined.RotateRight, "Rotate") {
            image = photo.rotated(90)
            dimensions = IntSize(dimensions.height, dimensions.width)
            turn = (turn + 90) % 360
            crop = Rect(1f - crop.bottom, crop.left, 1f - crop.top, crop.right)
            work.changed = true
        }
        FileTool(Icons.Outlined.Tune, "Convert") { export = true }
        FileTool(Icons.Outlined.QrCodeScanner, "Read QR") {
            work.run("Looking for QR code", operation = { scanQr(preview) }) { qr = it }
        }
        FileTool(Icons.Outlined.PictureAsPdf, "PDF") { pdf = true }
    }
    if (pdf) FileSheet("Make a PDF", { pdf = false }) {
        SheetRow("Use this image") {
            pdf = false
            work.create("${file.stem}.pdf", "application/pdf") { dest ->
                val edited = work.editedImage(crop, turn, pixels.limit(), true)
                work.photoToPdf(edited, dest)
                edited.recycle()
            }
        }
        if (work.session.temporary == null) SheetRow("Combine original with more photos") { pdf = false; add() }
    }
    if (export) ImageExport(pixels, file, { export = false }) { size, type, quality ->
        export = false
        work.create(file.copyName("edited", type.suffix), type.mime) {
            val edited = work.editedImage(crop, turn, size, type == Format.JPG || type == Format.HEIC)
            edited.writeImage(it, type, quality)
            edited.recycle()
        }
    }
    if (qr.isNotEmpty()) AlertDialog(onDismissRequest = { qr = "" }, title = { Text("QR code") },
        text = { Text(qr, Modifier.heightIn(max = 300.dp).verticalScroll(rememberScrollState())) },
        confirmButton = { TextButton(onClick = { copy(work.b.activity, qr); qr = "" }) { Text("Copy") } },
        dismissButton = {
            if (downloadLink(qr).isNotBlank()) TextButton(onClick = {
                work.b.newTab(qr, private = work.session.private)
                work.b.ui.overlay = Overlay.NONE
                work.close()
            }) { Text("Open link") }
        })
}

private fun IntSize.limit(): IntSize {
    val ratio = minOf(1.0, 4096.0 / max(width, height), kotlin.math.sqrt(12_000_000.0 / width / height))
    return IntSize((width * ratio).toInt().coerceAtLeast(1), (height * ratio).toInt().coerceAtLeast(1))
}

@Composable
private fun BoxScope.CropOverlay(rect: Rect, update: (Rect) -> Unit) {
    val current by rememberUpdatedState(rect)
    Canvas(Modifier.matchParentSize().semantics { contentDescription = "Crop area" }.pointerInput(Unit) {
        var corner = 0
        detectDragGestures(onDragStart = { point ->
            val x = point.x / size.width
            val y = point.y / size.height
            val r = current
            corner = when {
                x < r.left + r.width * .28f && y < r.top + r.height * .28f -> 1
                x > r.right - r.width * .28f && y < r.top + r.height * .28f -> 2
                x > r.right - r.width * .28f && y > r.bottom - r.height * .28f -> 3
                x < r.left + r.width * .28f && y > r.bottom - r.height * .28f -> 4
                else -> 0
            }
        }) { change, delta ->
            change.consume()
            val x = delta.x / size.width
            val y = delta.y / size.height
            val r = current
            update(if (corner == 0) r.translate(Offset(x.coerceIn(-r.left, 1f - r.right), y.coerceIn(-r.top, 1f - r.bottom)))
            else Rect(
                if (corner == 1 || corner == 4) (r.left + x).coerceIn(0f, r.right - .04f) else r.left,
                if (corner == 1 || corner == 2) (r.top + y).coerceIn(0f, r.bottom - .04f) else r.top,
                if (corner == 2 || corner == 3) (r.right + x).coerceIn(r.left + .04f, 1f) else r.right,
                if (corner == 3 || corner == 4) (r.bottom + y).coerceIn(r.top + .04f, 1f) else r.bottom,
            ))
        }
    }) {
        val x = rect.left * size.width
        val y = rect.top * size.height
        val w = rect.width * size.width
        val h = rect.height * size.height
        val shade = Color.Black.copy(alpha = .55f)
        drawRect(shade, size = Size(size.width, y))
        drawRect(shade, Offset(0f, y + h), Size(size.width, size.height - y - h))
        drawRect(shade, Offset(0f, y), Size(x, h))
        drawRect(shade, Offset(x + w, y), Size(size.width - x - w, h))
        drawRect(Color.White, Offset(x, y), Size(w, h), style = Stroke(1.dp.toPx()))
        for (left in listOf(x, x + w)) for (top in listOf(y, y + h)) drawCircle(Color.White, 7.dp.toPx(), Offset(left, top))
    }
}

@Composable
private fun ImageExport(pixels: IntSize, file: Download, close: () -> Unit, save: (IntSize, Format, Int) -> Unit) {
    val limit = pixels.limit()
    var width by remember { mutableStateOf(limit.width.toString()) }
    var height by remember { mutableStateOf(limit.height.toString()) }
    var quality by remember { mutableFloatStateOf(85f) }
    var type by remember { mutableStateOf(Format.entries.find { it.mime == file.mime && it != Format.HEIC } ?: Format.JPG) }
    val w = width.toIntOrNull() ?: 0
    val h = height.toIntOrNull() ?: 0
    FileSheet("Resize and convert", close) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                PlainField(width, { raw ->
                    width = raw.filter { it.isDigit() }.take(5)
                    height = width.toIntOrNull()?.let { max(1, (pixels.height.toDouble() * it / pixels.width).roundToInt()).toString() }.orEmpty()
                }, "Width", Modifier.weight(1f), KeyboardType.Number)
                Text("×")
                PlainField(height, { raw ->
                    height = raw.filter { it.isDigit() }.take(5)
                    width = height.toIntOrNull()?.let { max(1, (pixels.width.toDouble() * it / pixels.height).roundToInt()).toString() }.orEmpty()
                }, "Height", Modifier.weight(1f), KeyboardType.Number)
            }
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Format.entries.filter { it != Format.HEIC || Build.VERSION.SDK_INT >= 29 }.forEach { format ->
                    FilterChip(type == format, { type = format }, { Text(if (format == Format.WEBP) "WebP" else format.name) })
                }
            }
            if (type != Format.PNG) {
                Text("Quality ${quality.roundToInt()}%")
                Slider(quality, { quality = it }, valueRange = 20f..100f)
            }
            FileHint("Saves a still image without location, camera or other original metadata. Up to 12 MP and 4096 px per side.")
            Button(onClick = { save(IntSize(w, h), type, quality.roundToInt()) },
                enabled = w in 1..4096 && h in 1..4096 && w.toLong() * h <= 12_000_000L,
                modifier = Modifier.align(Alignment.End)) { Text("Prepare copy") }
        }
    }
}
