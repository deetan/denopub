package dev.dt.kinopub.ui.art

import android.graphics.Bitmap
import android.graphics.Color
import android.util.Log
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.common.BitMatrix
import com.google.zxing.qrcode.QRCodeWriter
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel
import dev.dt.kinopub.data.ArtCatalog

/** Largest side of the QR plate; a usual code (a 45-character link, 29 modules) comes out at 74 dp. */
private const val QR_MAX_DP = 84f

/** The painting's QR code, one pixel per module (quiet zone included), and its side on screen. */
internal class PaintingQr(val image: ImageBitmap, val sideDp: Float)

/** Modules of the code with its 4-module quiet zone, unscaled. Low error correction: a screen isn't scratched, and bigger modules scan from further. */
internal fun qrMatrix(text: String): BitMatrix = QRCodeWriter().encode(
    text, BarcodeFormat.QR_CODE, 0, 0,
    mapOf(EncodeHintType.ERROR_CORRECTION to ErrorCorrectionLevel.L, EncodeHintType.MARGIN to 4),
)

/** Whole screen pixels per module, so the edges stay sharp; [side] is in modules. */
internal fun qrModulePx(side: Int, density: Float): Int = (QR_MAX_DP * density / side).toInt().coerceAtLeast(2)

/** Null when there is no link or it can't be encoded: the painting is then shown without a code. */
internal fun paintingQr(link: String?, density: Float): PaintingQr? {
    if (link == null) return null
    return runCatching {
        val m = qrMatrix(link)
        // Light grey, not white: a white plate glares in a dark room.
        val px = IntArray(m.width * m.height) { if (m.get(it % m.width, it / m.width)) Color.BLACK else 0xFFE6E6E6.toInt() }
        val bmp = Bitmap.createBitmap(px, m.width, m.height, Bitmap.Config.ARGB_8888)
        PaintingQr(bmp.asImageBitmap(), m.width * qrModulePx(m.width, density) / density)
    }.onFailure { Log.w(ArtCatalog.TAG, "art: no QR code for $link: $it") }.getOrNull()
}
