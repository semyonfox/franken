package ie.semyon.franken

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.qrcode.QRCodeWriter
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.min

@Composable
fun QrDialog(url: String, dismiss: () -> Unit) {
    val code = remember(url) {
        runCatching {
            QRCodeWriter().encode(url, BarcodeFormat.QR_CODE, 0, 0, mapOf(
                EncodeHintType.CHARACTER_SET to "UTF-8",
                EncodeHintType.ERROR_CORRECTION to ErrorCorrectionLevel.M,
                EncodeHintType.MARGIN to 0,
            ))
        }.getOrNull()
    }
    val host = hostOf(url).ifBlank { "this page" }
    AlertDialog(
        onDismissRequest = dismiss,
        modifier = Modifier.semantics { paneTitle = "QR code" },
        title = { Text("Scan to open", Modifier.semantics { heading() }) },
        text = {
            Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
                if (code == null) {
                    Text("This address is too long for a QR code. Share it instead.")
                } else {
                    Canvas(
                        // weighted so the address is measured first and the square shrinks to fit a short window
                        Modifier.weight(1f, fill = false).aspectRatio(1f).clip(RoundedCornerShape(8.dp))
                            .semantics { contentDescription = "QR code for $host"; role = Role.Image },
                    ) {
                        // scanners need dark on light with a light border, so the theme is ignored here
                        drawRect(Color.White)
                        // four modules of quiet zone on each side
                        val cells = code.width + 8
                        val side = min(size.width, size.height)
                        // whole pixels per module keep the edges sharp
                        val cell = (side / cells).let { if (it >= 1f) floor(it) else it }
                        val left = floor((size.width - cell * code.width) / 2)
                        val top = floor((size.height - cell * code.width) / 2)
                        for (y in 0 until code.width) {
                            var x = 0
                            while (x < code.width) {
                                if (!code[x, y]) { x++; continue }
                                var end = x + 1
                                while (end < code.width && code[end, y]) end++
                                drawRect(Color.Black, Offset(left + x * cell, top + y * cell), Size((end - x) * cell, cell))
                                x = end
                            }
                        }
                    }
                }
                Spacer(Modifier.height(12.dp))
                Text(
                    url,
                    maxLines = 3,
                    overflow = TextOverflow.Ellipsis,
                    textAlign = TextAlign.Center,
                    fontSize = 13.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        },
        confirmButton = { TextButton(onClick = dismiss) { Text("Done") } },
    )
}
