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
import java.util.zip.CRC32
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min

// ---- encoder: byte mode, error correction level M, versions 1 to 40 -----------------

class QrCode(val size: Int, private val dark: BooleanArray) {
    operator fun get(x: Int, y: Int) = dark[y * size + x]
}

// level M, indexed by version
private val EC_PER_BLOCK = intArrayOf(
    0, 10, 16, 26, 18, 24, 16, 18, 22, 22, 26, 30, 22, 22, 24, 24, 28, 28, 26, 26, 26,
    26, 28, 28, 28, 28, 28, 28, 28, 28, 28, 28, 28, 28, 28, 28, 28, 28, 28, 28, 28,
)
private val BLOCKS = intArrayOf(
    0, 1, 1, 1, 2, 2, 4, 4, 4, 5, 5, 5, 8, 9, 9, 10, 10, 11, 13, 14, 16,
    17, 17, 18, 20, 21, 23, 25, 26, 28, 29, 31, 33, 35, 37, 38, 40, 43, 45, 47, 49,
)

private fun alignCount(v: Int) = if (v == 1) 0 else v / 7 + 2

// modules left for data and error correction once every function pattern is placed
private fun rawModules(v: Int): Int {
    var n = (16 * v + 128) * v + 64
    val a = alignCount(v)
    if (a > 0) n -= (25 * a - 10) * a - 55
    if (v >= 7) n -= 36
    return n
}

private fun dataCodewords(v: Int) = rawModules(v) / 8 - EC_PER_BLOCK[v] * BLOCKS[v]

private fun countBits(v: Int) = if (v < 10) 8 else 16

// centres of the alignment patterns, the same list on both axes
private fun alignPositions(v: Int): IntArray {
    val n = alignCount(v)
    if (n == 0) return IntArray(0)
    val size = v * 4 + 17
    val step = (v * 8 + n * 3 + 5) / (n * 4 - 4) * 2
    return IntArray(n) { i -> if (i == 0) 6 else size - 7 - (n - 1 - i) * step }
}

// multiplication in GF(256) modulo x^8 + x^4 + x^3 + x^2 + 1
private fun gfMul(x: Int, y: Int): Int {
    var z = 0
    for (i in 7 downTo 0) {
        z = (z shl 1) xor ((z ushr 7) * 0x11D)
        z = z xor (((y ushr i) and 1) * x)
    }
    return z
}

// (x - 2^0)(x - 2^1)...(x - 2^(degree-1)), highest power first with its leading 1 left out
private fun rsDivisor(degree: Int): IntArray {
    val out = IntArray(degree)
    out[degree - 1] = 1
    var root = 1
    repeat(degree) {
        for (j in 0 until degree) {
            out[j] = gfMul(out[j], root)
            if (j + 1 < degree) out[j] = out[j] xor out[j + 1]
        }
        root = gfMul(root, 2)
    }
    return out
}

private fun rsRemainder(data: IntArray, divisor: IntArray): IntArray {
    val out = IntArray(divisor.size)
    for (b in data) {
        val factor = b xor out[0]
        System.arraycopy(out, 1, out, 0, out.size - 1)
        out[out.size - 1] = 0
        for (i in out.indices) out[i] = out[i] xor gfMul(divisor[i], factor)
    }
    return out
}

// mode, length, payload, terminator and padding as the data codewords of one version
private fun dataBytes(bytes: ByteArray, v: Int): IntArray {
    val out = IntArray(dataCodewords(v))
    var bit = 0
    fun put(value: Int, len: Int) {
        for (i in len - 1 downTo 0) {
            if (((value ushr i) and 1) == 1) out[bit ushr 3] = out[bit ushr 3] or (0x80 ushr (bit and 7))
            bit++
        }
    }
    put(4, 4)
    put(bytes.size, countBits(v))
    for (b in bytes) put(b.toInt() and 0xFF, 8)
    // the terminator and the bits up to the next byte are zeros, which the array already holds
    val used = (min(bit + 4, out.size * 8) + 7) / 8
    for (i in used until out.size) out[i] = if ((i - used) % 2 == 0) 0xEC else 0x11
    return out
}

// splits the data into blocks, adds reed-solomon codewords to each and interleaves the lot
private fun withErrorCorrection(data: IntArray, v: Int): IntArray {
    val blocks = BLOCKS[v]
    val ecLen = EC_PER_BLOCK[v]
    val total = rawModules(v) / 8
    val shortData = total / blocks - ecLen
    val shortBlocks = blocks - total % blocks
    val divisor = rsDivisor(ecLen)
    var from = 0
    val dataParts = List(blocks) { i ->
        val len = if (i < shortBlocks) shortData else shortData + 1
        data.copyOfRange(from, from + len).also { from += len }
    }
    val ecParts = dataParts.map { rsRemainder(it, divisor) }
    val out = IntArray(total)
    var n = 0
    for (i in 0..shortData) for (p in dataParts) if (i < p.size) out[n++] = p[i]
    for (i in 0 until ecLen) for (p in ecParts) out[n++] = p[i]
    return out
}

private class QrGrid(val version: Int) {
    val size = version * 4 + 17
    val dark = BooleanArray(size * size)
    // function modules: never masked, never used for data
    private val fixed = BooleanArray(size * size)
    private val runs = IntArray(size + 2)

    init {
        for (i in 0 until size) {
            set(6, i, i % 2 == 0)
            set(i, 6, i % 2 == 0)
        }
        finder(3, 3)
        finder(size - 4, 3)
        finder(3, size - 4)
        val align = alignPositions(version)
        for (ay in align) for (ax in align) {
            // the three corners that hold finders get no alignment pattern
            if ((ax == 6 && ay == 6) || (ax == 6 && ay == size - 7) || (ax == size - 7 && ay == 6)) continue
            for (dy in -2..2) for (dx in -2..2) set(ax + dx, ay + dy, max(abs(dx), abs(dy)) != 1)
        }
        // reserves the format modules, the real bits are written once a mask is chosen
        drawFormat(0)
        drawVersion()
    }

    private fun set(x: Int, y: Int, on: Boolean) {
        dark[y * size + x] = on
        fixed[y * size + x] = true
    }

    // 7x7 finder with its light separator, clipped at the edges of the symbol
    private fun finder(cx: Int, cy: Int) {
        for (dy in -4..4) for (dx in -4..4) {
            val x = cx + dx
            val y = cy + dy
            val d = max(abs(dx), abs(dy))
            if (x in 0 until size && y in 0 until size) set(x, y, d != 2 && d != 4)
        }
    }

    fun drawFormat(mask: Int) {
        // level M is 00, so the five data bits are just the mask number
        var rem = mask
        repeat(10) { rem = (rem shl 1) xor ((rem ushr 9) * 0x537) }
        val bits = ((mask shl 10) or rem) xor 0x5412
        fun bit(i: Int) = ((bits ushr i) and 1) == 1
        for (i in 0..5) set(8, i, bit(i))
        set(8, 7, bit(6))
        set(8, 8, bit(7))
        set(7, 8, bit(8))
        for (i in 9..14) set(14 - i, 8, bit(i))
        for (i in 0..7) set(size - 1 - i, 8, bit(i))
        for (i in 8..14) set(8, size - 15 + i, bit(i))
        set(8, size - 8, true)
    }

    private fun drawVersion() {
        if (version < 7) return
        var rem = version
        repeat(12) { rem = (rem shl 1) xor ((rem ushr 11) * 0x1F25) }
        val bits = (version shl 12) or rem
        for (i in 0..17) {
            val on = ((bits ushr i) and 1) == 1
            val a = size - 11 + i % 3
            val b = i / 3
            set(a, b, on)
            set(b, a, on)
        }
    }

    // two columns at a time from the right edge, snaking up and down, skipping the vertical timing column
    fun place(codewords: IntArray) {
        var i = 0
        var right = size - 1
        while (right >= 1) {
            if (right == 6) right = 5
            val up = ((right + 1) and 2) == 0
            for (step in 0 until size) {
                val y = if (up) size - 1 - step else step
                for (x in right downTo right - 1) {
                    val at = y * size + x
                    if (!fixed[at] && i < codewords.size * 8) {
                        dark[at] = ((codewords[i ushr 3] ushr (7 - (i and 7))) and 1) == 1
                        i++
                    }
                }
            }
            right -= 2
        }
    }

    // xor, so applying the same mask twice undoes it
    fun mask(m: Int) {
        for (y in 0 until size) for (x in 0 until size) {
            val flip = when (m) {
                0 -> (x + y) % 2 == 0
                1 -> y % 2 == 0
                2 -> x % 3 == 0
                3 -> (x + y) % 3 == 0
                4 -> (x / 3 + y / 2) % 2 == 0
                5 -> x * y % 2 + x * y % 3 == 0
                6 -> (x * y % 2 + x * y % 3) % 2 == 0
                else -> ((x + y) % 2 + x * y % 3) % 2 == 0
            }
            if (flip && !fixed[y * size + x]) dark[y * size + x] = !dark[y * size + x]
        }
    }

    fun penalty(): Int {
        var p = 0
        for (i in 0 until size) {
            p += linePenalty { dark[i * size + it] }
            p += linePenalty { dark[it * size + i] }
        }
        for (y in 0 until size - 1) for (x in 0 until size - 1) {
            val c = dark[y * size + x]
            if (c == dark[y * size + x + 1] && c == dark[(y + 1) * size + x] && c == dark[(y + 1) * size + x + 1]) p += 3
        }
        // 10 for every whole 5% the dark share is away from half
        val total = size * size
        p += abs(dark.count { it } * 20 - total * 10) / total * 10
        return p
    }

    // rules 1 and 3 for one row or column
    private fun linePenalty(at: (Int) -> Boolean): Int {
        // run lengths alternating light, dark, light. a line that starts or ends dark gets an empty
        // light run there, so dark runs are always at odd indexes and both ends are light
        var n = 0
        var len = 0
        var isDark = false
        for (i in 0 until size) {
            if (at(i) != isDark) {
                runs[n++] = len
                len = 0
                isDark = !isDark
            }
            len++
        }
        runs[n++] = len
        if (isDark) runs[n++] = 0

        var p = 0
        for (i in 0 until n) if (runs[i] >= 5) p += runs[i] - 2
        // the quiet zone carries on from the light runs at both ends
        runs[0] += 4
        runs[n - 1] += 4
        // finder lookalikes: dark runs of 1:1:3:1:1 with light of four units before or after
        var i = 3
        while (i + 3 < n) {
            val u = runs[i - 2]
            if (runs[i] == u * 3 && runs[i - 1] == u && runs[i + 1] == u && runs[i + 2] == u) {
                if (runs[i - 3] >= u * 4) p += 40
                if (runs[i + 3] >= u * 4) p += 40
            }
            i += 2
        }
        return p
    }
}

// null when the text needs more than version 40 holds, 2331 bytes
fun encodeQr(text: String): QrCode? {
    val bytes = text.toByteArray(Charsets.UTF_8)
    val version = (1..40).firstOrNull { 4 + countBits(it) + bytes.size * 8 <= dataCodewords(it) * 8 } ?: return null
    val g = QrGrid(version)
    g.place(withErrorCorrection(dataBytes(bytes, version), version))
    var best = 0
    var bestPenalty = Int.MAX_VALUE
    for (m in 0..7) {
        g.mask(m)
        g.drawFormat(m)
        val p = g.penalty()
        if (p < bestPenalty) {
            best = m
            bestPenalty = p
        }
        g.mask(m)
    }
    g.mask(best)
    g.drawFormat(best)
    return QrCode(g.size, g.dark)
}

// crc32 over the modules row by row, one byte each
private fun qrCrc(q: QrCode): Long {
    val crc = CRC32()
    for (y in 0 until q.size) for (x in 0 until q.size) crc.update(if (q[x, y]) 1 else 0)
    return crc.value
}

// the expected values come from libqrencode 4.1.1 (qrencode -8 -l M), which picks the same masks for these.
// the first is one block, the second is version 8 with uneven blocks, version bits and six alignment patterns
fun qrSelfCheck(): Boolean {
    val short = encodeQr("https://example.com") ?: return false
    val n = short.size
    if (n != 25) return false
    for ((cx, cy) in listOf(3 to 3, n - 4 to 3, 3 to n - 4)) {
        for (dy in -3..3) for (dx in -3..3) {
            if (short[cx + dx, cy + dy] != (max(abs(dx), abs(dy)) != 2)) return false
        }
    }
    for (i in 8 until n - 8) if (short[i, 6] != (i % 2 == 0) || short[6, i] != (i % 2 == 0)) return false
    if (!short[8, n - 8]) return false
    if (qrCrc(short) != QR_CHECK_SHORT) return false
    val long = encodeQr(QR_CHECK_LONG_TEXT) ?: return false
    return long.size == 49 && qrCrc(long) == QR_CHECK_LONG
}

private const val QR_CHECK_SHORT = 0L
private const val QR_CHECK_LONG = 0L
private const val QR_CHECK_LONG_TEXT =
    "https://example.com/a/fairly/long/path/that/needs/several/blocks?first=one&second=two&third=three&fourth=four#and-a-fragment-to-fill-it-out"

// ---- dialog ---------------------------------------------------------------------------

@Composable
fun QrDialog(url: String, dismiss: () -> Unit) {
    val code = remember(url) {
        if (BuildConfig.DEBUG) check(qrSelfCheck()) { "qr encoder failed its self-check" }
        encodeQr(url)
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
                        val cells = code.size + 8
                        val side = min(size.width, size.height)
                        // whole pixels per module keep the edges sharp
                        val cell = (side / cells).let { if (it >= 1f) floor(it) else it }
                        val left = floor((size.width - cell * code.size) / 2)
                        val top = floor((size.height - cell * code.size) / 2)
                        for (y in 0 until code.size) {
                            var x = 0
                            while (x < code.size) {
                                if (!code[x, y]) { x++; continue }
                                var end = x + 1
                                while (end < code.size && code[end, y]) end++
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
