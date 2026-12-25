package ie.semyon.franken

import android.graphics.Bitmap
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Typeface
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.rememberTransformableState
import androidx.compose.foundation.gestures.transformable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.geometry.isSpecified
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

internal enum class Pen { MOVE, DRAW, HIGHLIGHT }
private val Ink = Color(0xFF143D86)
private val Yellow = Color(0x70FFCF00)

internal fun textMark(value: String, signature: Boolean): Bitmap {
    val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = if (signature) Ink.toArgb() else android.graphics.Color.BLACK
        typeface = if (signature) Typeface.create("cursive", Typeface.ITALIC) else Typeface.DEFAULT
        textSize = 100f
        textSize *= min(1f, 2800f / measureText(value).coerceAtLeast(1f))
    }
    val margin = (paint.textSize * .2f).roundToInt() + 2
    val bitmap = Bitmap.createBitmap(paint.measureText(value).roundToInt() + margin * 2,
        (paint.descent() - paint.ascent()).roundToInt() + 2 * margin, Bitmap.Config.ARGB_8888)
    android.graphics.Canvas(bitmap).drawText(value, margin.toFloat(), margin - paint.ascent(), paint)
    return bitmap
}

private fun drawMark(paths: List<List<Offset>>, thickness: Float, color: Color, area: IntSize): Stamp {
    val points = paths.flatten()
    val left = (points.minOf { it.x } - thickness).coerceAtLeast(0f)
    val top = (points.minOf { it.y } - thickness).coerceAtLeast(0f)
    val width = (points.maxOf { it.x } + thickness - left).coerceIn(1f, area.width.toFloat())
    val height = (points.maxOf { it.y } + thickness - top).coerceIn(1f, area.height.toFloat())
    val scale = min(3f, 1400f / max(width, height))
    val image = Bitmap.createBitmap((width * scale).roundToInt().coerceAtLeast(1),
        (height * scale).roundToInt().coerceAtLeast(1), Bitmap.Config.ARGB_8888)
    val canvas = android.graphics.Canvas(image)
    canvas.scale(scale, scale)
    canvas.translate(-left, -top)
    val brush = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        this.color = color.toArgb()
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
        style = Paint.Style.STROKE
        strokeWidth = thickness
    }
    paths.forEach { line ->
        if (line.isNotEmpty()) {
            val path = Path()
            path.moveTo(line.first().x, line.first().y)
            line.forEach { path.lineTo(it.x, it.y) }
            canvas.drawPath(path, brush)
        }
    }
    return Stamp(image, left / area.width, top / area.height, width / area.width, height / area.height)
}

@Composable
internal fun SignatureDialog(work: FileWork, dismiss: () -> Unit, done: (Bitmap) -> Unit) {
    var typed by remember { mutableStateOf(false) }
    var name by remember { mutableStateOf("") }
    val paths = remember { mutableStateListOf<List<Offset>>() }
    var pad by remember { mutableStateOf(IntSize.Zero) }
    val picker = filePicker(work.b, "image/*") { files ->
        work.run("Reading signature", operation = {
            val bitmap = work.resolver.decodePhoto(files.first(), 1200)
            // white paper should not cover the line underneath a scanned signature
            val pixels = IntArray(bitmap.width * bitmap.height)
            bitmap.getPixels(pixels, 0, bitmap.width, 0, 0, bitmap.width, bitmap.height)
            for (i in pixels.indices) {
                val p = pixels[i]
                val darkest = minOf(p shr 16 and 255, p shr 8 and 255, p and 255)
                val alpha = ((255 - darkest) * 2 - 24).coerceIn(0, p ushr 24)
                pixels[i] = (alpha shl 24) or (p and 0xffffff)
            }
            Bitmap.createBitmap(pixels, bitmap.width, bitmap.height, Bitmap.Config.ARGB_8888)
        }, done = done)
    }
    AlertDialog(
        onDismissRequest = dismiss,
        title = { Text("Add signature") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(selected = !typed, onClick = { typed = false }, label = { Text("Draw") })
                    FilterChip(selected = typed, onClick = { typed = true }, label = { Text("Type") })
                    TextButton(onClick = picker) { Text("Import") }
                }
                if (typed) {
                    PlainField(name, { name = it.take(100) }, "Your name", Modifier.fillMaxWidth())
                    if (name.isNotBlank()) Image(remember(name) { textMark(name, true).asImageBitmap() }, "Signature preview",
                        Modifier.fillMaxWidth().height(100.dp).background(Color.White, RoundedCornerShape(12.dp)).padding(8.dp))
                } else {
                    Canvas(Modifier.fillMaxWidth().height(160.dp).clip(RoundedCornerShape(12.dp)).background(Color.White)
                        .semantics { contentDescription = "Draw your signature" }.pointerInput(Unit) {
                            detectDragGestures(
                                onDragStart = { pad = size; paths.add(listOf(it)) },
                                onDrag = { change, _ ->
                                    change.consume()
                                    paths[paths.lastIndex] = paths.last() + change.position.inside(size)
                                },
                            )
                        }) {
                        drawLine(Color.LightGray, Offset(16f, size.height * .77f), Offset(size.width - 16f, size.height * .77f))
                        for (path in paths) for (i in 1 until path.size) drawLine(Ink, path[i - 1], path[i], 2.dp.toPx(), StrokeCap.Round)
                    }
                    TextButton(onClick = { paths.clear() }, enabled = paths.isNotEmpty()) { Text("Clear") }
                }
                FileHint("A visible signature on this copy. No certificate is added.")
            }
        },
        dismissButton = { TextButton(onClick = dismiss) { Text("Cancel") } },
        confirmButton = {
            TextButton(onClick = {
                done(if (typed) textMark(name.trim(), true) else drawMark(paths, (pad.width * .007f).coerceAtLeast(2f), Ink, pad).image)
            }, enabled = if (typed) name.isNotBlank() else paths.any { it.size > 1 }) { Text("Place") }
        },
    )
}

private fun Offset.inside(size: IntSize) = Offset(x.coerceIn(0f, size.width.toFloat()), y.coerceIn(0f, size.height.toFloat()))

@Composable
internal fun PageCanvas(page: PdfPage, preview: Bitmap, pen: Pen, selection: Int, select: (Int) -> Unit, changed: () -> Unit) {
    var zoom by remember(page) { mutableFloatStateOf(1f) }
    var offset by remember(page) { mutableStateOf(Offset.Zero) }
    var bounds by remember { mutableStateOf(IntSize.Zero) }
    val transform = rememberTransformableState { centroid, scale, delta, _ ->
        val previous = zoom
        zoom = (previous * scale).coerceIn(1f, 5f)
        val centre = Offset(bounds.width / 2f, bounds.height / 2f)
        val pivot = if (centroid.isSpecified) centroid - centre else Offset.Zero
        val moved = offset + delta * previous + pivot * (previous - zoom)
        val dx = bounds.width * (zoom - 1f) / 2f
        val dy = bounds.height * (zoom - 1f) / 2f
        offset = Offset(moved.x.coerceIn(-dx, dx), moved.y.coerceIn(-dy, dy))
    }
    LaunchedEffect(pen, selection) {
        if (pen != Pen.MOVE || selection >= 0) {
            zoom = 1f
            offset = Offset.Zero
        }
    }
    val free = selection < 0 && pen == Pen.MOVE
    val line = remember(page, pen) { mutableStateListOf<Offset>() }
    val ink = if (pen == Pen.HIGHLIGHT) Yellow else Ink
    val stroke = if (pen == Pen.HIGHLIGHT) .035f else .004f
    Box(Modifier.fillMaxSize().clipToBounds(), contentAlignment = Alignment.Center) {
        Box(Modifier.aspectRatio(preview.width.toFloat() / preview.height)
            .graphicsLayer { scaleX = zoom; scaleY = zoom; translationX = offset.x; translationY = offset.y }
            .transformable(transform, enabled = free)) {
            Image(preview.asImageBitmap(), "PDF page", Modifier.fillMaxSize(), contentScale = ContentScale.FillBounds)
            Canvas(Modifier.matchParentSize().semantics { contentDescription = "Page annotations" }
                .pointerInput(page, pen, selection) {
                    bounds = size
                    detectTapGestures(onDoubleTap = {
                        if (free) { zoom = if (zoom == 1f) 2f else 1f; offset = Offset.Zero }
                    }) { tap ->
                        if (pen != Pen.MOVE) return@detectTapGestures
                        val x = tap.x / size.width
                        val y = tap.y / size.height
                        select(page.marks.indexOfLast { x in it.left..(it.left + it.width) && y in it.top..(it.top + it.height) })
                    }
                }
                .pointerInput(page, pen, selection) {
                    if (free) return@pointerInput
                    detectDragGestures(
                        onDragStart = { if (pen != Pen.MOVE) { line.clear(); line.add(it.inside(size)) } },
                        onDragCancel = { line.clear() },
                        onDragEnd = {
                            if (line.size > 1) {
                                page.marks.add(drawMark(listOf(line), stroke * size.width, ink, size))
                                changed()
                            }
                            line.clear()
                        },
                    ) { change, amount ->
                        change.consume()
                        if (pen != Pen.MOVE) line.add(change.position.inside(size))
                        else page.marks.getOrNull(selection)?.let { mark ->
                            page.marks[selection] = mark.move(mark.left + amount.x / size.width, mark.top + amount.y / size.height)
                            changed()
                        }
                    }
                }) {
                page.marks.forEachIndexed { index, mark ->
                    val x = mark.left * size.width
                    val y = mark.top * size.height
                    val width = mark.width * size.width
                    val height = mark.height * size.height
                    drawImage(mark.image.asImageBitmap(), dstOffset = IntOffset(x.roundToInt(), y.roundToInt()),
                        dstSize = IntSize(max(1, width.roundToInt()), max(1, height.roundToInt())))
                    if (index == selection) drawRect(Color(0xFF1F8A5B), Offset(x, y), Size(width, height), style = Stroke(1.dp.toPx()))
                }
                for (i in 1 until line.size) drawLine(ink, line[i - 1], line[i], stroke * size.width, StrokeCap.Round)
            }
        }
    }
}
