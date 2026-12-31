package dev.dt.kinopub.ui.art

import com.google.zxing.BinaryBitmap
import com.google.zxing.DecodeHintType
import com.google.zxing.RGBLuminanceSource
import com.google.zxing.common.BitMatrix
import com.google.zxing.common.HybridBinarizer
import com.google.zxing.qrcode.QRCodeReader
import dev.dt.kinopub.data.ArtCatalog
import dev.dt.kinopub.data.Painting
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** The QR code on the screensaver (owner 2026-12-31): it opens the painting's page and covers no text. */
class PaintingQrTest {
    private val catalog = Json { ignoreUnknownKeys = true }
        .decodeFromString<List<Painting>>(File("src/main/assets/art/paintings.json").readText())

    private fun decode(m: BitMatrix, scale: Int): String {
        val w = m.width * scale
        val px = IntArray(w * w) { if (m.get(it % w / scale, it / w / scale)) 0x000000 else 0xE6E6E6 }
        // PURE_BARCODE: ZXing's own finder misses some clean codes (7 of 910) that zxing-cpp reads.
        return QRCodeReader().decode(
            BinaryBitmap(HybridBinarizer(RGBLuminanceSource(w, w, px))), mapOf(DecodeHintType.PURE_BARCODE to true),
        ).text
    }

    @Test fun `every painting's code reads back as its page`() {
        val bad = catalog.filter { p ->
            val m = qrMatrix(p.pageUrl()!!)
            runCatching { decode(m, qrModulePx(m.width, 2f)) }.getOrNull() != p.pageUrl()
        }
        assertTrue("${bad.size}: " + bad.joinToString { it.pageUrl()!! }, bad.isEmpty())
    }

    @Test fun `links are short enough for modules of 3 px on a 1080p TV`() {
        val dense = catalog.filter { qrModulePx(qrMatrix(it.pageUrl()!!).width, 2f) < 3 }
        assertTrue(dense.joinToString { "${it.id}: ${it.pageUrl()}" }, dense.isEmpty())
    }

    @Test fun `a catalog cached without page links falls back to the file name, then the image`() {
        val p = Painting(id = "x", titleRu = "x", artistRu = "x", commons = "Снег в марте (1904).jpg")
        assertEquals(
            "https://commons.wikimedia.org/wiki/File:%D0%A1%D0%BD%D0%B5%D0%B3_%D0%B2_%D0%BC%D0%B0%D1%80%D1%82%D0%B5_%281904%29.jpg",
            p.pageUrl(),
        )
        assertEquals("https://a/b.jpg", p.copy(commons = null, url = "https://a/b.jpg").pageUrl())
        assertNull(p.copy(commons = null).pageUrl())
        for (q in catalog) qrMatrix(q.copy(page = null).pageUrl()!!) // none too long to encode
    }

    @Test fun `a catalog cached before the page links does not replace the bundled one`() {
        val old = catalog.map { it.copy(page = null) }
        assertFalse(ArtCatalog.notOlder(old, catalog))
        assertTrue(ArtCatalog.notOlder(catalog, catalog))
        assertFalse(ArtCatalog.notOlder(catalog.drop(1), catalog))
    }

    @Test fun `beside a painting the code never overlaps the caption`() {
        val h = 482f
        val qr = 74f + 22f + 14f
        for (text in 60..426) {
            val s = sidePlan(text.toFloat(), qr, h)
            val top = s.captionTop ?: ((h - text) / 2)
            assertTrue("$text", top >= 12f)
            if (s.qrUnderCaption) assertTrue("$text", top + text <= h - qr + 0.01f)
        }
        assertNull(sidePlan(200f, qr, h).captionTop)
        assertTrue(!sidePlan(400f, qr, h).qrUnderCaption)
    }
}
