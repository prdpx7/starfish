package dev.starfish.tv

import com.google.zxing.BinaryBitmap
import com.google.zxing.RGBLuminanceSource
import com.google.zxing.common.HybridBinarizer
import com.google.zxing.qrcode.QRCodeReader
import org.junit.Assert.assertEquals
import org.junit.Test

/** The setup QR code must decode to the guide, exactly as a phone camera would read it. */
class QrCodeTest {
    @Test fun setupCodeDecodesToTheGuide() {
        val modules = qrModules(SetupGuideUrl)
        val scale = 4
        val quiet = 4 * scale
        val side = modules.size * scale + quiet * 2
        val pixels = IntArray(side * side) { 0xFFFFFFFF.toInt() }
        modules.forEachIndexed { y, row ->
            row.forEachIndexed { x, dark ->
                if (dark) for (dy in 0 until scale) for (dx in 0 until scale)
                    pixels[(quiet + y * scale + dy) * side + quiet + x * scale + dx] = 0xFF000000.toInt()
            }
        }
        val bitmap = BinaryBitmap(HybridBinarizer(RGBLuminanceSource(side, side, pixels)))
        assertEquals(SetupGuideUrl, QRCodeReader().decode(bitmap).text)
    }
}
